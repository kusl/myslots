package com.github.kusl.myslots.share

import com.github.kusl.myslots.core.BridgeBackoff
import com.github.kusl.myslots.core.BridgeException
import com.github.kusl.myslots.core.BridgeProblem
import com.github.kusl.myslots.core.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class ShareConfig(val on: Boolean = false, val server: String = "")

data class ShareState(
    val syncing: Boolean = false,
    val online: Boolean = true,
    val address: String? = null,
    val lastSyncMs: Long? = null,
    val problem: BridgeProblem? = null,
    val retryAtMs: Long? = null,
    val waiting: Long = 0,
)

class ShareController(
    private val ledger: ShareLedger,
    private val config: StateFlow<ShareConfig>,
    private val changes: StateFlow<Long>,
    private val open: suspend (custom: String, lookAgain: Boolean) -> Server,
    private val sync: suspend (Server) -> Unit,
    private val isOnline: () -> Boolean,
    private val scheduleJob: () -> Unit,
    private val scope: CoroutineScope,
    private val uptime: () -> Long,
    private val clock: () -> Long = System::currentTimeMillis,
    private val timing: Timing = Timing(),
) {
    data class Timing(
        val visiblePeriodMs: Long = 5 * 60_000L,
        val hiddenPeriodMs: Long = 15 * 60_000L,
        val routineGapMs: Long = 60_000,
        val flushGapMs: Long = 10_000,
        val jobMs: Long = 4 * 60_000L,
    )

    private enum class Want { NOTHING, ROUTINE, FLUSH, NOW, LOOK_AGAIN }

    private val log = Logger("Share")
    private val _state = MutableStateFlow(ShareState())
    private val want = MutableStateFlow(Want.NOTHING)
    private val runs = MutableStateFlow(0L)
    private val wake = Channel<Unit>(Channel.CONFLATED)

    @Volatile private var visible = false
    @Volatile private var spinning = false
    @Volatile private var lastRunAt: Long? = null
    @Volatile private var notBefore = 0L
    @Volatile private var pausedUntil = 0L
    @Volatile private var failures = 0

    val state: StateFlow<ShareState> = _state.asStateFlow()

    fun start() {
        scope.launch {
            val last = ledger.get(ShareLedger.LAST_SYNC)?.toLongOrNull()
            _state.update { it.copy(lastSyncMs = it.lastSyncMs ?: last) }
        }
        scope.launch {
            config.collectLatest { (on, custom) ->
                failures = 0
                notBefore = 0
                pausedUntil = 0
                lastRunAt = null
                val address = custom.ifBlank { ledger.get(ShareLedger.ADDRESS) }
                _state.update { it.copy(syncing = false, problem = null, retryAtMs = null, address = address) }
                if (on) {
                    log.i { "Sharing is on, with ${if (custom.isBlank()) "the default server" else custom}" }
                    want.value = Want.ROUTINE
                    keepSyncing(custom)
                }
            }
        }
        scope.launch {
            combine(config, changes) { c, _ -> c.on }.collect { on -> if (on) countWaiting() }
        }
    }

    fun setVisible(isVisible: Boolean) {
        visible = isVisible
        if (isVisible) ask(Want.ROUTINE) else handOver()
    }

    fun setSpinning(isSpinning: Boolean) {
        spinning = isSpinning
        if (isSpinning || visible) wake.trySend(Unit) else handOver()
    }

    fun networkReturned() {
        if (uptime() >= pausedUntil) notBefore = 0
        ask(if (failures > 0) Want.FLUSH else Want.ROUTINE)
    }

    fun syncNow() = ask(Want.NOW)

    fun findServer() = ask(Want.LOOK_AGAIN)

    suspend fun finishSending(): Boolean {
        if (countWaiting() == 0L) return true
        withTimeoutOrNull(timing.jobMs) {
            config.first { it.on }
            if (uptime() < notBefore) return@withTimeoutOrNull
            val before = runs.value
            ask(Want.FLUSH)
            combine(config, runs) { c, n -> !c.on || n != before }.first { it }
        }
        return countWaiting() == 0L
    }

    private fun handOver() {
        if (!config.value.on) return
        scope.launch {
            val waiting = countWaiting()
            if (waiting > 0) {
                log.i { "$waiting spins still wait to be sent; the system finishes that once there is a network" }
                scheduleJob()
            }
        }
    }

    private suspend fun countWaiting(): Long = try {
        ledger.unsentCount().also { waiting -> _state.update { it.copy(waiting = waiting) } }
    } catch (e: CancellationException) {
        throw e
    } catch (e: RuntimeException) {
        log.w(e) { "Counting unsent spins failed" }
        0
    }

    private fun ask(wanted: Want) {
        want.update { maxOf(it, wanted) }
        wake.trySend(Unit)
    }

    private suspend fun keepSyncing(custom: String) {
        while (true) {
            if (failures == 0 && lastRunAt?.let { uptime() - it < timing.routineGapMs } == true) want.compareAndSet(Want.ROUTINE, Want.NOTHING)
            val wait = dueAt(want.value) - uptime()
            when {
                wait > 0 -> withTimeoutOrNull(wait) { wake.receive() }
                !isOnline() -> {
                    if (_state.value.online) log.i { "No network; sharing continues when it returns" }
                    _state.update { it.copy(online = false) }
                    withTimeoutOrNull(timing.routineGapMs) { wake.receive() }
                }
                else -> {
                    val wanted = want.value
                    want.value = Want.NOTHING
                    run(custom, wanted)
                }
            }
        }
    }

    private fun dueAt(wanted: Want): Long {
        val gap = when (wanted) {
            Want.NOW, Want.LOOK_AGAIN -> return pausedUntil
            Want.FLUSH -> timing.flushGapMs
            Want.ROUTINE -> timing.routineGapMs
            Want.NOTHING -> if (visible) timing.visiblePeriodMs else if (spinning) timing.hiddenPeriodMs else return Long.MAX_VALUE
        }
        return maxOf(notBefore, lastRunAt?.plus(gap) ?: 0)
    }

    private suspend fun run(custom: String, wanted: Want) {
        val started = uptime()
        lastRunAt = started
        log.i { "Sync starts ($wanted)" }
        _state.update { it.copy(syncing = true, online = true) }
        try {
            val server = open(custom, wanted == Want.LOOK_AGAIN)
            _state.update { it.copy(address = server.address) }
            sync(server)
            val now = clock()
            ledger.put(ShareLedger.LAST_SYNC to now.toString())
            failures = 0
            notBefore = 0
            pausedUntil = 0
            _state.update { it.copy(lastSyncMs = now, problem = null, retryAtMs = null) }
            log.i { "Sync done in ${uptime() - started} ms" }
        } catch (e: CancellationException) {
            log.i { "Sync stopped after ${uptime() - started} ms" }
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            failed(e, uptime() - started)
        } finally {
            lastRunAt = uptime()
            _state.update { it.copy(syncing = false) }
            runs.update { it + 1 }
        }
        countWaiting()
    }

    private fun failed(e: Exception, tookMs: Long) {
        failures++
        val retryAfter = (e as? BridgeException)?.retryAfterMs
        val wait = BridgeBackoff.delayMs(failures, retryAfter)
        notBefore = uptime() + wait
        pausedUntil = if (retryAfter == null) 0 else uptime() + retryAfter
        log.w(e) { "Sync failed after $tookMs ms (failure $failures in a row); next try in ${wait / 1_000} s" }
        _state.update { it.copy(problem = (e as? BridgeException)?.problem ?: BridgeProblem.FAILED, retryAtMs = clock() + wait) }
    }
}

package com.github.kusl.myslots.share

import com.github.kusl.myslots.core.BridgeClient
import com.github.kusl.myslots.core.BridgeException
import com.github.kusl.myslots.core.BridgeInfo
import com.github.kusl.myslots.core.BridgeProblem
import com.github.kusl.myslots.core.TestSpins
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareControllerTest {
    private val on = ShareConfig(on = true)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val config = MutableStateFlow(ShareConfig())
    private val changes = MutableStateFlow(0L)
    private val opened = CopyOnWriteArrayList<Pair<String, Boolean>>()
    private val runs = AtomicInteger()
    private val jobs = AtomicInteger()
    private val skipped = AtomicLong()
    private val ledger = MemoryLedger()
    @Volatile private var online = true
    @Volatile private var work: suspend () -> Unit = {}
    private val controller = ShareController(
        ledger = ledger,
        config = config,
        changes = changes,
        open = { custom, again ->
            opened += custom to again
            Server(BridgeClient(URI(custom.ifBlank { "https://found.example" })) { error("unused") }, BridgeInfo("p", 1))
        },
        sync = {
            runs.incrementAndGet()
            work()
        },
        isOnline = { online },
        scheduleJob = { jobs.incrementAndGet() },
        scope = scope,
        uptime = { System.nanoTime() / 1_000_000 + skipped.get() },
        timing = ShareController.Timing(flushGapMs = 1),
    )

    @After
    fun tearDown() = runBlocking {
        scope.coroutineContext[Job]!!.let {
            it.cancel()
            it.join()
        }
    }

    private suspend fun eventually(what: String, condition: (ShareState) -> Boolean) = try {
        withTimeout(5_000) { while (!condition(controller.state.value)) delay(5) }
    } catch (e: TimeoutCancellationException) {
        throw AssertionError("$what never happened: ${controller.state.value}, $runs runs", e)
    }

    private fun spin(second: Long) {
        ledger.record(TestSpins.spin(second, "KQ3ZA"))
        changes.update { it + 1 }
    }

    private suspend fun sendEverything() = ledger.markSent(ledger.unsent(1_000))

    @Test
    fun `nothing at all happens until sharing is turned on`() = runBlocking<Unit> {
        controller.start()
        controller.setVisible(true)
        spin(1)
        controller.syncNow()
        controller.findServer()
        controller.networkReturned()
        delay(200)
        controller.setVisible(false)
        delay(100)
        assertEquals(0, runs.get() + opened.size + jobs.get())
        config.value = on
        eventually("the first sync") { it.lastSyncMs != null }
        assertEquals("" to false, opened.first())
        assertEquals("https://found.example", controller.state.value.address)
        assertEquals(controller.state.value.lastSyncMs.toString(), ledger.get(ShareLedger.LAST_SYNC))
    }

    @Test
    fun `new spins are counted at once and sent with the next periodic sync`() = runBlocking<Unit> {
        work = { sendEverything() }
        config.value = on
        controller.start()
        controller.setVisible(true)
        eventually("the first sync") { it.lastSyncMs != null && !it.syncing }
        spin(1)
        eventually("the count") { it.waiting == 1L }
        skipped.addAndGet(4 * 60_000)
        controller.setSpinning(true)
        delay(150)
        assertEquals(1, runs.get())
        skipped.addAndGet(61_000)
        controller.setSpinning(false)
        eventually("the periodic sync") { it.waiting == 0L && runs.get() == 2 }
    }

    @Test
    fun `out of sight it only syncs by itself while auto spin runs`() = runBlocking<Unit> {
        config.value = on
        controller.start()
        eventually("the first sync") { it.lastSyncMs != null && !it.syncing }
        skipped.addAndGet(60 * 60_000)
        delay(100)
        assertEquals(1, runs.get())
        controller.setSpinning(true)
        eventually("the sync while spinning") { runs.get() == 2 && !it.syncing }
        spin(1)
        controller.setSpinning(false)
        withTimeout(5_000) { while (jobs.get() == 0) delay(5) }
    }

    @Test
    fun `a failure is quiet, backs off, and yields to a tap or a returning network`() = runBlocking<Unit> {
        work = { throw BridgeException(BridgeProblem.AWAY, "gone") }
        config.value = on
        controller.start()
        controller.setVisible(true)
        eventually("the failure") { it.problem == BridgeProblem.AWAY && !it.syncing }
        assertTrue(controller.state.value.retryAtMs!! > System.currentTimeMillis() + 50_000)
        controller.setVisible(true)
        spin(1)
        delay(200)
        assertEquals(1, runs.get())
        controller.syncNow()
        eventually("the tap") { runs.get() == 2 && !it.syncing }
        work = { sendEverything() }
        controller.networkReturned()
        eventually("the recovery") { it.problem == null && it.waiting == 0L }
        assertNull(controller.state.value.retryAtMs)
    }

    @Test
    fun `a pause the server asked for holds even for a tap`() = runBlocking<Unit> {
        work = { throw BridgeException(BridgeProblem.BUSY, "later", retryAfterMs = 600_000) }
        config.value = on
        controller.start()
        eventually("the pause") { it.problem == BridgeProblem.BUSY && !it.syncing }
        controller.syncNow()
        controller.networkReturned()
        delay(200)
        assertEquals(1, runs.get())
        work = {}
        skipped.addAndGet(600_001)
        controller.syncNow()
        eventually("the sync after the pause") { it.problem == null && it.lastSyncMs != null }
    }

    @Test
    fun `offline it waits without counting failures`() = runBlocking<Unit> {
        online = false
        config.value = on
        controller.start()
        eventually("noticing") { !it.online }
        assertEquals(0, opened.size)
        assertNull(controller.state.value.problem)
        online = true
        controller.networkReturned()
        eventually("the sync") { it.online && it.lastSyncMs != null }
    }

    @Test
    fun `turning it off stops a running sync, and another server starts afresh`() = runBlocking<Unit> {
        work = { awaitCancellation() }
        config.value = on
        controller.start()
        eventually("the start") { it.syncing && runs.get() == 1 }
        config.value = ShareConfig()
        eventually("the stop") { !it.syncing }
        work = {}
        config.value = on.copy(server = "https://mine.example")
        eventually("the other server") { it.address == "https://mine.example" && it.lastSyncMs != null }
        assertEquals("https://mine.example" to false, opened.last())
        controller.findServer()
        eventually("the lookup") { opened.last() == "https://mine.example" to true }
    }

    @Test
    fun `leaving the app hands unsent spins to the system, which finishes them`() = runBlocking<Unit> {
        work = { throw BridgeException(BridgeProblem.AWAY, "gone") }
        config.value = on
        spin(1)
        controller.start()
        eventually("the failure") { it.problem != null && !it.syncing }
        controller.setVisible(false)
        withTimeout(5_000) { while (jobs.get() == 0) delay(5) }
        assertFalse(controller.finishSending())
        work = { sendEverything() }
        skipped.addAndGet(3 * 60_000)
        assertTrue(controller.finishSending())
        assertEquals(0L, ledger.unsentCount())
        val before = runs.get()
        assertTrue(controller.finishSending())
        assertEquals(before, runs.get())
    }

    @Test
    fun `unexpected errors are survived like any other`() = runBlocking<Unit> {
        work = { error("surprise") }
        config.value = on
        controller.start()
        eventually("the failure") { it.problem == BridgeProblem.FAILED && !it.syncing }
        work = {}
        controller.syncNow()
        eventually("the recovery") { it.problem == null && it.lastSyncMs != null }
    }
}

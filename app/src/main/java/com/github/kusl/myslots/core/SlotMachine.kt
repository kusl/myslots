package com.github.kusl.myslots.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Somewhere to keep every spin. The app's SQLite store implements it. */
fun interface SpinRecorder {
    suspend fun record(spin: Spin)
}

/** Machine options that come from Settings. */
data class MachineOptions(
    val speed: SpinSpeed = SpinSpeed.NORMAL,
    val autoSpinInBackground: Boolean = true,
    val stopAutoOnJackpot: Boolean = false,
)

/** A spin whose reels are still moving. [startedAtMs] is on the machine's monotonic clock. */
data class SpinInProgress(val spin: Spin, val plan: SpinPlan, val startedAtMs: Long)

data class MachineState(
    /** Set while the reels move; the button is locked until it clears. */
    val spinning: SpinInProgress? = null,
    /** The most recent finished spin. */
    val last: Spin? = null,
    /** What the reels show when at rest. */
    val showing: Reels = Reels.START,
    val autoSpin: Boolean = false,
    /** Spins in the current auto run, for the counter on the button and the notification. */
    val autoRunSpins: Int = 0,
    /** Monotonic time the last spin finished, used to pace auto spin. */
    val finishedAtMs: Long = 0,
)

sealed interface MachineEvent {
    data class Finished(val spin: Spin) : MachineEvent
    data object AutoStopped : MachineEvent
}

/**
 * The slot machine. One per app, living in the application scope, so auto spin keeps going while
 * screens come and go (and, with the foreground service, while the app is in the background).
 *
 * A press is refused while the reels are moving. The result is drawn from [ids] at the moment of
 * the press and recorded when the reels stop, so nothing on another screen can spoil it early.
 *
 * [now] must be a monotonic millisecond clock; the screen uses the same clock to animate the reels.
 * [timeScale] shrinks every wait, for tests.
 */
class SlotMachine(
    private val recorder: SpinRecorder,
    private val ids: SpinIdFactory,
    private val options: () -> MachineOptions,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val timeScale: Double = 1.0,
) {
    private val log = Logger("SlotMachine")
    private val lock = Any()
    private val _state = MutableStateFlow(MachineState())
    private val _events = MutableSharedFlow<MachineEvent>(extraBufferCapacity = 16)
    private val visible = MutableStateFlow(true)
    private var autoJob: Job? = null

    val state: StateFlow<MachineState> = _state.asStateFlow()
    val events: SharedFlow<MachineEvent> = _events.asSharedFlow()

    /** Called once at start-up so the reels show the latest stored result. */
    fun restore(last: Spin?) {
        if (last == null) return
        synchronized(lock) {
            val s = _state.value
            if (s.last == null && s.spinning == null) _state.value = s.copy(last = last, showing = last.reels)
        }
    }

    /** Presses the button. Returns false, and changes nothing, while the reels are still moving. */
    fun press(auto: Boolean = false): Boolean {
        val progress = synchronized(lock) {
            val s = _state.value
            if (s.spinning != null) return false
            val spin = Spin(ids.next(), auto)
            val plan = SpinPlan.create(s.showing, spin.reels, options().speed)
            SpinInProgress(spin, plan, now()).also {
                _state.value = s.copy(spinning = it, autoRunSpins = s.autoRunSpins + if (auto) 1 else 0)
            }
        }
        log.d { "Press accepted (${if (auto) "auto" else "manual"}), spin ${progress.spin.id}" }
        scope.launch {
            delay(scaled(progress.plan.totalMs.toLong()))
            finish(progress)
        }
        return true
    }

    private fun finish(progress: SpinInProgress) {
        val spin = progress.spin
        var stopAuto = false
        synchronized(lock) {
            val s = _state.value
            if (s.spinning != progress) return
            stopAuto = s.autoSpin && spin.outcome.isJackpot && options().stopAutoOnJackpot
            _state.value = s.copy(spinning = null, last = spin, showing = spin.reels, finishedAtMs = now())
        }
        when (spin.outcome.tier) {
            Tier.JACKPOT -> log.i { "JACKPOT ${spin.outcome.title}: ${spin.reels} (${spin.id})" }
            Tier.WIN -> log.i { "Win ${spin.outcome.title}: ${spin.reels}" }
            Tier.NONE -> log.v { "No win: ${spin.reels}" }
        }
        // Stored once the reels stop, so History and the counters never give the result away early.
        scope.launch {
            try {
                recorder.record(spin)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                log.e(e) { "Could not store spin ${spin.id}" }
            }
        }
        _events.tryEmit(MachineEvent.Finished(spin))
        if (stopAuto) {
            log.i { "Stopping auto spin on a jackpot, as set in Settings" }
            setAutoSpin(false)
        }
    }

    fun setAutoSpin(on: Boolean) {
        synchronized(lock) {
            val s = _state.value
            if (s.autoSpin == on) return
            _state.value = s.copy(autoSpin = on, autoRunSpins = 0)
            autoJob?.cancel()
            autoJob = if (on) scope.launch { autoLoop() } else null
        }
        log.i { "Auto spin ${if (on) "on" else "off"}" }
        if (!on) _events.tryEmit(MachineEvent.AutoStopped)
    }

    /** The app tells the machine whether anyone can see it; auto spin may pause while hidden. */
    fun setVisible(isVisible: Boolean) {
        visible.value = isVisible
    }

    private suspend fun CoroutineScope.autoLoop() {
        while (isActive) {
            val idle = _state.first { it.spinning == null }
            if (!idle.autoSpin) return
            if (!options().autoSpinInBackground && !visible.value) {
                log.d { "Auto spin paused while the app is hidden" }
                visible.first { it }
                continue
            }
            val pause = pauseAfter(idle.last?.outcome) - (now() - idle.finishedAtMs)
            if (pause > 0) delay(scaled(pause))
            if (!_state.value.autoSpin) return
            press(auto = true)
            // If the press lost a race with a manual press, the loop just waits for that spin.
        }
    }

    /** Time to admire a result before auto spin presses again; longer for bigger wins. */
    private fun pauseAfter(outcome: Outcome?): Long {
        val base = when (outcome?.tier) {
            Tier.JACKPOT -> JACKPOT_PAUSE_MS
            Tier.WIN -> WIN_PAUSE_MS
            else -> PAUSE_MS
        }
        return (base * options().speed.factor).toLong()
    }

    private fun scaled(ms: Long): Long = (ms * timeScale).toLong().coerceAtLeast(if (ms > 0) 1 else 0)

    companion object {
        const val PAUSE_MS = 550L
        const val WIN_PAUSE_MS = 2_200L
        const val JACKPOT_PAUSE_MS = 6_500L
    }
}

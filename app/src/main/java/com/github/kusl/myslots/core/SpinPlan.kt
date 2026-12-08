package com.github.kusl.myslots.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** How long a spin takes. Only the show changes; the odds are the same at every speed. */
enum class SpinSpeed(val factor: Double, val label: String) {
    RELAXED(1.35, "Relaxed"),
    NORMAL(1.0, "Normal"),
    FAST(0.65, "Fast"),
    TURBO(0.4, "Turbo"),
}

/**
 * The choreography of one spin: when each reel stops, and where every reel strip is at any moment.
 *
 * The result is decided before the reels move (it comes from the spin's ID); this class only
 * decides how to show it. Positions are measured in symbols along an endless strip: symbol `k`
 * sits at the payline when the position is `k` (mod 36). A position that grows moves the strip
 * down, so the next symbol drops in from above.
 *
 * Each reel speeds up, runs at full speed, slows down with a gentle cubic ease, and lands with a
 * small bounce. Reels stop left to right. When the first three or four stopped reels could still
 * become a jackpot, the remaining reels "tease": they spin on longer and crawl in slowly. The tease
 * is pure theatre and never changes the result.
 */
class SpinPlan private constructor(
    private val from: IntArray,
    val to: Reels,
    /** Milliseconds after the press at which each reel lands on its symbol. */
    val stopAtMs: IntArray,
    private val accelMs: IntArray,
    private val decelMs: IntArray,
    private val distance: IntArray,
    val settleMs: Int,
    /** The first reel that teases, or -1 when none does. */
    val teaseFrom: Int,
) {
    val lastStopMs: Int get() = stopAtMs.last()

    /** When the last reel has finished bouncing. */
    val totalMs: Int get() = lastStopMs + settleMs

    fun stopped(reel: Int, elapsedMs: Double): Boolean = elapsedMs >= stopAtMs[reel]

    fun teases(reel: Int): Boolean = teaseFrom in 0..reel

    /** Strip position of [reel] at [elapsedMs] after the press. */
    fun position(reel: Int, elapsedMs: Double): Double {
        val start = from[reel].toDouble()
        val end = start + distance[reel]
        if (elapsedMs <= 0) return start
        val stop = stopAtMs[reel].toDouble()
        if (elapsedMs >= stop) {
            // Landing bounce: overshoot a little, then settle exactly on the symbol.
            val x = (elapsedMs - stop) / settleMs
            if (x >= 1) return end
            return end + BOUNCE * sin(PI * x) * (1 - x).pow(1.5)
        }
        val u = elapsedMs / stop
        return start + distance[reel] * normalizedDistance(u, accelMs[reel] / stop, decelMs[reel] / stop)
    }

    /** Symbols per millisecond, used for motion blur and to pick the tick sound. */
    fun speed(reel: Int, elapsedMs: Double): Double =
        abs(position(reel, elapsedMs + 1) - position(reel, elapsedMs - 1)) / 2

    /** The symbol nearest the payline, for accessibility text while spinning. */
    fun symbolAt(reel: Int, elapsedMs: Double): Int = Math.floorMod(position(reel, elapsedMs).roundToInt(), Symbols.COUNT)

    companion object {
        /** Full speed of a spinning strip: about 35 symbols a second. */
        private const val TOP_SPEED = 0.035
        private const val BOUNCE = 0.16
        /** Even the quickest reel passes this many symbols, so it never looks like it barely moved. */
        private const val MIN_TRAVEL = 12

        private const val FIRST_STOP = 1150
        private const val STOP_GAP = 330
        private const val ACCEL = 160
        private const val DECEL = 620
        private const val SETTLE = 260
        private const val TEASE_EXTRA = 1100
        private const val TEASE_DECEL = 1500

        fun create(from: Reels, to: Reels, speed: SpinSpeed): SpinPlan {
            val f = speed.factor
            val teaseFrom = teaseFrom(to)
            val stops = IntArray(Symbols.REELS)
            val accel = IntArray(Symbols.REELS) { (ACCEL * f).roundToInt() }
            val decel = IntArray(Symbols.REELS)
            for (reel in 0 until Symbols.REELS) {
                val teased = teaseFrom in 0..reel
                val previous = if (reel == 0) 0 else stops[reel - 1]
                val step = if (reel == 0) FIRST_STOP else STOP_GAP
                stops[reel] = previous + ((step + if (teased) TEASE_EXTRA else 0) * f).roundToInt()
                decel[reel] = ((if (teased) TEASE_DECEL else DECEL) * f).roundToInt()
            }
            val fromIdx = from.indexes()
            val toIdx = to.indexes()
            val distance = IntArray(Symbols.REELS) { reel ->
                val stop = stops[reel].toDouble()
                val a = min(accel[reel] / stop, 0.4)
                val b = min(decel[reel] / stop, 0.95 - a)
                // The distance a strip covers at full speed, rounded to whole turns plus the offset
                // that lands it on its symbol.
                val wanted = TOP_SPEED * stop * (1 - a / 2 - 2 * b / 3)
                val offset = Math.floorMod(toIdx[reel] - fromIdx[reel], Symbols.COUNT)
                val turns = max(0, ((wanted - offset) / Symbols.COUNT).roundToInt())
                val d = turns * Symbols.COUNT + offset
                if (d < MIN_TRAVEL) d + Symbols.COUNT else d
            }
            return SpinPlan(fromIdx, to, stops, accel, decel, distance, (SETTLE * f).roundToInt(), teaseFrom)
        }

        /**
         * Normalized distance covered at normalized time [u], for a speed profile that ramps up
         * linearly over [a], cruises, then slows over [b] with speed falling as (1 - w)²,
         * so the strip glides to a stop. Returns 0 at u = 0 and exactly 1 at u = 1.
         */
        internal fun normalizedDistance(u: Double, aIn: Double, bIn: Double): Double {
            val a = aIn.coerceIn(0.0, 0.4)
            val b = bIn.coerceIn(0.0, 0.95 - a)
            val vmax = 1 / (1 - a / 2 - 2 * b / 3)
            return when {
                u <= 0 -> 0.0
                u >= 1 -> 1.0
                u < a -> vmax * u * u / (2 * a)
                u < 1 - b -> vmax * (a / 2 + (u - a))
                else -> {
                    val w = (u - (1 - b)) / b
                    vmax * (a / 2 + (1 - a - b) + b * (1 - (1 - w).pow(3)) / 3)
                }
            }
        }

        /**
         * The reel from which to tease, or -1. Teasing starts at reel 3 when reels 0–2 are three of
         * a kind or an unbroken run (a jackpot is still possible), or at reel 4 when reels 0–3
         * hold three of a kind or an unbroken run.
         */
        fun teaseFrom(to: Reels): Int {
            val s = to.indexes()
            if (hot(s, 3)) return 3
            if (hot(s, 4)) return 4
            return -1
        }

        private fun hot(s: IntArray, n: Int): Boolean {
            val prefix = s.copyOf(n)
            val most = prefix.groupBy { it }.maxOf { it.value.size }
            if (most >= 3 && most >= n - 1) return true
            val letters = Symbols.isLetter(prefix[0])
            if (prefix.any { Symbols.isLetter(it) != letters }) return false
            // The run must still have room to reach five on its own ladder: XYZ can't.
            val low = if (letters) 0 else Symbols.LETTERS
            val high = if (letters) Symbols.LETTERS - 1 else Symbols.COUNT - 1
            val more = Symbols.REELS - n
            val up = (1 until n).all { prefix[it] - prefix[it - 1] == 1 } && prefix[n - 1] + more <= high
            val down = (1 until n).all { prefix[it] - prefix[it - 1] == -1 } && prefix[n - 1] - more >= low
            return up || down
        }
    }
}

/** A sound or haptic moment in a spin. */
sealed interface Cue {
    /** A symbol passed the payline on the reel that stops next. [slow] once that reel is braking. */
    data class Tick(val reel: Int, val slow: Boolean) : Cue

    /** A reel landed. */
    data class Stop(val reel: Int) : Cue

    /** The remaining reels start teasing. */
    data class Tease(val reel: Int) : Cue

    /** The last reel landed: time to celebrate. */
    data object Done : Cue
}

/**
 * Turns a [SpinPlan] into [Cue]s as time passes. Call [advance] once per frame. If the screen
 * joins a spin already under way (say, after coming back from the background), moments that
 * passed before [joinedAtMs] are skipped instead of played all at once.
 */
class CueTracker(private val plan: SpinPlan, joinedAtMs: Double = 0.0, private val minTickGapMs: Double = 42.0) {
    private val stopped = BooleanArray(Symbols.REELS)
    private var teased = false
    private var done = false
    private val lastFloor = DoubleArray(Symbols.REELS)
    private var lastTickAt = Double.NEGATIVE_INFINITY

    init {
        for (reel in 0 until Symbols.REELS) {
            lastFloor[reel] = floor(plan.position(reel, joinedAtMs))
            if (plan.stopped(reel, joinedAtMs)) stopped[reel] = true
        }
        if (plan.teaseFrom >= 1 && joinedAtMs >= plan.stopAtMs[plan.teaseFrom - 1]) teased = true
        if (joinedAtMs >= plan.lastStopMs) done = true
    }

    val finished: Boolean get() = done

    fun advance(elapsedMs: Double): List<Cue> {
        if (done) return emptyList()
        val cues = ArrayList<Cue>(3)
        val focus = (0 until Symbols.REELS).firstOrNull { !stopped[it] && !plan.stopped(it, elapsedMs) }
        if (focus != null) {
            val now = floor(plan.position(focus, elapsedMs))
            if (now != lastFloor[focus] && elapsedMs - lastTickAt >= minTickGapMs) {
                val braking = elapsedMs > plan.stopAtMs[focus] - 700
                cues += Cue.Tick(focus, slow = braking)
                lastTickAt = elapsedMs
            }
        }
        for (reel in 0 until Symbols.REELS) {
            lastFloor[reel] = floor(plan.position(reel, elapsedMs))
            if (!stopped[reel] && plan.stopped(reel, elapsedMs)) {
                stopped[reel] = true
                cues += Cue.Stop(reel)
                if (!teased && plan.teaseFrom == reel + 1) {
                    teased = true
                    cues += Cue.Tease(reel + 1)
                }
            }
        }
        if (stopped.all { it }) {
            done = true
            cues += Cue.Done
        }
        return cues
    }
}

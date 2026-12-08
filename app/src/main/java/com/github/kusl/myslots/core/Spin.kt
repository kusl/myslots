package com.github.kusl.myslots.core

import java.math.BigDecimal
import java.math.MathContext
import java.text.NumberFormat
import java.util.Locale

/**
 * One spin. Everything about it follows from its [id]: the time, the five symbols and so the
 * outcome. [auto] says whether auto spin pressed the button. [seq] is the local database row
 * number (0 before the spin is stored); it is not exported.
 */
class Spin(val id: SpinId, val auto: Boolean, val seq: Long = 0) {
    val atMillis: Long get() = id.timestampMillis
    val reels: Reels = id.reels()
    val outcome: Outcome = Outcome.of(reels)

    override fun equals(other: Any?): Boolean = other is Spin && other.id == id && other.auto == auto
    override fun hashCode(): Int = id.hashCode() * 31 + auto.hashCode()
    override fun toString(): String = "Spin($reels ${outcome.name} ${if (auto) "auto" else "manual"} $id)"
}

/** Totals for the Stats screen, kept up to date one spin at a time. */
data class SpinStats(
    val total: Long = 0,
    val auto: Long = 0,
    val byOutcome: Map<Outcome, Long> = emptyMap(),
    /** Spins since the latest winner (or since the first spin if there was none). */
    val sinceWin: Long = 0,
    val sinceJackpot: Long = 0,
    val firstAtMillis: Long? = null,
    val lastAtMillis: Long? = null,
) {
    val manual: Long get() = total - auto
    val wins: Long get() = byOutcome.filterKeys { it.isWin }.values.sum()
    val jackpots: Long get() = byOutcome.filterKeys { it.isJackpot }.values.sum()

    fun count(outcome: Outcome): Long = byOutcome[outcome] ?: 0

    /** How many times this outcome should have come up by now, on average. */
    fun expected(outcome: Outcome): Double = total * outcome.probability

    /** The rarest outcome seen so far, if any spin won. */
    val rarest: Outcome? get() = Outcome.winnersByRarity.firstOrNull { count(it) > 0 }

    operator fun plus(spin: Spin): SpinStats = copy(
        total = total + 1,
        auto = auto + if (spin.auto) 1 else 0,
        byOutcome = byOutcome + (spin.outcome to count(spin.outcome) + 1),
        sinceWin = if (spin.outcome.isWin) 0 else sinceWin + 1,
        sinceJackpot = if (spin.outcome.isJackpot) 0 else sinceJackpot + 1,
        firstAtMillis = minOf(firstAtMillis ?: spin.atMillis, spin.atMillis),
        lastAtMillis = maxOf(lastAtMillis ?: spin.atMillis, spin.atMillis),
    )
}

/** Builds [SpinStats] over many spins without copying a map per spin. Feed spins in time order. */
class SpinStatsBuilder {
    private val counts = LongArray(Outcome.entries.size)
    private var total = 0L
    private var auto = 0L
    private var sinceWin = 0L
    private var sinceJackpot = 0L
    private var first: Long? = null
    private var last: Long? = null

    fun add(spin: Spin) = add(spin.outcome, spin.auto, spin.atMillis)

    fun add(outcome: Outcome, isAuto: Boolean, atMillis: Long) {
        counts[outcome.ordinal]++
        total++
        if (isAuto) auto++
        sinceWin = if (outcome.isWin) 0 else sinceWin + 1
        sinceJackpot = if (outcome.isJackpot) 0 else sinceJackpot + 1
        first = minOf(first ?: atMillis, atMillis)
        last = maxOf(last ?: atMillis, atMillis)
    }

    fun build(): SpinStats = SpinStats(
        total = total,
        auto = auto,
        byOutcome = Outcome.entries.filter { counts[it.ordinal] > 0 }.associateWith { counts[it.ordinal] },
        sinceWin = sinceWin,
        sinceJackpot = sinceJackpot,
        firstAtMillis = first,
        lastAtMillis = last,
    )

    companion object {
        fun of(table: SpinTable): SpinStats {
            val builder = SpinStatsBuilder()
            for (i in 0 until table.size) builder.add(table.spin(i))
            return builder.build()
        }
    }
}

/** Number formatting for odds, shared by the screens and the tests. */
object Odds {
    fun count(value: Long, locale: Locale = Locale.getDefault()): String = NumberFormat.getIntegerInstance(locale).format(value)

    /** "1 in 9,598". */
    fun oneIn(outcome: Outcome, locale: Locale = Locale.getDefault()): String = "1 in ${count(outcome.oneIn, locale)}"

    /** A percentage with three significant digits and no exponent, such as "0.0104%" or "99.0%". */
    fun percent(probability: Double): String {
        if (probability <= 0.0) return "0%"
        return BigDecimal(probability * 100).round(MathContext(3)).toPlainString() + "%"
    }

    /** "6,300 of the 60,466,176 equally likely results". */
    fun ways(outcome: Outcome, locale: Locale = Locale.getDefault()): String =
        "${count(outcome.ways, locale)} of the ${count(Symbols.OUTCOMES, locale)} equally likely results"
}

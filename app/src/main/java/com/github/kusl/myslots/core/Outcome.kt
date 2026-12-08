package com.github.kusl.myslots.core

/** How big a result is. Jackpots are also winners. */
enum class Tier { NONE, WIN, JACKPOT }

/**
 * Every result of the five reels falls into exactly one outcome.
 *
 * [ways] is how many of the [Symbols.OUTCOMES] equally likely results give this outcome; the unit
 * tests enumerate all 60,466,176 results and check every number here. [code] is stored in the
 * database and must never change for an existing outcome.
 */
enum class Outcome(val code: Int, val tier: Tier, val title: String, val ways: Long, val why: String) {
    FIVE_OF_A_KIND(
        code = 6, tier = Tier.JACKPOT, title = "Five of a kind", ways = 36,
        why = "All five reels show the same symbol. There are 36 symbols, so 36 results are five of a kind.",
    ),
    STRAIGHT(
        code = 5, tier = Tier.JACKPOT, title = "Straight", ways = 56,
        why = "Five symbols in an unbroken run, up or down, like ABCDE or 43210. Letters and digits are " +
            "separate ladders. The letters have 22 runs (ABCDE to VWXYZ) and the digits 6 (01234 to 56789), " +
            "and each run can climb or fall: (22 + 6) × 2 = 56.",
    ),
    FOUR_OF_A_KIND(
        code = 4, tier = Tier.JACKPOT, title = "Four of a kind", ways = 6_300,
        why = "Four reels match and one differs. Choose the odd reel (5 ways), the symbol the four share " +
            "(36) and the odd reel's symbol (35): 5 × 36 × 35 = 6,300.",
    ),
    FULL_HOUSE(
        code = 3, tier = Tier.WIN, title = "Full house", ways = 12_600,
        why = "Three reels share one symbol and the other two share another. Choose the three reels " +
            "(10 ways), their symbol (36) and the pair's symbol (35): 10 × 36 × 35 = 12,600.",
    ),
    THREE_OF_A_KIND(
        code = 2, tier = Tier.WIN, title = "Three of a kind", ways = 428_400,
        why = "Exactly three reels match, and the other two differ from them and from each other. " +
            "Choose the three reels (10 ways), their symbol (36), then the other two symbols in order " +
            "(35 × 34): 10 × 36 × 35 × 34 = 428,400.",
    ),
    CLIMB(
        code = 1, tier = Tier.WIN, title = "Climbing five", ways = 66_004,
        why = "Five letters, or five digits, each later than the one before, with at least one gap " +
            "(an unbroken run is a Straight). Any 5 of the 26 letters climb in exactly one order: " +
            "C(26, 5) = 65,780. The digits add C(10, 5) = 252. Taking away the 28 climbing straights " +
            "leaves 66,004.",
    ),
    FALL(
        code = 7, tier = Tier.WIN, title = "Falling five", ways = 66_004,
        why = "Five letters, or five digits, each earlier than the one before, with at least one gap. " +
            "It is a climbing five read backwards, so there are just as many: 66,004.",
    ),
    NOTHING(
        code = 0, tier = Tier.NONE, title = "No win", ways = 59_886_776,
        why = "Everything else: 60,466,176 results minus the 579,400 winners.",
    ),
    ;

    val isWin: Boolean get() = tier != Tier.NONE
    val isJackpot: Boolean get() = tier == Tier.JACKPOT

    /** Chance of this outcome on one spin, between 0 and 1. */
    val probability: Double get() = ways.toDouble() / Symbols.OUTCOMES

    /** "1 in N", rounded to a whole N. */
    val oneIn: Long get() = Math.round(Symbols.OUTCOMES.toDouble() / ways)

    companion object {
        private val byCode = entries.associateBy { it.code }

        fun fromCode(code: Int): Outcome = byCode[code] ?: NOTHING

        /** Results that win anything, and results that are jackpots, out of [Symbols.OUTCOMES]. */
        val WINNING_WAYS: Long = entries.filter { it.isWin }.sumOf { it.ways }
        val JACKPOT_WAYS: Long = entries.filter { it.isJackpot }.sumOf { it.ways }

        /** On average, one spin in this many wins something (104). */
        val SPINS_PER_WIN: Long = Math.round(Symbols.OUTCOMES.toDouble() / WINNING_WAYS)

        /** On average, one spin in this many is a jackpot (9,460). */
        val SPINS_PER_JACKPOT: Long = Math.round(Symbols.OUTCOMES.toDouble() / JACKPOT_WAYS)

        /** Highest tier first, rarest first within a tier. */
        val winnersByRarity: List<Outcome> = entries.filter { it.isWin }.sortedBy { it.ways }

        fun of(reels: Reels): Outcome = classify(reels.indexes())

        fun classify(s: IntArray): Outcome {
            // Counting with a tiny array beats a map: this runs 60 million times in the odds test.
            var most = 0
            var distinct = 0
            val counts = IntArray(Symbols.COUNT)
            for (v in s) {
                val c = ++counts[v]
                if (c == 1) distinct++
                if (c > most) most = c
            }
            when (most) {
                5 -> return FIVE_OF_A_KIND
                4 -> return FOUR_OF_A_KIND
                3 -> return if (distinct == 2) FULL_HOUSE else THREE_OF_A_KIND
                2 -> return NOTHING
            }
            // All five differ. A climb or fall stays within the letters or within the digits.
            val letters = Symbols.isLetter(s[0])
            if (s.any { Symbols.isLetter(it) != letters }) return NOTHING
            val up = (1 until 5).all { s[it] > s[it - 1] }
            val down = (1 until 5).all { s[it] < s[it - 1] }
            if (!up && !down) return NOTHING
            val unbroken = (1 until 5).all { kotlin.math.abs(s[it] - s[it - 1]) == 1 }
            return when {
                unbroken -> STRAIGHT
                up -> CLIMB
                else -> FALL
            }
        }

        /** Which reels make the win, for highlighting. Every reel counts for runs and full houses. */
        fun winningReels(reels: Reels): BooleanArray {
            val s = reels.indexes()
            return when (of(reels)) {
                NOTHING -> BooleanArray(Symbols.REELS)
                FIVE_OF_A_KIND, FULL_HOUSE, STRAIGHT, CLIMB, FALL -> BooleanArray(Symbols.REELS) { true }
                FOUR_OF_A_KIND, THREE_OF_A_KIND -> {
                    val top = s.groupBy { it }.maxBy { it.value.size }.key
                    BooleanArray(Symbols.REELS) { s[it] == top }
                }
            }
        }
    }
}

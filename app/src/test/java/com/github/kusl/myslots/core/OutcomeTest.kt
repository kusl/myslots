package com.github.kusl.myslots.core

import java.util.Locale
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OutcomeTest {

    private fun outcome(text: String) = Outcome.of(Reels(text))

    @Test
    fun `every one of the 60,466,176 results is counted exactly as the odds table says`() {
        val counts = LongArray(Outcome.entries.size)
        val s = IntArray(5)
        for (a in 0 until 36) {
            s[0] = a
            for (b in 0 until 36) {
                s[1] = b
                for (c in 0 until 36) {
                    s[2] = c
                    for (d in 0 until 36) {
                        s[3] = d
                        for (e in 0 until 36) {
                            s[4] = e
                            counts[Outcome.classify(s).ordinal]++
                        }
                    }
                }
            }
        }
        for (o in Outcome.entries) assertEquals(o.name, o.ways, counts[o.ordinal])
        assertEquals(Symbols.OUTCOMES, counts.sum())
        assertEquals(Symbols.OUTCOMES, Outcome.entries.sumOf { it.ways })
        assertEquals(579_400L, Outcome.WINNING_WAYS)
        assertEquals(6_392L, Outcome.JACKPOT_WAYS)
        assertEquals(104L, Outcome.SPINS_PER_WIN)
        assertEquals(9_460L, Outcome.SPINS_PER_JACKPOT)
    }

    @Test
    fun `jackpots`() {
        assertEquals(Outcome.FIVE_OF_A_KIND, outcome("QQQQQ"))
        assertEquals(Outcome.FIVE_OF_A_KIND, outcome("77777"))
        assertEquals(Outcome.FOUR_OF_A_KIND, outcome("AAAAB"))
        assertEquals(Outcome.FOUR_OF_A_KIND, outcome("3Z333"))
        assertEquals(Outcome.STRAIGHT, outcome("ABCDE"))
        assertEquals(Outcome.STRAIGHT, outcome("VWXYZ"))
        assertEquals(Outcome.STRAIGHT, outcome("EDCBA"))
        assertEquals(Outcome.STRAIGHT, outcome("43210"))
        assertEquals(Outcome.STRAIGHT, outcome("56789"))
        assertTrue(Outcome.entries.filter { it.isJackpot }.all { it.isWin })
    }

    @Test
    fun `winners`() {
        assertEquals(Outcome.FULL_HOUSE, outcome("KKJJK"))
        assertEquals(Outcome.THREE_OF_A_KIND, outcome("K1KJK"))
        assertEquals(Outcome.CLIMB, outcome("ACEGZ"))
        assertEquals(Outcome.CLIMB, outcome("02468"))
        assertEquals(Outcome.FALL, outcome("ZYXWA"))
        assertEquals(Outcome.FALL, outcome("97531"))
    }

    @Test
    fun `letters and digits are separate ladders`() {
        assertEquals(Outcome.NOTHING, outcome("XYZ01"))
        assertEquals(Outcome.NOTHING, outcome("ABCD0"))
        assertEquals(Outcome.NOTHING, outcome("9ABCD"))
        assertEquals(Outcome.NOTHING, outcome("AABBC"))
        assertEquals(Outcome.NOTHING, outcome("ABCED"))
        assertEquals(Outcome.NOTHING, outcome("AABCD"))
    }

    @Test
    fun `winning reels are the ones that make the win`() {
        assertArrayEquals(booleanArrayOf(true, false, true, false, true), Outcome.winningReels(Reels("K1KJK")))
        assertArrayEquals(booleanArrayOf(true, true, true, true, false), Outcome.winningReels(Reels("AAAAB")))
        assertArrayEquals(BooleanArray(5) { true }, Outcome.winningReels(Reels("ACEGZ")))
        assertArrayEquals(BooleanArray(5), Outcome.winningReels(Reels("ABCED")))
    }

    @Test
    fun `odds are formatted for people`() {
        assertEquals("1 in 9,598", Odds.oneIn(Outcome.FOUR_OF_A_KIND, Locale.US))
        assertEquals("1 in 1,679,616", Odds.oneIn(Outcome.FIVE_OF_A_KIND, Locale.US))
        assertEquals("0.0104%", Odds.percent(Outcome.FOUR_OF_A_KIND.probability))
        assertEquals("99.0%", Odds.percent(Outcome.NOTHING.probability))
        assertEquals("0.0000595%", Odds.percent(Outcome.FIVE_OF_A_KIND.probability))
        assertEquals("6,300 of the 60,466,176 equally likely results", Odds.ways(Outcome.FOUR_OF_A_KIND, Locale.US))
    }

    @Test
    fun `codes are unique and survive a round trip`() {
        assertEquals(Outcome.entries.size, Outcome.entries.map { it.code }.toSet().size)
        for (o in Outcome.entries) assertEquals(o, Outcome.fromCode(o.code))
    }

    @Test
    fun `rarity order puts five of a kind first`() {
        assertEquals(listOf(Outcome.FIVE_OF_A_KIND, Outcome.STRAIGHT, Outcome.FOUR_OF_A_KIND, Outcome.FULL_HOUSE), Outcome.winnersByRarity.take(4))
    }
}

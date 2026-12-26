package com.github.kusl.myslots.core

import com.github.kusl.myslots.core.TestSpins.T0
import com.github.kusl.myslots.core.TestSpins.spin
import com.github.kusl.myslots.core.TestSpins.table
import org.junit.Assert.assertEquals
import org.junit.Test

class WorldTallyTest {

    private fun WorldTally.counts() = buildMap { forEachCount { outcome, auto, spins -> put(outcome to auto, spins) } }

    @Test
    fun `spins are counted by outcome and by who pressed`() {
        val tally = WorldTally(latestMs = T0 + 100_000, keep = 10)
        tally.add(table(spin(1, "ABCED"), spin(2, "QX3Q9", auto = true), spin(3, "QQQXY"), spin(4, "ZZZZ9", auto = true), spin(5, "KQ3ZA")))
        assertEquals(5, tally.added)
        assertEquals(
            mapOf(
                (Outcome.NOTHING to false) to 2L, (Outcome.NOTHING to true) to 1L,
                (Outcome.THREE_OF_A_KIND to false) to 1L, (Outcome.FOUR_OF_A_KIND to true) to 1L,
            ),
            tally.counts(),
        )
        assertEquals(setOf("QQQXY", "ZZZZ9"), tally.wins().map { it.reels.text }.toSet())
    }

    @Test
    fun `spins from the future are left out`() {
        val tally = WorldTally(latestMs = T0 + 10_000, keep = 10)
        tally.add(table(spin(10, "77777"), spin(11, "88888")))
        assertEquals(1 to 1, tally.added to tally.ignored)
        assertEquals(listOf("77777"), tally.wins().map { it.reels.text })
    }

    @Test
    fun `only the newest winners of each kind are kept`() {
        val tally = WorldTally(latestMs = Long.MAX_VALUE, keep = 3)
        for (second in (1L..40L).shuffled(java.util.Random(3))) tally.add(table(spin(second, "QQQQQ"), spin(second + 100, "QQQXY")))
        assertEquals(80, tally.added)
        val (jackpots, wins) = tally.wins().partition { it.outcome.isJackpot }
        assertEquals(listOf(40L, 39L, 38L), jackpots.map { (it.atMillis - T0) / 1000 })
        assertEquals(listOf(140L, 139L, 138L), wins.map { (it.atMillis - T0) / 1000 })
    }
}

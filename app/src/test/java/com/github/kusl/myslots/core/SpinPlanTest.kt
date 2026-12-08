package com.github.kusl.myslots.core

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpinPlanTest {

    @Test
    fun `the distance curve starts at 0, ends at 1 and never goes back`() {
        for ((a, b) in listOf(0.1 to 0.5, 0.05 to 0.2, 0.3 to 0.65, 0.0 to 0.0, 0.5 to 0.9)) {
            assertEquals(0.0, SpinPlan.normalizedDistance(0.0, a, b), 1e-12)
            assertEquals(1.0, SpinPlan.normalizedDistance(1.0, a, b), 1e-12)
            assertEquals(1.0, SpinPlan.normalizedDistance(1 - 1e-12, a, b), 1e-9)
            var previous = 0.0
            for (k in 1..1000) {
                val d = SpinPlan.normalizedDistance(k / 1000.0, a, b)
                assertTrue(d >= previous - 1e-12)
                previous = d
            }
        }
    }

    @Test
    fun `every reel lands exactly on its symbol, left to right`() {
        for (speed in SpinSpeed.entries) for (target in listOf("ABCDE", "Q7Q7Q", "99999", "MYSLO", "A0Z9K")) {
            val plan = SpinPlan.create(Reels("KQ3ZA"), Reels(target), speed)
            for (reel in 0 until 5) {
                val landed = plan.position(reel, plan.stopAtMs[reel].toDouble())
                assertEquals(landed, Math.rint(landed), 1e-9)
                assertEquals(Reels(target)[reel], Math.floorMod(landed.toLong(), 36L).toInt())
                assertEquals(landed, plan.position(reel, plan.totalMs + 1.0), 1e-9)
                assertEquals(Reels(target)[reel], plan.symbolAt(reel, plan.totalMs.toDouble()))
                if (reel > 0) assertTrue(plan.stopAtMs[reel] > plan.stopAtMs[reel - 1])
            }
        }
    }

    @Test
    fun `strips move smoothly with no jumps`() {
        val plan = SpinPlan.create(Reels.START, Reels("ZZZZZ"), SpinSpeed.NORMAL)
        for (reel in 0 until 5) {
            var previous = plan.position(reel, 0.0)
            var t = 0.0
            while (t <= plan.totalMs) {
                val p = plan.position(reel, t)
                // A 16 ms frame moves about half a symbol at full speed, and never a couple.
                assertTrue("reel $reel at $t moved ${p - previous}", abs(p - previous) < 1.5)
                previous = p
                t += 16
            }
        }
    }

    @Test
    fun `faster speeds finish sooner`() {
        val times = SpinSpeed.entries.map { SpinPlan.create(Reels.START, Reels("KLMNP"), it).totalMs }
        assertEquals(times.sortedDescending(), times)
    }

    @Test
    fun `hot starts tease the remaining reels`() {
        assertEquals(3, SpinPlan.teaseFrom(Reels("QQQAB")))
        assertEquals(3, SpinPlan.teaseFrom(Reels("ABCXY")))
        assertEquals(3, SpinPlan.teaseFrom(Reels("987XY")))
        assertEquals(4, SpinPlan.teaseFrom(Reels("QAQQB")))
        assertEquals(4, SpinPlan.teaseFrom(Reels("Q2QQ7")))
        assertEquals(-1, SpinPlan.teaseFrom(Reels("A5A9A")))
        assertEquals(3, SpinPlan.teaseFrom(Reels("EDC12")))
        assertEquals(-1, SpinPlan.teaseFrom(Reels("DCBA7")))
        // Only the first three or four reels count: a run that starts on reel 1 is a surprise.
        assertEquals(-1, SpinPlan.teaseFrom(Reels("XBCDE")))
        assertEquals(-1, SpinPlan.teaseFrom(Reels("AABCD")))
        assertEquals(-1, SpinPlan.teaseFrom(Reels("XYZ01")))
        assertEquals(-1, SpinPlan.teaseFrom(Reels("1012K")))
        assertEquals(3, SpinPlan.teaseFrom(Reels("ZYXAB")))
        assertEquals(-1, SpinPlan.teaseFrom(Reels("789KK")))
        assertEquals(-1, SpinPlan.teaseFrom(Reels("KQ3ZA")))
        val plain = SpinPlan.create(Reels.START, Reels("QQRAB"), SpinSpeed.NORMAL)
        val teased = SpinPlan.create(Reels.START, Reels("QQQAB"), SpinSpeed.NORMAL)
        assertEquals(plain.stopAtMs[2], teased.stopAtMs[2])
        assertTrue(teased.stopAtMs[3] - teased.stopAtMs[2] > plain.stopAtMs[3] - plain.stopAtMs[2] + 500)
        assertTrue(teased.teases(4))
        assertFalse(teased.teases(2))
    }

    @Test
    fun `cues come in order - ticks, five stops, then done`() {
        val plan = SpinPlan.create(Reels.START, Reels("QQQAB"), SpinSpeed.NORMAL)
        val tracker = CueTracker(plan)
        val cues = mutableListOf<Pair<Double, Cue>>()
        var t = 0.0
        while (!tracker.finished) {
            tracker.advance(t).forEach { cues += t to it }
            t += 16.7
        }
        val stops = cues.map { it.second }.filterIsInstance<Cue.Stop>().map { it.reel }
        assertEquals(listOf(0, 1, 2, 3, 4), stops)
        assertEquals(Cue.Done, cues.last().second)
        assertEquals(listOf(Cue.Tease(3)), cues.map { it.second }.filterIsInstance<Cue.Tease>())
        val ticks = cues.filter { it.second is Cue.Tick }
        assertTrue("ticks: ${ticks.size}", ticks.size > 25)
        ticks.zipWithNext().forEach { (a, b) -> assertTrue(b.first - a.first >= 42.0 - 1e-9) }
        assertTrue(ticks.any { (it.second as Cue.Tick).slow })
        // Once the reels have stopped, nothing more.
        assertTrue(tracker.advance(t + 1000).isEmpty())
    }

    @Test
    fun `joining a spin late skips what already happened`() {
        val plan = SpinPlan.create(Reels.START, Reels("KLMNP"), SpinSpeed.NORMAL)
        val joinAt = plan.stopAtMs[2] + 10.0
        val tracker = CueTracker(plan, joinedAtMs = joinAt)
        val stops = mutableListOf<Int>()
        var t = joinAt
        while (!tracker.finished) {
            tracker.advance(t).filterIsInstance<Cue.Stop>().forEach { stops += it.reel }
            t += 16.7
        }
        assertEquals(listOf(3, 4), stops)
    }
}

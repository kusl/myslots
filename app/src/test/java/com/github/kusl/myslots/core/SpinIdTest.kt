package com.github.kusl.myslots.core

import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpinIdTest {

    @Test
    fun `layout follows RFC 9562`() {
        val id = SpinId.of(timestampMillis = 0x0189_ABCD_EF01L, randA = 0xABC, randB = 0x1234_5678_9ABC_DEF0L)
        assertEquals("0189abcd-ef01-7abc-9234-56789abcdef0", id.toString())
        assertEquals(7, id.version)
        assertEquals(0x0189_ABCD_EF01L, id.timestampMillis)
        assertEquals(0xABC, id.randA)
        assertEquals(0x1234_5678_9ABC_DEF0L, id.randB)
    }

    @Test
    fun `parse round trips`() {
        val random = Random(1)
        repeat(1000) {
            val id = SpinId.of(random.nextLong() ushr 16, random.nextInt(4096), random.nextLong() and SpinId.RAND_B_MASK)
            assertEquals(id, SpinId.parse(id.toString()))
            assertEquals(id, SpinId.parse(id.toString().uppercase()))
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a version 4 UUID is refused`() {
        SpinId.parse("550e8400-e29b-41d4-a716-446655440000")
    }

    @Test
    fun `the symbols come from rand_b`() {
        assertEquals(Reels("AAAAA"), Reels.fromRandom(0))
        assertEquals(Reels("99999"), Reels.fromRandom(Symbols.OUTCOMES - 1))
        assertEquals(Reels("AAAAB"), Reels.fromRandom(1))
        assertEquals(Reels("AAAAA"), Reels.fromRandom(Symbols.OUTCOMES))
        val id = SpinId.of(1_700_000_000_000L, 5, 36L * 36 * 36 * 36 * 2 + 35)
        assertEquals(Reels("CAAA9"), id.reels())
    }

    @Test
    fun `every symbol is about equally likely on every reel`() {
        val random = Random(42)
        val counts = Array(5) { IntArray(36) }
        val n = 360_000
        repeat(n) {
            val reels = Reels.fromRandom(random.nextLong() and SpinId.RAND_B_MASK)
            for (r in 0 until 5) counts[r][reels[r]]++
        }
        for (r in 0 until 5) for (s in 0 until 36) {
            // Expected 10,000 each; 5 standard deviations is about ±490.
            assertTrue("reel $r symbol $s: ${counts[r][s]}", counts[r][s] in 9_500..10_500)
        }
    }

    @Test
    fun `IDs sort in time order`() {
        val early = SpinId.of(1000, 4095, SpinId.RAND_B_MASK)
        val late = SpinId.of(1001, 0, 0)
        assertTrue(early < late)
        // Unsigned comparison: a timestamp with the top bit set is still later.
        assertTrue(late < SpinId.of(1L shl 47, 0, 0))
    }

    @Test
    fun `the factory never goes backwards`() {
        var now = 5_000L
        val random = Random(3)
        val factory = SpinIdFactory({ random.nextLong() }, { now })
        val first = factory.next()
        val second = factory.next()
        assertTrue(second > first)
        assertEquals(first.timestampMillis, second.timestampMillis)
        now = 4_000L // The wall clock stepped back.
        val third = factory.next()
        assertTrue(third > second)
        now = 6_000L
        val fourth = factory.next()
        assertEquals(6_000L, fourth.timestampMillis)
        assertNotEquals(third.randB, fourth.randB)
    }
}

package com.github.kusl.myslots.core

import java.util.Base64
import java.util.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ExportCodecTest {

    /** Spins as auto spin makes them: one every 2.5 to 4 seconds, from a fixed start. */
    private fun spins(n: Int, seed: Long = 7): SpinTable {
        val random = Random(seed)
        var now = 1_765_000_000_000L
        val factory = SpinIdFactory({ random.nextLong() }, { now })
        val list = List(n) {
            now += 2_500 + random.nextInt(1_500)
            Spin(factory.next(), auto = random.nextInt(4) != 0)
        }
        return SpinTable.of(list)
    }

    private fun assertSame(expected: SpinTable, actual: SpinTable) {
        assertArrayEquals(expected.msb, actual.msb)
        assertArrayEquals(expected.lsb, actual.lsb)
        assertArrayEquals(expected.auto, actual.auto)
    }

    private fun expectFailure(text: String, fragment: String) {
        try {
            ExportCodec.decode(text)
            fail("Expected a failure mentioning \"$fragment\"")
        } catch (e: ExportException) {
            assertTrue(e.message, e.message!!.contains(fragment))
        }
    }

    @Test
    fun `round trip keeps every ID, time, result and auto flag`() {
        val table = spins(5_000)
        val text = ExportCodec.encode(table)
        assertTrue(text.startsWith("myslots:v1:"))
        val back = ExportCodec.decode(text)
        assertSame(table, back)
        for (i in 0 until table.size) {
            assertEquals(table.spin(i).reels, back.spin(i).reels)
            assertEquals(table.spin(i).atMillis, back.spin(i).atMillis)
        }
    }

    @Test
    fun `an export costs about 15 characters per spin`() {
        val n = 20_000
        val text = ExportCodec.encode(spins(n))
        val perSpin = text.length.toDouble() / n
        assertTrue("$perSpin characters per spin", perSpin < 16.0)
        assertTrue(text.all { it.isLetterOrDigit() || it in "-_:" })
    }

    @Test
    fun `empty and single exports work`() {
        assertEquals(0, ExportCodec.decode(ExportCodec.encode(SpinTable.EMPTY)).size)
        val one = spins(1)
        assertSame(one, ExportCodec.decode(ExportCodec.encode(one)))
    }

    @Test
    fun `out of order input is sorted and duplicates dropped`() {
        val table = spins(300)
        val order = (0 until table.size).shuffled(Random(1)) + (0 until 50)
        val messy = SpinTable(
            LongArray(order.size) { table.msb[order[it]] },
            LongArray(order.size) { table.lsb[order[it]] },
            BooleanArray(order.size) { table.auto[order[it]] },
        )
        assertSame(table, ExportCodec.decode(ExportCodec.encode(messy)))
    }

    @Test
    fun `wrapped lines, spaces and the standard Base64 alphabet are accepted`() {
        val table = spins(400)
        val text = ExportCodec.encode(table)
        val wrapped = "  \n" + text.chunked(60).joinToString("\n") + "\n"
        assertSame(table, ExportCodec.decode(wrapped))
        val payload = text.removePrefix(ExportCodec.PREFIX)
        val standard = Base64.getEncoder().encodeToString(Base64.getUrlDecoder().decode(payload))
        assertSame(table, ExportCodec.decode("MYSLOTS:V1:$standard"))
    }

    @Test
    fun `damage is reported in plain words`() {
        val text = ExportCodec.encode(spins(2_000))
        expectFailure(text.dropLast(text.length / 3), "")
        val flipped = text.toCharArray().also { val k = text.length / 2; it[k] = if (it[k] == 'A') 'B' else 'A' }.concatToString()
        expectFailure(flipped, "damaged")
        expectFailure("hello", "isn't a My Slots export")
        expectFailure("myslots:v2:AAAA", "newer version")
        expectFailure("myslots:vX:AAAA", "version marker")
        expectFailure("myslots:v1:!!!!", "characters that don't belong")
    }

    @Test
    fun `a cut-off export says so`() {
        val text = ExportCodec.encode(spins(3_000))
        try {
            ExportCodec.decode(text.substring(0, text.length - 200))
            fail()
        } catch (e: ExportException) {
            assertTrue(e.message, e.message!!.contains("cut short") || e.message!!.contains("damaged"))
        }
    }

    @Test
    fun `summary statistics of an import`() {
        val table = spins(10_000)
        val stats = SpinStatsBuilder.of(ExportCodec.decode(ExportCodec.encode(table)))
        assertEquals(10_000L, stats.total)
        assertEquals(table.auto.count { it }.toLong(), stats.auto)
        var incremental = SpinStats()
        for (i in 0 until table.size) incremental += table.spin(i)
        assertEquals(incremental, stats)
        assertFalse(ExportCodec.looksLikeExport("myslotsv1"))
    }
}

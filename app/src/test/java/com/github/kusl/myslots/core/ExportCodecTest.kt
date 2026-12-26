package com.github.kusl.myslots.core

import java.util.Base64
import java.util.Random
import java.util.zip.CRC32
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
    fun `a packed payload is the same bytes for the same spins and reads back`() {
        val table = spins(700)
        val order = (0 until table.size).shuffled(Random(2))
        val shuffled = SpinTable.of(order.map(table::spin))
        assertArrayEquals(ExportCodec.pack(table), ExportCodec.pack(shuffled))
        assertSame(table, ExportCodec.unpack(ExportCodec.pack(shuffled)))
        assertEquals(listOf(300, 300, 100), table.chunked(300).map { it.size })
        assertSame(table, SpinTable.of(table.chunked(300).flatMap { part -> List(part.size, part::spin) }))
    }

    @Test
    fun `the documented example packs to the documented bytes`() {
        val spins = listOf(
            Spin(SpinId.parse("019afe1e-80a6-702f-b6c9-2e86a126df22"), auto = false),
            Spin(SpinId.parse("019afe1e-8bbe-7763-8935-4e470b23771d"), auto = true),
            Spin(SpinId.parse("019afe1e-9831-75d4-bb49-6c2c5af2eda5"), auto = false),
        )
        val packed = ExportCodec.pack(SpinTable.of(spins))
        assertEquals(EXAMPLE_HEX, packed.joinToString("") { "%02x".format(it) })
        assertEquals(EXAMPLE_ID, BridgeProtocol.idOf(packed))
    }

    @Test
    fun `hostile payloads are refused in plain words, never with a crash`() {
        val packed = ExportCodec.pack(spins(40))
        val random = Random(9)
        repeat(20_000) {
            val bad = packed.copyOf()
            repeat(1 + random.nextInt(4)) { bad[3 + random.nextInt(bad.size - 7)] = random.nextInt(256).toByte() }
            val crc = CRC32().apply { update(bad, 0, bad.size - 4) }.value
            for (k in 0 until 4) bad[bad.size - 4 + k] = (crc ushr (24 - 8 * k)).toByte()
            try {
                ExportCodec.unpack(bad)
            } catch (_: ExportException) {
            }
        }
        val overflow = byteArrayOf('M'.code.toByte(), 'S'.code.toByte(), 1, 2, 1) + ByteArray(8) { -1 } + byteArrayOf(0x7F) + ByteArray(20)
        val crc = CRC32().apply { update(overflow) }.value
        try {
            ExportCodec.unpack(overflow + ByteArray(4) { (crc ushr (24 - 8 * it)).toByte() })
            fail("Expected a refusal")
        } catch (_: ExportException) {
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

    private companion object {
        const val EXAMPLE_HEX = "4d530103a681faf0af339816f3184002fdb24ba1a849b7c89d8c9354e470b23771d5d4ed25b0b16bcbb69464166eb9"
        const val EXAMPLE_ID = "088a16551f9a276cef7419f0a6f2822a761dbbdf32e870106bd9ba469cef0166"
    }
}

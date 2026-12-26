package com.github.kusl.myslots.core

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Many spins as parallel arrays. A million spins take about 17 MB this way, where a million
 * [Spin] objects would take several times that.
 */
class SpinTable(val msb: LongArray, val lsb: LongArray, val auto: BooleanArray) {
    init {
        require(msb.size == lsb.size && lsb.size == auto.size)
    }

    val size: Int get() = msb.size

    fun id(i: Int): SpinId = SpinId(msb[i], lsb[i])

    fun spin(i: Int): Spin = Spin(id(i), auto[i])

    fun chunked(spins: Int): List<SpinTable> = (0 until size step spins).map { from ->
        val to = minOf(from + spins, size)
        SpinTable(msb.copyOfRange(from, to), lsb.copyOfRange(from, to), auto.copyOfRange(from, to))
    }

    companion object {
        val EMPTY = SpinTable(LongArray(0), LongArray(0), BooleanArray(0))

        fun of(spins: List<Spin>): SpinTable = SpinTable(
            LongArray(spins.size) { spins[it].id.msb },
            LongArray(spins.size) { spins[it].id.lsb },
            BooleanArray(spins.size) { spins[it].auto },
        )
    }
}

/** An export that can't be read. The message is written for the person who pasted it. */
class ExportException(message: String) : Exception(message)

/**
 * The portable export string, version 1. The full specification is in docs/export-format.md.
 *
 * ```
 * myslots:v1:<base64url, no padding, of raw DEFLATE of the payload>
 *
 * payload = "MS" 0x01
 *           varint count
 *           varint first timestamp (ms), then count-1 varint timestamp deltas, in time order
 *           auto flags, one bit per spin, most significant bit first
 *           rand_a (12 bits) and rand_b (62 bits) of every ID, 74 bits per spin, packed
 *           CRC-32 of everything above, big-endian
 * ```
 *
 * Only the IDs and the auto flags are stored: each ID holds its spin's time, and its random bits
 * decide the five symbols. That makes an export about 15 characters per spin; the random bits
 * can't be compressed, so that is close to the minimum.
 */
object ExportCodec {
    const val VERSION = 1
    const val PREFIX = "myslots:v$VERSION:"
    private const val MAGIC_0 = 'M'.code
    private const val MAGIC_1 = 'S'.code

    /** Refuses to inflate more than this, so a hostile paste can't exhaust memory. */
    private const val MAX_PAYLOAD = 512L * 1024 * 1024

    fun looksLikeExport(text: String): Boolean = text.trimStart().startsWith("myslots:v", ignoreCase = true)

    fun pack(table: SpinTable): ByteArray {
        val order = sortedUniqueOrder(table)
        val n = order.size
        val raw = ByteArrayOutputStream(16 + n * 12)
        raw.write(MAGIC_0)
        raw.write(MAGIC_1)
        raw.write(VERSION)
        raw.writeVarint(n.toLong())
        var previous = 0L
        order.forEachIndexed { k, i ->
            val ts = table.msb[i] ushr 16
            raw.writeVarint(if (k == 0) ts else ts - previous)
            previous = ts
        }
        val flags = BitWriter(n)
        for (i in order) flags.write(if (table.auto[i]) 1 else 0, 1)
        raw.write(flags.toByteArray())
        val random = BitWriter(n * 74)
        for (i in order) {
            random.write(table.msb[i] and 0xFFF, 12)
            random.write(table.lsb[i] and SpinId.RAND_B_MASK, 62)
        }
        raw.write(random.toByteArray())
        val crc = CRC32().apply { update(raw.toByteArray()) }.value
        for (shift in 24 downTo 0 step 8) raw.write(((crc ushr shift) and 0xFF).toInt())
        return raw.toByteArray()
    }

    fun encode(table: SpinTable): String {
        val raw = pack(table)
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
        val compressed = try {
            deflater.setInput(raw)
            deflater.finish()
            val out = ByteArrayOutputStream(raw.size)
            val buffer = ByteArray(64 * 1024)
            while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
            out.toByteArray()
        } finally {
            deflater.end()
        }
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(compressed)
    }

    fun decode(text: String): SpinTable {
        val trimmed = text.trim()
        if (!looksLikeExport(trimmed)) {
            throw ExportException("This isn't a My Slots export. An export starts with \"myslots:v1:\".")
        }
        val afterV = trimmed.substring("myslots:v".length)
        val colon = afterV.indexOf(':')
        val version = (if (colon > 0) afterV.substring(0, colon).toIntOrNull() else null)
            ?: throw ExportException("The export's version marker is damaged.")
        if (version > VERSION) {
            throw ExportException("This export was made by a newer version of My Slots (format v$version). Update the app, then import it again.")
        }
        if (version != VERSION) throw ExportException("Unknown export format v$version.")
        // Chat apps wrap long lines and some tools switch to the standard Base64 alphabet; accept both.
        val body = afterV.substring(colon + 1).filterNot { it.isWhitespace() || it == '=' }
            .replace('+', '-').replace('/', '_')
        val compressed = try {
            Base64.getUrlDecoder().decode(body)
        } catch (_: IllegalArgumentException) {
            throw ExportException("The export contains characters that don't belong. Copy it again, all of it.")
        }
        return unpack(inflate(compressed))
    }

    private fun inflate(compressed: ByteArray): ByteArray {
        val inflater = Inflater(true)
        try {
            inflater.setInput(compressed)
            val out = ByteArrayOutputStream(compressed.size * 2)
            val buffer = ByteArray(64 * 1024)
            while (!inflater.finished()) {
                val n = try {
                    inflater.inflate(buffer)
                } catch (_: DataFormatException) {
                    throw ExportException("The export is damaged. Copy it again, all of it.")
                }
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                    throw ExportException("The export is cut short. Copy it again, all of it, or use a file instead.")
                }
                out.write(buffer, 0, n)
                if (out.size() > MAX_PAYLOAD) throw ExportException("The export is too large to import.")
            }
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    fun unpack(raw: ByteArray): SpinTable {
        fun damaged(): Nothing = throw ExportException("The export is damaged. Copy it again, all of it.")
        if (raw.size < 3 + 1 + 4) damaged()
        if (raw[0].toInt() != MAGIC_0 || raw[1].toInt() != MAGIC_1 || raw[2].toInt() != VERSION) damaged()
        val body = raw.size - 4
        val crc = CRC32().apply { update(raw, 0, body) }.value
        var stored = 0L
        for (k in 0 until 4) stored = (stored shl 8) or (raw[body + k].toLong() and 0xFF)
        if (crc != stored) damaged()

        val reader = ByteReader(raw, 3, body)
        val countLong = reader.varint() ?: damaged()
        // Every spin needs at least one delta byte and 75 bits; anything bigger can't fit.
        if (countLong < 0 || countLong > body.toLong()) damaged()
        val n = countLong.toInt()
        val msb = LongArray(n)
        val lsb = LongArray(n)
        val auto = BooleanArray(n)
        val times = LongArray(n)
        var ts = 0L
        for (k in 0 until n) {
            val delta = reader.varint() ?: damaged()
            ts = if (k == 0) delta else ts + delta
            if (delta < 0 || ts !in 0 until (1L shl 48)) damaged()
            times[k] = ts
        }
        val flags = BitReader(raw, reader.position, body)
        for (k in 0 until n) auto[k] = flags.read(1) == 1L
        val randomStart = reader.position + (n + 7) / 8
        val random = BitReader(raw, randomStart, body)
        for (k in 0 until n) {
            val randA = random.read(12) ?: damaged()
            val randB = random.read(62) ?: damaged()
            val id = SpinId.of(times[k], randA.toInt(), randB)
            msb[k] = id.msb
            lsb[k] = id.lsb
        }
        if (randomStart + (n.toLong() * 74 + 7) / 8 != body.toLong()) damaged()
        return SpinTable(msb, lsb, auto)
    }

    /** Indexes of [table] in ID (that is, time) order, without duplicate IDs. */
    private fun sortedUniqueOrder(table: SpinTable): IntArray {
        val sorted = (0 until table.size).sortedWith { a, b ->
            val high = java.lang.Long.compareUnsigned(table.msb[a], table.msb[b])
            if (high != 0) high else java.lang.Long.compareUnsigned(table.lsb[a], table.lsb[b])
        }
        val out = ArrayList<Int>(sorted.size)
        for (i in sorted) {
            val last = out.lastOrNull()
            if (last == null || table.msb[last] != table.msb[i] || table.lsb[last] != table.lsb[i]) out += i
        }
        return out.toIntArray()
    }

    private fun ByteArrayOutputStream.writeVarint(value: Long) {
        var v = value
        while (true) {
            if (v and 0x7FL.inv() == 0L) {
                write(v.toInt())
                return
            }
            write(((v and 0x7F) or 0x80).toInt())
            v = v ushr 7
        }
    }

    private class ByteReader(private val bytes: ByteArray, var position: Int, private val end: Int) {
        fun varint(): Long? {
            var result = 0L
            var shift = 0
            while (position < end && shift < 64) {
                val b = bytes[position++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
            }
            return null
        }
    }

    /** Writes values most significant bit first into a byte array. */
    private class BitWriter(expectedBits: Int) {
        private val out = ByteArrayOutputStream((expectedBits + 7) / 8)
        private var current = 0
        private var used = 0

        fun write(value: Long, bits: Int) {
            for (k in bits - 1 downTo 0) {
                current = (current shl 1) or ((value ushr k) and 1).toInt()
                if (++used == 8) {
                    out.write(current)
                    current = 0
                    used = 0
                }
            }
        }

        fun toByteArray(): ByteArray {
            if (used > 0) {
                out.write(current shl (8 - used))
                current = 0
                used = 0
            }
            return out.toByteArray()
        }
    }

    private class BitReader(private val bytes: ByteArray, start: Int, private val end: Int) {
        private var bitPos = start.toLong() * 8

        fun read(bits: Int): Long? {
            if (bitPos + bits > end.toLong() * 8) return null
            var v = 0L
            repeat(bits) {
                val byte = bytes[(bitPos ushr 3).toInt()].toInt()
                val bit = (byte ushr (7 - (bitPos and 7).toInt())) and 1
                v = (v shl 1) or bit.toLong()
                bitPos++
            }
            return v
        }
    }
}

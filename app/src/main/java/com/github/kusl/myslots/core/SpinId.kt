package com.github.kusl.myslots.core

/**
 * A UUID version 7 (RFC 9562), which is also the spin's result.
 *
 * Layout, most significant bit first:
 *
 * ```
 *  48 bits  unix_ts_ms   when the spin happened, in milliseconds since 1970 (UTC)
 *   4 bits  version      0111
 *  12 bits  rand_a       random
 *   2 bits  variant      10
 *  62 bits  rand_b       random; also decides the five symbols (see Reels.fromRandom)
 * ```
 *
 * Because the symbols are computed from `rand_b`, anyone holding the ID can check the result,
 * and an export needs to carry only the IDs.
 */
data class SpinId(val msb: Long, val lsb: Long) : Comparable<SpinId> {
    init {
        require(version == 7) { "Not a UUIDv7: version $version" }
        require((lsb ushr 62) == 2L) { "Not an RFC 9562 UUID: bad variant" }
    }

    val version: Int get() = ((msb ushr 12) and 0xF).toInt()
    val timestampMillis: Long get() = msb ushr 16
    val randA: Int get() = (msb and 0xFFF).toInt()
    val randB: Long get() = lsb and RAND_B_MASK

    fun reels(): Reels = Reels.fromRandom(randB)

    /** UUIDs compare as unsigned 128-bit numbers, which for v7 is time order. */
    override fun compareTo(other: SpinId): Int {
        val high = java.lang.Long.compareUnsigned(msb, other.msb)
        return if (high != 0) high else java.lang.Long.compareUnsigned(lsb, other.lsb)
    }

    /** The canonical lowercase 8-4-4-4-12 form. */
    override fun toString(): String {
        val hex = hex(msb) + hex(lsb)
        return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-" +
            "${hex.substring(16, 20)}-${hex.substring(20)}"
    }

    companion object {
        const val RAND_B_MASK = 0x3FFF_FFFF_FFFF_FFFFL
        private const val MAX_TIMESTAMP = (1L shl 48) - 1

        fun of(timestampMillis: Long, randA: Int, randB: Long): SpinId {
            require(timestampMillis in 0..MAX_TIMESTAMP) { "Timestamp out of range" }
            val msb = (timestampMillis shl 16) or (0x7L shl 12) or (randA.toLong() and 0xFFF)
            val lsb = (2L shl 62) or (randB and RAND_B_MASK)
            return SpinId(msb, lsb)
        }

        fun parse(text: String): SpinId {
            val hex = text.trim().replace("-", "")
            require(hex.length == 32 && hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) { "Not a UUID: $text" }
            return SpinId(
                java.lang.Long.parseUnsignedLong(hex.substring(0, 16), 16),
                java.lang.Long.parseUnsignedLong(hex.substring(16), 16),
            )
        }

        private fun hex(v: Long) = java.lang.Long.toHexString(v).padStart(16, '0')
    }
}

/** Where random bits come from. The app uses [java.security.SecureRandom]; tests use a seeded source. */
fun interface RandomBits {
    fun nextLong(): Long
}

/**
 * Makes new spin IDs. IDs from one factory always increase, even if the wall clock steps back
 * (RFC 9562 section 6.2, "monotonic random"): the timestamp never goes below the previous one,
 * and within one millisecond `rand_a` counts up.
 */
class SpinIdFactory(private val random: RandomBits, private val clock: () -> Long) {
    private var last: SpinId? = null

    @Synchronized
    fun next(): SpinId {
        val previous = last
        var time = clock()
        var randA = (random.nextLong() and 0x7FF).toInt() // Leaves headroom to count up within a millisecond.
        if (previous != null && time <= previous.timestampMillis) {
            time = previous.timestampMillis
            randA = previous.randA + 1
            if (randA > 0xFFF) {
                time += 1
                randA = 0
            }
        }
        return SpinId.of(time, randA, random.nextLong() and SpinId.RAND_B_MASK).also { last = it }
    }
}

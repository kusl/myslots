package com.github.kusl.myslots.core

/**
 * The 36 symbols on every reel, in reel order: `A` to `Z`, then `0` to `9`.
 *
 * Letters and digits are two separate ladders. `A` < `B` < … < `Z` and `0` < `1` < … < `9`,
 * but a letter is never "next to" a digit, so `XYZ01` is not a run.
 */
object Symbols {
    const val COUNT = 36
    const val REELS = 5
    const val LETTERS = 26

    /** 36^5: every result of the five reels is one of these, and all are equally likely. */
    const val OUTCOMES: Long = 60_466_176L

    const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"

    fun char(index: Int): Char = ALPHABET[index]

    fun index(symbol: Char): Int {
        val i = ALPHABET.indexOf(symbol.uppercaseChar())
        require(i >= 0) { "'$symbol' is not a reel symbol" }
        return i
    }

    fun isLetter(index: Int): Boolean = index < LETTERS
}

/**
 * What the five reels show, as five symbol indexes packed into one string such as `"QX3Q9"`.
 * Reel 0 is the leftmost.
 */
@JvmInline
value class Reels(val text: String) {
    init {
        require(text.length == Symbols.REELS && text.all { it in Symbols.ALPHABET }) { "Bad reels '$text'" }
    }

    operator fun get(reel: Int): Int = Symbols.index(text[reel])

    fun indexes(): IntArray = IntArray(Symbols.REELS) { get(it) }

    override fun toString(): String = text

    companion object {
        fun of(vararg indexes: Int): Reels {
            require(indexes.size == Symbols.REELS)
            return Reels(String(CharArray(Symbols.REELS) { Symbols.char(indexes[it]) }))
        }

        /**
         * Turns 62 random bits into five reels. The value is reduced modulo 36^5 and read as a
         * five-digit base-36 number, reel 0 first. 2^62 is about 76 billion times 36^5, so the
         * modulo bias is below 2 × 10⁻¹¹: every result is, for all practical purposes, equally likely.
         */
        fun fromRandom(bits62: Long): Reels {
            require(bits62 >= 0) { "Expected 62 non-negative bits" }
            var v = bits62 % Symbols.OUTCOMES
            val out = IntArray(Symbols.REELS)
            for (reel in Symbols.REELS - 1 downTo 0) {
                out[reel] = (v % Symbols.COUNT).toInt()
                v /= Symbols.COUNT
            }
            return of(*out)
        }

        /** What the machine shows before its very first spin. */
        val START = Reels("MYSLO")
    }
}

package com.github.kusl.myslots.core

import java.util.Random

object TestSpins {
    const val T0 = 1_765_000_000_000L

    fun spin(second: Long, reels: String, auto: Boolean = false): Spin {
        var v = 0L
        for (c in reels) v = v * Symbols.COUNT + Symbols.index(c)
        return Spin(SpinId.of(T0 + second * 1000, second.toInt() and 0xFFF, v), auto)
    }

    fun many(n: Int, seed: Long = 7, start: Long = T0): List<Spin> {
        val random = Random(seed)
        var now = start
        val factory = SpinIdFactory({ random.nextLong() }, { now })
        return List(n) {
            now += 2_500 + random.nextInt(1_500)
            Spin(factory.next(), auto = random.nextInt(4) != 0)
        }
    }

    fun table(vararg spins: Spin): SpinTable = SpinTable.of(spins.toList())
}

package com.github.kusl.myslots.core

data class SharedSpin(val spin: Spin, val mine: Boolean)

data class World(val stats: SpinStats, val jackpots: List<SharedSpin> = emptyList(), val wins: List<SharedSpin> = emptyList())

class WorldTally(private val latestMs: Long, private val keep: Int) {
    private val counts = LongArray(Outcome.entries.size * 2)
    private val best = Tier.entries.filter { it != Tier.NONE }.associateWith { ArrayList<Spin>() }

    var added = 0
        private set
    var ignored = 0
        private set

    fun add(table: SpinTable) {
        for (i in 0 until table.size) {
            val spin = table.spin(i)
            if (spin.atMillis > latestMs) {
                ignored++
                continue
            }
            added++
            counts[spin.outcome.ordinal * 2 + if (spin.auto) 1 else 0]++
            val list = best[spin.outcome.tier] ?: continue
            list += spin
            if (list.size >= keep * 4) trim(list)
        }
    }

    fun wins(): List<Spin> = best.values.flatMap { it.also(::trim) }

    fun forEachCount(action: (outcome: Outcome, auto: Boolean, spins: Long) -> Unit) {
        for (outcome in Outcome.entries) for (auto in 0..1) {
            val n = counts[outcome.ordinal * 2 + auto]
            if (n > 0) action(outcome, auto == 1, n)
        }
    }

    private fun trim(list: ArrayList<Spin>) {
        if (list.size <= keep) return
        list.sortByDescending { it.id }
        list.subList(keep, list.size).clear()
    }
}

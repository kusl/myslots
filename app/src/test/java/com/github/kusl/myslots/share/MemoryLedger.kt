package com.github.kusl.myslots.share

import com.github.kusl.myslots.core.Outcome
import com.github.kusl.myslots.core.Spin
import com.github.kusl.myslots.core.SpinId
import com.github.kusl.myslots.core.SpinTable
import java.util.TreeMap

class MemoryLedger(spins: List<Spin> = emptyList()) : ShareLedger {
    private val lock = Any()
    private val state = HashMap<String, String>()
    private val mine = TreeMap<SpinId, Spin>()
    private val sent = HashSet<SpinId>()
    private var mark: ShareMark? = null

    val totals = HashMap<Pair<Outcome, Boolean>, Long>()
    val wins = LinkedHashSet<Spin>()
    val pages = ArrayList<SharedPage>()
    var onStore: () -> Unit = {}

    init {
        spins.forEach(::record)
    }

    val seen: Long get() = totals.values.sum()

    fun record(spin: Spin) = synchronized(lock) { mine[spin.id] = spin }

    override suspend fun get(name: String): String? = synchronized(lock) { state[name] }

    override suspend fun put(vararg values: Pair<String, String?>) = synchronized(lock) {
        for ((name, value) in values) if (value == null) state -= name else state[name] = value
    }

    override suspend fun mark(): ShareMark? = synchronized(lock) { mark }

    override suspend fun store(page: SharedPage) = synchronized(lock) {
        onStore()
        if (page.restart == Restart.EVERYTHING) sent.clear()
        if (page.restart != Restart.NONE) {
            totals.clear()
            wins.clear()
        }
        for (batch in page.batches) for (i in 0 until batch.size) if (batch.id(i) in mine) sent += batch.id(i)
        page.tally.forEachCount { outcome, auto, spins -> totals.merge(outcome to auto, spins, Long::plus) }
        wins += page.tally.wins()
        mark = page.mark
        pages += page
    }

    override suspend fun unsent(limit: Int): UnsentSpins = synchronized(lock) {
        val left = mine.values.filter { it.id !in sent }.take(limit)
        UnsentSpins(LongArray(left.size) { it.toLong() }, SpinTable.of(left))
    }

    override suspend fun unsentCount(): Long = synchronized(lock) { mine.keys.count { it !in sent }.toLong() }

    override suspend fun markSent(spins: UnsentSpins) = synchronized(lock) {
        for (i in 0 until spins.size) sent += spins.spins.id(i)
    }
}

package com.github.kusl.myslots.share

import com.github.kusl.myslots.core.SpinTable
import com.github.kusl.myslots.core.WorldTally

data class ShareMark(val epoch: String, val cursor: String, val startedAtMs: Long)

enum class Restart { NONE, WORLD, EVERYTHING }

class SharedPage(val mark: ShareMark, val restart: Restart, val batches: List<SpinTable>, val tally: WorldTally)

class UnsentSpins(val seqs: LongArray, val spins: SpinTable) {
    val size: Int get() = seqs.size
}

interface ShareLedger {
    suspend fun get(name: String): String?

    suspend fun put(vararg values: Pair<String, String?>)

    suspend fun mark(): ShareMark?

    suspend fun store(page: SharedPage)

    suspend fun unsent(limit: Int): UnsentSpins

    suspend fun unsentCount(): Long

    suspend fun markSent(spins: UnsentSpins)

    companion object {
        const val ADDRESS = "address"
        const val FOUND = "found"
        const val ETAG = "etag"
        const val LOOKED_AT = "looked_at_ms"
        const val LAST_SYNC = "last_sync_ms"
    }
}

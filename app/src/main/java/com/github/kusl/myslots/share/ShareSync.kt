package com.github.kusl.myslots.share

import com.github.kusl.myslots.core.BridgeChannel
import com.github.kusl.myslots.core.BridgeClient
import com.github.kusl.myslots.core.BridgeException
import com.github.kusl.myslots.core.BridgeInfo
import com.github.kusl.myslots.core.BridgeItem
import com.github.kusl.myslots.core.BridgeProblem
import com.github.kusl.myslots.core.BridgeProtocol
import com.github.kusl.myslots.core.ExportCodec
import com.github.kusl.myslots.core.ExportException
import com.github.kusl.myslots.core.Logger
import com.github.kusl.myslots.core.SpinTable
import com.github.kusl.myslots.core.WorldTally
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible

data class ShareOutcome(val sent: Int = 0, val received: Int = 0)

class ShareSync(
    private val ledger: ShareLedger,
    private val limits: Limits = Limits(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    data class Limits(val pageRecords: Int = 50, val spinsPerRecord: Int = 5_000, val recordsPerPush: Int = 10)

    private class Pushed(val spins: Int, val sameEpoch: Boolean)

    private val log = Logger("ShareSync")

    suspend fun run(server: Server): ShareOutcome {
        val client = server.client
        val info = server.info
        val channel = info.spins
            ?: throw BridgeException(BridgeProblem.CHANNEL_CLOSED, "${client.base} has no open ${BridgeProtocol.APP}/${BridgeProtocol.CHANNEL} channel")
        var received = pull(client, info, channel)
        var sent = 0
        repeat(MAX_ROUNDS) {
            val pushed = push(client, info, channel)
            sent += pushed.spins
            if (pushed.spins > 0 || !pushed.sameEpoch) received += pull(client, info, null)
            if (pushed.sameEpoch) {
                log.i { "Synced with ${client.base}: sent $sent spins, read $received" }
                return ShareOutcome(sent, received)
            }
            log.i { "The channel started over during the sync; sending what it lacks" }
        }
        throw BridgeException(BridgeProblem.AWAY, "${client.base} keeps starting its channel over")
    }

    private suspend fun pull(client: BridgeClient, info: BridgeInfo, channel: BridgeChannel?): Int {
        var mark = ledger.mark()
        val stale = mark != null && clock() - mark.startedAtMs !in -START_OVER_MS..START_OVER_MS
        if (stale) log.i { "Reading the channel from the start again, as every month" }
        if (!stale && mark != null && mark.epoch == channel?.epoch && mark.cursor == channel.cursor) return 0
        var cursor = if (stale) "" else mark?.cursor.orEmpty()
        var fromStart = stale
        val most = info.limits.maxPullRecords.coerceAtLeast(1)
        var limit = limits.pageRecords.coerceAtMost(most)
        var received = 0
        while (true) {
            val page = try {
                ask { client.pull(cursor, limit) }
            } catch (e: BridgeException) {
                if (e.problem != BridgeProblem.TOO_LARGE || limit == 1) throw e
                limit = maxOf(1, limit / 4)
                log.w { "${e.message}; asking for $limit records at a time" }
                continue
            }
            val restart = when {
                page.reset || page.epoch != mark?.epoch -> Restart.EVERYTHING
                fromStart -> Restart.WORLD
                else -> Restart.NONE
            }
            if (restart == Restart.EVERYTHING) {
                log.i { "New channel life ${page.epoch} (before: ${mark?.epoch ?: "none"}, reset ${page.reset}); every spin counts as unsent" }
            }
            val batches = page.records.mapNotNull(::read)
            if (batches.size < page.records.size) log.w { "Skipped ${page.records.size - batches.size} unreadable records of ${page.records.size}" }
            val tally = WorldTally(latestMs = clock() + MAX_AHEAD_MS, keep = KEEP_WINS)
            batches.forEach(tally::add)
            if (tally.ignored > 0) log.w { "Ignored ${tally.ignored} spins dated in the future" }
            val next = ShareMark(page.epoch, page.cursor, if (restart == Restart.NONE && mark != null) mark.startedAtMs else clock())
            ledger.store(SharedPage(next, restart, batches, tally))
            mark = next
            fromStart = false
            received += tally.added
            if (!page.more) return received
            if (page.records.sumOf { it.data.length } < SMALL_PAGE_CHARS) limit = minOf(limit * 2, most)
            if (page.cursor == cursor) throw BridgeException(BridgeProblem.NOT_A_BRIDGE, "${client.base} says there is more but its cursor doesn't move")
            cursor = page.cursor
        }
    }

    private fun read(item: BridgeItem): SpinTable? {
        if (item.data.length > MAX_RECORD_CHARS) return null
        val data = BridgeProtocol.intactData(item) ?: return null
        return try {
            ExportCodec.unpack(data).takeIf { it.size > 0 && ExportCodec.pack(it).contentEquals(data) }
        } catch (_: ExportException) {
            null
        }
    }

    private suspend fun push(client: BridgeClient, info: BridgeInfo, channel: BridgeChannel): Pushed {
        val epoch = ledger.mark()?.epoch ?: return Pushed(0, sameEpoch = false)
        val spinsPerRecord = minOf(limits.spinsPerRecord.toLong(), (channel.maxRecordBytes - RECORD_OVERHEAD) / MAX_SPIN_BYTES).coerceAtLeast(1).toInt()
        val recordBytes = RECORD_OVERHEAD + spinsPerRecord * MAX_SPIN_BYTES
        val recordsPerPush = minOf(limits.recordsPerPush, info.limits.maxPushRecords, (info.limits.maxRequestBytes / (2L * recordBytes)).coerceAtMost(1_000).toInt()).coerceAtLeast(1)
        val limit = spinsPerRecord * recordsPerPush
        var sent = 0
        while (true) {
            val batch = ledger.unsent(limit)
            if (batch.size == 0) break
            val records = batch.spins.chunked(spinsPerRecord).map(ExportCodec::pack)
            val answer = ask { client.push(records) }
            if (answer.epoch != epoch) return Pushed(sent, sameEpoch = false)
            val statuses = answer.results.associate { it.id to it.status }
            val missing = records.count { BridgeProtocol.idOf(it) !in statuses }
            if (missing > 0) throw BridgeException(BridgeProblem.NOT_A_BRIDGE, "${client.base} acknowledged ${records.size - missing} of ${records.size} records")
            ledger.markSent(batch)
            sent += batch.size
            log.i { "Sent ${batch.size} spins in ${records.size} records: ${statuses.values.groupingBy { it }.eachCount()}" }
            if (batch.size < limit) break
        }
        return Pushed(sent, sameEpoch = true)
    }

    private suspend fun <T> ask(request: () -> T): T {
        repeat(SHORT_PAUSES) {
            try {
                return runInterruptible(Dispatchers.IO, request)
            } catch (e: BridgeException) {
                val pause = e.retryAfterMs
                if (e.problem != BridgeProblem.BUSY || pause == null || pause > MAX_SHORT_PAUSE_MS) throw e
                log.i { "${e.message}; waiting $pause ms" }
                delay(pause)
            }
        }
        return runInterruptible(Dispatchers.IO, request)
    }

    companion object {
        const val KEEP_WINS = 200
        const val START_OVER_MS = 30L * 24 * 60 * 60_000
        const val MAX_AHEAD_MS = 24L * 60 * 60_000
        private const val MAX_RECORD_CHARS = 256 * 1024
        private const val SMALL_PAGE_CHARS = 1024 * 1024
        private const val RECORD_OVERHEAD = 16
        private const val MAX_SPIN_BYTES = 17
        private const val MAX_ROUNDS = 3
        private const val SHORT_PAUSES = 3
        private const val MAX_SHORT_PAUSE_MS = 5_000L
    }
}

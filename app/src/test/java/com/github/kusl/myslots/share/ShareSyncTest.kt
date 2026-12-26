package com.github.kusl.myslots.share

import com.github.kusl.myslots.core.BridgeClient
import com.github.kusl.myslots.core.BridgeException
import com.github.kusl.myslots.core.BridgeProblem
import com.github.kusl.myslots.core.BridgeProtocol
import com.github.kusl.myslots.core.ExportCodec
import com.github.kusl.myslots.core.Spin
import com.github.kusl.myslots.core.SpinId
import com.github.kusl.myslots.core.SpinTable
import com.github.kusl.myslots.core.TestSpins
import com.github.kusl.myslots.core.TestSpins.T0
import com.github.kusl.myslots.core.TestSpins.spin
import java.net.SocketTimeoutException
import java.net.URI
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ShareSyncTest {
    private val bridge = FakeBridge()
    private var now = T0 + 365L * 24 * 60 * 60_000

    private suspend fun sync(ledger: ShareLedger, limits: ShareSync.Limits = ShareSync.Limits(), address: String = "https://one.example"): ShareOutcome {
        val client = BridgeClient(URI(address), bridge)
        return ShareSync(ledger, limits) { now }.run(Server(client, client.info()))
    }

    private suspend fun problem(ledger: ShareLedger): BridgeProblem {
        try {
            sync(ledger)
        } catch (e: BridgeException) {
            return e.problem
        }
        throw AssertionError("Expected a failure")
    }

    private fun ids(spins: List<Spin>) = spins.map { it.id }.toSet()

    @Test
    fun `two phones that never meet see each other's spins and their own`() = runBlocking<Unit> {
        val hers = TestSpins.many(300, seed = 1)
        val his = TestSpins.many(200, seed = 2)
        val a = MemoryLedger(hers)
        val b = MemoryLedger(his)
        assertEquals(ShareOutcome(sent = 300, received = 300), sync(a))
        assertEquals(ShareOutcome(sent = 200, received = 500), sync(b))
        assertEquals(ShareOutcome(sent = 0, received = 200), sync(a))
        assertEquals(500L to 500L, a.seen to b.seen)
        assertEquals(a.totals, b.totals)
        assertEquals((hers + his).filter { it.outcome.isWin }.toSet(), a.wins)
        assertEquals(ids(hers + his), bridge.spins().toSet())
        assertEquals(500, bridge.spins().size)
    }

    @Test
    fun `with nothing new a sync is one small request`() = runBlocking<Unit> {
        val a = MemoryLedger(TestSpins.many(10))
        sync(a)
        bridge.requests.clear()
        assertEquals(ShareOutcome(), sync(a))
        assertEquals(listOf("GET /bridge/v1"), bridge.requests)
    }

    @Test
    fun `new spins are sent once, in one record per sync`() = runBlocking<Unit> {
        val spins = TestSpins.many(60)
        val a = MemoryLedger(spins.take(20))
        sync(a)
        spins.drop(20).forEach(a::record)
        sync(a)
        sync(a)
        assertEquals(2, bridge.records.size)
        assertEquals(60, bridge.spins().size)
        assertEquals(60L, a.seen)
    }

    @Test
    fun `a long history goes out in bounded records and requests`() = runBlocking<Unit> {
        val a = MemoryLedger(TestSpins.many(12_345))
        sync(a, ShareSync.Limits(spinsPerRecord = 1_000, recordsPerPush = 5))
        assertEquals(13, bridge.records.size)
        assertEquals(3, bridge.count("POST"))
        assertEquals(12_345L, a.seen)
        assertEquals(0L, a.unsentCount())
    }

    @Test
    fun `a full record of spins with the longest possible gaps fits the channel`() {
        val spins = List(5_000) { Spin(SpinId.of((it + 1) * ((1L shl 48) / 5_001), 0xFFF, (it * 7_919L * 1_000_003L) and SpinId.RAND_B_MASK), true) }
        assertTrue(ExportCodec.pack(SpinTable.of(spins)).size <= 16 + 17 * 5_000)
        assertTrue(16 + 17 * 5_000 < 128 * 1024)
    }

    @Test
    fun `smaller limits of a server are respected`() = runBlocking<Unit> {
        bridge.maxRecordBytes = 1_024
        bridge.maxPushRecords = 3
        bridge.maxPullRecords = 7
        bridge.maxRequestBytes = 64 * 1024
        val a = MemoryLedger(TestSpins.many(1_000))
        sync(a)
        assertTrue(bridge.records.all { it.data.size <= 1_024 })
        assertEquals(1_000L, a.seen)
        assertTrue(bridge.requests.filter { "limit=" in it }.all { it.substringAfter("limit=").substringBefore('&').toInt() <= 7 })
    }

    @Test
    fun `many small records are read in growing pages, large ones in shrinking pages`() = runBlocking<Unit> {
        TestSpins.many(1_000).forEach { bridge.add(TestSpins.table(it)) }
        val a = MemoryLedger()
        sync(a)
        assertEquals(1_000L, a.seen)
        assertEquals(listOf("50", "100", "200", "400", "500"), bridge.requests.filter { "limit=" in it }.map { it.substringAfter("limit=").substringBefore('&') })
        bridge.restart()
        bridge.requests.clear()
        TestSpins.many(300_000).chunked(5_000).forEach { bridge.add(SpinTable.of(it)) }
        sync(a)
        assertEquals(300_000L, a.seen)
        assertTrue(bridge.count("GET") < 15)
    }

    @Test
    fun `garbage from strangers is passed over and the good records are kept`() = runBlocking<Unit> {
        val good = TestSpins.many(30, seed = 5)
        val packed = ExportCodec.pack(SpinTable.of(good.take(10)))
        bridge.add("hello".encodeToByteArray())
        bridge.add(ByteArray(0))
        bridge.add(SpinTable.of(good.take(10)))
        bridge.add(packed, id = "ab".repeat(32))
        bridge.add(packed.copyOf(packed.size - 1))
        bridge.add(packed.copyOf().also { it[2] = 2 })
        bridge.add(ExportCodec.pack(SpinTable.EMPTY))
        bridge.add(ByteArray(300_000) { 7 })
        bridge.add(SpinTable.of(good.drop(10)))
        val a = MemoryLedger()
        sync(a)
        assertEquals(30L, a.seen)
        assertEquals(bridge.lastSeq.toString(), a.mark()!!.cursor.substringAfter('.'))
        assertEquals(ShareOutcome(), sync(a))
    }

    @Test
    fun `spins dated in the future are ignored`() = runBlocking<Unit> {
        bridge.add(TestSpins.table(spin(1, "77777"), Spin(SpinId.of(now + 2 * 24 * 60 * 60_000L, 0, 0), false)))
        val a = MemoryLedger()
        sync(a)
        assertEquals(listOf("77777"), a.wins.map { it.reels.text })
        assertEquals(1L, a.seen)
    }

    @Test
    fun `a new address with the same channel life does not start over`() = runBlocking<Unit> {
        val a = MemoryLedger(TestSpins.many(10))
        sync(a)
        bridge.requests.clear()
        sync(a, address = "https://two.example")
        assertEquals(listOf("GET /bridge/v1"), bridge.requests)
    }

    @Test
    fun `after the server starts over everyone sends what it lacks and nothing is counted twice`() = runBlocking<Unit> {
        val hers = TestSpins.many(100, seed = 1)
        val his = TestSpins.many(100, seed = 2)
        val a = MemoryLedger(hers)
        val b = MemoryLedger(his)
        sync(a)
        sync(b)
        sync(a)
        bridge.restart()
        bridge.add(SpinTable.of(hers.take(40)))
        assertEquals(60, sync(a).sent)
        assertEquals(100, sync(b).sent)
        sync(a)
        assertEquals(200, bridge.spins().size)
        assertEquals(200L to 200L, a.seen to b.seen)
        assertEquals(Restart.EVERYTHING, a.pages.last { it.restart != Restart.NONE }.restart)
    }

    @Test
    fun `a channel that starts over in the middle of a push is pulled again and then completed`() = runBlocking<Unit> {
        val a = MemoryLedger(TestSpins.many(50))
        var restarted = false
        bridge.before = {
            if (it.method == "POST" && !restarted) {
                restarted = true
                bridge.restart()
            }
            null
        }
        sync(a)
        assertEquals(50, bridge.spins().size)
        assertEquals(50L, a.seen)
        assertEquals(0L, a.unsentCount())
    }

    @Test
    fun `once a month the channel is read again without counting twice or sending again`() = runBlocking<Unit> {
        val a = MemoryLedger(TestSpins.many(100))
        sync(a)
        now += ShareSync.START_OVER_MS + 1
        assertEquals(ShareOutcome(sent = 0, received = 100), sync(a))
        assertEquals(100L, a.seen)
        assertEquals(1, bridge.count("POST"))
        assertEquals(Restart.WORLD, a.pages.last().restart)
        bridge.requests.clear()
        sync(a)
        assertEquals(1, bridge.requests.size)
    }

    @Test
    fun `an answer lost after the server stored the push does not send the spins twice`() = runBlocking<Unit> {
        val a = MemoryLedger(TestSpins.many(80))
        var cut = false
        val flaky = BridgeClient(URI("https://one.example")) { request ->
            val answer = bridge.send(request)
            if (request.method == "POST" && !cut) {
                cut = true
                throw SocketTimeoutException("Read timed out")
            }
            answer
        }
        try {
            ShareSync(a) { now }.run(Server(flaky, flaky.info()))
            fail("Expected the timeout")
        } catch (e: BridgeException) {
            assertEquals(BridgeProblem.AWAY, e.problem)
        }
        assertEquals(80L, a.unsentCount())
        assertEquals(ShareOutcome(sent = 0, received = 80), sync(a))
        assertEquals(80, bridge.spins().size)
        assertEquals(0L, a.unsentCount())
    }

    @Test
    fun `being killed before a page is saved loses and doubles nothing`() = runBlocking<Unit> {
        TestSpins.many(300).chunked(10).forEach { bridge.add(SpinTable.of(it)) }
        val a = MemoryLedger()
        var stores = 0
        a.onStore = { if (++stores == 2) error("killed") }
        bridge.maxPullRecords = 5
        try {
            sync(a)
            fail("Expected the kill")
        } catch (_: IllegalStateException) {
        }
        assertEquals(50L, a.seen)
        sync(a)
        assertEquals(300L, a.seen)
    }

    @Test
    fun `spins the server refuses for good are not offered again`() = runBlocking<Unit> {
        val spins = TestSpins.many(20)
        bridge.removed += BridgeProtocol.idOf(ExportCodec.pack(SpinTable.of(spins)))
        val a = MemoryLedger(spins)
        sync(a)
        sync(a)
        assertEquals(0, bridge.records.size)
        assertEquals(1, bridge.count("POST"))
    }

    @Test
    fun `a server without a channel for spins says so and keeps everything unsent`() = runBlocking<Unit> {
        bridge.open = false
        val a = MemoryLedger(TestSpins.many(5))
        assertEquals(BridgeProblem.CHANNEL_CLOSED, problem(a))
        assertEquals(5L, a.unsentCount())
        bridge.open = true
        assertEquals(5, sync(a).sent)
    }

    @Test
    fun `short pauses are waited out, long ones end the sync`() = runBlocking<Unit> {
        val a = MemoryLedger(TestSpins.many(5))
        var pauses = 2
        bridge.before = { if (it.url.path.endsWith("records") && pauses-- > 0) FakeBridge.html(429, mapOf("retry-after" to "0")) else null }
        assertEquals(5, sync(a).sent)
        a.record(spin(1, "AAAAA"))
        bridge.before = { if (it.method == "POST") FakeBridge.html(429, mapOf("retry-after" to "600")) else null }
        assertEquals(BridgeProblem.BUSY, problem(a))
        assertEquals(1L, a.unsentCount())
    }

    @Test
    fun `a server that acknowledges nothing or never moves on is not trusted`() = runBlocking<Unit> {
        val a = MemoryLedger(TestSpins.many(5))
        bridge.before = { if (it.method == "POST") FakeBridge.json(200, """{"epoch":"${bridge.epoch}","results":[]}""") else null }
        assertEquals(BridgeProblem.NOT_A_BRIDGE, problem(a))
        assertEquals(5L, a.unsentCount())
        bridge.before = { if ("limit=" in it.url.toString()) FakeBridge.json(200, """{"epoch":"e","records":[],"cursor":"same","more":true}""") else null }
        assertEquals(BridgeProblem.NOT_A_BRIDGE, problem(MemoryLedger()))
        bridge.before = { if (it.method == "POST") FakeBridge.html(200) else null }
        assertEquals(BridgeProblem.NOT_A_BRIDGE, problem(MemoryLedger(TestSpins.many(1))))
    }
}

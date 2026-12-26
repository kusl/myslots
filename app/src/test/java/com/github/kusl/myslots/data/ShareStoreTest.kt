package com.github.kusl.myslots.data

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import com.github.kusl.myslots.core.BridgeClient
import com.github.kusl.myslots.core.Outcome
import com.github.kusl.myslots.core.Spin
import com.github.kusl.myslots.core.SpinTable
import com.github.kusl.myslots.core.TestSpins
import com.github.kusl.myslots.core.TestSpins.T0
import com.github.kusl.myslots.core.TestSpins.spin
import com.github.kusl.myslots.core.WorldTally
import com.github.kusl.myslots.share.FakeBridge
import com.github.kusl.myslots.share.Restart
import com.github.kusl.myslots.share.Server
import com.github.kusl.myslots.share.ShareLedger
import com.github.kusl.myslots.share.ShareMark
import com.github.kusl.myslots.share.ShareOutcome
import com.github.kusl.myslots.share.ShareSync
import com.github.kusl.myslots.share.SharedPage
import java.net.URI
import java.util.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ShareStoreTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var store: SpinStore
    private lateinit var shared: ShareStore

    @Before
    fun setUp() {
        app.deleteDatabase(SpinStore.NAME)
        open()
    }

    @After
    fun tearDown() {
        store.close()
        scope.cancel()
    }

    private fun open() {
        store = SpinStore(app, scope)
        shared = ShareStore(store, scope)
    }

    private fun page(epoch: String, cursor: String, restart: Restart, vararg batches: List<Spin>): SharedPage {
        val tables = batches.map { SpinTable.of(it) }
        val tally = WorldTally(latestMs = Long.MAX_VALUE, keep = ShareSync.KEEP_WINS)
        tables.forEach(tally::add)
        return SharedPage(ShareMark(epoch, cursor, T0), restart, tables, tally)
    }

    @Test
    fun `a version 1 database keeps every spin and gains what sharing needs`() = runBlocking<Unit> {
        val spins = TestSpins.many(50)
        val file = app.getDatabasePath(SpinStore.NAME).apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL(
                "CREATE TABLE spins (seq INTEGER PRIMARY KEY, id_hi INTEGER NOT NULL, id_lo INTEGER NOT NULL, at INTEGER NOT NULL, " +
                    "reels TEXT NOT NULL, outcome INTEGER NOT NULL, tier INTEGER NOT NULL, auto INTEGER NOT NULL, UNIQUE (id_hi, id_lo))",
            )
            db.execSQL("CREATE INDEX spins_time ON spins (at, seq)")
            db.execSQL("CREATE INDEX spins_tier ON spins (tier, at, seq)")
            for (s in spins) {
                db.execSQL(
                    "INSERT INTO spins (id_hi, id_lo, at, reels, outcome, tier, auto) VALUES (${s.id.msb}, ${s.id.lsb}, ${s.atMillis}, '${s.reels}', " +
                        "${s.outcome.code}, ${s.outcome.tier.ordinal}, ${if (s.auto) 1 else 0})",
                )
            }
            db.version = 1
        }
        assertEquals(spins, store.page(HistoryFilter.ALL, null, 100).reversed())
        assertEquals(50L, shared.unsentCount())
        store.record(spin(1, "QQQQQ"))
        assertEquals(51L, shared.unsentCount())
    }

    @Test
    fun `unsent spins come oldest first and are sent once`() = runBlocking<Unit> {
        val spins = TestSpins.many(30)
        store.import(SpinTable.of(spins.shuffled(Random(1))))
        val first = shared.unsent(20)
        assertEquals(spins.take(20).map { it.id }, List(first.size) { first.spins.id(it) })
        assertEquals(spins.take(20).map { it.auto }, first.spins.auto.toList())
        store.record(spin(0, "ABCED"))
        shared.markSent(first)
        assertEquals(11L, shared.unsentCount())
        assertEquals(11, shared.unsent(100).size)
    }

    @Test
    fun `a stored page counts everyone, marks this phone's spins and moves the cursor together`() = runBlocking<Unit> {
        val mine = listOf(spin(1, "QQQXY"), spin(2, "ABCED", auto = true), spin(3, "KQ3ZA"))
        val hers = listOf(spin(4, "ZZZZ9"), spin(5, "ACEGZ", auto = true))
        mine.forEach { store.record(it) }
        assertNull(shared.mark())
        shared.store(page("e", "c1", Restart.EVERYTHING, mine.take(2), hers))
        assertEquals(ShareMark("e", "c1", T0), shared.mark())
        assertEquals(1L, shared.unsentCount())
        val world = shared.world.first { it != null }!!
        assertEquals(4L to 2L, world.stats.total to world.stats.auto)
        assertEquals(1L, world.stats.count(Outcome.FOUR_OF_A_KIND))
        assertEquals(listOf("ZZZZ9" to false), world.jackpots.map { it.spin.reels.text to it.mine })
        assertEquals(listOf("ACEGZ" to false, "QQQXY" to true), world.wins.map { it.spin.reels.text to it.mine })
        assertEquals(hers[1], shared.find(hers[1].id))
        assertNull(shared.find(mine[1].id))
    }

    @Test
    fun `starting over clears what it should and nothing else`() = runBlocking<Unit> {
        val mine = listOf(spin(1, "QQQXY"), spin(2, "77777"))
        mine.forEach { store.record(it) }
        shared.store(page("e", "c1", Restart.EVERYTHING, mine))
        shared.store(page("e", "c2", Restart.NONE, listOf(spin(9, "ZZZZ9"))))
        assertEquals(3L, shared.world.value!!.stats.total)
        shared.store(page("e", "c3", Restart.WORLD, listOf(spin(9, "ZZZZ9"))))
        assertEquals(1L, shared.world.value!!.stats.total)
        assertEquals(0L, shared.unsentCount())
        shared.store(page("f", "c1", Restart.EVERYTHING, mine.take(1)))
        assertEquals(listOf("QQQXY"), shared.world.value!!.wins.map { it.spin.reels.text })
        assertTrue(shared.world.value!!.jackpots.isEmpty())
        assertEquals(1L, shared.unsentCount())
        assertEquals(2, store.page(HistoryFilter.ALL, null, 10).size)
    }

    @Test
    fun `only the newest winners stay, while the counts keep everything`() = runBlocking<Unit> {
        for (part in (1L..450L).map { spin(it, "QQQXY") }.chunked(150)) shared.store(page("e", "c", Restart.NONE, part))
        assertEquals(450L, shared.world.value!!.stats.wins)
        assertEquals(ShareStore.SHOWN, shared.world.value!!.wins.size)
        assertEquals(T0 + 450_000, shared.world.value!!.wins.first().spin.atMillis)
        assertNull(shared.find(spin(250, "QQQXY").id))
        assertEquals(spin(251, "QQQXY"), shared.find(spin(251, "QQQXY").id))
    }

    @Test
    fun `values and progress survive a restart`() = runBlocking<Unit> {
        shared.put(ShareLedger.ADDRESS to "https://one.example", ShareLedger.ETAG to "\"1\"")
        shared.put(ShareLedger.ETAG to null)
        shared.store(page("e", "c1", Restart.EVERYTHING, listOf(spin(1, "77777"))))
        store.close()
        open()
        shared.start()
        assertEquals("https://one.example", shared.get(ShareLedger.ADDRESS))
        assertNull(shared.get(ShareLedger.ETAG))
        assertEquals("c1", shared.mark()!!.cursor)
        assertEquals("77777", shared.world.first { it != null }!!.jackpots.single().spin.reels.text)
    }

    @Test
    fun `a whole sync through the real database sends all, counts all and then rests`() = runBlocking<Unit> {
        val bridge = FakeBridge()
        val mine = TestSpins.many(2_500, seed = 1)
        val hers = TestSpins.many(1_500, seed = 2)
        store.import(SpinTable.of(mine))
        bridge.add(SpinTable.of(hers))
        bridge.add(SpinTable.of(mine.take(500)))
        suspend fun sync(): ShareOutcome {
            val client = BridgeClient(URI("https://one.example"), bridge)
            return ShareSync(shared, ShareSync.Limits(spinsPerRecord = 600, recordsPerPush = 2)) { T0 + 365L * 24 * 60 * 60_000 }.run(Server(client, client.info()))
        }
        assertEquals(ShareOutcome(sent = 2_000, received = 4_000), sync())
        assertEquals((mine + hers).map { it.id }.toSet(), bridge.spins().toSet())
        assertEquals(4_000, bridge.spins().size)
        assertEquals(4_000L, shared.world.value!!.stats.total)
        assertEquals((mine + hers).count { it.outcome.isWin }.toLong(), shared.world.value!!.stats.wins)
        assertEquals(ShareOutcome(), sync())
        assertEquals(2_500, store.exportAll().size)
    }
}

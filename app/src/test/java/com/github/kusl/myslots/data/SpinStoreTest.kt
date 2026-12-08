package com.github.kusl.myslots.data

import android.app.Application
import com.github.kusl.myslots.core.Outcome
import com.github.kusl.myslots.core.Spin
import com.github.kusl.myslots.core.SpinId
import com.github.kusl.myslots.core.SpinStatsBuilder
import com.github.kusl.myslots.core.SpinTable
import com.github.kusl.myslots.core.Symbols
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
class SpinStoreTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var store: SpinStore

    /** A spin at [second] seconds whose rand_b gives [reels]. */
    private fun spin(second: Long, reels: String, auto: Boolean = false): Spin {
        var v = 0L
        for (c in reels) v = v * Symbols.COUNT + Symbols.index(c)
        return Spin(SpinId.of(1_765_000_000_000L + second * 1000, second.toInt() and 0xFFF, v), auto)
    }

    @Before
    fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        app.deleteDatabase(SpinStore.NAME)
        store = SpinStore(app, scope)
        store.start()
    }

    @After
    fun tearDown() {
        store.close()
        scope.cancel()
    }

    @Test
    fun `spins come back newest first, with filters and keyset pages`() = runBlocking {
        store.stats.first { it != null }
        val spins = listOf(
            spin(1, "ABCED"), spin(2, "QQQXY", auto = true), spin(3, "KLMNO"), spin(4, "ZZZZ9"),
            spin(5, "A1B2C"), spin(6, "77777", auto = true),
        )
        spins.forEach { store.record(it) }

        val all = store.page(HistoryFilter.ALL, null, 100)
        assertEquals(spins.reversed().map { it.id }, all.map { it.id })
        assertTrue(all.all { it.seq > 0 })
        assertEquals(listOf("77777", "ZZZZ9", "KLMNO", "QQQXY"), store.page(HistoryFilter.WINS, null, 100).map { it.reels.text })
        assertEquals(listOf("77777", "ZZZZ9", "KLMNO"), store.page(HistoryFilter.JACKPOTS, null, 100).map { it.reels.text })

        val first = store.page(HistoryFilter.ALL, null, 2)
        val second = store.page(HistoryFilter.ALL, PageKey.of(first.last()), 2)
        assertEquals(listOf(4L, 3L).map { spins[it.toInt() - 1].id }, second.map { it.id })

        val newer = store.newer(HistoryFilter.ALL, PageKey.of(all[3]))
        assertEquals(all.take(3).map { it.id }, newer.map { it.id })

        assertEquals(spins[1].id, store.find(spins[1].id)!!.id)
        assertTrue(store.find(spins[1].id)!!.auto)
        assertNull(store.find(SpinId.of(5, 5, 5)))
        assertEquals(spins.last().id, store.latest()!!.id)
    }

    @Test
    fun `totals follow every spin`() = runBlocking {
        store.stats.first { it != null }
        val spins = listOf(spin(1, "QQQXY"), spin(2, "ABCED", auto = true), spin(3, "ABCDE"), spin(4, "MNOPZ"))
        spins.forEach { store.record(it) }
        val stats = store.stats.value!!
        assertEquals(4L, stats.total)
        assertEquals(1L, stats.auto)
        assertEquals(1L, stats.count(Outcome.STRAIGHT))
        assertEquals(1L, stats.count(Outcome.THREE_OF_A_KIND))
        assertEquals(1L, stats.count(Outcome.CLIMB))
        assertEquals(0L, stats.sinceWin)
        assertEquals(1L, stats.sinceJackpot)
    }

    @Test
    fun `an import adds only what's missing and totals match a fresh count`() = runBlocking {
        store.stats.first { it != null }
        val mine = (1L..50L).map { spin(it, Symbols.ALPHABET.substring((it % 30).toInt(), (it % 30).toInt() + 5)) }
        mine.take(20).forEach { store.record(it) }
        val result = store.import(SpinTable.of(mine))
        assertEquals(ImportResult(added = 30, alreadyHere = 20), result)
        assertEquals(ImportResult(added = 0, alreadyHere = 50), store.import(SpinTable.of(mine)))
        assertEquals(SpinStatsBuilder.of(SpinTable.of(mine)), store.stats.value)
        assertEquals(50, store.exportAll().size)
    }

    @Test
    fun `totals survive a restart`() = runBlocking {
        store.stats.first { it != null }
        store.record(spin(1, "QQQQQ"))
        store.record(spin(2, "ABCED"))
        store.close()
        val reopened = SpinStore(RuntimeEnvironment.getApplication(), scope)
        reopened.start()
        val stats = reopened.stats.first { it != null }
        assertNotNull(stats)
        assertEquals(2L, stats!!.total)
        assertEquals(1L, stats.count(Outcome.FIVE_OF_A_KIND))
        assertEquals(1L, stats.sinceJackpot)
        reopened.close()
    }
}

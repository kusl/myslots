package com.github.kusl.myslots.data

import android.database.sqlite.SQLiteDatabase
import com.github.kusl.myslots.core.Logger
import com.github.kusl.myslots.core.Outcome
import com.github.kusl.myslots.core.SharedSpin
import com.github.kusl.myslots.core.Spin
import com.github.kusl.myslots.core.SpinId
import com.github.kusl.myslots.core.SpinStats
import com.github.kusl.myslots.core.SpinTable
import com.github.kusl.myslots.core.Tier
import com.github.kusl.myslots.core.World
import com.github.kusl.myslots.share.Restart
import com.github.kusl.myslots.share.ShareLedger
import com.github.kusl.myslots.share.ShareMark
import com.github.kusl.myslots.share.ShareSync
import com.github.kusl.myslots.share.SharedPage
import com.github.kusl.myslots.share.UnsentSpins
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class ShareStore(private val store: SpinStore, private val scope: CoroutineScope) : ShareLedger {
    private val log = Logger("ShareStore")
    private val _world = MutableStateFlow<World?>(null)

    val world: StateFlow<World?> = _world.asStateFlow()

    fun start() {
        scope.launch { _world.value = store.read(::loadWorld) }
    }

    override suspend fun get(name: String): String? = store.read { db -> get(db, name) }

    override suspend fun put(vararg values: Pair<String, String?>) = store.write { db -> values.forEach { (name, value) -> put(db, name, value) } }

    override suspend fun mark(): ShareMark? = store.read { db ->
        val epoch = get(db, EPOCH) ?: return@read null
        ShareMark(epoch, get(db, CURSOR).orEmpty(), get(db, STARTED_AT)?.toLongOrNull() ?: 0)
    }

    override suspend fun store(page: SharedPage) {
        store.write { db ->
            if (page.restart == Restart.EVERYTHING) db.execSQL("UPDATE spins SET shared = 0 WHERE shared <> 0")
            if (page.restart != Restart.NONE) {
                db.execSQL("DELETE FROM world_totals")
                db.execSQL("DELETE FROM world_wins")
            }
            page.batches.forEach { markMine(db, it) }
            addTotals(db, page)
            addWins(db, page)
            put(db, EPOCH, page.mark.epoch)
            put(db, CURSOR, page.mark.cursor)
            put(db, STARTED_AT, page.mark.startedAtMs.toString())
        }
        _world.value = store.read(::loadWorld)
    }

    override suspend fun unsent(limit: Int): UnsentSpins = store.read { db ->
        db.rawQuery("SELECT seq, id_hi, id_lo, auto FROM spins WHERE shared = 0 ORDER BY at, seq LIMIT $limit", null).use { c ->
            val n = c.count
            val seqs = LongArray(n)
            val msb = LongArray(n)
            val lsb = LongArray(n)
            val auto = BooleanArray(n)
            var i = 0
            while (c.moveToNext()) {
                seqs[i] = c.getLong(0)
                msb[i] = c.getLong(1)
                lsb[i] = c.getLong(2)
                auto[i] = c.getInt(3) == 1
                i++
            }
            UnsentSpins(seqs, SpinTable(msb, lsb, auto))
        }
    }

    override suspend fun unsentCount(): Long = store.read { db ->
        db.rawQuery("SELECT COUNT(*) FROM spins WHERE shared = 0", null).use { if (it.moveToFirst()) it.getLong(0) else 0 }
    }

    override suspend fun markSent(spins: UnsentSpins) = store.write { db ->
        db.compileStatement("UPDATE spins SET shared = 1 WHERE seq = ?").use {
            for (seq in spins.seqs) {
                it.bindLong(1, seq)
                it.executeUpdateDelete()
            }
        }
    }

    suspend fun find(id: SpinId): Spin? = store.read { db ->
        db.rawQuery("SELECT auto FROM world_wins WHERE id_hi = ${id.msb} AND id_lo = ${id.lsb}", null).use {
            if (it.moveToFirst()) Spin(id, auto = it.getInt(0) == 1) else null
        }
    }

    private fun markMine(db: SQLiteDatabase, batch: SpinTable) {
        val first = batch.id(0).timestampMillis
        val last = batch.id(batch.size - 1).timestampMillis
        val any = db.rawQuery("SELECT 1 FROM spins WHERE shared = 0 AND at BETWEEN $first AND $last LIMIT 1", null).use { it.moveToFirst() }
        if (!any) return
        db.compileStatement("UPDATE spins SET shared = 1 WHERE id_hi = ? AND id_lo = ? AND shared = 0").use {
            var marked = 0
            for (i in 0 until batch.size) {
                it.bindLong(1, batch.msb[i])
                it.bindLong(2, batch.lsb[i])
                marked += it.executeUpdateDelete()
            }
            if (marked > 0) log.i { "The server already had $marked of this phone's spins" }
        }
    }

    private fun addTotals(db: SQLiteDatabase, page: SharedPage) {
        db.compileStatement("INSERT OR IGNORE INTO world_totals (outcome, auto, spins) VALUES (?, ?, 0)").use { insert ->
            db.compileStatement("UPDATE world_totals SET spins = spins + ? WHERE outcome = ? AND auto = ?").use { add ->
                page.tally.forEachCount { outcome, auto, spins ->
                    insert.bindLong(1, outcome.code.toLong())
                    insert.bindLong(2, if (auto) 1 else 0)
                    insert.executeInsert()
                    add.bindLong(1, spins)
                    add.bindLong(2, outcome.code.toLong())
                    add.bindLong(3, if (auto) 1 else 0)
                    add.executeUpdateDelete()
                }
            }
        }
    }

    private fun addWins(db: SQLiteDatabase, page: SharedPage) {
        val wins = page.tally.wins()
        if (wins.isEmpty()) return
        db.compileStatement("INSERT OR IGNORE INTO world_wins (id_hi, id_lo, at, tier, auto) VALUES (?, ?, ?, ?, ?)").use {
            for (spin in wins) {
                it.bindLong(1, spin.id.msb)
                it.bindLong(2, spin.id.lsb)
                it.bindLong(3, spin.atMillis)
                it.bindLong(4, spin.outcome.tier.ordinal.toLong())
                it.bindLong(5, if (spin.auto) 1 else 0)
                it.executeInsert()
            }
        }
        for (tier in listOf(Tier.WIN.ordinal, Tier.JACKPOT.ordinal)) {
            db.execSQL(
                "DELETE FROM world_wins WHERE tier = $tier AND at < " +
                    "(SELECT at FROM world_wins WHERE tier = $tier ORDER BY at DESC LIMIT 1 OFFSET ${ShareSync.KEEP_WINS - 1})",
            )
        }
    }

    private fun loadWorld(db: SQLiteDatabase): World {
        val counts = HashMap<Outcome, Long>()
        var auto = 0L
        db.rawQuery("SELECT outcome, auto, spins FROM world_totals", null).use { c ->
            while (c.moveToNext()) {
                val outcome = Outcome.fromCode(c.getInt(0))
                counts[outcome] = (counts[outcome] ?: 0) + c.getLong(2)
                if (c.getInt(1) == 1) auto += c.getLong(2)
            }
        }
        return World(SpinStats(total = counts.values.sum(), auto = auto, byOutcome = counts), latest(db, Tier.JACKPOT), latest(db, Tier.WIN))
    }

    private fun latest(db: SQLiteDatabase, tier: Tier): List<SharedSpin> = db.rawQuery(
        "SELECT id_hi, id_lo, auto, EXISTS (SELECT 1 FROM spins AS s WHERE s.id_hi = w.id_hi AND s.id_lo = w.id_lo) " +
            "FROM world_wins AS w WHERE tier = ${tier.ordinal} ORDER BY at DESC, id_lo LIMIT $SHOWN",
        null,
    ).use { c ->
        buildList { while (c.moveToNext()) add(SharedSpin(Spin(SpinId(c.getLong(0), c.getLong(1)), auto = c.getInt(2) == 1), mine = c.getInt(3) == 1)) }
    }

    private fun get(db: SQLiteDatabase, name: String): String? =
        db.rawQuery("SELECT value FROM share_state WHERE name = ?", arrayOf(name)).use { if (it.moveToFirst()) it.getString(0) else null }

    private fun put(db: SQLiteDatabase, name: String, value: String?) {
        if (value == null) {
            db.compileStatement("DELETE FROM share_state WHERE name = ?").use {
                it.bindString(1, name)
                it.executeUpdateDelete()
            }
        } else {
            db.compileStatement("INSERT OR REPLACE INTO share_state (name, value) VALUES (?, ?)").use {
                it.bindString(1, name)
                it.bindString(2, value)
                it.executeInsert()
            }
        }
    }

    companion object {
        const val SHOWN = 20
        private const val EPOCH = "epoch"
        private const val CURSOR = "cursor"
        private const val STARTED_AT = "started_at_ms"

        fun createTables(db: SQLiteDatabase) {
            db.execSQL("CREATE INDEX spins_unshared ON spins (at, seq) WHERE shared = 0")
            db.execSQL("CREATE TABLE share_state (name TEXT PRIMARY KEY, value TEXT NOT NULL)")
            db.execSQL("CREATE TABLE world_totals (outcome INTEGER NOT NULL, auto INTEGER NOT NULL, spins INTEGER NOT NULL, PRIMARY KEY (outcome, auto))")
            db.execSQL(
                "CREATE TABLE world_wins (id_hi INTEGER NOT NULL, id_lo INTEGER NOT NULL, at INTEGER NOT NULL, " +
                    "tier INTEGER NOT NULL, auto INTEGER NOT NULL, PRIMARY KEY (id_hi, id_lo))",
            )
            db.execSQL("CREATE INDEX world_wins_time ON world_wins (tier, at)")
        }
    }
}

package com.github.kusl.myslots.data

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.github.kusl.myslots.core.Logger
import com.github.kusl.myslots.core.Outcome
import com.github.kusl.myslots.core.Spin
import com.github.kusl.myslots.core.SpinId
import com.github.kusl.myslots.core.SpinRecorder
import com.github.kusl.myslots.core.SpinStats
import com.github.kusl.myslots.core.SpinTable
import com.github.kusl.myslots.core.Tier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Which spins a list shows. */
enum class HistoryFilter(val label: String) {
    ALL("All"),
    WINS("Winners"),
    JACKPOTS("Jackpots"),
}

/** Where a page of history ends, for fetching the next one. */
data class PageKey(val atMillis: Long, val seq: Long) {
    companion object {
        fun of(spin: Spin) = PageKey(spin.atMillis, spin.seq)
    }
}

data class ImportResult(val added: Int, val alreadyHere: Int)

/**
 * Every spin ever made on this phone, forever, in a private SQLite database (`spins.db`).
 *
 * Uses the platform's SQLite directly: no annotation processor, no extra library, nothing for AGP 10
 * to break. Writes go through one thread so stats stay in step; reads use the IO pool, which
 * write-ahead logging lets run alongside a write.
 *
 * | column  | meaning |
 * |---------|---------|
 * | seq     | row number on this phone, the order spins were stored |
 * | id_hi, id_lo | the spin's UUIDv7, as two signed 64-bit halves |
 * | at      | spin time, Unix milliseconds (the ID's timestamp) |
 * | reels   | the five symbols, for reading the database by hand |
 * | outcome | [Outcome.code] |
 * | tier    | 0 nothing, 1 win, 2 jackpot |
 * | auto    | 1 if auto spin pressed the button |
 */
class SpinStore(context: Context, private val scope: CoroutineScope) :
    SQLiteOpenHelper(context, NAME, null, VERSION),
    SpinRecorder {

    private val log = Logger("SpinStore")
    private val writer = Dispatchers.IO.limitedParallelism(1)
    private val _stats = MutableStateFlow<SpinStats?>(null)
    private val _changes = MutableStateFlow(0L)

    init {
        setWriteAheadLoggingEnabled(true)
    }

    /** Totals, or null until the first load from disk finishes. */
    val stats: StateFlow<SpinStats?> = _stats.asStateFlow()

    /** Goes up whenever spins are added, so lists know to refresh. */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    override fun onCreate(db: SQLiteDatabase) {
        log.i { "Creating the spin database" }
        db.execSQL(
            """
            CREATE TABLE spins (
                seq INTEGER PRIMARY KEY,
                id_hi INTEGER NOT NULL,
                id_lo INTEGER NOT NULL,
                at INTEGER NOT NULL,
                reels TEXT NOT NULL,
                outcome INTEGER NOT NULL,
                tier INTEGER NOT NULL,
                auto INTEGER NOT NULL,
                shared INTEGER NOT NULL DEFAULT 0,
                UNIQUE (id_hi, id_lo)
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX spins_time ON spins (at, seq)")
        db.execSQL("CREATE INDEX spins_tier ON spins (tier, at, seq)")
        ShareStore.createTables(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        log.i { "Upgrading the spin database from version $oldVersion to $newVersion" }
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE spins ADD COLUMN shared INTEGER NOT NULL DEFAULT 0")
            ShareStore.createTables(db)
        }
    }

    internal suspend fun <T> read(block: (SQLiteDatabase) -> T): T = withContext(Dispatchers.IO) { block(readableDatabase) }

    internal suspend fun <T> write(block: (SQLiteDatabase) -> T): T = withContext(writer) {
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            block(db).also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
        }
    }

    /** Loads the totals. Call once at start-up. */
    fun start() {
        scope.launch(writer) { reloadStats() }
    }

    private fun reloadStats() {
        val started = System.nanoTime()
        val db = readableDatabase
        val counts = HashMap<Outcome, Long>()
        var total = 0L
        var auto = 0L
        var first: Long? = null
        var last: Long? = null
        db.rawQuery("SELECT outcome, auto, COUNT(*), MIN(at), MAX(at) FROM spins GROUP BY outcome, auto", null).use { c ->
            while (c.moveToNext()) {
                val outcome = Outcome.fromCode(c.getInt(0))
                val n = c.getLong(2)
                counts[outcome] = (counts[outcome] ?: 0) + n
                total += n
                if (c.getInt(1) == 1) auto += n
                first = minOf(first ?: c.getLong(3), c.getLong(3))
                last = maxOf(last ?: c.getLong(4), c.getLong(4))
            }
        }
        fun since(tierCondition: String): Long = db.rawQuery(
            "SELECT COUNT(*) FROM spins WHERE at > COALESCE((SELECT MAX(at) FROM spins WHERE $tierCondition), -1)",
            null,
        ).use { c -> if (c.moveToFirst()) c.getLong(0) else 0 }
        _stats.value = SpinStats(
            total = total,
            auto = auto,
            byOutcome = counts,
            sinceWin = since("tier >= 1"),
            sinceJackpot = since("tier = 2"),
            firstAtMillis = first,
            lastAtMillis = last,
        )
        log.i { "Loaded totals for $total spins in ${(System.nanoTime() - started) / 1_000_000} ms" }
    }

    // A block body, not `= withContext(...)`: the expression form would make the return type
    // whatever the last line yields (the if/else here), not the Unit that SpinRecorder declares.
    override suspend fun record(spin: Spin) {
        withContext(writer) {
            val inserted = insert(writableDatabase, spin.id, spin.auto)
            if (inserted) {
                _stats.update { it?.plus(spin) }
                _changes.value++
            } else {
                log.w { "Spin ${spin.id} was already stored" }
            }
        }
    }

    private fun insert(db: SQLiteDatabase, id: SpinId, auto: Boolean): Boolean {
        val reels = id.reels()
        val outcome = Outcome.of(reels)
        return db.compileStatement(INSERT).use { bindAndInsert(it, id, auto, reels.text, outcome) }
    }

    private fun bindAndInsert(
        statement: android.database.sqlite.SQLiteStatement,
        id: SpinId,
        auto: Boolean,
        reels: String,
        outcome: Outcome,
    ): Boolean {
        statement.clearBindings()
        statement.bindLong(1, id.msb)
        statement.bindLong(2, id.lsb)
        statement.bindLong(3, id.timestampMillis)
        statement.bindString(4, reels)
        statement.bindLong(5, outcome.code.toLong())
        statement.bindLong(6, outcome.tier.ordinal.toLong())
        statement.bindLong(7, if (auto) 1 else 0)
        return statement.executeInsert() != -1L
    }

    /** Newest first. Pass the key of the last spin you have to get the page after it. */
    suspend fun page(filter: HistoryFilter, after: PageKey?, limit: Int = 100): List<Spin> = withContext(Dispatchers.IO) {
        val where = buildList {
            filterClause(filter)?.let(::add)
            if (after != null) add("(at < ${after.atMillis} OR (at = ${after.atMillis} AND seq < ${after.seq}))")
        }
        query(where, "at DESC, seq DESC", limit)
    }

    /** Spins newer than [than], newest first, for adding to the top of a list. */
    suspend fun newer(filter: HistoryFilter, than: PageKey, limit: Int = 500): List<Spin> = withContext(Dispatchers.IO) {
        val where = listOfNotNull(
            filterClause(filter),
            "(at > ${than.atMillis} OR (at = ${than.atMillis} AND seq > ${than.seq}))",
        )
        query(where, "at ASC, seq ASC", limit).asReversed()
    }

    suspend fun latest(): Spin? = page(HistoryFilter.ALL, null, 1).firstOrNull()

    suspend fun find(id: SpinId): Spin? = withContext(Dispatchers.IO) {
        query(listOf("id_hi = ${id.msb} AND id_lo = ${id.lsb}"), "seq", 1).firstOrNull()
    }

    private fun filterClause(filter: HistoryFilter): String? = when (filter) {
        HistoryFilter.ALL -> null
        HistoryFilter.WINS -> "tier >= ${Tier.WIN.ordinal}"
        HistoryFilter.JACKPOTS -> "tier = ${Tier.JACKPOT.ordinal}"
    }

    // Every value in these clauses is a number this class formatted itself, so there is nothing to inject.
    private fun query(where: List<String>, order: String, limit: Int): List<Spin> {
        val sql = buildString {
            append("SELECT seq, id_hi, id_lo, auto FROM spins")
            if (where.isNotEmpty()) append(" WHERE ").append(where.joinToString(" AND "))
            append(" ORDER BY ").append(order).append(" LIMIT ").append(limit)
        }
        return readableDatabase.rawQuery(sql, null).use { c -> c.toSpins() }
    }

    private fun Cursor.toSpins(): List<Spin> {
        val out = ArrayList<Spin>(count)
        while (moveToNext()) {
            try {
                out += Spin(SpinId(getLong(1), getLong(2)), auto = getInt(3) == 1, seq = getLong(0))
            } catch (e: IllegalArgumentException) {
                log.w(e) { "Skipping an unreadable row ${getLong(0)}" }
            }
        }
        return out
    }

    /** Every spin, for an export. */
    suspend fun exportAll(): SpinTable = withContext(Dispatchers.IO) {
        val started = System.nanoTime()
        readableDatabase.rawQuery("SELECT id_hi, id_lo, auto FROM spins ORDER BY at, seq", null).use { c ->
            val n = c.count
            val msb = LongArray(n)
            val lsb = LongArray(n)
            val auto = BooleanArray(n)
            var i = 0
            while (c.moveToNext()) {
                msb[i] = c.getLong(0)
                lsb[i] = c.getLong(1)
                auto[i] = c.getInt(2) == 1
                i++
            }
            log.i { "Read $n spins for export in ${(System.nanoTime() - started) / 1_000_000} ms" }
            SpinTable(msb, lsb, auto)
        }
    }

    /** Adds every spin not already here. Spins are matched by ID, so importing twice is harmless. */
    suspend fun import(table: SpinTable, onProgress: (done: Int) -> Unit = {}): ImportResult = withContext(writer) {
        val started = System.nanoTime()
        val db = writableDatabase
        var added = 0
        var i = 0
        db.compileStatement(INSERT).use { statement ->
            while (i < table.size) {
                val end = minOf(i + BATCH, table.size)
                db.beginTransactionNonExclusive()
                try {
                    for (k in i until end) {
                        val id = table.id(k)
                        val reels = id.reels()
                        if (bindAndInsert(statement, id, table.auto[k], reels.text, Outcome.of(reels))) added++
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                i = end
                onProgress(i)
            }
        }
        log.i { "Imported ${table.size} spins: $added new, ${table.size - added} already here, ${(System.nanoTime() - started) / 1_000_000} ms" }
        if (added > 0) {
            reloadStats()
            _changes.value++
        }
        ImportResult(added, table.size - added)
    }

    companion object {
        const val NAME = "spins.db"
        private const val VERSION = 2
        private const val BATCH = 5_000
        private const val INSERT =
            "INSERT OR IGNORE INTO spins (id_hi, id_lo, at, reels, outcome, tier, auto) VALUES (?, ?, ?, ?, ?, ?, ?)"
    }
}

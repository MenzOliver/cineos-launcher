package br.com.cineos.launcher.personal

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import br.com.cineos.launcher.catalog.CatalogTitle
import br.com.cineos.launcher.catalog.MediaKey
import br.com.cineos.launcher.catalog.MediaKind
import br.com.cineos.launcher.catalog.TmdbSync
import br.com.cineos.launcher.marathon.Marathon
import br.com.cineos.launcher.marathon.MarathonJson
import org.json.JSONArray
import org.json.JSONException
import java.io.IOException
import java.time.DateTimeException
import java.time.LocalDate
import java.util.UUID

internal class PersonalStore private constructor(private val context: Context) : SQLiteOpenHelper(context, "cineos-personal.db", null, 3) {
    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE personal_records (
                kind TEXT NOT NULL, tmdb_id INTEGER NOT NULL, name TEXT NOT NULL, year TEXT NOT NULL,
                poster TEXT, status TEXT, half_stars INTEGER CHECK (half_stars BETWEEN 1 AND 10),
                favorite INTEGER NOT NULL CHECK (favorite IN (0,1)),
                progress INTEGER CHECK (progress BETWEEN 0 AND 100), note TEXT NOT NULL, modified INTEGER NOT NULL,
                watchlisted INTEGER NOT NULL DEFAULT 0 CHECK (watchlisted IN (0,1)),
                tmdb_rating REAL CHECK (tmdb_rating BETWEEN 0.5 AND 10),
                PRIMARY KEY (kind, tmdb_id)
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE viewing_sessions (
                session_id TEXT PRIMARY KEY NOT NULL, kind TEXT NOT NULL, tmdb_id INTEGER NOT NULL,
                watched_on TEXT NOT NULL, season INTEGER, episode INTEGER, episode_name TEXT,
                FOREIGN KEY (kind, tmdb_id) REFERENCES personal_records (kind, tmdb_id) ON DELETE CASCADE
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX sessions_by_title ON viewing_sessions (kind, tmdb_id, watched_on)")
        migrateMarathons(db)
        createTmdbTables(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE viewing_sessions ADD COLUMN season INTEGER")
            db.execSQL("ALTER TABLE viewing_sessions ADD COLUMN episode INTEGER")
            db.execSQL("ALTER TABLE viewing_sessions ADD COLUMN episode_name TEXT")
            migrateMarathons(db)
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE personal_records ADD COLUMN watchlisted INTEGER NOT NULL DEFAULT 0 CHECK (watchlisted IN (0,1))")
            db.execSQL("UPDATE personal_records SET watchlisted = 1 WHERE status = 'WANT'")
            db.execSQL("ALTER TABLE personal_records ADD COLUMN tmdb_rating REAL CHECK (tmdb_rating BETWEEN 0.5 AND 10)")
            db.execSQL("UPDATE personal_records SET tmdb_rating = half_stars WHERE half_stars IS NOT NULL")
            createTmdbTables(db)
        }
    }

    private fun createTmdbTables(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE tmdb_binding (id INTEGER PRIMARY KEY CHECK (id = 1), account INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE tmdb_pending (kind TEXT NOT NULL, tmdb_id INTEGER NOT NULL, fields INTEGER NOT NULL, PRIMARY KEY (kind, tmdb_id))")
    }

    private fun migrateMarathons(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE marathon_state (id INTEGER PRIMARY KEY CHECK (id = 1), collections TEXT NOT NULL)")
        val previous = context.getSharedPreferences("cineos-marathons", Context.MODE_PRIVATE).getString("collections", "[]")
        db.execSQL("INSERT INTO marathon_state (id, collections) VALUES (1, ?)", arrayOf(previous ?: "[]"))
    }

    fun marathons(): List<Marathon> = readableDatabase.readMarathons()

    fun editMarathons(change: (List<Marathon>) -> List<Marathon>) {
        writableDatabase.inTransaction { writeMarathons(change(readMarathons())) }
    }

    fun completeMarathonItem(id: String, key: String, date: LocalDate) {
        writableDatabase.inTransaction {
            val all = readMarathons()
            val marathon = all.firstOrNull { it.id == id } ?: throw IOException("Marathon unavailable")
            val item = marathon.items.firstOrNull { it.key == key } ?: throw IOException("Marathon item unavailable")
            if (item.done) return@inTransaction
            val episode = if (item.season != null && item.episode != null)
                EpisodeViewing(item.season, item.episode, item.episodeName) else null
            logViewing(item.title, date, newSessionId(), episode)
            writeMarathons(all.map { entry ->
                if (entry.id == id) entry.copy(items = entry.items.map {
                    if (it.key == key) it.copy(done = true) else it
                }) else entry
            })
        }
    }

    /** Logs what has just been watched, and moves on every marathon that was waiting for it. */
    fun finish(title: CatalogTitle, episode: EpisodeViewing?, date: LocalDate) {
        writableDatabase.inTransaction {
            logViewing(title, date, newSessionId(), episode)
            val all = readMarathons()
            val updated = all.map { saga ->
                saga.copy(items = saga.items.map { item ->
                    if (item.title.key == title.key && item.season == episode?.season && item.episode == episode?.episode) item.copy(done = true) else item
                })
            }
            if (updated != all) writeMarathons(updated)
        }
    }

    /** What the library and the marathons say about a title, as TMDB has it now. Nothing that the viewer wrote or chose changes. */
    fun renew(title: CatalogTitle) = writableDatabase.inTransaction {
        execSQL("UPDATE $RECORDS SET name = ?, year = ?, poster = ? WHERE $BY_KEY", arrayOf(title.title, title.year, title.poster, *title.key.args()))
        val all = readMarathons()
        val updated = all.map { saga ->
            saga.copy(items = saga.items.map { item ->
                if (item.title.key != title.key) item
                else item.copy(title = item.title.copy(title = title.title, year = title.year, poster = title.poster, backdrop = title.backdrop))
            })
        }
        if (updated != all) writeMarathons(updated)
    }

    /** The rating of every title that has one. */
    fun ratings(): Map<MediaKey, Double> = readableDatabase.rawQuery("SELECT kind, tmdb_id, tmdb_rating FROM $RECORDS WHERE tmdb_rating IS NOT NULL", null)
        .use { cursor ->
            buildMap {
                while (cursor.moveToNext()) put(MediaKey(MediaKind.entries.first { it.path == cursor.getString(0) }, cursor.getInt(1)), cursor.getDouble(2))
            }
        }

    private fun SQLiteDatabase.readMarathons(): List<Marathon> =
        rawQuery("SELECT collections FROM marathon_state WHERE id = 1", null).use {
            if (!it.moveToFirst()) throw IOException("Missing marathon data")
            try {
                MarathonJson.decode(JSONArray(it.getString(0)))
            } catch (error: JSONException) {
                throw IOException("Invalid marathon data", error)
            } catch (error: IllegalArgumentException) {
                throw IOException("Invalid marathon data", error)
            } catch (error: DateTimeException) {
                throw IOException("Invalid marathon date", error)
            }
        }

    private fun SQLiteDatabase.writeMarathons(all: List<Marathon>) {
        execSQL("UPDATE marathon_state SET collections = ? WHERE id = 1", arrayOf(MarathonJson.encode(all).toString()))
    }

    fun summary(key: MediaKey): PersonalSummary = writableDatabase.inTransaction {
        val record = findRecord(this, key)
        if (record == null) return@inTransaction PersonalSummary(null, 0, null)
        val (count, last) = sessionStats(this, key, wholeTitlesOnly = true)
        PersonalSummary(record, count, last)
    }

    fun snapshot(): PersonalSnapshot = writableDatabase.inTransaction { readSnapshot() }

    fun backup(): PersonalBackup = writableDatabase.inTransaction { PersonalBackup(readSnapshot(), readMarathons()) }

    private fun SQLiteDatabase.readSnapshot(): PersonalSnapshot {
        val sessions = query(SESSIONS, SESSION_COLUMNS, null, null, null, null, "watched_on DESC, rowid DESC")
            .use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.readSession()) } }
        return PersonalSnapshot(readRecords(), sessions)
    }

    private fun SQLiteDatabase.readRecords() =
        query(RECORDS, RECORD_COLUMNS, null, null, null, null, "modified DESC, name COLLATE NOCASE, kind, tmdb_id")
            .use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.readRecord()) } }

    fun edit(title: CatalogTitle, change: (PersonalRecord) -> PersonalRecord) {
        val queued = writableDatabase.inTransaction {
            val current = findRecord(this, title.key)
            val updated = change(current ?: PersonalRecord(title)).copy(title = title, updatedAt = System.currentTimeMillis())
            if (updated.hasNotesOrMarks || sessionStats(this, title.key).first > 0) putRecord(this, updated)
            else if (current != null) delete(RECORDS, BY_KEY, title.key.args())
            queueTmdbChange(title.key, current.tmdbMarks().changes(updated.tmdbMarks()))
        }
        if (queued) TmdbSync.get(context).request()
    }

    fun logViewing(title: CatalogTitle, date: LocalDate, sessionId: String) {
        writableDatabase.inTransaction { logViewing(title, date, sessionId, null) }
    }

    private fun SQLiteDatabase.logViewing(title: CatalogTitle, date: LocalDate, sessionId: String, episode: EpisodeViewing?) {
        val current = findRecord(this, title.key)
        if (episode == null) {
            putRecord(this, (current ?: PersonalRecord(title)).copy(title = title, status = ViewingStatus.WATCHED,
                progress = 100, updatedAt = System.currentTimeMillis()))
        } else if (current == null) {
            putRecord(this, PersonalRecord(title, updatedAt = System.currentTimeMillis()))
        }
        insertWithOnConflict(SESSIONS, null, ViewingSession(sessionId, title.key, date, episode).values(), SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun changeDate(session: ViewingSession, date: LocalDate) {
        val values = ContentValues().apply { put("watched_on", date.toString()) }
        writableDatabase.update(SESSIONS, values, "session_id = ? AND $BY_KEY", arrayOf(session.id, *session.key.args()))
    }

    fun removeSession(session: ViewingSession) {
        writableDatabase.inTransaction {
            delete(SESSIONS, "session_id = ? AND $BY_KEY", arrayOf(session.id, *session.key.args()))
            val record = findRecord(this, session.key)
            if (record != null && !record.hasNotesOrMarks && sessionStats(this, session.key).first == 0) {
                delete(RECORDS, BY_KEY, session.key.args())
            }
        }
    }

    fun merge(backup: PersonalBackup): ImportCount {
        var queued = false
        val result = writableDatabase.inTransaction {
            var records = 0
            var sessions = 0
            for (record in backup.personal.records) {
                if (insertWithOnConflict(RECORDS, null, record.values(), SQLiteDatabase.CONFLICT_IGNORE) != -1L) {
                    records++
                    if (queueTmdbChange(record.key, TmdbMarks().changes(record.tmdbMarks()))) queued = true
                }
            }
            for (session in backup.personal.sessions) {
                if (insertWithOnConflict(SESSIONS, null, session.values(), SQLiteDatabase.CONFLICT_IGNORE) != -1L) sessions++
            }
            val existing = if (backup.marathons.isEmpty()) emptyList() else readMarathons()
            val ids = existing.mapTo(hashSetOf(), Marathon::id)
            val added = backup.marathons.filter { it.id !in ids }
            if (added.isNotEmpty()) writeMarathons(existing + added)
            ImportCount(records, sessions, added.size)
        }
        if (queued) TmdbSync.get(context).request()
        return result
    }

    fun bindTmdb(account: Int) = writableDatabase.inTransaction {
        if (tmdbAccount() != account) {
            delete("tmdb_pending", null, null)
            execSQL("INSERT OR REPLACE INTO tmdb_binding (id, account) VALUES (1, ?)", arrayOf(account))
            execSQL("INSERT INTO tmdb_pending (kind, tmdb_id, fields) SELECT kind, tmdb_id, " +
                "(CASE WHEN tmdb_rating IS NULL THEN 0 ELSE 1 END) | (favorite * 2) | (watchlisted * 4) " +
                "FROM personal_records WHERE tmdb_rating IS NOT NULL OR favorite = 1 OR watchlisted = 1")
        }
    }

    fun applyTmdb(account: Int, remote: Map<MediaKey, TmdbRemoteEntry>): Boolean = writableDatabase.inTransaction {
        if (tmdbAccount() != account) return@inTransaction false
        val local = readRecords().associateBy { it.key }
        val pending = pendingMasks()
        var changed = false
        for (key in local.keys + remote.keys) {
            val current = local[key]
            val entry = remote[key]
            val existing = current.tmdbMarks()
            val desired = existing.merge(entry?.marks ?: TmdbMarks(), pending[key] ?: 0)
            if (existing == desired) continue
            // The half that comes back from TMDB does not replace the exact rating it was made from.
            val rating = if (desired.rating == existing.rating) current?.tmdbRating else desired.rating
            val updated = (current ?: PersonalRecord(checkNotNull(entry).title)).rated(rating).let {
                it.copy(favorite = desired.favorite, watchlisted = desired.watchlist,
                    status = it.status.takeUnless { status -> status == ViewingStatus.WANT && !desired.watchlist },
                    updatedAt = System.currentTimeMillis())
            }
            if (updated.hasNotesOrMarks || sessionStats(this, key).first > 0) putRecord(this, updated)
            else delete(RECORDS, BY_KEY, key.args())
            changed = true
        }
        changed
    }

    fun pendingTmdb(account: Int, limit: Int): List<TmdbPending> = writableDatabase.inTransaction {
        if (tmdbAccount() != account) return@inTransaction emptyList()
        pendingMasks(limit).map { (key, fields) -> TmdbPending(key, fields, findRecord(this, key).tmdbMarks()) }
    }

    fun acknowledgeTmdb(account: Int, key: MediaKey, field: TmdbField, sent: Double?) = writableDatabase.inTransaction {
        if (tmdbAccount() != account || findRecord(this, key).tmdbMarks().value(field) != sent) return@inTransaction
        execSQL("UPDATE tmdb_pending SET fields = fields & ? WHERE $BY_KEY", arrayOf(field.bit.inv(), *key.args()))
        delete("tmdb_pending", "$BY_KEY AND fields = 0", key.args())
    }

    fun protectTmdbWatchlist(account: Int, key: MediaKey): Boolean = writableDatabase.inTransaction {
        if (tmdbAccount() != account) return@inTransaction false
        val record = findRecord(this, key) ?: return@inTransaction false
        val fields = rawQuery("SELECT fields FROM tmdb_pending WHERE $BY_KEY", key.args()).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }
        if (fields and TmdbField.WATCHLIST.bit != 0) return@inTransaction false
        if (!record.watchlisted) putRecord(this, record.copy(watchlisted = true))
        queueTmdbChange(key, TmdbField.WATCHLIST.bit)
    }

    fun postponeTmdb(account: Int, key: MediaKey) = writableDatabase.inTransaction {
        if (tmdbAccount() != account) return@inTransaction
        val fields = rawQuery("SELECT fields FROM tmdb_pending WHERE $BY_KEY", key.args())
            .use { if (it.moveToFirst()) it.getInt(0) else return@inTransaction }
        delete("tmdb_pending", BY_KEY, key.args())
        queueTmdbChange(key, fields)
    }

    private fun SQLiteDatabase.tmdbAccount(): Int? =
        rawQuery("SELECT account FROM tmdb_binding WHERE id = 1", null).use { if (it.moveToFirst()) it.getInt(0) else null }

    private fun SQLiteDatabase.pendingMasks(limit: Int = Int.MAX_VALUE) =
        rawQuery("SELECT kind, tmdb_id, fields FROM tmdb_pending ORDER BY rowid LIMIT ?", arrayOf(limit.toString()))
            .use { cursor ->
                buildMap {
                    while (cursor.moveToNext()) {
                        val kind = MediaKind.entries.first { it.path == cursor.getString(0) }
                        put(MediaKey(kind, cursor.getInt(1)), cursor.getInt(2))
                    }
                }
            }

    private fun SQLiteDatabase.queueTmdbChange(key: MediaKey, fields: Int): Boolean {
        if (fields == 0 || tmdbAccount() == null) return false
        execSQL("INSERT OR IGNORE INTO tmdb_pending (kind, tmdb_id, fields) VALUES (?, ?, 0)", key.args())
        execSQL("UPDATE tmdb_pending SET fields = fields | ? WHERE $BY_KEY", arrayOf(fields, *key.args()))
        return true
    }

    private fun findRecord(db: SQLiteDatabase, key: MediaKey): PersonalRecord? =
        db.query(RECORDS, RECORD_COLUMNS, BY_KEY, key.args(), null, null, null).use {
            if (it.moveToFirst()) it.readRecord() else null
        }

    private fun sessionStats(db: SQLiteDatabase, key: MediaKey, wholeTitlesOnly: Boolean = false): Pair<Int, LocalDate?> =
        db.rawQuery("SELECT COUNT(*), MAX(watched_on) FROM $SESSIONS WHERE $BY_KEY" +
            if (wholeTitlesOnly) " AND episode IS NULL" else "", key.args()).use {
            it.moveToFirst()
            it.getInt(0) to it.getString(1)?.let(LocalDate::parse)
        }

    private fun putRecord(db: SQLiteDatabase, record: PersonalRecord) {
        val values = record.values()
        if (db.update(RECORDS, values, BY_KEY, record.key.args()) == 0) db.insertOrThrow(RECORDS, null, values)
    }

    private fun PersonalRecord.values() = ContentValues().apply {
        put("kind", key.kind.path)
        put("tmdb_id", key.id)
        put("name", title.title)
        put("year", title.year)
        put("poster", title.poster)
        put("status", status?.name)
        put("half_stars", halfStars)
        put("favorite", if (favorite) 1 else 0)
        put("progress", progress)
        put("note", note)
        put("modified", updatedAt)
        put("watchlisted", if (watchlisted) 1 else 0)
        put("tmdb_rating", tmdbRating)
    }

    private fun ViewingSession.values() = ContentValues().apply {
        put("session_id", id)
        put("kind", key.kind.path)
        put("tmdb_id", key.id)
        put("watched_on", date.toString())
        put("season", episode?.season)
        put("episode", episode?.episode)
        put("episode_name", episode?.name)
    }

    private fun Cursor.readRecord(): PersonalRecord {
        val key = MediaKey(MediaKind.entries.first { it.path == getString(0) }, getInt(1))
        return PersonalRecord(
            CatalogTitle(key, getString(2), getString(3), getString(4)),
            status = ViewingStatus.entries.firstOrNull { it.name == getString(5) },
            halfStars = if (isNull(6)) null else getInt(6),
            favorite = getInt(7) == 1,
            progress = if (isNull(8)) null else getInt(8),
            note = getString(9),
            updatedAt = getLong(10),
            watchlisted = getInt(11) != 0,
            tmdbRating = if (isNull(12)) null else getDouble(12),
        )
    }

    private fun Cursor.readSession() = ViewingSession(
        getString(0), MediaKey(MediaKind.entries.first { it.path == getString(1) }, getInt(2)), LocalDate.parse(getString(3)),
        if (isNull(4) || isNull(5)) null else EpisodeViewing(getInt(4), getInt(5), getString(6)),
    )

    private fun MediaKey.args() = arrayOf(kind.path, id.toString())

    private inline fun <T> SQLiteDatabase.inTransaction(block: SQLiteDatabase.() -> T): T {
        beginTransaction()
        try {
            return block().also { setTransactionSuccessful() }
        } finally {
            endTransaction()
        }
    }

    companion object {
        private const val RECORDS = "personal_records"
        private const val SESSIONS = "viewing_sessions"
        private const val BY_KEY = "kind = ? AND tmdb_id = ?"
        private val RECORD_COLUMNS = arrayOf("kind", "tmdb_id", "name", "year", "poster", "status", "half_stars",
            "favorite", "progress", "note", "modified", "watchlisted", "tmdb_rating")
        private val SESSION_COLUMNS = arrayOf("session_id", "kind", "tmdb_id", "watched_on", "season", "episode", "episode_name")
        @Volatile private var instance: PersonalStore? = null

        fun get(context: Context): PersonalStore = instance ?: synchronized(this) {
            instance ?: PersonalStore(context.applicationContext).also { instance = it }
        }

        fun newSessionId(): String = UUID.randomUUID().toString()
    }
}

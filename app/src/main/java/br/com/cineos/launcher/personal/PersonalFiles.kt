package br.com.cineos.launcher.personal

import android.content.ContentResolver
import android.net.Uri
import br.com.cineos.launcher.catalog.CatalogTitle
import br.com.cineos.launcher.catalog.MediaKey
import br.com.cineos.launcher.catalog.MediaKind
import br.com.cineos.launcher.marathon.MarathonJson
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.UUID

internal object PersonalFiles {
    const val NOTE_LIMIT = 4_000
    private const val FORMAT = "cineos-personal"
    private const val VERSION = 2
    private const val MAX_BACKUP_BYTES = 4 * 1024 * 1024

    fun writeBackup(resolver: ContentResolver, uri: Uri, backup: PersonalBackup) {
        val bytes = encodeBackup(backup).toString().encodeToByteArray()
        if (bytes.size > MAX_BACKUP_BYTES) throw BackupTooLarge()
        writeFile(resolver, uri, bytes)
    }

    internal fun encodeBackup(backup: PersonalBackup): JSONObject {
        val snapshot = backup.personal
        val records = snapshot.records.map(::recordDocument)
        val sessions = snapshot.sessions.map(::sessionDocument)
        return JSONObject().put("format", FORMAT).put("version", VERSION)
            .put("records", JSONArray(records)).put("sessions", JSONArray(sessions))
            .put("marathons", MarathonJson.encode(backup.marathons))
    }

    private fun recordDocument(record: PersonalRecord): JSONObject = record.key.json().apply {
        put("title", record.title.title)
        put("year", record.title.year)
        put("poster", record.title.poster ?: JSONObject.NULL)
        put("status", record.status?.name ?: JSONObject.NULL)
        put("half_stars", record.halfStars ?: JSONObject.NULL)
        put("favorite", record.favorite)
        put("watchlisted", record.watchlisted)
        record.tmdbRating?.takeIf { it != record.halfStars?.toDouble() }?.let { put("tmdb_rating", it) }
        put("progress", record.progress ?: JSONObject.NULL)
        put("note", record.note)
        put("modified", record.updatedAt)
    }

    private fun sessionDocument(session: ViewingSession): JSONObject =
        session.key.json().put("session_id", session.id).put("watched_on", session.date.toString()).apply {
            session.episode?.let { episode ->
                put("season", episode.season).put("episode", episode.episode).put("episode_name", episode.name)
            }
        }

    fun readBackup(resolver: ContentResolver, uri: Uri): PersonalBackup {
        val bytes = (resolver.openInputStream(uri) ?: throw IOException("Backup unreadable")).use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (count > MAX_BACKUP_BYTES - output.size()) throw BackupTooLarge()
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
        return try {
            parseBackup(JSONObject(bytes.decodeToString().removePrefix("\uFEFF")))
        } catch (_: JSONException) {
            throw InvalidBackup()
        } catch (_: DateTimeParseException) {
            throw InvalidBackup()
        } catch (_: IllegalArgumentException) {
            throw InvalidBackup()
        }
    }

    fun writeCsv(resolver: ContentResolver, uri: Uri, snapshot: PersonalSnapshot) {
        val history = snapshot.sessions.filter { it.episode == null }.groupBy(ViewingSession::key)
        (resolver.openOutputStream(uri, "wt") ?: throw IOException("Export unwritable"))
            .bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write("\uFEFFtmdb_id,type,title,year,status,rating,favorite,progress,viewings,last_watched,note\r\n")
                for (record in snapshot.records) {
                    val sessions = history[record.key].orEmpty()
                    val row = listOf(
                        record.key.id.toString(), record.key.kind.path, record.title.title, record.title.year,
                        record.status?.name.orEmpty(), record.tmdbRating?.toString().orEmpty(),
                        record.favorite.toString(), record.progress?.toString().orEmpty(), sessions.size.toString(),
                        sessions.maxOfOrNull { it.date }?.toString().orEmpty(), record.note,
                    )
                    writer.write(row.joinToString(",", transform = ::csvField))
                    writer.write("\r\n")
                }
            }
    }

    internal fun parseBackup(root: JSONObject): PersonalBackup {
        val version = root.getInt("version")
        require(root.getString("format") == FORMAT && version in 1..VERSION)
        val titles = root.getJSONArray("records")
        val records = List(titles.length()) { index -> readRecord(titles.getJSONObject(index)) }
        val keys = records.map(PersonalRecord::key).toHashSet()
        require(keys.size == records.size)
        val history = root.getJSONArray("sessions")
        val ids = hashSetOf<String>()
        val sessions = List(history.length()) { index ->
            readSession(history.getJSONObject(index), version).also { require(it.key in keys && ids.add(it.id)) }
        }
        val marathons = if (version == 1) emptyList() else MarathonJson.decode(root.getJSONArray("marathons"))
        return PersonalBackup(PersonalSnapshot(records, sessions), marathons)
    }

    private fun readRecord(item: JSONObject): PersonalRecord {
        val title = CatalogTitle(item.key(), item.getString("title"), item.getString("year"),
            if (item.isNull("poster")) null else item.getString("poster"))
        require(title.title.isNotBlank())
        val note = item.getString("note")
        require(note.length <= NOTE_LIMIT)
        val whole = item.optionalInt("half_stars", 1..10)
        // Both numbers may arrive from different edits. The exact one decides, and the whole one follows it.
        val rating = if (item.isNull("tmdb_rating")) whole?.toDouble() else item.getDouble("tmdb_rating").also { require(it in .5..10.0) }
        return PersonalRecord(
            title = title,
            status = if (item.isNull("status")) null else ViewingStatus.valueOf(item.getString("status")),
            favorite = item.getBoolean("favorite"),
            progress = item.optionalInt("progress", 0..100),
            note = note,
            updatedAt = item.getLong("modified"),
            watchlisted = item.optBoolean("watchlisted", item.optString("status") == ViewingStatus.WANT.name),
        ).rated(rating)
    }

    private fun readSession(item: JSONObject, version: Int): ViewingSession {
        val key = item.key()
        val id = UUID.fromString(item.getString("session_id")).toString()
        val date = LocalDate.parse(item.getString("watched_on"))
        require(date.year in 1..9999)
        val episode = if (version == 1 || (item.isNull("season") && item.isNull("episode"))) null else {
            require(key.kind == MediaKind.SERIES)
            val season = item.getInt("season").also { require(it >= 0) }
            val number = item.getInt("episode").also { require(it > 0) }
            EpisodeViewing(season, number, if (item.isNull("episode_name")) null else item.getString("episode_name"))
        }
        return ViewingSession(id, key, date, episode)
    }

    private fun JSONObject.optionalInt(name: String, range: IntRange): Int? {
        if (isNull(name)) return null
        val value = getInt(name)
        require(value in range)
        return value
    }

    private fun JSONObject.key(): MediaKey {
        val path = getString("kind")
        val type = requireNotNull(MediaKind.entries.firstOrNull { it.path == path })
        val id = getInt("tmdb_id")
        require(id > 0)
        return MediaKey(type, id)
    }

    private fun MediaKey.json(): JSONObject = JSONObject().put("kind", kind.path).put("tmdb_id", id)

    private fun csvField(value: String): String {
        val leading = value.trimStart().firstOrNull()
        val formula = leading?.let { it in "=+-@" } == true || value.firstOrNull()?.let { it in "\t\r\n" } == true
        val text = if (formula) "'$value" else value
        return "\"${text.replace("\"", "\"\"")}\""
    }

    private fun writeFile(resolver: ContentResolver, uri: Uri, bytes: ByteArray) {
        (resolver.openOutputStream(uri, "wt") ?: throw IOException("Export unwritable")).use { it.write(bytes) }
    }

    class InvalidBackup : IOException()
    class BackupTooLarge : IOException()
}

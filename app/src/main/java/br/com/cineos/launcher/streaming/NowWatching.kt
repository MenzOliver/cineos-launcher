package br.com.cineos.launcher.streaming

import android.content.Context
import android.database.sqlite.SQLiteException
import br.com.cineos.launcher.catalog.CatalogTitle
import br.com.cineos.launcher.catalog.MediaKey
import br.com.cineos.launcher.catalog.MediaKind
import br.com.cineos.launcher.catalog.text
import br.com.cineos.launcher.personal.PersonalStore
import br.com.cineos.launcher.personal.ViewingStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONException
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What Assistir opened last, and how the record was before it, so that "Não assisti" can put it back. */
internal data class Playing(val target: StreamingTarget, val openedAt: Long, val before: Before) {
    data class Before(val status: ViewingStatus?, val watchlisted: Boolean)

    /** A film that ends after midnight belongs to the night it started. */
    val day: LocalDate get() = Instant.ofEpochMilli(openedAt).atZone(ZoneId.systemDefault()).toLocalDate()
}

/**
 * The CineOS cannot see what happens inside another app. It knows that Assistir opened one and how long the viewer
 * was away, so it marks the title as being watched and asks how it went on the way back.
 */
internal class NowWatching(
    context: Context, private val library: () -> PersonalStore, private val clock: () -> Long = System::currentTimeMillis,
) {
    private val memory = context.getSharedPreferences("cineos-now-watching", Context.MODE_PRIVATE)
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var playing: Playing? = read()

    /** Called once the app of the service is really opening. */
    fun started(target: StreamingTarget): Job {
        val now = clock()
        val same = playing?.takeIf { it.target.preferenceKey == target.preferenceKey }
        return work.launch {
            try {
                val store = library()
                val record = store.summary(target.title.key).record
                keep(same?.copy(openedAt = now) ?: Playing(target, now,
                    Playing.Before(record?.status, record?.watchlisted == true)))
                // Seeing something again does not undo that it was already seen.
                if (record?.status == ViewingStatus.WATCHING || record?.status == ViewingStatus.WATCHED) return@launch
                store.edit(target.title) {
                    it.copy(status = ViewingStatus.WATCHING, watchlisted = it.watchlisted && it.status != ViewingStatus.WANT)
                }
            } catch (_: SQLiteException) {
                // Opening the film matters more than the record of it.
            }
        }
    }

    /** The CineOS left the screen. */
    fun left() {
        if (playing != null) memory.edit().putLong(LEFT, clock()).apply()
    }

    /** What to ask about now. A quick look at another app is not an answer to anything. */
    fun question(): Playing? {
        val current = playing ?: return null
        val left = memory.getLong(LEFT, current.openedAt)
        return current.takeIf { clock() - left >= AWAY }
    }

    /** The question was seen. Without an answer, it comes back after the next time away. */
    fun asked() = memory.edit().putLong(LEFT, Long.MAX_VALUE).apply()

    /** Another title may have been opened while the answer was being saved, and its question is still to come. */
    fun answered(question: Playing) {
        if (playing?.openedAt != question.openedAt) return
        playing = null
        memory.edit().clear().apply()
    }

    /** Nothing was watched, so the record returns to what it was, unless it was changed in the meantime. */
    fun undo(question: Playing) {
        val title = question.target.title
        if (library().summary(title.key).record?.status != ViewingStatus.WATCHING) return
        library().edit(title) { it.copy(status = question.before.status, watchlisted = question.before.watchlisted || it.watchlisted) }
    }

    /** The CineOS is on screen again. Only time spent outside it counts, so a short visit elsewhere asks nothing. */
    fun returned() {
        if (playing != null && clock() - memory.getLong(LEFT, Long.MAX_VALUE) < AWAY) asked()
    }

    private fun keep(next: Playing) {
        playing = next
        val title = next.target.title
        memory.edit().putLong(LEFT, next.openedAt).putString(STATE, JSONObject()
            .put("kind", title.key.kind.path).put("id", title.key.id).put("title", title.title).put("year", title.year)
            .put("poster", title.poster).put("backdrop", title.backdrop)
            .put("season", next.target.season).put("episode", next.target.episode).put("opened", next.openedAt)
            .put("status", next.before.status?.name).put("listed", next.before.watchlisted)
            .toString()).apply()
    }

    private fun read(): Playing? = try {
        memory.getString(STATE, null)?.let(::JSONObject)?.let { saved ->
            val key = MediaKey(MediaKind.entries.first { it.path == saved.getString("kind") }, saved.getInt("id"))
            fun number(name: String) = if (saved.isNull(name)) null else saved.getInt(name)
            Playing(StreamingTarget(CatalogTitle(key, saved.getString("title"), saved.optString("year"), saved.text("poster"), saved.text("backdrop")),
                number("season"), number("episode")), saved.getLong("opened"),
                Playing.Before(ViewingStatus.entries.firstOrNull { it.name == saved.text("status") }, saved.optBoolean("listed")))
        }
    } catch (_: JSONException) {
        null
    } catch (_: NoSuchElementException) {
        null
    }

    companion object {
        private const val STATE = "state"
        private const val LEFT = "left"
        private const val AWAY = 5 * 60_000L
        @Volatile private var instance: NowWatching? = null
        /** Null while nobody has needed it in this process. */
        val current: NowWatching? get() = instance

        fun get(context: Context): NowWatching = instance ?: synchronized(this) {
            instance ?: context.applicationContext.let { NowWatching(it, { PersonalStore.get(it) }) }.also { instance = it }
        }
    }
}

package br.com.cineos.launcher.personal

import android.content.Context
import android.util.AtomicFile
import br.com.cineos.launcher.catalog.MediaKey
import br.com.cineos.launcher.catalog.MediaKind
import br.com.cineos.launcher.catalog.TitleDetails
import br.com.cineos.launcher.catalog.TmdbRepository
import br.com.cineos.launcher.catalog.genreKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.LocalDate
import kotlin.coroutines.coroutineContext

/** The little that sums and suggestions need to know about a title. It outlives the pages of the catalog, and is asked for again before six months. */
internal data class TitleFacts(
    val minutes: Int?, val episodes: Int?, val genres: List<String>, val directors: List<String>, val actors: List<String>,
    val directorIds: Map<String, Int> = emptyMap(), val collection: Int? = null,
    /** The day of the answer, and whether TMDB may still have more to say: a film without a length or a series still running. */
    val day: Long = 0, val open: Boolean = false,
) {
    constructor(details: TitleDetails, day: Long) : this(details.minutes,
        details.seasons.filter { it.number > 0 }.sumOf { it.episodes }.takeIf { it > 0 },
        details.genres.map(::genreKey), details.directors.take(4), details.cast.take(6).map { it.name },
        details.directorIds, details.collection?.id, day,
        details.minutes == null || details.title.key.kind == MediaKind.SERIES && !details.ended)
}

internal class TitleFactsStore private constructor(context: Context) {
    private val repository = TmdbRepository.get(context)
    private val file = AtomicFile(File(context.filesDir, "title-facts.json"))
    private val gate = Mutex()
    private var known: MutableMap<MediaKey, TitleFacts>? = null

    /** What is already on this TV. */
    suspend fun known(): Map<MediaKey, TitleFacts> = withContext(Dispatchers.IO) { gate.withLock { load().toMap() } }

    /**
     * Asks the catalog for the missing ones, a few at a time, and then again for those that may have changed since last week
     * and for the oldest ones.
     * What it cannot answer now is left for the next visit.
     */
    suspend fun gather(keys: Collection<MediaKey>, limit: Int = Int.MAX_VALUE, onStep: suspend (Map<MediaKey, TitleFacts>) -> Unit = {}): Map<MediaKey, TitleFacts> =
        withContext(Dispatchers.IO) {
            val have = known()
            val today = LocalDate.now().toEpochDay()
            val wanted = keys.distinct()
            val old = wanted.filter { key -> have[key]?.let { today - it.day >= if (it.open) WEEK else RENEWAL } == true }
            val missing = (wanted.filter { it !in have } + old).take(limit)
            for (batch in missing.chunked(STEP)) {
                val found = coroutineScope {
                    batch.map { key ->
                        // An old answer, given for want of a new one, does not count as one of today.
                        async { repository.details(key, localizedOnly = true).takeIf { it.error == null }?.value?.let { key to TitleFacts(it, today) } }
                    }.awaitAll()
                }.filterNotNull()
                coroutineContext.ensureActive()
                if (found.isEmpty()) break
                gate.withLock {
                    load().putAll(found)
                    save()
                }
                onStep(known())
            }
            known()
        }

    private fun load(): MutableMap<MediaKey, TitleFacts> = known ?: read().also { known = it }

    private fun read(): MutableMap<MediaKey, TitleFacts> {
        val found = hashMapOf<MediaKey, TitleFacts>()
        try {
            val root = JSONObject(file.readFully().decodeToString())
            val today = LocalDate.now().toEpochDay()
            for (name in root.keys()) {
                val kind = MediaKind.entries.firstOrNull { it.path == name.substringBefore('/') } ?: continue
                val id = name.substringAfter('/').toIntOrNull() ?: continue
                val item = root.getJSONObject(name)
                // TMDB lets nobody keep its content for more than six months, and the answer may already have had a month.
                if (today - item.optLong("t") >= LIMIT) continue
                fun list(key: String) = item.optJSONArray(key)?.let { all -> List(all.length()) { all.getString(it) } }.orEmpty()
                found[MediaKey(kind, id)] = TitleFacts(item.optInt("m").takeIf { it > 0 }, item.optInt("e").takeIf { it > 0 }, list("g"), list("d"), list("a"),
                    list("d").zip(item.optJSONArray("i")?.let { all -> List(all.length()) { all.optInt(it) } }.orEmpty()).filter { it.second > 0 }.toMap(),
                    item.optInt("c").takeIf { it > 0 }, item.optLong("t"), item.optBoolean("o"))
            }
        } catch (_: IOException) {
            // The first visit has nothing to read.
        } catch (_: JSONException) {
            found.clear()
        }
        return found
    }

    private fun save() {
        val root = JSONObject()
        for ((key, facts) in load()) root.put("${key.kind.path}/${key.id}", JSONObject().put("m", facts.minutes).put("e", facts.episodes)
            .put("g", JSONArray(facts.genres)).put("d", JSONArray(facts.directors)).put("a", JSONArray(facts.actors))
            .put("i", JSONArray(facts.directors.map { facts.directorIds[it] ?: 0 })).put("c", facts.collection)
            .put("t", facts.day).put("o", facts.open))
        try {
            val stream = file.startWrite()
            try {
                stream.write(root.toString().encodeToByteArray())
                file.finishWrite(stream)
            } catch (error: IOException) {
                file.failWrite(stream)
            }
        } catch (_: IOException) {
            // It can be asked again.
        }
    }

    companion object {
        private const val STEP = 12
        private const val WEEK = 7
        private const val RENEWAL = 90
        private const val LIMIT = 120
        @Volatile private var instance: TitleFactsStore? = null

        fun get(context: Context): TitleFactsStore = instance ?: synchronized(this) {
            instance ?: TitleFactsStore(context.applicationContext).also { instance = it }
        }
    }
}

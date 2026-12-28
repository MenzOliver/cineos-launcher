package br.com.cineos.launcher.catalog

import android.content.Context
import br.com.cineos.launcher.personal.PersonalSnapshot
import br.com.cineos.launcher.personal.TitleFacts
import br.com.cineos.launcher.personal.TitleFactsStore
import br.com.cineos.launcher.personal.ViewingStatus
import br.com.cineos.launcher.streaming.StreamingService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap

/** Why a title was picked. It is not shown. It keeps one person or one favourite from bringing every suggestion. */
internal enum class PickCause { RATED, FAVORITE, WATCHED, SIMILAR, DIRECTOR, ACTOR, GENRE, ACCLAIMED, POPULAR, TASTE }

internal data class Pick(
    val title: CatalogTitle, val cause: PickCause, val subject: String?, val rating: Double?,
    /** The day it came in, or the one it took over from the pick it replaced. */
    val day: Long,
    /** The title that brought this one, when there is one. */
    val seed: MediaKey? = null,
) {
    /** The same pick with a reason that is still true, since a rating may change and a marathon may start to hide a title. */
    fun checked(input: RecommendationInput): Pick {
        if (seed == null) return this
        val now = input.ratings[seed]
        return when {
            seed in input.protected -> copy(cause = PickCause.TASTE, rating = null)
            now != null && now >= LIKED -> copy(cause = PickCause.RATED, rating = now)
            now != null -> copy(cause = PickCause.TASTE, rating = null)
            seed in input.favorites -> copy(cause = PickCause.FAVORITE, rating = null)
            seed in input.watched -> copy(cause = PickCause.WATCHED, rating = null)
            else -> copy(cause = PickCause.SIMILAR, rating = null)
        }
    }

    companion object {
        /** From this rating on, someone liked what they saw. */
        const val LIKED = 7.0
    }
}

/**
 * The suggestions of Início. They follow the taste of the viewer, and they change little by little: each pick stays for a
 * week, and since they did not all start together, two or three leave every day. What was watched or refused leaves at once.
 */
internal class HomePicks private constructor(context: Context, private val lane: Lane) {
    /** The highlights lead the first page and prefer what has just come out. The row below them looks at everything. */
    enum class Lane(val size: Int, val recent: Boolean, val prefix: String) { HIGHLIGHTS(7, true, "hero-"), ROW(16, false, "") }


    private val repository = TmdbRepository.get(context)
    private val facts = TitleFactsStore.get(context)
    private val memory = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val gate = Mutex()

    /** What can be shown right away, without the network. */
    fun kept(input: RecommendationInput, history: PersonalSnapshot, except: Set<MediaKey> = emptySet()): List<Pick> {
        val out = refused(input, history) + except
        return read().filter { it.title.key !in out }.map { it.checked(input) }
    }

    /** Titles in [except] already have a place somewhere else on the page. */
    suspend fun current(
        input: RecommendationInput, history: PersonalSnapshot, services: List<StreamingService>, today: LocalDate, except: Set<MediaKey> = emptySet(),
    ): List<Pick> =
        withContext(Dispatchers.IO) {
            gate.withLock {
                val day = today.toEpochDay()
                val out = refused(input, history) + except
                val before = read()
                val slots = List(lane.size) { before.getOrNull(it) }
                fun stays(pick: Pick?) = pick != null && pick.title.key !in out && day - pick.day in 0 until WEEK
                if (slots.all(::stays)) return@withLock before.map { it.checked(input) }
                val left = departed(day) + before.filterNot(::stays).associate { it.title.key to day }
                val fresh = ArrayDeque(suggest(input, out + left.keys, before.filter(::stays), services, today, slots.count { !stays(it) }))
                // Without an answer from the catalog, an old suggestion is better than an empty place.
                val next = slots.mapIndexedNotNull { index, pick ->
                    if (stays(pick)) return@mapIndexedNotNull pick
                    // The first set starts spread over the week that has just passed. After that, each place keeps its own
                    // day of the week, however long the TV was off, so the row never changes all at once.
                    val born = if (pick == null) day - index % WEEK else day - (day - pick.day).mod(WEEK.toLong())
                    fresh.removeFirstOrNull()?.copy(day = born) ?: pick?.takeIf { it.title.key !in out }
                }
                if (next != before) write(next, left - next.map { it.title.key }.toSet())
                next.map { it.checked(input) }
            }
        }

    /** The row never offers what is over, what was refused or what already has a place of its own. */
    private fun refused(input: RecommendationInput, history: PersonalSnapshot): Set<MediaKey> =
        input.watched + input.rated + input.abandoned + input.dismissed + input.protected +
            input.completed + input.nextTitles.map { it.key } + history.sessions.map { it.key } + history.records.filter { it.watchlisted || it.status == ViewingStatus.WATCHING || it.status == ViewingStatus.PAUSED }.map { it.key }

    private class Candidate(val title: CatalogTitle) {
        var seed: RecommendationSignal? = null
        var echoes = 0
        var onService = false
    }

    private suspend fun suggest(
        input: RecommendationInput, out: Set<MediaKey>, staying: List<Pick>, services: List<StreamingService>, today: LocalDate, places: Int,
    ): List<Pick> {
        val day = today.toEpochDay()
        val liked = input.signals.filter { it.strength > 2.0 }
        val known = facts.gather(input.signals.map { it.title.key }, limit = 32)
        val profile = RecommendationProfile(known.mapNotNull { (key, info) ->
            input.signals.firstOrNull { it.title.key == key }?.let { key to RecommendationTraits(info.genres, info.actors, info.directors, it.title.decade()) }
        }.toMap(), input)
        val candidates = linkedMapOf<MediaKey, Candidate>()
        fun add(title: CatalogTitle): Candidate? =
            // What has not come out yet cannot be watched.
            if (title.key in out || title.backdrop == null || title.releaseDate?.isAfter(today) == true || staying.any { it.title.key == title.key }) null
            else candidates.getOrPut(title.key) { Candidate(title) }

        // Several favourites speak, and each day begins at another one.
        val seeds = liked.take(12).let { all -> if (all.isEmpty()) all else all.drop((day % all.size).toInt()) + all.take((day % all.size).toInt()) }.take(6)
        for (seed in seeds) for (title in repository.recommendations(seed.title.key).value.orEmpty().take(14)) add(title)?.let {
            it.echoes++
            if ((it.seed?.strength ?: 0.0) < seed.strength) it.seed = seed
        }
        for (name in profile.directors.top(2)) {
            val id = known.values.firstNotNullOfOrNull { it.directorIds[name] } ?: continue
            repository.recommendationPool(mapOf("with_crew" to id.toString(), "vote_count.gte" to "200")).take(10).forEach(::add)
        }
        for (kind in MediaKind.entries) {
            val genres = repository.genres(kind)
            for (name in profile.genres.top(2)) {
                val genre = genres.firstOrNull { genreKey(it.name).let { found -> found == name || name in PARTS[found].orEmpty() } } ?: continue
                if (lane.recent) repository.lately(kind, genre.id, today).forEach(::add)
                else repository.acclaimed(kind, genre.id, 1 + (day / WEEK % 3).toInt()).value?.titles.orEmpty().take(12).forEach(::add)
            }
            if (services.isNotEmpty()) repository.onService(kind, services.flatMap { it.plan }.toSet()).value?.titles.orEmpty().take(20).forEach { title ->
                add(title)?.onService = true
            }
        }
        if (lane.recent) repository.trending().forEach(::add)
        if (candidates.isEmpty()) return emptyList()

        fun base(item: Candidate) = (if (lane.recent) freshness(item.title, today) else 0.0) + (item.seed?.strength?.coerceAtMost(8.0) ?: 0.0) + (item.echoes - 1).coerceIn(0, 3) * 1.5 +
            ((item.title.score ?: 6.0) - 6.0) * 1.2 + if (item.onService) 2.5 else 0.0
        // The details of each title are only worth a request when there is a taste to compare them with.
        val depth = if (profile.confidence > 0) 5 else 2
        val shortlist = candidates.values.sortedByDescending(::base).take((places * depth).coerceIn(ROOM, SHORTLIST))
        val details = facts.gather(shortlist.map { it.title.key })
        val ranked = shortlist.mapNotNull { item ->
            val info = details[item.title.key]
            val matches = buildList {
                info?.directors.orEmpty().forEach { name -> profile.directors[name]?.let { add(Triple(it, PickCause.DIRECTOR, name)) } }
                info?.actors.orEmpty().forEach { name -> profile.actors[name]?.let { add(Triple(it, PickCause.ACTOR, name)) } }
                info?.genres.orEmpty().forEach { name -> profile.genres.weigh(name)?.let { add(Triple(it, PickCause.GENRE, name)) } }
            }
            val decade = item.title.decade()?.let(profile.decades::get) ?: 0.0
            val taste = (matches.sumOf { it.first } + decade * .5).coerceIn(-9.0, 9.0) * profile.confidence * 3.0
            // A title that nothing recommends has no place in the row.
            cause(item, matches, input)?.let { Scored(item.title, info, base(item) + taste, it) }
        }
        return arrange(ranked, staying, details)
    }

    /** The last months weigh the most. An old film needs a much better reason to be there. */
    private fun freshness(title: CatalogTitle, today: LocalDate): Double {
        val released = title.releaseDate ?: title.year.toIntOrNull()?.takeIf { it in 1..9998 }?.let { LocalDate.of(it, 7, 1) } ?: return -6.0
        val months = ChronoUnit.MONTHS.between(released, today)
        return when {
            months <= 6 -> 10.0
            months <= 18 -> 8.0
            months <= 36 -> 3.0
            else -> -((months - 36) / 12.0).coerceAtMost(8.0)
        }
    }

    /** Series join genres that films keep apart, so either half counts for the pair. */
    private fun Map<String, Double>.weigh(genre: String): Double? = get(genre) ?: PARTS[genre]?.mapNotNull(::get)?.maxOrNull()

    private class Scored(val title: CatalogTitle, val facts: TitleFacts?, val score: Double, val pick: Pick)

    private fun cause(item: Candidate, matches: List<Triple<Double, PickCause, String>>, input: RecommendationInput): Pick? {
        fun of(cause: PickCause, subject: String? = null) = Pick(item.title, cause, subject, null, 0)
        val person = matches.filter { it.second != PickCause.GENRE && it.first > .5 }.maxByOrNull { it.first }
        // Someone the viewer follows says more than a list of similar titles.
        if (person != null && (item.seed == null || person.second == PickCause.DIRECTOR)) return of(person.second, person.third)
        item.seed?.title?.takeIf { it.key !in input.protected }?.let { seed ->
            return of(PickCause.SIMILAR, seed.title).copy(seed = seed.key).checked(input)
        }
        person?.let { return of(it.second, it.third) }
        matches.filter { it.second == PickCause.GENRE && it.first > .2 }.maxByOrNull { it.first }?.let { return of(PickCause.GENRE, it.third) }
        return when {
            (item.title.score ?: 0.0) >= 7.0 -> of(PickCause.ACCLAIMED)
            item.onService -> of(PickCause.POPULAR)
            else -> null
        }
    }

    /** The best first, without letting one genre, one franchise or one favourite take the row over. */
    private fun arrange(ranked: List<Scored>, staying: List<Pick>, details: Map<MediaKey, TitleFacts>): List<Pick> {
        val rest = ranked.toMutableList()
        val chosen = mutableListOf<Pick>()
        val genres = staying.mapNotNullTo(mutableListOf()) { details[it.title.key]?.genres?.firstOrNull() }
        val series = staying.mapNotNullTo(hashSetOf()) { details[it.title.key]?.collection }
        val subjects = staying.mapNotNullTo(mutableListOf()) { it.subject }
        while (rest.isNotEmpty() && chosen.size < lane.size) {
            val next = rest.maxBy { item ->
                item.score - genres.count { it == item.facts?.genres?.firstOrNull() } * 2.5 - subjects.count { it == item.pick.subject } * 3.0 -
                    if (lane.recent) lead(item.title.key.kind, staying + chosen) * 4.0
                    else chosen.takeLast(2).count { it.title.key.kind == item.title.key.kind } * 2.0
            }
            rest -= next
            val collection = next.facts?.collection
            if (collection != null && !series.add(collection)) continue
            next.facts?.genres?.firstOrNull()?.let(genres::add)
            next.pick.subject?.let(subjects::add)
            chosen += next.pick
        }
        return chosen
    }

    /** How many more there are of this kind than of the other, so films and series share the highlights. */
    private fun lead(kind: MediaKind, picks: List<Pick>) = picks.count { it.title.key.kind == kind }.let { (2 * it - picks.size).coerceAtLeast(0) }

    private fun Map<String, Double>.top(count: Int) = entries.filter { it.value > .4 }.sortedByDescending { it.value }.take(count).map { it.key }

    private fun departed(day: Long): Map<MediaKey, Long> = objects(lane.prefix + LEFT).mapNotNull { item ->
        item.key()?.let { it to item.optLong("day") }
    }.filter { day - it.second < 3 * WEEK }.toMap()

    /** Without the network an old suggestion stays, but never for longer than TMDB allows. The answer it came from may already have had two months. */
    private fun read(): List<Pick> = objects(lane.prefix + PICKS).filter { LocalDate.now().toEpochDay() - it.optLong("day") < LIMIT }.mapNotNull { item ->
        val key = item.key() ?: return@mapNotNull null
        Pick(CatalogTitle(key, item.text("title") ?: return@mapNotNull null, item.optString("year"), item.text("poster"), item.text("backdrop")),
            PickCause.entries.firstOrNull { it.name == item.optString("cause") } ?: PickCause.TASTE, item.text("subject"),
            item.optDouble("rating").takeUnless(Double::isNaN), item.optLong("day"), item.optJSONObject("seed")?.key())
    }

    private fun write(picks: List<Pick>, left: Map<MediaKey, Long>) = memory.edit().putString(lane.prefix + PICKS, JSONArray(picks.map { pick ->
        pick.title.key.json().put("title", pick.title.title).put("year", pick.title.year).put("poster", pick.title.poster)
            .put("backdrop", pick.title.backdrop).put("cause", pick.cause.name).put("subject", pick.subject).put("rating", pick.rating).put("day", pick.day)
            .put("seed", pick.seed?.json())
    }).toString()).putString(lane.prefix + LEFT, JSONArray(left.map { (key, day) -> key.json().put("day", day) }).toString()).apply()

    private fun objects(name: String): List<JSONObject> = try {
        memory.getString(name, null)?.let(::JSONArray).objects()
    } catch (_: JSONException) {
        emptyList()
    }

    private fun MediaKey.json() = JSONObject().put("kind", kind.path).put("id", id)
    private fun JSONObject.key(): MediaKey? {
        val kind = MediaKind.entries.firstOrNull { it.path == optString("kind") } ?: return null
        return optInt("id").takeIf { it > 0 }?.let { MediaKey(kind, it) }
    }

    companion object {
        const val WEEK = 7
        private const val LIMIT = 120
        private const val FILE = "cineos-home-picks"
        private const val ROOM = 16
        private const val SHORTLIST = 40
        private const val PICKS = "picks"
        private const val LEFT = "left"
        /** Always by the name that stays on this TV. */
        private val PARTS = mapOf("Ação e aventura" to listOf("Ação", "Aventura"), "Ficção científica e fantasia" to listOf("Ficção científica", "Fantasia"),
            "Guerra e política" to listOf("Guerra"))
        private val lanes = ConcurrentHashMap<Lane, HomePicks>()

        /** The titles were kept in another language. The next visit to Início asks for the suggestions again. */
        fun forget(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().run {
            for (lane in Lane.entries) remove(lane.prefix + PICKS)
            apply()
        }

        fun get(context: Context, lane: Lane): HomePicks = lanes.getOrPut(lane) { HomePicks(context.applicationContext, lane) }
    }
}

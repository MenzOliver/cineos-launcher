package br.com.cineos.launcher.catalog

import android.content.Context
import br.com.cineos.launcher.marathon.Marathon
import br.com.cineos.launcher.personal.PersonalSnapshot
import br.com.cineos.launcher.personal.ViewingStatus
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.sqrt

internal data class RecommendationFeedback(val title: CatalogTitle, val interested: Boolean, val day: Long)

internal data class RecommendationTraits(
    /** By the names that stay on this TV. See [genreKey]. */
    val genres: List<String>, val actors: List<String>, val directors: List<String>, val decade: Int?,
) {
    constructor(details: TitleDetails) : this(details.genres.map(::genreKey), details.cast.take(6).map { it.name },
        details.directors.take(4), details.title.decade())
}

internal data class RecommendationSignal(val title: CatalogTitle, val strength: Double)

internal class RecommendationInput(
    history: PersonalSnapshot, marathons: List<Marathon>, feedback: List<RecommendationFeedback>, today: LocalDate,
) {
    val watched = history.watchedTitles()
    val rated = history.records.filter { it.tmdbRating != null }.mapTo(hashSetOf()) { it.key }
    val abandoned = history.records.filter { it.status == ViewingStatus.ABANDONED }.mapTo(hashSetOf()) { it.key }
    val ratings = history.records.mapNotNull { record -> record.tmdbRating?.let { record.key to it } }.toMap()
    val favorites = history.records.filter { it.favorite }.mapTo(hashSetOf()) { it.key }
    val interests = feedback.associateBy { it.title.key }
    val dismissed = feedback.filterNot { it.interested }.mapTo(hashSetOf()) { it.title.key }
    val watchlist = history.records.filter { it.watchlisted }.map { it.title }
    /** Titles already seen inside a marathon, which may have no record of their own. */
    val completed = marathons.flatMap { saga -> saga.items.filter { it.done } }.mapTo(hashSetOf()) { it.title.key }
    val nextTitles = marathons.mapNotNull { it.next?.title }.distinctBy { it.key }
    val protected = marathons.flatMap { saga -> saga.items.filter(saga::hides) }.mapTo(hashSetOf()) { it.title.key }
    val rewatch = history.records.filter { (it.key in watched || it.key in rated) && it.key.kind == MediaKind.MOVIE }
        .sortedByDescending { it.tmdbRating ?: 0.0 }
    val availableLocally = (watchlist + nextTitles + feedback.filter { it.interested }.map { it.title }).distinctBy { it.key }
    val signals: List<RecommendationSignal>
    val confidence: Double
    val revision: Int

    init {
        val date = today.toEpochDay()
        fun recency(day: Long): Double = .40 + .60 / (1 + (date - day).coerceAtLeast(0) / 150.0)

        val sessions = history.sessions.groupBy { it.key }
        val weights = linkedMapOf<MediaKey, RecommendationSignal>()
        fun add(title: CatalogTitle, strength: Double) {
            weights[title.key] = RecommendationSignal(title, (weights[title.key]?.strength ?: 0.0) + strength)
        }
        var evidence = 0.0
        for (record in history.records) {
            val titleSessions = sessions[record.key].orEmpty()
            val updated = if (record.updatedAt > 0) record.updatedAt / 86_400_000 else date - 365
            val rating = record.tmdbRating
            if (rating != null) {
                add(record.title, (rating - 6) * 1.5 * recency(updated))
                evidence += 1.0
            }
            if (titleSessions.isNotEmpty() || record.key in watched) {
                val last = titleSessions.maxOfOrNull { it.date.toEpochDay() } ?: updated
                add(record.title, (if (rating == null || rating >= 6) 1 else -1) *
                    (2 + titleSessions.size.coerceAtMost(3) * .45) * recency(last))
                evidence += .65
            }
            if (record.favorite) { add(record.title, 4 * recency(updated)); evidence += .75 }
            if (record.watchlisted) { add(record.title, 2 * recency(updated)); evidence += .25 }
            if (record.status == ViewingStatus.ABANDONED) add(record.title, -2.0)
        }
        for (title in nextTitles) { add(title, 2.5); evidence += .25 }
        for (choice in feedback) {
            add(choice.title, (if (choice.interested) 7 else -7) * recency(choice.day))
            evidence += 1.5
        }
        signals = weights.values.filter { abs(it.strength) >= .3 }
            .sortedByDescending { abs(it.strength) }.take(32)
        confidence = (evidence / (evidence + 12)).coerceIn(0.0, .96)
        revision = listOf(today, watched, rated, abandoned, rewatch, availableLocally, signals, confidence,
            protected, interests).hashCode()
    }
}

internal class RecommendationProfile(
    val traits: Map<MediaKey, RecommendationTraits>,
    input: RecommendationInput,
) {
    val genres = hashMapOf<String, Double>()
    val actors = hashMapOf<String, Double>()
    val directors = hashMapOf<String, Double>()
    val decades = hashMapOf<Int, Double>()
    val confidence: Double

    init {
        var total = 0.0
        for ((title, strength) in input.signals) {
            val info = traits[title.key]
            if (info != null) {
                add(genres, info.genres, strength)
                add(actors, info.actors, strength * .64)
                add(directors, info.directors, strength * 1.1)
            }
            (info?.decade ?: title.decade())?.let { add(decades, listOf(it), strength * .55) }
            total += abs(strength)
        }
        val scale = sqrt(total).coerceAtLeast(1.0)
        listOf(genres, actors, directors, decades).forEach { values -> values.replaceAll { _, value -> value / scale } }
        confidence = input.confidence
    }

    private fun <T> add(tally: MutableMap<T, Double>, values: List<T>, weight: Double) {
        for (value in values.distinct()) tally[value] = (tally[value] ?: 0.0) + weight
    }
}

internal class RecommendationProfileStore(context: Context) {
    private val preferences = context.getSharedPreferences("cineos-recommendations", Context.MODE_PRIVATE)

    fun feedback(): List<RecommendationFeedback> = read("feedback").mapNotNull { entry ->
        val key = entry.mediaKey() ?: return@mapNotNull null
        val title = entry.text("title") ?: return@mapNotNull null
        RecommendationFeedback(CatalogTitle(key, title, entry.optString("year"), entry.text("poster"),
            entry.text("backdrop")), entry.optBoolean("interested"), entry.optLong("day"))
    }

    fun setFeedback(title: CatalogTitle, interested: Boolean?, today: LocalDate) = synchronized(preferences) {
        val choices = feedback().filterNot { it.title.key == title.key }
        val updated = if (interested == null) choices else
            listOf(RecommendationFeedback(title, interested, today.toEpochDay())) + choices
        preferences.edit().putString("feedback", JSONArray(updated.take(160).map { (item, choice, day) ->
            item.key.toJson().put("title", item.title).put("year", item.year).put("poster", item.poster)
                .put("backdrop", item.backdrop).put("interested", choice).put("day", day)
        }).toString()).apply()
    }

    /** The same choice, with what TMDB says about the title now. */
    fun renew(title: CatalogTitle) = synchronized(preferences) {
        val choices = read("feedback")
        val old = choices.firstOrNull { it.mediaKey() == title.key } ?: return@synchronized
        old.put("title", title.title).put("year", title.year).put("poster", title.poster).put("backdrop", title.backdrop)
        preferences.edit().putString("feedback", JSONArray(choices).toString()).apply()
    }

    fun learned(): Map<MediaKey, RecommendationTraits> = read("profile").mapNotNull { entry ->
        val key = entry.mediaKey() ?: return@mapNotNull null
        key to RecommendationTraits(entry.list("genres").map(::genreKey), entry.list("actors"), entry.list("directors"),
            entry.optInt("decade").takeIf { it > 0 })
    }.toMap()

    fun save(input: RecommendationInput, profile: RecommendationProfile) {
        val weights = input.signals.associate { it.title.key to it.strength }
        val learned = JSONArray(profile.traits.entries.take(48).map { (key, traits) ->
            key.toJson().put("genres", JSONArray(traits.genres)).put("actors", JSONArray(traits.actors))
                .put("directors", JSONArray(traits.directors)).put("decade", traits.decade)
                .put("weight", weights[key])
        }).toString()
        if (preferences.getString("profile", null) != learned || preferences.getInt("revision", 0) != input.revision) {
            preferences.edit().putString("profile", learned).putInt("revision", input.revision)
                .putFloat("confidence", profile.confidence.toFloat()).apply()
        }
    }

    private fun read(key: String): List<JSONObject> = try {
        preferences.getString(key, null)?.let(::JSONArray).objects()
    } catch (_: JSONException) {
        emptyList()
    }

    private fun JSONObject.list(key: String) = optJSONArray(key)?.let { list ->
        List(list.length()) { list.getString(it) }
    }.orEmpty()

    private fun MediaKey.toJson() = JSONObject().put("kind", kind.path).put("id", id)
    private fun JSONObject.mediaKey(): MediaKey? {
        val kind = MediaKind.entries.firstOrNull { it.path == optString("kind") } ?: return null
        return optInt("id").takeIf { it > 0 }?.let { MediaKey(kind, it) }
    }
}

internal fun CatalogTitle.decade() = year.toIntOrNull()?.let { it / 10 * 10 }

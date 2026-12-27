package br.com.cineos.launcher.catalog

import android.content.Context
import br.com.cineos.launcher.R
import br.com.cineos.launcher.personal.PersonalSnapshot
import br.com.cineos.launcher.personal.ViewingStatus
import br.com.cineos.launcher.personal.ratingLabel
import java.time.LocalDate
import kotlin.random.Random

internal enum class RecommendationMode(val label: Int) {
    PERSONAL(R.string.mood_personal), SURPRISE(R.string.mood_surprise), NOSTALGIC(R.string.mood_nostalgic),
    RELAX(R.string.mood_relax), SHORT(R.string.mood_short), ADVENTURE(R.string.mood_adventure),
    REWATCH(R.string.mood_rewatch),
}

internal data class Recommendation(val title: CatalogTitle, val reason: String, val score: Double)

internal fun PersonalSnapshot.watchedTitles(): Set<MediaKey> {
    val watched = records.filter { it.status == ViewingStatus.WATCHED }.mapTo(hashSetOf()) { it.key }
    sessions.filter { it.episode == null }.mapTo(watched) { it.key }
    return watched
}

internal class Recommendations(
    private val context: Context, private val repository: TmdbRepository, private val storage: RecommendationProfileStore,
) {
    private fun say(text: Int, vararg values: Any) = context.getString(text, *values)

    private data class Candidate(val recommendation: Recommendation, val genre: String?, val decade: Int?)

    suspend fun suggest(mode: RecommendationMode, input: RecommendationInput, refresh: Int, today: LocalDate): List<Recommendation> {
        if (mode == RecommendationMode.REWATCH) return input.rewatch.filter { it.key !in input.dismissed }
            .rotate(refresh * 3).take(10).map {
                Recommendation(it.title, it.tmdbRating?.let { rating -> say(R.string.reason_rated, context.ratingLabel(rating)) }
                    ?: say(R.string.reason_history), 0.0)
            }

        val learned = storage.learned()
        val freshTraits = linkedMapOf<MediaKey, RecommendationTraits>()
        for (signal in input.signals.filter { it.title.key !in learned }.take(4)) {
            val details = repository.details(signal.title.key, localizedOnly = true).value ?: continue
            freshTraits[signal.title.key] = RecommendationTraits(details)
        }
        val profile = RecommendationProfile(freshTraits + learned, input)
        val related = linkedMapOf<MediaKey, CatalogTitle>()
        val relatedTitles = input.signals.filter { it.strength > 2.0 }.take(6).rotate(refresh).take(2).flatMap { signal ->
            val seed = signal.title
            repository.recommendations(seed.key).value.orEmpty().take(12).onEach {
                related.putIfAbsent(it.key, seed)
            }
        }
        val cutoff = today.minusYears(20)
        val filters = when (mode) {
            RecommendationMode.NOSTALGIC -> mapOf("primary_release_date.lte" to cutoff.toString())
            RecommendationMode.RELAX -> mapOf("with_genres" to "35|10751|16")
            RecommendationMode.SHORT -> mapOf("with_runtime.lte" to "100")
            RecommendationMode.ADVENTURE -> mapOf("with_genres" to "12")
            else -> emptyMap()
        }
        val filtered = if (filters.isEmpty()) emptyList() else repository.recommendationPool(filters).take(20)
        val filteredKeys = filtered.mapTo(hashSetOf()) { it.key }
        val general = filters.isEmpty()
        val trending = if (general) repository.trending().take(16) else emptyList()
        val popular = if (general && (profile.confidence < .50 || trending.size < 8 || mode == RecommendationMode.SURPRISE))
            repository.page(MediaKind.MOVIE, "", 1).value?.titles.orEmpty().take(16) +
                repository.page(MediaKind.SERIES, "", 1).value?.titles.orEmpty().take(8) else emptyList()
        val trends = trending.mapIndexed { index, title -> title.key to (12.0 - index * .28) }.toMap()
        val popularKeys = popular.mapTo(hashSetOf()) { it.key }
        val local = input.availableLocally.take(16)
        val candidates = (filtered + local + relatedTitles + trending + popular).distinctBy { it.key }
            .filter { it.key !in input.watched && it.key !in input.rated && it.key !in input.abandoned && it.key !in input.dismissed }
            .rotate(refresh * 4)
        val localKeys = local.mapTo(hashSetOf()) { it.key }
        val watchlist = input.watchlist.mapTo(hashSetOf()) { it.key }
        val marathons = input.nextTitles.mapTo(hashSetOf()) { it.key }
        val random = Random(refresh + today.toEpochDay().toInt())
        val shortlist = candidates.map { title ->
            val key = title.key
            val exploration = if (mode == RecommendationMode.SURPRISE || refresh > 0) random.nextDouble(0.0, 7.0) else 0.0
            val fallback = trends[key] ?: if (key in popularKeys) 6.0 else 0.0
            val localWeight = if (key in localKeys) 7.0 else 0.0
            val seasonal = if (key in filteredKeys) 18.0 else 0.0
            val affinity = if (key in related) 6.0 * profile.confidence else 0.0
            Triple(title, seasonal + affinity + localWeight + fallback * (1.18 - profile.confidence), exploration)
        }
        val shortlistRanked = shortlist.sortedByDescending { it.second + it.third }
        val exploration = shortlistRanked.firstOrNull { (title) -> title.key in popularKeys || title.key in trends }
        val initial = (shortlistRanked.take(9) + listOfNotNull(exploration ?: shortlistRanked.getOrNull(9)))
            .distinctBy { it.first.key }
        val ranked = initial.mapNotNull { (title, baseScore, variety) ->
            val detail = repository.details(title.key, localizedOnly = true).value
            val officialMatch = title.key in filteredKeys
            val modeReason = when (mode) {
                RecommendationMode.NOSTALGIC -> if ((detail?.title?.releaseDate ?: title.releaseDate)?.let { it <= cutoff } == true ||
                    officialMatch) say(R.string.reason_nostalgic) else return@mapNotNull null
                RecommendationMode.RELAX -> if (officialMatch ||
                    detail?.genres?.any { genreKey(it) in LIGHT } == true)
                    say(R.string.reason_relax) else return@mapNotNull null
                RecommendationMode.SHORT -> if (title.key.kind == MediaKind.MOVIE &&
                    (detail?.minutes?.let { it <= 100 } ?: officialMatch))
                    detail?.minutes?.let { say(R.string.reason_length, it) } ?: say(R.string.reason_short)
                    else return@mapNotNull null
                RecommendationMode.ADVENTURE -> if (officialMatch || detail?.genres?.any { genreKey(it) == genreOf(12) } == true)
                    say(R.string.reason_adventure) else return@mapNotNull null
                else -> null
            }
            val traits = detail?.let(::RecommendationTraits) ?: profile.traits[title.key]
            val matches = mutableListOf<Pair<Double, String>>()
            traits?.genres.orEmpty().forEach { profile.genres[it]?.let { weight -> matches.add(weight to say(R.string.reason_genre, genreName(it))) } }
            traits?.actors.orEmpty().forEach { profile.actors[it]?.let { weight -> matches.add(weight to say(R.string.reason_actor, it)) } }
            traits?.directors.orEmpty().forEach { profile.directors[it]?.let { weight -> matches.add(weight to say(R.string.reason_director, it)) } }
            val decade = traits?.decade ?: title.decade()
            decade?.let { profile.decades[it]?.let { weight -> matches.add(weight to say(R.string.reason_decade, it)) } }
            val taste = matches.sumOf { it.first }.coerceIn(-9.0, 9.0) * profile.confidence * 4.0
            val reason = modeReason ?: when {
                input.interests[title.key]?.interested == true -> say(R.string.reason_interested)
                title.key in watchlist -> say(R.string.reason_list)
                title.key in marathons -> say(R.string.reason_marathon)
                else -> matches.filter { it.first > .20 }.maxByOrNull { it.first }?.second
                    ?: related[title.key]?.takeUnless { it.key in input.protected }?.let { say(R.string.reason_related, it.title) }
                    ?: if (title.key in trends) say(R.string.reason_trending) else if (title.key in popularKeys) say(R.string.reason_popular)
                    else say(R.string.reason_suggested)
            }
            if (detail != null && input.signals.any { it.title.key == title.key }) freshTraits[title.key] = RecommendationTraits(detail)
            Candidate(Recommendation(title, reason, baseScore + taste + variety), traits?.genres?.firstOrNull(), decade)
        }.sortedByDescending { it.recommendation.score }
        val allTraits = learned + freshTraits
        val orderedTraits = (input.signals.map { it.title.key } + freshTraits.keys + learned.keys)
            .distinct().mapNotNull { key -> allTraits[key]?.let { key to it } }.take(48).toMap()
        storage.save(input, RecommendationProfile(orderedTraits, input))
        val checked = ranked.mapIndexed { index, candidate ->
            val item = candidate.recommendation
            if (index >= 4 || item.title.key in input.protected) return@mapIndexed candidate
            val offers = repository.providers(item.title.key)?.groups.orEmpty()
            val included = listOf("flatrate", "free", "ads").firstNotNullOfOrNull { offers[it]?.firstOrNull() }
            val paid = listOf("rent", "buy").firstNotNullOfOrNull { offers[it]?.firstOrNull() }
            val provider = included ?: paid ?: return@mapIndexed candidate
            candidate.copy(recommendation = item.copy(score = item.score + if (included != null) 4 else 2,
                reason = say(R.string.reason_available, item.reason, provider.name)))
        }
        return diversify(checked)
    }

    private fun diversify(candidates: List<Candidate>): List<Recommendation> {
        val remaining = candidates.toMutableList()
        val ordered = mutableListOf<Candidate>()
        while (remaining.isNotEmpty()) {
            val next = remaining.maxBy { candidate ->
                val repeatedGenres = ordered.count { candidate.genre != null && it.genre == candidate.genre }
                val repeatedDecades = ordered.count { candidate.decade != null && it.decade == candidate.decade }
                val repeatedKinds = ordered.takeLast(2).count {
                    it.recommendation.title.key.kind == candidate.recommendation.title.key.kind
                }
                candidate.recommendation.score - repeatedGenres * 4 - repeatedDecades * 2 - repeatedKinds * 3
            }
            ordered += next
            remaining.remove(next)
        }
        return ordered.map { it.recommendation }
    }

    private companion object {
        /** Comedy, family and animation. */
        val LIGHT = setOf(35, 10751, 16).mapNotNull(::genreOf).toSet()
    }

    private fun <T> List<T>.rotate(shift: Int): List<T> {
        if (isEmpty()) return this
        val offset = shift.mod(size)
        return drop(offset) + take(offset)
    }
}

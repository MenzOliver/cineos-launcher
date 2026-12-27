package br.com.cineos.launcher.personal

import br.com.cineos.launcher.catalog.MediaKey
import br.com.cineos.launcher.catalog.MediaKind
import br.com.cineos.launcher.catalog.genreName
import java.time.Month
import kotlin.math.roundToInt

/**
 * The sums of one year, or of everything when [year] is null. A year only counts sessions of the diary, which have a date.
 * The total also counts what was marked as seen without one.
 */
internal class Statistics(snapshot: PersonalSnapshot, facts: Map<MediaKey, TitleFacts>, val year: Int?) {
    data class Share(val name: String, val count: Int)

    private val records = snapshot.records.associateBy { it.key }
    private val sessions = snapshot.sessions.filter { year == null || it.date.year == year }
    private val films = sessions.filter { it.key.kind == MediaKind.MOVIE }
    private val chapters = sessions.filter { it.episode != null }
    private val undated = if (year != null) emptyList() else {
        val dated = snapshot.sessions.mapTo(hashSetOf()) { it.key }
        snapshot.records.filter { it.key !in dated && (it.status == ViewingStatus.WATCHED || it.key.kind == MediaKind.SERIES && (it.progress ?: 0) > 0) }
    }

    /** Episodes seen of each series. Sessions and the last episode marked tell the same story, so the larger one counts. */
    private val episodesOf: Map<MediaKey, Int> = buildMap {
        for ((key, all) in chapters.groupBy { it.key }) put(key, all.size)
        // A session of the whole series stands for all of its episodes.
        for ((key, times) in sessions.filter { it.key.kind == MediaKind.SERIES && it.episode == null }.groupingBy { it.key }.eachCount())
            facts[key]?.episodes?.let { put(key, maxOf(get(key) ?: 0, it * times)) }
        if (year == null) for (record in snapshot.records) {
            if (record.key.kind != MediaKind.SERIES) continue
            val total = facts[record.key]?.episodes ?: continue
            val share = if (record.status == ViewingStatus.WATCHED) 100 else record.progress ?: 0
            put(record.key, maxOf(get(record.key) ?: 0, (total * share / 100.0).roundToInt()))
        }
    }.filterValues { it > 0 }

    /** Every title of the period, once. */
    val titles: Set<MediaKey> = (sessions.map { it.key } + undated.map { it.key }).toSet()
    val filmCount = films.size + undated.count { it.key.kind == MediaKind.MOVIE }
    val episodeCount = episodesOf.values.sum()
    val minutes = films.sumOf { facts[it.key]?.minutes ?: 0 } +
        undated.filter { it.key.kind == MediaKind.MOVIE }.sumOf { facts[it.key]?.minutes ?: 0 } +
        episodesOf.entries.sumOf { (key, count) -> (facts[key]?.minutes ?: 0) * count }
    val hours = (minutes / 60.0).roundToInt()
    /** Titles whose length is still unknown, so the hours are a little short. */
    val unknown = titles.count { facts[it]?.minutes == null }

    val genres = shares(titles) { facts[it]?.genres.orEmpty().map(::genreName) }
    val directors = shares(titles.filter { it.kind == MediaKind.MOVIE }) { facts[it]?.directors.orEmpty() }
    val actors = shares(titles) { facts[it]?.actors.orEmpty() }

    /** Sessions in each month, from January. */
    val months: List<Int> = Month.entries.map { month -> sessions.count { it.date.month == month } }
    val busiest: Month? = Month.entries.maxByOrNull { months[it.ordinal] }?.takeIf { months[it.ordinal] > 0 }

    val best: List<PersonalRecord> = titles.mapNotNull(records::get).filter { it.tmdbRating != null }
        .sortedWith(compareByDescending<PersonalRecord> { it.tmdbRating }.thenByDescending { it.favorite }.thenByDescending { it.updatedAt }).take(20)
    val average: Double? = titles.mapNotNull { records[it]?.tmdbRating }.takeIf { it.isNotEmpty() }?.average()
    val isEmpty get() = titles.isEmpty()

    private fun shares(keys: Collection<MediaKey>, names: (MediaKey) -> List<String>) =
        keys.flatMap { names(it).distinct() }.groupingBy { it }.eachCount().map { Share(it.key, it.value) }
            .sortedWith(compareByDescending(Share::count).thenBy(Share::name))

    companion object {
        /** The years with something in the diary, the latest first. */
        fun years(snapshot: PersonalSnapshot): List<Int> = snapshot.sessions.map { it.date.year }.distinct().sortedDescending()
    }
}

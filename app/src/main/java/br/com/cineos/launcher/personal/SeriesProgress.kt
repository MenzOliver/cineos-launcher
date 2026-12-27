package br.com.cineos.launcher.personal

import android.content.Context
import br.com.cineos.launcher.Dates
import br.com.cineos.launcher.R
import br.com.cineos.launcher.catalog.Episode
import br.com.cineos.launcher.catalog.MediaKey
import br.com.cineos.launcher.catalog.MediaKind
import br.com.cineos.launcher.catalog.Season
import br.com.cineos.launcher.catalog.TmdbRepository
import java.time.LocalDate
import kotlin.math.ceil

/** The last episode seen, and the share of the series it stands for. */
internal data class EpisodeMark(val season: Int, val episode: Int, val percent: Int) {
    fun covers(season: Int, episode: Int) = season > 0 && (season < this.season || season == this.season && episode <= this.episode)
}

/** One episode of a series, such as the next one to watch. */
internal data class EpisodeSpot(val season: Int, val episode: Int, val airs: LocalDate? = null) {
    /** Still to be shown. */
    val waiting: Boolean get() = airs != null && airs.isAfter(LocalDate.now())

    /** The episode, and the day it comes out when that is still ahead. */
    fun label(context: Context): String = context.getString(R.string.cinema_episode_compact, season, episode).let {
        if (waiting) context.getString(R.string.series_next_on, it, Dates.short(checkNotNull(airs))) else it
    }
}

/**
 * Nobody knows by heart the percentage of a series, so the viewer only points at the last episode seen. The record
 * keeps the percentage that comes from it, which is what the bars and the backups understand. The episode itself
 * stays apart, and it stops counting when the percentage is changed somewhere else.
 */
internal class SeriesProgress(context: Context) {
    private val repository = TmdbRepository.get(context)
    private val marks = context.getSharedPreferences("cineos-series-progress", Context.MODE_PRIVATE)

    fun read(record: PersonalRecord?): EpisodeMark? {
        if (record == null || record.key.kind != MediaKind.SERIES) return null
        val parts = marks.getString(record.key.id.toString(), null)?.split('/')?.mapNotNull(String::toIntOrNull).orEmpty()
        if (parts.size != 3) return null
        return EpisodeMark(parts[0], parts[1], parts[2]).takeIf { it.percent == record.progress }
    }

    fun write(key: MediaKey, mark: EpisodeMark?) = marks.edit().run {
        if (mark == null) remove(key.id.toString()) else putString(key.id.toString(), "${mark.season}/${mark.episode}/${mark.percent}")
        apply()
    }

    /** The next episode that can be watched now. */
    suspend fun upNext(record: PersonalRecord): EpisodeSpot? = following(record)?.takeUnless { it.waiting }

    /** What [following] found the last time the catalog answered, without asking it again. */
    fun knownFollowing(record: PersonalRecord?): EpisodeSpot? {
        val place = record?.let(::place) ?: return null
        val saved = marks.getString("next/${record.key.id}", null)?.takeIf { it.startsWith("$place>") } ?: return null
        val spot = saved.substringAfter('>').split('/').mapNotNull(String::toLongOrNull)
        return if (spot.size == 3) EpisodeSpot(spot[0].toInt(), spot[1].toInt(), LocalDate.ofEpochDay(spot[2])) else null
    }

    /**
     * What comes after the last episode seen, or the first one of a series that has not been started. When only a percentage
     * is known, the episode is worked out from it. It may still be [EpisodeSpot.waiting]. Null when no other episode has a date.
     */
    suspend fun following(record: PersonalRecord): EpisodeSpot? {
        val place = place(record) ?: return null
        val seasons = seasons(record.key).ifEmpty { return knownFollowing(record) }
        val mark = read(record)
        // How many episodes come before the next one, counted from the start of the series.
        var before = if (mark != null) 0 else ceil(seasons.sumOf { it.episodes } * (record.progress ?: 0) / 100.0).toInt()
        for (season in seasons) {
            if (mark != null && season.number < mark.season) continue
            if (before >= season.episodes && before > 0) {
                before -= season.episodes
                continue
            }
            val all = repository.episodes(record.key, season.number).value ?: return knownFollowing(record)
            // A season that was only announced already has episodes, but none of them has a date.
            val next = (if (mark?.season == season.number) all.filter { it.number > mark.episode } else all.drop(before)).firstOrNull { it.airDate != null }
            before = 0
            if (next == null) continue
            marks.edit().putString("next/${record.key.id}", "$place>${season.number}/${next.number}/${next.airDate?.toEpochDay()}").apply()
            return EpisodeSpot(season.number, next.number, next.airDate)
        }
        marks.edit().remove("next/${record.key.id}").apply()
        return null
    }

    /** What is known about how far the viewer is, in a form that changes whenever they move on. Null when there is nothing left. */
    private fun place(record: PersonalRecord): String? {
        if (record.key.kind != MediaKind.SERIES) return null
        val progress = record.progress ?: 0
        return read(record)?.let { "${it.season}/${it.episode}" }
            ?: if (progress in 1..99) "$progress%" else if (progress == 0 && record.status != ViewingStatus.WATCHED) "0" else null
    }

    /** The seasons that count. Specials are watched in any order, so they do not say how far someone is. */
    suspend fun seasons(key: MediaKey): List<Season> = repository.details(key).value?.seasons.orEmpty().filter { it.number > 0 }.sortedBy { it.number }

    /** Only what has already been shown can have been seen. Null means that the catalog did not answer. */
    suspend fun episodes(key: MediaKey, season: Int): List<Episode>? = repository.episodes(key, season).value?.filter { it.aired() }

    /** Null when the catalog cannot say how many episodes there are. */
    suspend fun mark(key: MediaKey, season: Int, episode: Int): EpisodeMark? {
        val seasons = seasons(key)
        val place = repository.episodes(key, season).value?.indexOfFirst { it.number == episode } ?: return null
        val total = seasons.sumOf { it.episodes }
        if (place < 0 || total <= 0) return null
        val seen = seasons.filter { it.number < season }.sumOf { it.episodes } + place + 1
        return EpisodeMark(season, episode, (seen * 100 / total).coerceIn(1, 100))
    }
}

internal fun Episode.aired() = airDate == null || !airDate.isAfter(LocalDate.now())

/** Season and episode when they are known, otherwise the percentage that came with the record. */
internal fun Context.progressLabel(record: PersonalRecord?): String? {
    val progress = record?.progress ?: return null
    val mark = SeriesProgress(this).read(record) ?: return getString(R.string.personal_percent, progress)
    return getString(R.string.series_seen_until, mark.season, mark.episode)
}

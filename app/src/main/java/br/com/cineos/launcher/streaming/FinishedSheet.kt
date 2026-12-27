package br.com.cineos.launcher.streaming

import android.app.Activity
import android.database.sqlite.SQLiteException
import android.widget.Toast
import br.com.cineos.launcher.R
import br.com.cineos.launcher.catalog.CatalogTitle
import br.com.cineos.launcher.catalog.MediaKind
import br.com.cineos.launcher.catalog.TmdbRepository
import br.com.cineos.launcher.personal.EpisodeViewing
import br.com.cineos.launcher.personal.PersonalEditor
import br.com.cineos.launcher.personal.PersonalStore
import br.com.cineos.launcher.personal.SeriesProgress
import br.com.cineos.launcher.personal.ViewingStatus
import br.com.cineos.launcher.ui.SheetPage
import br.com.cineos.launcher.ui.SheetRow
import br.com.cineos.launcher.ui.posterOf
import br.com.cineos.launcher.ui.sheet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Nobody sees more episodes than this between two visits to the CineOS. */
private const val LONG_NIGHT = 12

/** Asks how it went, on the way back from the app that Assistir opened. Leaving with Back is not an answer. */
internal fun Activity.askIfFinished(scope: CoroutineScope, playing: Playing, changed: () -> Unit) {
    val watching = NowWatching.get(this)
    val target = playing.target
    val title = target.title
    val place = target.episode?.let { getString(R.string.cinema_episode_compact, target.season ?: 0, it) }
    val wholeSeries = title.key.kind == MediaKind.SERIES && target.episode == null

    /** What was saved and the end of the question go together, even if the page is closed meanwhile. */
    fun answer(change: suspend () -> Int?) {
        scope.launch {
            try {
                val message = withContext(NonCancellable + Dispatchers.IO) { change().also { watching.answered(playing) } }
                if (message != null) Toast.makeText(this@askIfFinished, message, Toast.LENGTH_SHORT).show()
                changed()
                // What comes next is only looked up after the answer is safe.
                withContext(Dispatchers.IO) {
                    PersonalStore.get(this@askIfFinished).summary(title.key).record?.let { SeriesProgress(this@askIfFinished).upNext(it) }
                }?.let { changed() }
            } catch (_: SQLiteException) {
                Toast.makeText(this@askIfFinished, R.string.personal_save_error, Toast.LENGTH_SHORT).show()
            }
        }
    }

    sheet(SheetPage(getString(R.string.finished_title), listOfNotNull(title.title, place).joinToString("   "), posterOf(title, TmdbRepository.get(this)),
        footnote = getString(R.string.finished_later)) {
        val done = SheetRow(getString(if (wholeSeries) R.string.finished_series else R.string.finished_yes),
            place?.let { getString(R.string.finished_yes_episode, it) } ?: getString(R.string.finished_yes_film),
            symbol = R.drawable.ic_check_check) { answer { finish(playing) } }
        val several = SheetRow(getString(if (wholeSeries) R.string.finished_some else R.string.finished_more), getString(R.string.finished_more_detail),
            symbol = R.drawable.ic_clapperboard, opens = true) {
            PersonalEditor(this, scope, { title }) { changed() }.chooseLastSeen { season, last -> answer { finishUntil(playing, season, last) } }
        }
        when {
            title.key.kind == MediaKind.MOVIE -> listOf(done)
            // Without an episode, most people saw one or two of them, not the whole series.
            wholeSeries -> listOf(several, done)
            else -> listOf(done, several)
        } + listOf(
            SheetRow(getString(R.string.finished_half), getString(R.string.finished_half_detail), symbol = R.drawable.ic_pause) { answer { null } },
            SheetRow(getString(R.string.finished_no), getString(R.string.finished_no_detail), symbol = R.drawable.ic_circle_x) {
                answer { watching.undo(playing).let { null } }
            },
        )
    })
}

/** One answer keeps the diary, the marathon and the place in the series. */
private suspend fun Activity.finish(playing: Playing): Int {
    val title = playing.target.title
    val season = playing.target.season
    val episode = playing.target.episode
    val store = PersonalStore.get(this)
    if (season == null || episode == null) {
        store.finish(title, null, playing.day)
        return R.string.finished_saved
    }
    val series = SeriesProgress(this)
    store.finish(title, EpisodeViewing(season, episode, series.episodes(title.key, season)?.firstOrNull { it.number == episode }?.name), playing.day)
    val record = store.summary(title.key).record
    val known = series.read(record)
    // Seeing an old episode again does not take the series back to it.
    if (season == 0 || known?.covers(season, episode) == true) return R.string.finished_saved
    val mark = series.mark(title.key, season, episode) ?: return R.string.finished_saved
    // Without the last episode, only the status and the percentage say how far the viewer already was.
    if (known == null && (record?.status == ViewingStatus.WATCHED || (record?.progress ?: 0) > mark.percent)) return R.string.finished_saved
    series.write(title.key, mark)
    val over = isOver(title, mark.percent)
    store.edit(title) { it.copy(progress = mark.percent, status = if (over) ViewingStatus.WATCHED else ViewingStatus.WATCHING) }
    return R.string.finished_saved
}

private suspend fun Activity.isOver(title: CatalogTitle, percent: Int?) =
    percent == 100 && TmdbRepository.get(this).details(title.key).value?.ended == true

/** Several episodes in a row, maybe into another season. The place in the series is already saved, and here they go to the diary. */
private suspend fun Activity.finishUntil(playing: Playing, season: Int, last: Int): Int {
    val title = playing.target.title
    val series = SeriesProgress(this)
    val store = PersonalStore.get(this)
    val first = playing.target.season?.let { from -> playing.target.episode?.let { from to it } }
    suspend fun listed(number: Int) = series.episodes(title.key, number).orEmpty().map { EpisodeViewing(number, it.number, it.name) }
    val seen = when {
        // Only the last one is certain.
        first == null -> listed(season).filter { it.episode == last }.ifEmpty { listOf(EpisodeViewing(season, last, null)) }
        season < first.first || season == first.first && last < first.second -> emptyList()
        else -> {
            val between = (first.first..season).flatMap { listed(it) }.filter { viewing ->
                (viewing.season > first.first || viewing.episode >= first.second) && (viewing.season < season || viewing.episode <= last)
            }
            // When the catalog does not answer, the two ends are still known.
            between.ifEmpty { listOf(EpisodeViewing(first.first, first.second, null), EpisodeViewing(season, last, null)).distinct() }.takeLast(LONG_NIGHT)
        }
    }
    seen.forEach { store.finish(title, it, playing.day) }
    if (isOver(title, store.summary(title.key).record?.progress)) store.edit(title) { it.copy(status = ViewingStatus.WATCHED) }
    return if (seen.isEmpty()) R.string.finished_progress else R.string.finished_saved
}

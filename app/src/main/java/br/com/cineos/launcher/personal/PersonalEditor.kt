package br.com.cineos.launcher.personal

import android.app.Activity
import android.content.Context
import android.database.sqlite.SQLiteException
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.Toast
import br.com.cineos.launcher.Dates
import br.com.cineos.launcher.R
import br.com.cineos.launcher.catalog.CatalogTitle
import br.com.cineos.launcher.catalog.TmdbRepository
import br.com.cineos.launcher.catalog.column
import br.com.cineos.launcher.catalog.MediaKind
import br.com.cineos.launcher.ui.Cinema
import br.com.cineos.launcher.ui.DateWheel
import br.com.cineos.launcher.ui.ProgressPicker
import br.com.cineos.launcher.ui.Sheet
import br.com.cineos.launcher.ui.SheetPage
import br.com.cineos.launcher.ui.SheetRow
import br.com.cineos.launcher.ui.RatingPicker
import br.com.cineos.launcher.ui.glassDialog
import br.com.cineos.launcher.ui.posterOf
import br.com.cineos.launcher.ui.sheet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

internal class PersonalEditor(
    private val activity: Activity,
    private val scope: CoroutineScope,
    private val currentTitle: () -> CatalogTitle,
    private val onAddToMarathon: (() -> Unit)? = null,
    private val showSummary: (PersonalSummary?) -> Unit,
) {
    private val store = PersonalStore.get(activity)
    private val series = SeriesProgress(activity)
    private var summary: PersonalSummary? = null
    private var loading: Job? = null
    private var saving = false
    private var pendingOpen = false
    private var page: SheetPage? = null

    /** What is known about the title now. */
    val record: PersonalRecord? get() = summary?.record

    fun refresh() {
        if (saving) return
        loading?.cancel()
        loading = scope.launch {
            val known = load()
            showSummary(summary)
            if (pendingOpen) {
                pendingOpen = false
                if (known) open()
            }
        }
    }

    suspend fun load(): Boolean = try {
        val key = currentTitle().key
        summary = withContext(Dispatchers.IO) { store.summary(key) }
        true
    } catch (_: SQLiteException) {
        summary = null
        toast(R.string.personal_read_error)
        false
    }

    /** Everything about one title. Each choice opens over this page and returns to it. */
    fun open() {
        if (saving) return
        if (summary == null) {
            pendingOpen = true
            if (loading?.isActive != true) refresh()
            return
        }
        val title = currentTitle()
        page = SheetPage(activity.getString(R.string.personal_record), title.title,
            art = posterOf(title, TmdbRepository.get(activity)), rows = ::lines).also { activity.sheet(it) }
    }

    private fun lines(): List<SheetRow> {
        val state = summary
        val record = state?.record
        fun text(label: Int) = activity.getString(label)
        val mark = series.read(record)
        val seen = state?.lastWatched?.let { day ->
            listOfNotNull(activity.getString(R.string.personal_viewed_on, day.display()),
                activity.sessionLabel(state.sessions).takeIf { state.sessions > 1 }).joinToString("   ")
        }
        return listOfNotNull(
            // The two things people do after a film come first.
            SheetRow(text(R.string.personal_log), seen ?: text(R.string.personal_log_hint), symbol = R.drawable.ic_calendar_plus,
                opens = true, action = ::logViewing),
            SheetRow(text(R.string.personal_rating), symbol = R.drawable.ic_star,
                value = record?.tmdbRating?.let(activity::ratingLabel) ?: text(R.string.personal_no_rating),
                opens = true) { rating(record?.tmdbRating) },
            SheetRow(text(R.string.personal_status), symbol = record?.status?.symbol ?: R.drawable.ic_eye,
                value = text(record?.status?.label ?: R.string.personal_no_status), opens = true) { status(record?.status) },
            SheetRow(text(R.string.personal_progress), symbol = R.drawable.ic_gauge,
                value = mark?.let { activity.getString(R.string.cinema_episode_compact, it.season, it.episode) }
                    ?: record?.progress?.let { activity.getString(R.string.sheet_percent, it) } ?: text(R.string.personal_no_progress),
                opens = true) { if (currentTitle().key.kind == MediaKind.SERIES) seriesProgress() else progress(record?.progress) },
            watchlistLine(apart = true),
            SheetRow(text(if (record?.favorite == true) R.string.remove_favorite else R.string.add_favorite), stays = true, tag = "favorite",
                symbol = if (record?.favorite == true) R.drawable.ic_heart_fill else R.drawable.ic_heart) { edit { it.copy(favorite = !it.favorite) } },
            SheetRow(text(R.string.personal_note), record?.note?.takeIf { it.isNotBlank() }, symbol = R.drawable.ic_message_square_text,
                opens = true) { note(record?.note.orEmpty()) },
            onAddToMarathon?.let { add -> SheetRow(text(R.string.cinema_marathon_add_to), symbol = R.drawable.ic_route, opens = true, action = add) },
        )
    }

    fun watchlistLine(apart: Boolean = false): SheetRow {
        val listed = record?.watchlisted == true
        return SheetRow(activity.getString(if (listed) R.string.tmdb_watchlist_remove else R.string.tmdb_watchlist_add), apart = apart, stays = true,
            tag = "watchlist", symbol = if (listed) R.drawable.ic_bookmark_fill else R.drawable.ic_bookmark_plus, action = ::toggleWatchlist)
    }

    private fun returnToRecord() {
        page?.let { Sheet.of(activity)?.backTo(it) }
    }

    private fun status(current: ViewingStatus?) {
        fun choose(chosen: ViewingStatus?) {
            if (chosen == current) return returnToRecord()
            edit(::returnToRecord) {
                it.copy(
                    status = chosen,
                    progress = if (chosen == ViewingStatus.WATCHED) 100 else it.progress,
                    watchlisted = when {
                        chosen == ViewingStatus.WANT -> true
                        current == ViewingStatus.WANT && chosen != ViewingStatus.WATCHED -> false
                        else -> it.watchlisted
                    },
                )
            }
        }
        activity.sheet(SheetPage(activity.getString(R.string.personal_status), currentTitle().title) {
            ViewingStatus.entries.map { status ->
                SheetRow(activity.getString(status.label), symbol = status.symbol, checked = status == current, stays = true) { choose(status) }
            } + SheetRow(activity.getString(R.string.personal_no_status), symbol = R.drawable.ic_circle_dashed, checked = current == null,
                stays = true, apart = true) { choose(null) }
        })
    }

    /** Left and right move the number, one tenth at a time. */
    private fun rating(current: Double?) {
        fun save(rating: Double?) {
            if (rating == current) returnToRecord()
            else edit(::returnToRecord) { it.rated(rating) }
        }
        lateinit var picker: RatingPicker
        picker = RatingPicker(Cinema(activity), current?.let(Rating::tenths) ?: Rating.START) { save(Rating.of(picker.value)) }
        adjust(R.string.personal_your_rating_title, picker, R.string.personal_rating_clear.takeIf { current != null }, R.string.personal_rating_hint) { save(null) }
    }

    private fun progress(current: Int?) {
        lateinit var bar: ProgressPicker
        bar = ProgressPicker(Cinema(activity), current ?: 0) { edit(::returnToRecord) { it.copy(progress = bar.value) } }
        adjust(R.string.personal_progress, bar, R.string.personal_progress_clear.takeIf { current != null }) {
            edit(::returnToRecord) { it.copy(progress = null) }
        }
    }

    /** Seasons first and then their episodes. With a single season, its episodes are already here. */
    private fun seriesProgress() {
        scope.launch {
            val from = Sheet.of(activity)?.page
            val key = currentTitle().key
            val seasons = series.seasons(key)
            // The viewer may have gone back while the catalog was answering.
            if (activity.isDestroyed || Sheet.of(activity)?.page !== from) return@launch
            if (seasons.isEmpty()) return@launch toast(R.string.series_unavailable)
            seasons.singleOrNull()?.let { return@launch chooseEpisode(it.number, root = true) }
            activity.sheet(SheetPage(activity.getString(R.string.series_seen_title), currentTitle().title) {
                val mark = series.read(record)
                seasons.map { season ->
                    SheetRow(activity.getString(R.string.catalog_season_number, season.number), opens = true, tag = season.number,
                        symbol = if (mark != null && season.number < mark.season) R.drawable.ic_check_check else R.drawable.ic_clapperboard,
                        value = if (mark?.season == season.number) activity.getString(R.string.cinema_episode_compact, mark.season, mark.episode)
                            else activity.resources.getQuantityString(R.plurals.cinema_episode_count, season.episodes, season.episodes),
                    ) { scope.launch { chooseEpisode(season.number, root = false) } }
                } + clearLine()
            })
        }
    }

    private suspend fun chooseEpisode(season: Int, root: Boolean) {
        val from = Sheet.of(activity)?.page
        val episodes = series.episodes(currentTitle().key, season)
        if (activity.isDestroyed || Sheet.of(activity)?.page !== from) return
        if (episodes.isNullOrEmpty()) return toast(if (episodes == null) R.string.series_unavailable else R.string.series_not_aired)
        activity.sheet(SheetPage(activity.getString(R.string.catalog_season_number, season), activity.getString(R.string.series_episode_hint)) {
            val mark = series.read(record)
            episodes.map { episode ->
                SheetRow(activity.getString(R.string.catalog_episode_label, episode.number,
                    episode.name ?: activity.getString(R.string.catalog_episode_number, episode.number)), episode.airDate?.display(),
                    symbol = if (mark?.covers(season, episode.number) == true) R.drawable.ic_circle_check else R.drawable.ic_circle_dashed,
                    checked = mark?.season == season && mark.episode == episode.number, stays = true, tag = episode.number,
                ) { stopAt(season, episode.number) }
            } + if (root) clearLine() else emptyList()
        })
    }

    private fun clearLine() = listOfNotNull(SheetRow(activity.getString(R.string.personal_progress_clear), symbol = R.drawable.ic_eraser,
        apart = true, stays = true) {
        series.write(currentTitle().key, null)
        edit(::returnToRecord) { it.copy(progress = null) }
    }.takeIf { record?.progress != null })

    private var onSeen: ((Int, Int) -> Unit)? = null

    /** Only the choice of the last episode seen, for whoever asks about it from another page. The sheet closes with the answer. */
    fun chooseLastSeen(seen: (season: Int, episode: Int) -> Unit) {
        scope.launch {
            if (!load()) return@launch
            onSeen = seen
            seriesProgress()
        }
    }

    /** Marks everything up to this episode as seen. A series that had not been started yet is now being watched. */
    fun stopAt(season: Int, episode: Int) {
        val key = currentTitle().key
        scope.launch {
            val mark = series.mark(key, season, episode) ?: return@launch toast(R.string.series_unavailable)
            series.write(key, mark)
            edit({
                val asked = onSeen
                if (asked == null) returnToRecord() else {
                    Sheet.of(activity)?.dismiss()
                    asked(season, episode)
                }
            }) {
                it.copy(progress = mark.percent, status = if (it.status == null || it.status == ViewingStatus.WANT) ViewingStatus.WATCHING else it.status)
            }
        }
    }

    private fun adjust(title: Int, control: View, clear: Int?, hint: Int = R.string.sheet_sideways_hint, onClear: () -> Unit) {
        activity.sheet(SheetPage(activity.getString(title), activity.getString(hint)) {
            listOfNotNull(SheetRow(activity.getString(title), control = control),
                clear?.let { SheetRow(activity.getString(it), symbol = R.drawable.ic_eraser, stays = true, action = onClear) })
        })
    }

    private fun note(current: String) {
        val input = EditText(activity).apply {
            setHint(R.string.personal_note)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setLines(3)
            filters = arrayOf(InputFilter.LengthFilter(PersonalFiles.NOTE_LIMIT))
            setText(current)
            setSelection(length())
        }
        val content = activity.column().apply {
            addView(input)
        }
        val dialog = glassDialog(activity).setTitle(R.string.personal_note).setView(content)
            .setPositiveButton(R.string.save) { _, _ ->
                val text = input.text.toString().trim()
                edit { it.copy(note = text) }
            }
            .setNegativeButton(android.R.string.cancel, null).create()
        input.requestFocus()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialog.show()
    }

    private fun logViewing() {
        activity.pickViewingDate(null, R.string.personal_log, currentTitle().title, keepOpen = true) { day ->
            val id = PersonalStore.newSessionId()
            save(::returnToRecord) { title -> store.logViewing(title, day, id) }
        }
    }

    fun toggleWatchlist() = edit {
        it.copy(watchlisted = !it.watchlisted,
            status = it.status.takeUnless { status -> it.watchlisted && status == ViewingStatus.WANT })
    }

    private fun edit(saved: () -> Unit = {}, change: (PersonalRecord) -> PersonalRecord) = save(saved) { store.edit(it, change) }

    private fun save(saved: () -> Unit = {}, action: (CatalogTitle) -> Unit) {
        if (saving) return
        saving = true
        loading?.cancel()
        val title = currentTitle()
        scope.launch {
            try {
                summary = withContext(Dispatchers.IO) {
                    action(title)
                    store.summary(title.key)
                }
                showSummary(summary)
                // An open sheet already shows the new value.
                val sheet = Sheet.of(activity)
                if (sheet == null) toast(R.string.personal_saved) else {
                    saved()
                    sheet.refresh()
                }
            } catch (_: SQLiteException) {
                toast(R.string.personal_save_error)
            } finally {
                saving = false
            }
        }
    }

    private fun toast(message: Int) = Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
}

internal val ViewingStatus.symbol: Int get() = when (this) {
    ViewingStatus.WANT -> R.drawable.ic_bookmark
    ViewingStatus.WATCHING -> R.drawable.ic_play
    ViewingStatus.WATCHED -> R.drawable.ic_check_check
    ViewingStatus.ABANDONED -> R.drawable.ic_circle_x
    ViewingStatus.PAUSED -> R.drawable.ic_pause
}

internal fun Context.sessionLabel(count: Int): String = resources.getQuantityString(R.plurals.personal_sessions, count, count)

internal fun LocalDate.display(): String = Dates.full(this)

/**
 * Most sessions are registered on the day itself or on the next one, so both are one press away. An existing
 * date, in [current], opens on the wheel. With [keepOpen], whoever asked decides where the sheet goes next.
 */
internal fun Activity.pickViewingDate(current: LocalDate?, title: Int, subject: CharSequence?, keepOpen: Boolean = false, onPicked: (LocalDate) -> Unit) {
    fun picked(date: LocalDate) {
        if (!keepOpen) Sheet.of(this)?.dismiss()
        onPicked(date)
    }
    fun wheel(date: LocalDate) {
        lateinit var wheel: DateWheel
        wheel = DateWheel(Cinema(this), date) { picked(wheel.value) }
        sheet(SheetPage(getString(title), subject, footnote = getString(R.string.sheet_wheel_hint)) {
            listOf(SheetRow(getString(title), control = wheel))
        })
    }
    if (current != null) return wheel(current)
    val today = LocalDate.now()
    fun line(label: Int, symbol: Int, date: LocalDate) =
        SheetRow(getString(label), symbol = symbol, value = Dates.near(date), stays = true) { picked(date) }
    sheet(SheetPage(getString(title), subject) {
        listOf(
            line(R.string.personal_date_today, R.drawable.ic_calendar_check, today),
            line(R.string.personal_date_yesterday, R.drawable.ic_calendar_days, today.minusDays(1)),
            SheetRow(getString(R.string.personal_date_other), symbol = R.drawable.ic_calendar_days, opens = true, apart = true) { wheel(today.minusDays(2)) },
        )
    })
}

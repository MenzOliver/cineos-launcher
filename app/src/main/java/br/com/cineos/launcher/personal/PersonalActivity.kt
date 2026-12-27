package br.com.cineos.launcher.personal

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteException
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import br.com.cineos.launcher.Dates
import br.com.cineos.launcher.R
import br.com.cineos.launcher.catalog.CatalogTitle
import br.com.cineos.launcher.catalog.MediaKey
import br.com.cineos.launcher.catalog.MediaKind
import br.com.cineos.launcher.catalog.RecommendationsActivity
import br.com.cineos.launcher.catalog.TitleActions
import br.com.cineos.launcher.catalog.TitleActivity
import br.com.cineos.launcher.catalog.TmdbRepository
import br.com.cineos.launcher.catalog.TmdbRepository.ArtSize
import br.com.cineos.launcher.catalog.TonightActivity
import br.com.cineos.launcher.marathon.MarathonItem
import br.com.cineos.launcher.marathon.MarathonStore
import br.com.cineos.launcher.ui.CardModel
import br.com.cineos.launcher.ui.CardShape
import br.com.cineos.launcher.ui.Cinema
import br.com.cineos.launcher.ui.CinemaActivity
import br.com.cineos.launcher.ui.CinemaTab
import br.com.cineos.launcher.ui.ControlRow
import br.com.cineos.launcher.ui.Gap
import br.com.cineos.launcher.ui.Shelf
import br.com.cineos.launcher.ui.Stage
import br.com.cineos.launcher.ui.veil
import br.com.cineos.launcher.ui.glassDialog
import br.com.cineos.launcher.ui.Sheet
import br.com.cineos.launcher.ui.SheetPage
import br.com.cineos.launcher.ui.SheetRow
import br.com.cineos.launcher.ui.posterOf
import br.com.cineos.launcher.ui.sheet
import br.com.cineos.launcher.ui.Billboard
import br.com.cineos.launcher.ui.Hero
import br.com.cineos.launcher.ui.Spotlight
import br.com.cineos.launcher.ui.TabStrip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.IOException
import java.time.LocalDate
import java.time.YearMonth
import br.com.cineos.launcher.apps.OrderedPage
import br.com.cineos.launcher.apps.PageOrder
import br.com.cineos.launcher.apps.PagePart
import android.view.Gravity

/**
 * The personal shelf. Each list is a tab, and passing over it already brings its titles. The one in focus takes the top
 * of the page, as in the rest of the launcher. Going down puts the wall of posters in front of the picture.
 */
class PersonalActivity : CinemaActivity() {
    private val scope = MainScope()
    private val store by lazy { PersonalStore.get(this) }
    private val repository by lazy { TmdbRepository.get(this) }
    private val tv by lazy { Cinema(this) }
    private val menu by lazy { TitleActions(this, scope) { refresh() } }
    private lateinit var stage: Stage
    private lateinit var navigation: ControlRow
    private lateinit var tabRow: ControlRow
    private lateinit var tabs: TabStrip
    private lateinit var tabBar: FrameLayout
    private lateinit var board: Billboard
    private lateinit var spotlight: Spotlight
    private lateinit var empty: LinearLayout
    private var order = emptyList<PagePart>()
    private val selected = mutableMapOf<Section, String>()
    private var section = Section.WATCHLIST
    private var snapshot: PersonalSnapshot? = null
    private var suggestions = emptyList<CatalogTitle>()
    private var protected = emptySet<MediaKey>()
    private var refreshJob: Job? = null
    private var suggestionJob: Job? = null
    private var operation: Job? = null
    private var restoreCard = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        order = PageOrder(this).read(OrderedPage.LIBRARY)
        section = Section.entries.firstOrNull { it.name == savedInstanceState?.getString("section") } ?: Section.of(order.first())
        for (tab in Section.entries) savedInstanceState?.getString(tab.name)?.let { selected[tab] = it }
        restoreCard = savedInstanceState?.getBoolean("rowFocus") == true
        createStage()
        if (savedInstanceState == null) stage.slideIn(CinemaTab.side(intent))
        if (savedInstanceState == null && intent.getBooleanExtra(OPEN_FILES, false)) filesMenu()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        stage.focus(navigation)
        stage.slideIn(CinemaTab.side(intent))
        if (intent.getBooleanExtra(OPEN_FILES, false)) filesMenu()
    }

    override fun onStart() {
        super.onStart()
        val chosen = PageOrder(this).read(OrderedPage.LIBRARY)
        if (chosen != order) {
            order = chosen
            showTabs()
        }
        stage.awake = true
        present()
    }

    override fun onStop() {
        stage.awake = false
        spotlight.forget()
        stage.scene.release()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    internal override fun onLibraryChanged() = refresh()

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("section", section.name)
        outState.putBoolean("rowFocus", stage.inDeck)
        selected.forEach { (tab, key) -> outState.putString(tab.name, key) }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        when {
            stage.inDeck -> stage.focus(tabRow)
            stage.back(navigation) -> Unit
            else -> CinemaTab.HOME.open(this)
        }
    }

    private fun createStage() {
        stage = Stage(tv).apply {
            rest = tv.px(Hero.REST)
            line = tv.px(Gap.SECTION)
            firstRowRests = true
        }
        board = Billboard(tv, lines = 2, reach = 64)
        spotlight = Spotlight(tv, stage.scene, board, scope)
        stage.overlay(board, FrameLayout.LayoutParams(tv.px(Billboard.WIDTH), tv.px(BOARD_BOTTOM - Hero.TOP)).apply {
            leftMargin = tv.safe
            topMargin = tv.px(Hero.TOP)
        })
        tabs = TabStrip(tv, SECTION_REST) { key, pressed ->
            if (key != section) open(key as Section)
            if (pressed) stage.enterPage()
        }
        val suggested = tv.heroAction(R.string.for_you, R.drawable.ic_sparkles) { startActivity(Intent(this, RecommendationsActivity::class.java)) }
        val tonight = tool(R.drawable.ic_clock, R.string.tonight, R.string.tonight_intro, TonightActivity::class.java)
        val numbers = tool(R.drawable.ic_chart_column, R.string.statistics, R.string.statistics_intro, StatisticsActivity::class.java)
        val tools = tv.row().apply {
            // As tall as the button beside them.
            for (button in listOf(tonight, numbers)) addView(button, LinearLayout.LayoutParams(tv.px(36), tv.px(36)).apply {
                if (childCount > 0) marginStart = tv.px(Gap.TEXT)
            })
            tv.append(this, suggested, Gap.TEXT)
        }
        tabBar = FrameLayout(this).apply {
            clipChildren = false
            // The label of the first tab, not its container, sits on the left edge of the page.
            addView(tabs, FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.CENTER_VERTICAL).apply { leftMargin = tv.safe - tv.tuck })
            addView(tools, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL).apply { rightMargin = tv.safe - tv.tuck })
        }
        stage.overlay(tabBar, FrameLayout.LayoutParams(-1, -2).apply { topMargin = tv.px(BOARD_BOTTOM + Gap.BLOCK) })
        empty = tv.column().apply { setPadding(tv.safe, 0, tv.safe, tv.px(Gap.TEXT)) }
        navigation = stage.navigation(CinemaTab.LIBRARY, { tab, pressed ->
            if (tab == CinemaTab.LIBRARY) stage.enterPage() else tab.open(this, CinemaTab.LIBRARY, pressed)
        }, ::showControlCenter)
        tabRow = ControlRow(tabBar, preferred = { tabs.find(section).takeIf { !tabBar.hasFocus() } }) { tabs.items + tonight + numbers + suggested }
        stage.header = listOf(navigation, tabRow)
        stage.onTravel = { progress ->
            val away = (1f - progress * 2f).coerceIn(0f, 1f)
            board.presence = away
            listOf(tabBar, navigation.area).forEach { it.veil(away) }
            listOf(board, tabBar).forEach { it.translationY = -tv.px(40) * progress }
            stage.scene.depth = progress
        }
        stage.onZone = { zone -> if (zone !is Shelf) present() }
        showTabs()
        setContentView(stage)
        stage.focus(navigation)
    }

    /** There is no room for more words beside the tabs, so the top of the page says what the drawing stands for. */
    private fun tool(icon: Int, label: Int, text: Int, page: Class<*>) =
        tv.iconButton(icon, label, resting = true) { startActivity(Intent(this, page)) }.apply {
            setOnFocusChangeListener { _, focused -> if (focused) spotlight.say(getString(label), getString(text)) else present() }
        }

    private fun showTabs() = tabs.submit(order.map(Section::of).map { TabStrip.Tab(it, getString(it.label)) }, section)

    private fun open(next: Section) {
        val side = tabs.items.run { indexOfFirst { it.tag == next }.compareTo(indexOfFirst { it.tag == section }) }
        section = next
        render()
        stage.slideIn(side, still = tabBar)
    }

    /** What the top of the page says: the title in focus, or the list while the focus is above the cards. */
    private fun present() {
        val card = (stage.zoneInFocus() as? Shelf)?.selected()
        if (card != null) return introduce(card)
        val data = snapshot ?: return spotlight.say(getString(section.label), null)
        val rows = rowsFor(data)
        val titles = rows.map { it.record.title }.distinctBy { it.key }
        val names = titles.take(NAMES).joinToString(", ") { it.title }
        val rest = titles.size - NAMES
        val facts = listOfNotNull(
            if (section == Section.HISTORY) sessionLabel(rows.size).takeIf { rows.isNotEmpty() }
            else resources.getQuantityString(R.plurals.marathon_titles, rows.size, rows.size).takeIf { rows.isNotEmpty() },
            data.sessions.count { it.date.year == LocalDate.now().year }
                .takeIf { it > 0 && (section == Section.WATCHED || section == Section.HISTORY && it < rows.size) }
                ?.let { resources.getQuantityString(R.plurals.library_sessions_year, it, it) },
        ).joinToString("    ")
        spotlight.say(getString(section.label), when {
            rows.isEmpty() -> getString(section.emptyMessage)
            rest > 0 -> resources.getQuantityString(R.plurals.library_and_more, rest, names, rest)
            else -> names
        }, facts, titles.firstOrNull { it.backdrop != null } ?: titles.firstOrNull())
    }

    private fun introduce(card: CardModel, art: () -> Bitmap? = { null }) {
        when (val source = card.source) {
            is Row -> spotlight.show(source.record.title, mine(source), source.session?.episode?.let {
                getString(R.string.cinema_episode_compact, it.season, it.episode)
            }, thumbnail = art)
            is CatalogTitle -> spotlight.show(source, thumbnail = art)
        }
    }

    /** What is known about the title that a catalog would not know. */
    private fun mine(row: Row): String? {
        val record = row.record
        val last = row.session?.date ?: snapshot?.sessions.orEmpty().filter { it.key == record.key }.maxOfOrNull { it.date }
        return listOfNotNull(
            record.tmdbRating?.let { getString(R.string.personal_your_rating, ratingLabel(it)) },
            progressLabel(record).takeIf { record.progress in 1..99 },
            last?.let { getString(R.string.personal_viewed_on, it.display()) },
        ).joinToString("    ").ifEmpty { null }
    }

    private fun refresh() {
        refreshJob?.cancel()
        refreshJob = scope.launch {
            try {
                val (result, hidden) = withContext(Dispatchers.IO) { store.snapshot() to protectedTitles() }
                if (snapshot != result || hidden != protected) {
                    snapshot = result
                    protected = hidden
                    render()
                }
            } catch (_: SQLiteException) {
                if (snapshot == null) {
                    stage.clearDeck()
                    message(getString(R.string.personal_read_error), R.string.retry) { refresh() }
                } else toast(R.string.personal_read_error)
            }
        }
    }

    /** Titles that a marathon keeps as a surprise never show up as suggestions. */
    private fun protectedTitles(): Set<MediaKey> = try {
        MarathonStore(this).all().flatMap { saga -> saga.items.filter(saga::hides) }.mapTo(hashSetOf()) { it.title.key }
    } catch (_: JSONException) {
        emptySet()
    }

    private fun render() {
        val data = snapshot ?: return
        val inDeck = restoreCard || stage.inDeck
        restoreCard = false
        tabs.select(section)
        val rows = rowsFor(data)
        val before = cardKeys()
        if (inDeck) stage.focus(tabRow)
        stage.clearDeck()
        if (rows.isEmpty()) message(null, R.string.library_browse) { CinemaTab.MOVIES.open(this) }
        else if (section == Section.HISTORY) diary(rows)
        else wall(rows, if (section == Section.ACTIVE) CardShape.WIDE else CardShape.SHELF)
        if (rows.size <= SHORT_LIST) suggest(data)
        if (inDeck) selected[section]?.let { key ->
            // When the title has left the page, the focus goes to its neighbour.
            val after = cardKeys().toSet()
            val place = before.indexOf(key)
            (key.takeIf { it in after } ?: before.drop(place + 1).firstOrNull { it in after }
                ?: before.take(place.coerceAtLeast(0)).lastOrNull { it in after })?.let(::select)
        }
        if (!stage.inDeck) present()
    }

    private fun select(key: String): Boolean {
        val shelf = shelves().firstOrNull { shelf -> shelf.items.any { it.key == key } } ?: return false
        if (!shelf.select(key)) return false
        stage.arrived(shelf)
        return true
    }

    private fun cardKeys() = shelves().flatMap { shelf -> shelf.items.map { it.key } }
    private fun shelves() = (0 until stage.deck.childCount).map(stage.deck::getChildAt).filterIsInstance<Shelf>()

    private fun wall(rows: List<Row>, shape: CardShape) {
        val columns = if (shape == CardShape.WIDE) 4 else 7
        rows.chunked(columns).forEachIndexed { index, chunk ->
            shelf(shape, null, chunk.map { card(it, shape) }, top = if (index == 0) 0 else Gap.ROW, grid = true)
        }
    }

    /** Each month is a shelf of its own, with the day under every picture. */
    private fun diary(rows: List<Row>) {
        val today = YearMonth.now()
        rows.groupBy { YearMonth.from(checkNotNull(it.session).date) }.entries.forEachIndexed { index, (time, sessions) ->
            val name = Dates.capital(Dates.month(time.month)) + if (time.year == today.year) "" else " ${time.year}"
            shelf(CardShape.STILL, name, sessions.map { card(it, CardShape.STILL) }, top = if (index == 0) 0 else Gap.SECTION)
        }
    }

    private fun shelf(shape: CardShape, heading: String?, cards: List<CardModel>, top: Int, grid: Boolean = false) {
        val shelf = Shelf(tv, scope, shape, heading, grid = grid)
        shelf.onSelect = { model, card ->
            selected[section] = model.key
            introduce(model) { card.bitmap }
        }
        stage.add(shelf, top = top)
        shelf.submit(cards)
    }

    private fun card(row: Row, shape: CardShape): CardModel {
        val item = row.record
        val day = row.session?.date
        val detail = when {
            day != null -> Dates.weekday(day) +
                (row.session.episode?.let { "   " + getString(R.string.cinema_episode_compact, it.season, it.episode) }.orEmpty())
            section == Section.ALL || section == Section.ACTIVE -> item.status?.let { getString(it.label) } ?: item.title.year
            else -> item.title.year
        }
        return CardModel(
            key = row.id, title = item.title.title, detail = detail, source = row,
            badge = item.tmdbRating?.let(::ratingBadge),
            progress = item.progress.takeIf { row.session == null && it in 1..99 },
            art = {
                if (shape == CardShape.WIDE || shape == CardShape.STILL) repository.artwork(backdrop(item.title), ArtSize.STILL) ?: repository.artwork(item.title.poster, ArtSize.POSTER)
                else repository.artwork(item.title.poster, ArtSize.POSTER)
            },
            options = { menu.open(item.title) },
        ) { openRow(row) }
    }

    private suspend fun backdrop(title: CatalogTitle) =
        title.backdrop ?: repository.cachedBackdrop(title.key) ?: repository.details(title.key).value?.backdrop

    private fun message(text: String?, label: Int, action: () -> Unit) {
        empty.removeAllViews()
        text?.let { tv.add(empty, tv.text(it, 18, 500).apply { setLineSpacing(tv.px(Gap.LINE).toFloat(), 1f); maxWidth = tv.px(560) }) }
        val row = tv.row().apply { addView(tv.button(label) { action() }) }
        tv.add(empty, row, if (text == null) 0 else Gap.BLOCK)
        stage.add(empty, ControlRow(row) { listOf(row.getChildAt(0)) }, top = 0)
    }

    /** A short list never leaves the wall empty: below it come titles close to what was watched. */
    private fun suggest(data: PersonalSnapshot) {
        val owned = data.records.mapTo(hashSetOf()) { it.key }
        fun show() {
            val items = suggestions.filter { it.key !in owned && it.key !in protected }.take(20)
            if (items.isEmpty()) return
            shelf(CardShape.POSTER, getString(R.string.library_suggestions), items.map { title ->
                CardModel("suggestion/${title.key.kind.path}/${title.key.id}", title.title, source = title,
                    art = { repository.artwork(title.poster, ArtSize.POSTER) }, options = { menu.open(title) },
                ) { startActivity(TitleActivity.open(this, title)) }
            }, top = Gap.SECTION)
        }
        if (suggestions.isNotEmpty()) return show()
        if (suggestionJob?.isActive == true) return
        suggestionJob = scope.launch {
            val seed = data.records.filter { it.key.kind == MediaKind.MOVIE }.maxByOrNull { (it.tmdbRating ?: 0.0) * 10 + if (it.favorite) 5 else 0 }
            suggestions = seed?.let { repository.recommendations(it.key).value }.orEmpty().ifEmpty { repository.trending() }
            val current = snapshot ?: return@launch
            val count = rowsFor(current).size
            if (count <= SHORT_LIST && shelves().none { shelf -> shelf.items.any { it.key.startsWith("suggestion/") } }) show()
        }
    }

    private fun rowsFor(data: PersonalSnapshot): List<Row> {
        if (section == Section.HISTORY) {
            val titles = data.records.associateBy(PersonalRecord::key)
            return data.sessions.sortedByDescending { it.date }.mapNotNull { session -> titles[session.key]?.let { Row(it, session) } }
        }
        val viewed = data.sessions.filter { it.episode == null }.mapTo(hashSetOf()) { it.key }
        return data.records.filter { record ->
            when (section) {
                Section.WATCHLIST -> record.watchlisted
                Section.ACTIVE -> record.status == ViewingStatus.WATCHING || record.status == ViewingStatus.PAUSED
                Section.WATCHED -> record.status == ViewingStatus.WATCHED || record.key in viewed
                Section.FAVORITES -> record.favorite
                Section.ALL -> true
                Section.HISTORY -> false
            }
        }.sortedByDescending { it.updatedAt }.map { Row(it) }
    }

    private fun openRow(row: Row) {
        val session = row.session
        if (session == null) {
            startActivity(TitleActivity.open(this, row.record.title))
            return
        }
        val title = row.record.title
        sheet(SheetPage(rowTitle(row), getString(R.string.personal_viewed_on, session.date.display()), posterOf(title, repository)) {
            listOf(
                SheetRow(getString(R.string.personal_open_title), symbol = R.drawable.ic_info) {
                    startActivity(session.episode?.let {
                        TitleActivity.openMarathonItem(this, MarathonItem(title, it.season, it.episode, it.name))
                    } ?: TitleActivity.open(this, title))
                },
                SheetRow(getString(R.string.personal_change_date), symbol = R.drawable.ic_calendar_days, opens = true) {
                    pickViewingDate(session.date, R.string.personal_change_date, rowTitle(row)) { date ->
                        perform({ store.changeDate(session, date) }, R.string.personal_save_error) { refresh() }
                    }
                },
                SheetRow(getString(R.string.personal_remove_session), symbol = R.drawable.ic_trash_2, apart = true, opens = true) {
                    glassDialog(this).setTitle(R.string.personal_remove_session)
                        .setMessage(getString(R.string.personal_remove_session_message, session.date.display()))
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.personal_remove_session) { _, _ ->
                            Sheet.of(this)?.dismiss()
                            perform({ store.removeSession(session) }, R.string.personal_save_error) { refresh() }
                        }.show()
                },
            )
        })
    }

    private fun rowTitle(row: Row): String = row.session?.episode?.let { episode ->
        getString(R.string.cinema_marathon_episode, row.record.title.title, episode.season, episode.episode)
    } ?: row.record.title.title

    private fun filesMenu() {
        if (operation?.isActive == true) return
        sheet(SheetPage(getString(R.string.personal_files), getString(R.string.settings_files_text)) {
            FileAction.entries.map { action -> SheetRow(getString(action.label), symbol = action.symbol) { selectFile(action) } }
        })
    }

    @Suppress("DEPRECATION")
    private fun selectFile(action: FileAction) {
        val intent = if (action == FileAction.IMPORT_BACKUP) {
            Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES,
                arrayOf("application/json", "text/plain", "application/octet-stream"))
        } else {
            val csv = action == FileAction.EXPORT_CSV
            Intent(Intent.ACTION_CREATE_DOCUMENT).setType(if (csv) "text/csv" else "application/json")
                .putExtra(Intent.EXTRA_TITLE, if (csv) "cineos-registros.csv" else "cineos-backup.json")
        }
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        try {
            startActivityForResult(intent, action.code)
        } catch (_: ActivityNotFoundException) {
            toast(R.string.personal_file_picker_error)
        } catch (_: SecurityException) {
            toast(R.string.personal_file_picker_error)
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val action = FileAction.entries.firstOrNull { it.code == requestCode } ?: return
        val uri = data?.data ?: return
        when (action) {
            FileAction.IMPORT_BACKUP -> previewBackup(uri)
            FileAction.EXPORT_BACKUP -> export { PersonalFiles.writeBackup(contentResolver, uri, store.backup()) }
            FileAction.EXPORT_CSV -> export { PersonalFiles.writeCsv(contentResolver, uri, store.snapshot()) }
        }
    }

    private fun previewBackup(uri: Uri) {
        perform({ PersonalFiles.readBackup(contentResolver, uri) }) { backup ->
            glassDialog(this).setTitle(R.string.personal_import_backup)
                .setMessage(getString(R.string.personal_backup_confirm, backup.personal.records.size,
                    backup.personal.sessions.size, backup.marathons.size))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.personal_import_backup) { _, _ ->
                    perform({ store.merge(backup) }) { result ->
                        Toast.makeText(this, getString(R.string.personal_backup_done, result.records, result.sessions, result.marathons),
                            Toast.LENGTH_LONG).show()
                        refresh()
                    }
                }.show()
        }
    }

    private fun export(write: () -> Unit) = perform(write) {
        toast(R.string.personal_file_saved)
    }

    private fun <T> perform(task: () -> T, failure: Int = R.string.personal_file_error, done: (T) -> Unit) {
        if (operation?.isActive == true) return
        if (failure == R.string.personal_file_error) toast(R.string.personal_file_working)
        operation = scope.launch {
            try {
                done(withContext(Dispatchers.IO) { task() })
            } catch (_: PersonalFiles.InvalidBackup) {
                toast(R.string.personal_backup_invalid)
            } catch (_: PersonalFiles.BackupTooLarge) {
                toast(R.string.personal_backup_size)
            } catch (_: IOException) {
                toast(failure)
            } catch (_: SecurityException) {
                toast(failure)
            } catch (_: SQLiteException) {
                toast(failure)
            } catch (_: JSONException) {
                toast(failure)
            }
        }
    }

    private fun toast(message: Int) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private enum class Section(val part: PagePart, val emptyMessage: Int) {
        WATCHLIST(PagePart.WANT, R.string.personal_empty_list),
        ACTIVE(PagePart.ACTIVE, R.string.personal_empty_active),
        WATCHED(PagePart.WATCHED, R.string.personal_empty_history),
        FAVORITES(PagePart.FAVORITES, R.string.personal_empty_favorites),
        HISTORY(PagePart.DIARY, R.string.personal_empty_history),
        ALL(PagePart.ALL, R.string.personal_empty_all);

        val label get() = part.label

        companion object {
            fun of(part: PagePart) = entries.first { it.part == part }
        }
    }

    private enum class FileAction(val code: Int, val label: Int, val symbol: Int) {
        EXPORT_BACKUP(31, R.string.personal_export_backup, R.drawable.ic_archive),
        IMPORT_BACKUP(32, R.string.personal_import_backup, R.drawable.ic_archive_restore),
        EXPORT_CSV(30, R.string.personal_export_csv, R.drawable.ic_table),
    }

    private data class Row(val record: PersonalRecord, val session: ViewingSession? = null) {
        val id: String get() = session?.id ?: "${record.key.kind.path}/${record.key.id}"
    }

    companion object {
        private const val SHORT_LIST = 14
        /** Leaves the names under the first row of posters inside the margin of the screen. */
        private const val BOARD_BOTTOM = 240
        private const val SECTION_REST = 140L
        /** Titles named by a list before it only counts them. */
        private const val NAMES = 3
        private const val OPEN_FILES = "openPersonalFiles"
        internal fun openFiles(context: Context): Intent = Intent(context, PersonalActivity::class.java)
            .putExtra(OPEN_FILES, true).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
    }
}

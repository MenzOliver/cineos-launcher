package br.com.cineos.launcher.catalog

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import br.com.cineos.launcher.Locality
import br.com.cineos.launcher.R
import br.com.cineos.launcher.catalog.TmdbRepository.ArtSize
import br.com.cineos.launcher.personal.PersonalEditor
import br.com.cineos.launcher.streaming.StreamingPicker
import br.com.cineos.launcher.streaming.StreamingTarget
import br.com.cineos.launcher.ui.Billboard
import br.com.cineos.launcher.ui.CardModel
import br.com.cineos.launcher.ui.CardShape
import br.com.cineos.launcher.ui.Cinema
import br.com.cineos.launcher.ui.CinemaActivity
import br.com.cineos.launcher.ui.CinemaTab
import br.com.cineos.launcher.ui.ControlRow
import br.com.cineos.launcher.ui.Hero
import br.com.cineos.launcher.ui.Shelf
import br.com.cineos.launcher.ui.Spotlight
import br.com.cineos.launcher.ui.Stage
import br.com.cineos.launcher.ui.veil
import br.com.cineos.launcher.ui.SheetPage
import br.com.cineos.launcher.ui.SheetRow
import br.com.cineos.launcher.ui.sheet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import br.com.cineos.launcher.apps.PageOrder
import br.com.cineos.launcher.apps.PagePart

/** Films and series share one page. The card in focus speaks through the billboard, so the rows stay clean. */
class CatalogActivity : CinemaActivity() {
    private val scope = MainScope()
    private val repository by lazy { TmdbRepository.get(this) }
    private val tv by lazy { Cinema(this) }
    private val setup by lazy { TmdbSetup(this, scope) }
    private val menu by lazy { TitleActions(this, scope) }
    private val streaming by lazy { StreamingPicker(this, scope) }

    private lateinit var stage: Stage
    private lateinit var board: Billboard
    private lateinit var spotlight: Spotlight
    private lateinit var navigation: ControlRow
    private lateinit var controls: ControlRow
    private lateinit var actions: FrameLayout
    private lateinit var recover: Button
    private lateinit var filter: Button
    private var showingExamples = false
    private var featured: CatalogTitle? = null
    private var genres = emptyList<CatalogGenre>()

    private var kind = MediaKind.MOVIE
    private var genre: CatalogGenre? = null
    private var pageScope: CoroutineScope? = null
    private val waiting = ArrayDeque<suspend () -> List<CatalogRow>>()
    private var order = emptyList<PagePart>()
    private var filling: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        kind = savedInstanceState?.getString("kind")?.let(MediaKind::valueOf) ?: intentKind(intent)
        genre = savedInstanceState?.getInt("genre")?.takeIf { it > 0 }
            ?.let { CatalogGenre(it, genreName(savedInstanceState.getString("genreName").orEmpty())) }
        load()
        if (savedInstanceState == null) {
            stage.slideIn(CinemaTab.side(intent))
            openConfiguration(intent)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (openConfiguration(intent)) return
        val next = intentKind(intent)
        if (next != kind || genre != null) {
            kind = next
            genre = null
            load()
        } else stage.focus(navigation)
        stage.slideIn(CinemaTab.side(intent))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("kind", kind.name)
        outState.putInt("genre", genre?.id ?: 0)
        outState.putString("genreName", genre?.name)
    }

    override fun onStart() {
        super.onStart()
        // The order may have changed in Settings while this page was out of sight.
        if (order != PageOrder(this).read(CatalogRows.page(kind))) load()
        // Someone may have gone from an example to the page that turns the catalog on.
        else if (showingExamples) scope.launch { if (repository.examples(kind).isEmpty()) load() }
        stage.awake = true
        refreshSpotlight()
    }

    override fun onStop() {
        stage.awake = false
        spotlight.forget()
        stage.scene.release()
        super.onStop()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        when {
            stage.back(navigation) -> Unit
            genre != null -> choose(null)
            else -> CinemaTab.HOME.open(this)
        }
    }

    private fun intentKind(intent: Intent) = if (intent.getBooleanExtra("openSeries", false)) MediaKind.SERIES else MediaKind.MOVIE

    private fun choose(next: CatalogGenre?, keepControls: Boolean = false) {
        genre = next
        load(keepControls)
    }

    /** With [keepControls], the focus stays on the genre, where the request came from. */
    private fun load(keepControls: Boolean = false) {
        pageScope?.cancel()
        waiting.clear()
        filling = null
        featured = null
        showingExamples = false
        createStage(keepControls)
        val mode = kind
        val filter = genre
        order = PageOrder(this).read(CatalogRows.page(mode))
        // The page outlives its first requests, because rows and pictures keep arriving while it is open.
        val owner = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
        pageScope = owner
        owner.launch {
            val names = async { repository.genres(mode) }
            val first = repository.page(mode, "", 1, filter?.id)
            val titles = first.value?.titles.orEmpty()
            if (titles.isEmpty()) {
                val examples = if (first.error == CatalogError.NO_TOKEN || first.error == CatalogError.BUILT_IN_REFUSED) repository.examples(mode) else emptyList()
                return@launch if (examples.isEmpty()) showProblem(first.error) else showExamples(owner, examples)
            }
            feature(titles.firstOrNull { it.backdrop != null } ?: titles.first())
            // The answer above is reused, so the row of popular titles costs no second request.
            val rows = CatalogRows(this@CatalogActivity, mode)
            if (filter == null) for (part in order) waiting += { rows.of(part) }
            else waiting += { listOf(rows.popular(filter.id), rows.recent(filter.id), rows.acclaimed(filter.id)) }
            fill(3)
            genres = names.await()
        }
    }

    private fun createStage(keepControls: Boolean) {
        stage = Stage(tv).apply {
            veil = true
            rest = tv.px(Hero.REST)
            line = tv.px(Hero.LINE)
        }
        board = Billboard(tv, lines = 3, shared = 2)
        spotlight = Spotlight(tv, stage.scene, board, scope)
        val active = if (kind == MediaKind.MOVIE) CinemaTab.MOVIES else CinemaTab.SERIES
        stage.overlay(board, FrameLayout.LayoutParams(tv.px(Billboard.WIDTH), tv.px(Hero.BOTTOM - Hero.TOP)).apply {
            leftMargin = tv.safe
            topMargin = tv.px(Hero.TOP)
        })
        actions = FrameLayout(this)
        val title = tv.row().apply {
            addView(tv.heroAction(R.string.cinema_watch, R.drawable.ic_play) {
                featured?.let { streaming.open(StreamingTarget(it)) }
            })
            tv.append(this, tv.heroAction(R.string.cinema_detail, R.drawable.ic_info) {
                featured?.let { startActivity(TitleActivity.open(this@CatalogActivity, it)) }
            })
            tv.append(this, tv.heroAction(R.string.cinema_hero_record, R.drawable.ic_clipboard_list, accessibilityLabel = R.string.personal_record) {
                featured?.let { PersonalEditor(this@CatalogActivity, scope, { it }) {}.open() }
            })
            visibility = View.INVISIBLE
        }
        recover = tv.button(R.string.retry) {}.apply { visibility = View.GONE }
        filter = tv.button(genre?.let { tv.string(R.string.cinema_genre_value, it.name) } ?: tv.string(R.string.cinema_genre_all)) { chooseGenre() }.apply { tv.icon(this, R.drawable.ic_shapes) }
        actions.addView(title, FrameLayout.LayoutParams(-2, -2, Gravity.START))
        actions.addView(recover, FrameLayout.LayoutParams(-2, -2, Gravity.START))
        actions.addView(filter, FrameLayout.LayoutParams(-2, -2, Gravity.END))
        stage.overlay(actions, FrameLayout.LayoutParams(-1, -2).apply {
            leftMargin = tv.safe
            rightMargin = tv.safe
            topMargin = tv.px(Hero.ACTIONS)
        })
        navigation = stage.navigation(active, ::navigate, ::showControlCenter)
        controls = ControlRow(actions) { (0 until title.childCount).map(title::getChildAt) + recover + filter }
        stage.header = listOf(navigation, controls)
        stage.onTravel = { progress ->
            actions.veil((1f - progress * 1.6f).coerceIn(0f, 1f))
            board.translationY = tv.px(Hero.DROP) * progress
        }
        stage.onZone = { zone ->
            if (zone !is Shelf) refreshSpotlight()
            else if (stage.deck.indexOfChild(zone) >= stage.deck.childCount - 2) fill(2, afterMoving = true)
        }
        setContentView(stage)
        if (keepControls && controls.take(filter)) stage.arrived(controls) else stage.focus(navigation)
        spotlight.say(genre?.name ?: tv.string(active.label), tv.string(R.string.catalog_loading))
    }

    private fun navigate(tab: CinemaTab, pressed: Boolean) {
        val next = when (tab) {
            CinemaTab.MOVIES -> MediaKind.MOVIE
            CinemaTab.SERIES -> MediaKind.SERIES
            else -> return tab.open(this, if (kind == MediaKind.MOVIE) CinemaTab.MOVIES else CinemaTab.SERIES, pressed)
        }
        if (next == kind && genre == null) return stage.enterPage()
        val side = next.compareTo(kind)
        kind = next
        choose(null)
        stage.slideIn(side)
    }

    private fun feature(title: CatalogTitle) {
        featured = title
        actions.getChildAt(0).visibility = View.VISIBLE
        if (!stage.inDeck) spotlight.show(title, genre?.name, wait = false)
    }

    private fun refreshSpotlight() {
        val shelf = stage.zoneInFocus() as? Shelf
        val source = shelf?.selected()?.source as? CatalogTitle ?: featured ?: return
        spotlight.show(source, if (shelf == null) genre?.name else null, wait = false)
    }

    private fun showProblem(error: CatalogError?) {
        val needsToken = error in listOf(CatalogError.NO_TOKEN, CatalogError.INVALID_TOKEN, CatalogError.BUILT_IN_REFUSED)
        spotlight.say(genre?.name ?: tv.string(if (kind == MediaKind.MOVIE) R.string.catalog_movies else R.string.catalog_series),
            tv.string(error?.message() ?: R.string.catalog_empty))
        recover.visibility = View.VISIBLE
        recover.setText(when {
            needsToken -> R.string.tmdb_configure
            error == null && genre != null -> R.string.cinema_genre_clear
            else -> R.string.retry
        })
        recover.setOnClickListener {
            when {
                needsToken -> setup.configure { load(keepControls = true) }
                error == null && genre != null -> choose(null, keepControls = true)
                else -> load(keepControls = true)
            }
        }
        // Whoever pressed the button gets it back when the attempt fails again.
        if (stage.zoneInFocus() === controls) controls.take(recover)
    }

    /** The page as it will be, with invented titles and the way to the real ones. */
    private suspend fun showExamples(owner: CoroutineScope, titles: List<CatalogTitle>) {
        showingExamples = true
        featured = titles.first()
        refreshSpotlight()
        recover.visibility = View.VISIBLE
        recover.setText(R.string.example_connect)
        tv.icon(recover, R.drawable.ic_key_round)
        recover.setOnClickListener { setup.guide() }
        if (stage.zoneInFocus() === controls) controls.take(recover)
        filter.visibility = View.GONE
        show(owner, CatalogRows(this, kind).popular(null), CatalogPage(titles, 1))
        show(owner, CatalogRow(tv.string(R.string.cinema_top_ten), CardShape.POSTER, numbered = true, pages = false) { CatalogResult(null) },
            CatalogPage(titles.sortedByDescending { it.score }, 1))
    }

    private fun chooseGenre() {
        val options = listOf(null) + genres.map { it.copy(name = genreName(it.name)) }
            .sortedWith(compareBy(Locality.collator()) { it.name })
        if (options.size == 1) return
        sheet(SheetPage(tv.string(R.string.cinema_genres), tv.string(if (kind == MediaKind.MOVIE) R.string.catalog_movies else R.string.catalog_series)) {
            options.map { option ->
                SheetRow(option?.name ?: tv.string(R.string.personal_all), symbol = option?.let { genreSymbol(it.name) } ?: R.drawable.ic_shapes,
                    checked = option?.id == genre?.id) { if (option?.id != genre?.id) choose(option, keepControls = true) }
            }
        })
    }

    /** Loads the next rows in order. The page grows downwards and never moves what is on screen. */
    private fun fill(count: Int, afterMoving: Boolean = false) {
        val owner = pageScope ?: return
        if (filling?.isActive == true) return
        filling = owner.launch {
            if (afterMoving) delay(450)
            var added = 0
            while (added < count && waiting.isNotEmpty()) {
                val rows = waiting.removeFirst()()
                // A part with several rows, such as the genres, goes back to the front of the line one row at a time.
                rows.drop(1).asReversed().forEach { waiting.addFirst { listOf(it) } }
                val row = rows.firstOrNull() ?: continue
                val data = row.fetch(1).value ?: continue
                if (data.titles.isEmpty()) continue
                show(owner, row, data)
                added++
            }
        }
    }

    private suspend fun show(owner: CoroutineScope, row: CatalogRow, first: CatalogPage) {
        val shelf = Shelf(tv, owner, row.shape, row.heading, numbered = row.numbered)
        val keys = hashSetOf<MediaKey>()
        val cards = mutableListOf<CardModel>()
        var next = 2
        var total = first.totalPages
        var loading = false
        fun append(titles: List<CatalogTitle>) {
            titles.filter { keys.add(it.key) }.forEach { title ->
                cards += card(title, row.shape, if (row.numbered) "${cards.size + 1}" else null)
            }
            shelf.submit(cards.toList())
        }
        shelf.onSelect = { model, card -> spotlight.show(model.source as CatalogTitle) { card.bitmap } }
        if (row.pages) shelf.onNearEnd = {
            if (!loading && next <= total && cards.size < MAX_CARDS) {
                loading = true
                owner.launch {
                    val loaded = row.fetch(next).value
                    loading = false
                    if (loaded != null) {
                        next++
                        total = loaded.totalPages
                        append(loaded.titles)
                    }
                }
            }
        }
        stage.add(shelf)
        // A new row builds a dozen cards. Spread over a few frames, it does not interrupt what is moving.
        for (some in first.titles.take(FIRST_CARDS).chunked(2)) {
            append(some)
            awaitFrame()
        }
        append(first.titles.drop(FIRST_CARDS))
    }

    private fun card(title: CatalogTitle, shape: CardShape, numeral: String?) = CardModel(
        key = "${title.key.kind.path}/${title.key.id}", title = title.title, numeral = numeral, source = title,
        art = { art(title, shape) }, options = if (title.key.isExample) null else ({ menu.open(title) }),
    ) { if (title.key.isExample) setup.explainExample(::load) else startActivity(TitleActivity.open(this, title)) }

    private suspend fun art(title: CatalogTitle, shape: CardShape): Bitmap? =
        if (shape == CardShape.POSTER) repository.artwork(title.poster, ArtSize.POSTER)
        else repository.artwork(title.backdrop, ArtSize.STILL) ?: repository.artwork(title.poster, ArtSize.POSTER)

    private fun openConfiguration(intent: Intent): Boolean {
        if (intent.getStringExtra("configuration") == null) return false
        setup.configure(::load)
        return true
    }

    companion object {
        private const val MAX_CARDS = 60
        private const val FIRST_CARDS = 12

        internal fun open(context: Context, kind: MediaKind): Intent = Intent(context, CatalogActivity::class.java)
            .putExtra("openSeries", kind == MediaKind.SERIES)

        internal fun configuration(context: Context): Intent = Intent(context, CatalogActivity::class.java)
            .putExtra("configuration", "token").addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
    }
}

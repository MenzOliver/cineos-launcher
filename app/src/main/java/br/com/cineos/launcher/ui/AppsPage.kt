package br.com.cineos.launcher.ui

import android.annotation.SuppressLint
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import br.com.cineos.launcher.R
import br.com.cineos.launcher.apps.AppCategory
import br.com.cineos.launcher.apps.AppEntry
import br.com.cineos.launcher.apps.restoreAppFocus
import br.com.cineos.launcher.catalog.TmdbRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Every installed app, six to a row, with the art each app made for the TV and nothing printed over it. */
@SuppressLint("ViewConstructor")
internal class AppsPage(
    tv: Cinema,
    private val scope: CoroutineScope,
    navigate: (CinemaTab, Boolean) -> Unit,
    openControls: () -> Unit,
    private val actions: Actions,
) : Stage(tv) {
    interface Actions {
        suspend fun artwork(app: AppEntry): AppArtwork.Image?
        fun open(app: AppEntry)
        fun options(app: AppEntry)
        fun filter(category: String?)
        fun hidden()
        fun amazonHome()
        fun newCategory()
        fun retry()
        /** Moves the app being organized. Returns false when it is already at the end. */
        fun shift(by: Int): Boolean
        fun drop()
    }

    class State(
        val pinned: List<AppEntry>, val installed: List<AppEntry>, val categories: List<AppCategory>, val filter: String?,
        val moving: AppEntry?, val notice: Int?, val failed: Boolean,
    )

    val navigation: ControlRow
    private val filters = tv.row()
    private val categories = TabStrip(tv, FILTER_REST) { key, pressed ->
        if (key != (state?.filter ?: ALL)) actions.filter((key as String).takeIf { it != ALL })
        if (pressed) enterPage()
    }
    private val tools = tv.row()
    private val filterRow: ControlRow
    private val title = tv.heading(tv.string(R.string.apps_tab_label), 30).apply { letterSpacing = -.02f }
    private val hint = tv.text("", 14, 500, tv.soft)
    private val message = tv.column().apply { setPadding(tv.safe, 0, tv.safe, 0) }
    private var state: State? = null
    private var light: Job? = null
    var focusedApp: String? = null

    init {
        rest = tv.px(212)
        line = tv.px(Gap.SECTION)
        firstRowRests = true
        val header = tv.column()
        header.addView(tv.row().apply {
            gravity = Gravity.BOTTOM
            addView(title)
            addView(hint, LinearLayout.LayoutParams(-2, -2).apply { marginStart = tv.px(Gap.BLOCK); bottomMargin = tv.px(Gap.LINE) })
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = tv.safe })
        val bar = FrameLayout(context).apply { clipChildren = false }
        bar.addView(filters, FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.CENTER_VERTICAL).apply { leftMargin = tv.safe - tv.tuck })
        bar.addView(tools, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL).apply { rightMargin = tv.safe - tv.px(Gap.TEXT) })
        header.addView(bar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = tv.px(Gap.BLOCK) })
        filters.addView(categories)
        tv.append(filters, tv.button(R.string.new_category, subtle = true) { actions.newCategory() }.apply { tv.icon(this, R.drawable.ic_folder_plus) }, Gap.TEXT)
        overlay(header, LayoutParams(-1, -2).apply { topMargin = tv.px(82) })
        tools.addView(tv.button(R.string.hidden_apps, subtle = true) { actions.hidden() })
        tv.append(tools, tv.button(R.string.amazon_home, subtle = true) { actions.amazonHome() }, Gap.LINE)
        navigation = navigation(CinemaTab.APPS, navigate, openControls)
        filterRow = ControlRow(bar, preferred = { categories.find(categories.selected).takeIf { !bar.hasFocus() } }) {
            categories.items + filters.getChildAt(1) + children(tools)
        }
        this.header = listOf(navigation, filterRow)
        onTravel = { progress ->
            header.veil((1f - progress * 2f).coerceIn(0f, 1f))
            header.translationY = -tv.px(40) * progress
            navigation.area.veil((1f - progress * 2f).coerceIn(0f, 1f))
        }
    }

    private fun children(row: LinearLayout) = (0 until row.childCount).map(row::getChildAt)
    private fun shelves() = (0 until deck.childCount).map(deck::getChildAt).filterIsInstance<Shelf>()

    fun render(next: State, focusCard: Boolean) {
        val previous = state
        val order = previous?.let { (it.pinned + it.installed).map(AppEntry::packageName) }.orEmpty()
        val hadCard = inDeck
        state = next
        hint.text = next.moving?.let { tv.string(R.string.move_help, it.label) } ?: tv.string(R.string.cinema_apps_hint)
        renderFilters(next)
        val groups = listOf(R.string.cinema_apps_favorites to next.pinned, R.string.cinema_apps_installed to next.installed)
            .filter { it.second.isNotEmpty() }
        val rows = groups.flatMap { (label, apps) ->
            apps.chunked(COLUMNS).mapIndexed { index, chunk -> (if (index == 0) tv.string(label) else "") to chunk }
        }
        message.removeAllViews()
        remove(message)
        val shown = shelves()
        // Reordering keeps the same rows on screen, so the card slides to its place without a flash.
        if (shown.size != rows.size || shown.zip(rows).any { (shelf, row) -> shelf.heading.isEmpty() != row.first.isEmpty() }) {
            if (hadCard) focus(filterRow)
            clearDeck()
            rows.forEachIndexed { index, (heading, _) ->
                add(Shelf(tv, scope, CardShape.APP, heading, grid = true).also(::bind),
                    top = if (index == 0) 0 else if (heading.isEmpty()) Gap.BLOCK else Gap.ROW)
            }
        }
        shelves().zip(rows).forEach { (shelf, row) ->
            shelf.rename(row.first)
            shelf.submit(row.second.map { card(it, next) })
        }
        if (rows.isEmpty()) showMessage(next)
        val target = next.moving?.packageName
            ?: restoreAppFocus(order, (next.pinned + next.installed).map(AppEntry::packageName), focusedApp)
        if (focusCard || hadCard || next.moving != null) {
            if (target == null || !select(target)) focus(filterRow)
        }
    }

    private fun bind(shelf: Shelf) {
        shelf.onSelect = { model, card ->
            focusedApp = model.key
            light?.cancel()
            card.bitmap?.let { art ->
                light = scope.launch {
                    delay(240)
                    scene.tint(TmdbRepository.get(context).glow(art))
                }
            }
        }
    }

    private fun card(app: AppEntry, state: State) = CardModel(
        key = app.packageName, title = app.label, source = app, fit = true, description = app.label,
        badge = if (state.moving?.packageName == app.packageName) tv.string(R.string.cinema_apps_moving) else null,
        mark = if (state.moving?.packageName == app.packageName) CardMark.NEXT else null,
        art = { actions.artwork(app)?.bitmap },
        options = { if (state.moving == null) actions.options(app) },
    ) { if (this.state?.moving != null) actions.drop() else actions.open(app) }

    fun select(app: String): Boolean {
        val shelf = shelves().firstOrNull { shelf -> shelf.items.any { it.key == app } } ?: return false
        if (!shelf.select(app)) return false
        arrived(shelf)
        return true
    }

    private fun renderFilters(state: State) {
        categories.submit(listOf(TabStrip.Tab(ALL, tv.string(R.string.cinema_apps_all))) + state.categories.map { TabStrip.Tab(it.id, it.name) },
            state.filter ?: ALL)
        settle()
    }

    private fun showMessage(state: State) {
        tv.add(message, tv.text(tv.string(state.notice ?: R.string.empty_apps), 18, 500))
        var zone: Zone? = null
        if (state.failed) {
            val row = tv.row().apply { addView(tv.button(R.string.retry) { actions.retry() }) }
            tv.add(message, row, Gap.BLOCK)
            zone = ControlRow(row) { listOf(row.getChildAt(0)) }
        }
        add(message, zone, top = 0)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (state?.moving == null) return super.dispatchKeyEvent(event)
        val by = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> -1
            KeyEvent.KEYCODE_DPAD_RIGHT -> 1
            KeyEvent.KEYCODE_DPAD_UP -> -COLUMNS
            KeyEvent.KEYCODE_DPAD_DOWN -> COLUMNS
            else -> return super.dispatchKeyEvent(event)
        }
        if (event.action == KeyEvent.ACTION_DOWN) actions.shift(by)
        return true
    }

    companion object {
        const val COLUMNS = 6
        private const val ALL = "all"
        private const val FILTER_REST = 160L
    }
}

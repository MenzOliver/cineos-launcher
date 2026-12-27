package br.com.cineos.launcher.personal

import android.annotation.SuppressLint
import android.database.sqlite.SQLiteException
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import br.com.cineos.launcher.Dates
import br.com.cineos.launcher.R
import br.com.cineos.launcher.catalog.MediaKey
import br.com.cineos.launcher.catalog.TitleActions
import br.com.cineos.launcher.catalog.TitleActivity
import br.com.cineos.launcher.catalog.TmdbRepository
import br.com.cineos.launcher.catalog.TmdbRepository.ArtSize
import br.com.cineos.launcher.ui.Billboard
import br.com.cineos.launcher.ui.CardModel
import br.com.cineos.launcher.ui.CardShape
import br.com.cineos.launcher.ui.Cinema
import br.com.cineos.launcher.ui.CinemaActivity
import br.com.cineos.launcher.ui.ControlRow
import br.com.cineos.launcher.ui.Gap
import br.com.cineos.launcher.ui.Hero
import br.com.cineos.launcher.ui.Shelf
import br.com.cineos.launcher.ui.Spotlight
import br.com.cineos.launcher.ui.Stage
import br.com.cineos.launcher.ui.TabStrip
import br.com.cineos.launcher.ui.veil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.Month

/** The year in numbers. Each year of the diary is a tab, and the last one adds everything up. */
class StatisticsActivity : CinemaActivity() {
    private val scope = MainScope()
    private val tv by lazy { Cinema(this) }
    private val repository by lazy { TmdbRepository.get(this) }
    private val facts by lazy { TitleFactsStore.get(this) }
    private val menu by lazy { TitleActions(this, scope) { load() } }
    private lateinit var stage: Stage
    private lateinit var spotlight: Spotlight
    private lateinit var tabs: TabStrip
    private lateinit var tabRow: ControlRow
    private var snapshot: PersonalSnapshot? = null
    private var known = emptyMap<MediaKey, TitleFacts>()
    /** Zero stands for everything. */
    private var year = LocalDate.now().year
    private var work: Job? = null
    private var stale = false
    private val panels = mutableListOf<ControlRow>()
    private var best: Shelf? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        year = savedInstanceState?.getInt(YEAR) ?: year
        stage = Stage(tv).apply {
            rest = tv.px(Hero.REST)
            line = tv.px(Gap.SECTION)
            firstRowRests = true
        }
        val board = Billboard(tv, lines = 4, reach = 64)
        spotlight = Spotlight(tv, stage.scene, board, scope)
        stage.overlay(board, FrameLayout.LayoutParams(tv.px(Billboard.WIDTH), tv.px(BOARD_BOTTOM - Hero.TOP)).apply {
            leftMargin = tv.safe
            topMargin = tv.px(Hero.TOP)
        })
        tabs = TabStrip(tv, REST) { key, pressed ->
            if (key != year) {
                year = key as Int
                render()
            }
            if (pressed) stage.enterPage()
        }
        val bar = FrameLayout(this).apply {
            clipChildren = false
            addView(tabs, FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.CENTER_VERTICAL).apply { leftMargin = tv.safe - tv.tuck })
        }
        stage.overlay(bar, FrameLayout.LayoutParams(-1, -2).apply { topMargin = tv.px(BOARD_BOTTOM + Gap.BLOCK) })
        tabRow = ControlRow(bar, preferred = { tabs.find(year).takeIf { !bar.hasFocus() } }) { tabs.items }
        stage.header = listOf(tabRow)
        stage.onTravel = { progress ->
            val away = (1f - progress * 2f).coerceIn(0f, 1f)
            board.presence = away
            bar.veil(away)
            listOf(board, bar).forEach { it.translationY = -tv.px(40) * progress }
            stage.scene.depth = progress
        }
        stage.onZone = { zone ->
            if (zone === tabRow && stale) stage.post { render() }
            if (zone !is Shelf) introduce()
        }
        setContentView(stage)
        spotlight.say(getString(R.string.statistics), getString(R.string.statistics_loading))
    }

    override fun onStart() {
        super.onStart()
        stage.awake = true
        introduce()
    }

    override fun onResume() {
        super.onResume()
        load()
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

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(YEAR, year)
    }

    internal override fun onLibraryChanged() = load()

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (!stage.back(tabRow)) super.onBackPressed()
    }

    private fun load() {
        work?.cancel()
        work = scope.launch {
            val data = withContext(Dispatchers.IO) {
                try { PersonalStore.get(this@StatisticsActivity).snapshot() } catch (_: SQLiteException) { null }
            } ?: return@launch spotlight.say(getString(R.string.statistics), getString(R.string.personal_read_error))
            val fresh = data != snapshot
            snapshot = data
            known = facts.known()
            val years = Statistics.years(data)
            if (year != ALL && year !in years) year = years.firstOrNull() ?: ALL
            tabs.submit(years.map { TabStrip.Tab(it, it.toString()) } + TabStrip.Tab(ALL, getString(R.string.statistics_all)), year)
            if (fresh || stage.deck.childCount == 0) render()
            if (stage.findFocus() == null) stage.focus(tabRow)
            // The first visit asks the catalog for the length and the people of every title. The sums grow as they arrive.
            val before = known
            known = facts.gather(data.records.map { it.key }) { partial ->
                withContext(Dispatchers.Main) {
                    known = partial
                    if (!stage.inDeck) render()
                }
            }
            if (known != before) {
                // Whoever is reading further down is not interrupted. The new sums wait for the way back up.
                if (stage.inDeck) stale = true else render()
            }
        }
    }

    private fun current(): Statistics? = snapshot?.let { Statistics(it, known, year.takeIf { value -> value != ALL }) }

    /** The year in two or three sentences, with its best title behind them. */
    private fun introduce(stats: Statistics? = current()) {
        if (stats == null) return
        val heading = if (stats.year == null) getString(R.string.statistics_all_title) else getString(R.string.statistics_year_title, stats.year)
        if (stats.isEmpty) return spotlight.say(heading, getString(R.string.statistics_empty))
        val text = listOfNotNull(
            getString(R.string.statistics_summary, resources.getQuantityString(R.plurals.statistics_hours, stats.hours, stats.hours),
                resources.getQuantityString(R.plurals.statistics_films, stats.filmCount, stats.filmCount),
                resources.getQuantityString(R.plurals.cinema_episode_count, stats.episodeCount, stats.episodeCount)),
            stats.genres.firstOrNull()?.let { getString(R.string.statistics_top_genre, it.name) },
            stats.directors.firstOrNull()?.takeIf { it.count > 1 }?.let { getString(R.string.statistics_top_director, it.name) },
            stats.busiest?.takeIf { stats.year != null }?.let { getString(R.string.statistics_top_month, Dates.month(it)) },
            resources.getQuantityString(R.plurals.statistics_unknown, stats.unknown, stats.unknown).takeIf { stats.unknown > 0 },
        ).joinToString(" ")
        spotlight.say(heading, text, cover = stats.best.firstOrNull()?.title)
    }

    private fun render() {
        val stats = current() ?: return
        stale = false
        // The page is built again, and whoever was in it goes back to the same place.
        val zone = stage.zoneInFocus()
        val block = panels.indexOf(zone)
        val panel = (stage.findFocus()?.parent as? ViewGroup)?.indexOfChild(stage.findFocus()) ?: 0
        val card = best?.takeIf { it === zone }?.selected()?.key
        if (stage.inDeck) stage.focus(tabRow)
        stage.clearDeck()
        panels.clear()
        best = null
        tabs.select(year)
        if (!stats.isEmpty) {
            block(listOf(figures(stats)), top = 0)
            // Without the catalog there are hours and titles, but nobody knows the genres or the people.
            val lists = listOf(R.string.cinema_genres to stats.genres, R.string.statistics_directors to stats.directors,
                R.string.statistics_actors to stats.actors.filter { it.count > 1 })
                .mapNotNull { (label, shares) -> if (shares.isEmpty()) null else ranking(label, shares) }
            if (lists.isNotEmpty()) block(lists)
            if (stats.year != null) block(listOf(months(stats)))
            if (stats.best.isNotEmpty()) {
                val shelf = Shelf(tv, scope, CardShape.POSTER, getString(R.string.statistics_best))
                shelf.onSelect = { model, card -> spotlight.show((model.source as PersonalRecord).title) { card.bitmap } }
                best = shelf
                stage.add(shelf, top = Gap.SECTION)
                shelf.submit(stats.best.map { record ->
                    CardModel("${record.key.kind.path}/${record.key.id}", record.title.title, source = record, badge = record.tmdbRating?.let(::ratingBadge),
                        art = { repository.artwork(record.title.poster, ArtSize.POSTER) }, options = { menu.open(record.title) },
                    ) { startActivity(TitleActivity.open(this, record.title)) }
                })
            }
        }
        val row = panels.getOrNull(block)
        val shelf = best
        if (card != null && shelf != null && (shelf.select(card) || shelf.focusAt(0))) stage.arrived(shelf)
        else if (row != null) {
            (row.area as ViewGroup).let { area -> row.take(area.getChildAt(panel.coerceIn(0, area.childCount - 1))) }
            stage.arrived(row)
        }
        if (!stage.inDeck) introduce(stats)
    }

    /** Panels side by side. They have nothing to open, but the focus stops at them, which is how the page moves. */
    private fun block(views: List<View>, top: Int = Gap.CARD) {
        val row = tv.row().apply {
            gravity = Gravity.TOP
            setPadding(tv.safe, 0, tv.safe, 0)
            isBaselineAligned = false
        }
        views.forEachIndexed { index, panel ->
            row.addView(panel, LinearLayout.LayoutParams(0, -1, 1f).apply { if (index > 0) marginStart = tv.px(Gap.CARD) })
        }
        stage.add(row, ControlRow(row) { views }.also(panels::add), top = top)
    }

    private fun panel(label: CharSequence?): LinearLayout = tv.column().apply {
        id = View.generateViewId()
        isFocusable = true
        defaultFocusHighlightEnabled = false
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), tv.shape(0x1FEBE1D8, 14).apply { setStroke(tv.px(2.5f).toInt(), tv.ink) })
            addState(intArrayOf(), tv.shape(0x12EBE1D8, 14))
        }
        tv.px(Gap.CARD).let { setPadding(it, it, it, it) }
        if (label != null) tv.add(this, tv.heading(label, 16))
    }

    private fun figures(stats: Statistics): View = panel(null).apply {
        val row = tv.row()
        fun figure(value: CharSequence, label: CharSequence) = row.addView(tv.column().apply {
            tv.add(this, tv.text(value, 34, 700).apply { fontFeatureSettings = "tnum" })
            tv.add(this, tv.text(label, 13, 500, tv.muted), Gap.LINE)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        figure(stats.hours.toString(), resources.getQuantityText(R.plurals.statistics_hours_label, stats.hours))
        figure(stats.filmCount.toString(), resources.getQuantityText(R.plurals.statistics_films_label, stats.filmCount))
        figure(stats.episodeCount.toString(), resources.getQuantityText(R.plurals.statistics_episodes_label, stats.episodeCount))
        stats.average?.let { figure(ratingText(it), getString(R.string.statistics_average)) }
        addView(row, LinearLayout.LayoutParams(-1, -2))
    }

    /** Five names, each with a bar that is as long as its share of the first one. */
    private fun ranking(label: Int, shares: List<Statistics.Share>): View = panel(getString(label)).apply {
        val top = shares.first().count
        for (share in shares.take(5)) {
            val line = tv.row().apply {
                addView(tv.text(share.name, 14, 500, tv.soft).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(tv.text(share.count.toString(), 14, 600).apply { fontFeatureSettings = "tnum" },
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = tv.px(Gap.TEXT) })
            }
            tv.add(this, line, Gap.BUTTON)
            addView(Bar(tv, share.count.toFloat() / top), LinearLayout.LayoutParams(-1, tv.px(4)).apply { topMargin = tv.px(Gap.LINE) })
        }
    }

    private fun months(stats: Statistics): View = panel(getString(R.string.statistics_months)).apply {
        addView(MonthChart(tv, stats.months, Month.entries.map { Dates.shortMonth(it) }),
            LinearLayout.LayoutParams(-1, tv.px(132)).apply { topMargin = tv.px(Gap.BLOCK) })
        contentDescription = Month.entries.filter { stats.months[it.ordinal] > 0 }.joinToString(", ") {
            "${Dates.month(it)}: ${resources.getQuantityString(R.plurals.personal_sessions, stats.months[it.ordinal], stats.months[it.ordinal])}"
        }
    }

    @SuppressLint("ViewConstructor")
    private class Bar(private val tv: Cinema, private val share: Float) : View(tv.context) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            val round = height / 2f
            fill.color = 0x1FEBE1D8
            canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), round, round, fill)
            fill.color = tv.amber
            canvas.drawRoundRect(0f, 0f, (width * share).coerceAtLeast(height.toFloat()), height.toFloat(), round, round, fill)
        }
    }

    /** One column for each month. Only the busiest is in full colour, and there is no axis because the numbers are on the columns. */
    @SuppressLint("ViewConstructor")
    private class MonthChart(private val tv: Cinema, private val values: List<Int>, private val names: List<String>) : View(tv.context) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val text = tv.paint(12, 500).apply { textAlign = Paint.Align.CENTER; fontFeatureSettings = "tnum" }

        override fun onDraw(canvas: Canvas) {
            val top = values.max().coerceAtLeast(1)
            val slot = width / values.size.toFloat()
            val base = height - tv.px(20f)
            val room = base - tv.px(20f)
            val wide = tv.px(24f)
            val round = tv.px(4f)
            values.forEachIndexed { index, value ->
                val x = slot * index + slot / 2
                text.color = tv.muted
                canvas.drawText(names[index], x, height - tv.px(4f), text)
                if (value == 0) {
                    fill.color = 0x38EBE1D8
                    canvas.drawRect(x - wide / 2, base - tv.px(1f), x + wide / 2, base, fill)
                    return@forEachIndexed
                }
                val tall = (room * value / top).coerceAtLeast(round)
                fill.color = if (value == top) tv.amber else tv.amber and 0xFFFFFF or 0x80000000.toInt()
                canvas.save()
                canvas.clipRect(x - wide / 2, base - tall, x + wide / 2, base)
                canvas.drawRoundRect(x - wide / 2, base - tall, x + wide / 2, base + round, round, round, fill)
                canvas.restore()
                text.color = if (value == top) tv.ink else tv.soft
                canvas.drawText(value.toString(), x, base - tall - tv.px(6f), text)
            }
        }
    }

    private companion object {
        const val YEAR = "year"
        const val ALL = 0
        const val REST = 160L
        const val BOARD_BOTTOM = 240
    }
}

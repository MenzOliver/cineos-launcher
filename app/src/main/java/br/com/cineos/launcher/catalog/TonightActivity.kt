package br.com.cineos.launcher.catalog

import android.database.sqlite.SQLiteException
import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import br.com.cineos.launcher.Dates
import br.com.cineos.launcher.R
import br.com.cineos.launcher.apps.AppInventory
import br.com.cineos.launcher.catalog.TmdbRepository.ArtSize
import br.com.cineos.launcher.marathon.MarathonItem
import br.com.cineos.launcher.marathon.MarathonStore
import br.com.cineos.launcher.personal.PersonalSnapshot
import br.com.cineos.launcher.personal.PersonalStore
import br.com.cineos.launcher.personal.SeriesProgress
import br.com.cineos.launcher.personal.TitleFacts
import br.com.cineos.launcher.personal.TitleFactsStore
import br.com.cineos.launcher.personal.ViewingStatus
import br.com.cineos.launcher.streaming.StreamingService
import br.com.cineos.launcher.ui.Billboard
import br.com.cineos.launcher.ui.CardModel
import br.com.cineos.launcher.ui.CardShape
import br.com.cineos.launcher.ui.Cinema
import br.com.cineos.launcher.ui.CinemaActivity
import br.com.cineos.launcher.ui.ControlRow
import br.com.cineos.launcher.ui.Hero
import br.com.cineos.launcher.ui.Shelf
import br.com.cineos.launcher.ui.Spotlight
import br.com.cineos.launcher.ui.Stage
import br.com.cineos.launcher.ui.TabStrip
import br.com.cineos.launcher.ui.duration
import br.com.cineos.launcher.ui.veil
import br.com.cineos.launcher.ui.within
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalTime

/** How long the viewer has, and only what fits in it: from the list first, then from the services on this TV. */
class TonightActivity : CinemaActivity() {
    /** What can be watched in one go. A series counts as its next episode. */
    private data class Pick(val title: CatalogTitle, val minutes: Int, val season: Int? = null, val episode: Int? = null)
    private class Library(val snapshot: PersonalSnapshot, val hidden: Set<MediaKey>, val services: List<StreamingService>)

    private enum class Window(val label: Int, val least: Int, val most: Int) {
        HALF(R.string.tonight_half, 1, 30), HOUR(R.string.tonight_hour, 15, 60), FILM(R.string.tonight_film, 40, 90),
        LONG(R.string.tonight_long, 60, 120), NIGHT(R.string.tonight_night, 80, 300)
    }

    private val scope = MainScope()
    private val tv by lazy { Cinema(this) }
    private val repository by lazy { TmdbRepository.get(this) }
    private val facts by lazy { TitleFactsStore.get(this) }
    private val menu by lazy { TitleActions(this, scope) { load() } }
    private lateinit var stage: Stage
    private lateinit var spotlight: Spotlight
    private lateinit var tabs: TabStrip
    private lateinit var tabRow: ControlRow
    private val shelves = linkedMapOf<Any, Shelf>()
    private val picks = linkedMapOf<Any, List<Pick>>()
    private val pictures = hashMapOf<MediaKey, String>()
    private var window = Window.FILM
    private var library: Library? = null
    private var work: Job? = null
    private var clock: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window = savedInstanceState?.getString(WINDOW)?.let(Window::valueOf) ?: window
        stage = Stage(tv).apply {
            veil = true
            rest = tv.px(Hero.REST)
            line = tv.px(Hero.LINE)
        }
        val board = Billboard(tv, lines = 2, reach = 64)
        spotlight = Spotlight(tv, stage.scene, board, scope)
        stage.overlay(board, FrameLayout.LayoutParams(tv.px(Billboard.WIDTH), tv.px(Hero.BOTTOM - Hero.TOP)).apply {
            leftMargin = tv.safe
            topMargin = tv.px(Hero.TOP)
        })
        tabs = TabStrip(tv, REST) { key, pressed ->
            if (key != window) {
                window = key as Window
                nothing = false
                tabs.select(window)
                // What no longer fits leaves at once, and the rest of the row arrives as the catalog answers.
                picks.toMap().forEach { (row, items) -> show(row, items.fitting(window)) }
                introduce()
                fill()
            }
            if (pressed) stage.enterPage()
        }
        val bar = FrameLayout(this).apply {
            clipChildren = false
            addView(tabs, FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.CENTER_VERTICAL).apply { leftMargin = tv.safe - tv.tuck })
        }
        stage.overlay(bar, FrameLayout.LayoutParams(-1, -2).apply { topMargin = tv.px(Hero.ACTIONS) })
        tabRow = ControlRow(bar, preferred = { tabs.find(window).takeIf { !bar.hasFocus() } }) { tabs.items }
        stage.header = listOf(tabRow)
        stage.onTravel = { progress ->
            bar.veil((1f - progress * 1.6f).coerceIn(0f, 1f))
            board.translationY = tv.px(Hero.DROP) * progress
        }
        stage.onZone = { zone -> if (zone !is Shelf) introduce() }
        tabs.submit(Window.entries.map { TabStrip.Tab(it, getString(it.label)) }, window)
        setContentView(stage)
        introduce()
        stage.focus(tabRow)
    }

    override fun onStart() {
        super.onStart()
        stage.awake = true
        val shelf = stage.zoneInFocus() as? Shelf
        if (shelf != null) shelf.focusAt(shelf.index) else introduce()
        clock = scope.launch {
            while (true) {
                delay(60_000L - System.currentTimeMillis() % 60_000L)
                picks.toMap().forEach { (row, items) -> show(row, items) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    override fun onStop() {
        clock?.cancel()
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
        outState.putString(WINDOW, window.name)
    }

    internal override fun onLibraryChanged() = load()

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (!stage.back(tabRow)) super.onBackPressed()
    }

    private var nothing = false

    private fun introduce() = spotlight.say(getString(R.string.tonight), getString(if (nothing) R.string.tonight_empty else R.string.tonight_intro))

    private fun load() {
        scope.launch {
            library = withContext(Dispatchers.IO) {
                try {
                    val hidden = MarathonStore(this@TonightActivity).all().flatMap { saga -> saga.items.filter(saga::hides) }.mapTo(hashSetOf()) { it.title.key }
                    Library(PersonalStore.get(this@TonightActivity).snapshot(), hidden,
                        AppInventory.get(this@TonightActivity).currentApps().mapNotNull(StreamingService::of).filter { it.catalogued }.distinct())
                } catch (_: IOException) { null } catch (_: SQLiteException) { null }
            } ?: return@launch spotlight.say(getString(R.string.tonight), getString(R.string.personal_read_error))
            fill()
        }
    }

    private fun fill() {
        val source = library ?: return
        val chosen = window
        work?.cancel()
        work = scope.launch {
            val records = source.snapshot.records.sortedByDescending { it.updatedAt }.filter { it.key !in source.hidden }
            val active = records.filter { it.status == ViewingStatus.WATCHING || it.status == ViewingStatus.PAUSED }
            val listed = records.filter { it.watchlisted && it !in active }
            val known = facts.gather((active + listed).map { it.key }, limit = 60)
            val progress = SeriesProgress(this@TonightActivity)
            show(CONTINUE, active.mapNotNull { record ->
                val next = progress.upNext(record)
                if (record.key.kind == MediaKind.SERIES && next == null) null else pick(record.title, known, next?.season, next?.episode)
            }.fitting(chosen))
            show(LISTED, listed.mapNotNull { record ->
                if (record.key.kind == MediaKind.SERIES) pick(record.title, known, 1, 1) else pick(record.title, known)
            }.fitting(chosen))
            val watched = source.snapshot.watchedTitles()
            for (service in shelves.keys.filterIsInstance<StreamingService>() - source.services.toSet()) show(service, emptyList())
            for (service in source.services) {
                val found = repository.fitting(service.plan, chosen.least, chosen.most).filter { it.key !in watched && it.key !in source.hidden && it.backdrop != null }.take(14)
                // The list of the catalog does not say how long each one is.
                val lengths = facts.gather(found.map { it.key })
                show(service, found.mapNotNull { title -> if (title.key.kind == MediaKind.SERIES) pick(title, lengths, 1, 1) else pick(title, lengths) }.fitting(chosen))
            }
            nothing = picks.values.all { it.isEmpty() }
            if (!stage.inDeck) introduce()
        }
    }

    private fun pick(title: CatalogTitle, known: Map<MediaKey, TitleFacts>, season: Int? = null, episode: Int? = null) =
        known[title.key]?.minutes?.let { Pick(title, it, season, episode) }

    /** The ones that use the time best come first. */
    private fun List<Pick>.fitting(window: Window) = filter { it.minutes <= window.most }.sortedByDescending { it.minutes >= window.least }

    private fun show(row: Any, items: List<Pick>) {
        picks[row] = items
        val shelf = shelves[row] ?: if (items.isEmpty()) return else Shelf(tv, scope, CardShape.STILL, when (row) {
            CONTINUE -> getString(R.string.cinema_continue)
            LISTED -> getString(R.string.cinema_from_list)
            else -> getString(R.string.tonight_service, (row as StreamingService).within(this))
        }).also { created ->
            shelves[row] = created
            created.onSelect = { model, card ->
                val pick = model.source as Pick
                spotlight.show(pick.title, ending(pick), pick.episode?.let { getString(R.string.cinema_episode_compact, pick.season ?: 0, it) }) { card.bitmap }
            }
            stage.add(created)
            // The list of the viewer stays above the services, even when it only gets titles in a longer window.
            stage.sort((listOf<Any>(CONTINUE, LISTED) + library?.services.orEmpty()).mapNotNull(shelves::get))
        }
        if (items.isEmpty() && shelf.hasFocus()) stage.focus(tabRow)
        shelf.submit(items.map { card(row, it) })
    }

    private fun ending(pick: Pick) = getString(R.string.tonight_ends, Dates.time(this, LocalTime.now().plusMinutes(pick.minutes.toLong())))

    private fun card(row: Any, pick: Pick): CardModel {
        val title = pick.title
        return CardModel(
            "$row/${title.key.kind.path}/${title.key.id}", title.title, detail = tv.duration(pick.minutes) + "   " + ending(pick), source = pick,
            badge = pick.episode?.let { getString(R.string.cinema_episode_compact, pick.season ?: 0, it) },
            art = {
                // The hour under the card changes every minute. Knowing the picture already keeps it from blinking.
                val path = pictures[title.key] ?: (title.backdrop ?: repository.cachedBackdrop(title.key) ?: repository.details(title.key).value?.backdrop)
                    ?.also { pictures[title.key] = it }
                repository.artwork(path, ArtSize.STILL) ?: repository.artwork(title.poster, ArtSize.POSTER)
            },
            options = { menu.open(title) },
        ) {
            startActivity(if (row == CONTINUE && pick.episode != null) TitleActivity.openMarathonItem(this, MarathonItem(title, pick.season, pick.episode))
                else TitleActivity.open(this, title))
        }
    }

    private companion object {
        const val WINDOW = "window"
        const val CONTINUE = "continue"
        const val LISTED = "listed"
        const val REST = 220L
    }
}

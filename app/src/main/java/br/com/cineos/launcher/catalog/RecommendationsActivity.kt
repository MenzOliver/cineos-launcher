package br.com.cineos.launcher.catalog

import android.content.Intent
import android.database.sqlite.SQLiteException
import android.os.Bundle
import android.widget.FrameLayout
import android.widget.Toast
import br.com.cineos.launcher.R
import br.com.cineos.launcher.catalog.TmdbRepository.ArtSize
import br.com.cineos.launcher.marathon.confirmSpoilerReveal
import br.com.cineos.launcher.personal.PersonalStore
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
import br.com.cineos.launcher.ui.SheetRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate

/** Every mood is a row, so choosing one is just moving down. Each suggestion says why it is there. */
class RecommendationsActivity : CinemaActivity() {
    private val scope = MainScope()
    private val tv by lazy { Cinema(this) }
    private val repository by lazy { TmdbRepository.get(this) }
    private val profile by lazy { RecommendationProfileStore(applicationContext) }
    private val menu by lazy { TitleActions(this, scope) { load() } }
    private lateinit var stage: Stage
    private lateinit var spotlight: Spotlight
    private lateinit var navigation: ControlRow
    private lateinit var controls: ControlRow
    private val shelves = linkedMapOf<RecommendationMode, Shelf>()
    private val waiting = ArrayDeque<RecommendationMode>()
    private val shown = hashSetOf<MediaKey>()
    private var input: RecommendationInput? = null
    private var variation = 0
    private var work: Job? = null
    private var filling: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        stage = Stage(tv).apply {
            veil = true
            rest = tv.px(Hero.REST)
            line = tv.px(Hero.LINE)
        }
        val board = Billboard(tv, lines = 2)
        spotlight = Spotlight(tv, stage.scene, board, scope)
        stage.overlay(board, FrameLayout.LayoutParams(tv.px(Billboard.WIDTH), tv.px(Hero.BOTTOM - Hero.TOP)).apply {
            leftMargin = tv.safe
            topMargin = tv.px(Hero.TOP)
        })
        val actions = tv.row()
        actions.addView(tv.heroAction(R.string.for_you_refresh, R.drawable.ic_refresh_cw) {
            variation++
            load(force = true)
        })
        tv.append(actions, tv.heroAction(R.string.tonight, R.drawable.ic_clock) { startActivity(Intent(this, TonightActivity::class.java)) })
        stage.overlay(actions, FrameLayout.LayoutParams(-2, -2).apply {
            leftMargin = tv.safe
            topMargin = tv.px(Hero.ACTIONS)
        })
        navigation = stage.navigation(CinemaTab.LIBRARY, { tab, pressed -> tab.open(this, CinemaTab.LIBRARY, pressed) }, ::showControlCenter)
        controls = ControlRow(actions) { (0 until actions.childCount).map(actions::getChildAt) }
        stage.header = listOf(navigation, controls)
        stage.onTravel = { progress ->
            actions.veil((1f - progress * 1.6f).coerceIn(0f, 1f))
            board.translationY = tv.px(Hero.DROP) * progress
        }
        stage.onZone = { zone ->
            if (zone !is Shelf) introduce()
            // The rows that nobody gets to are never asked for.
            else if (shelves.values.indexOf(zone) >= RecommendationMode.entries.size - waiting.size - 2) fill(1)
        }
        for (mode in RecommendationMode.entries) {
            val shelf = Shelf(tv, scope, CardShape.WIDE, tv.string(mode.label))
            shelf.onSelect = { model, card ->
                val item = model.source as Recommendation
                if (item.title.key in input?.protected.orEmpty())
                    spotlight.say(tv.string(R.string.cinema_spoiler_pending), tv.string(R.string.cinema_spoiler_reveal_message))
                else spotlight.show(item.title, item.reason.removeSuffix(".")) { card.bitmap }
            }
            shelves[mode] = shelf
            stage.add(shelf)
        }
        setContentView(stage)
        introduce()
        stage.focus(controls)
        scope.launch {
            TmdbSync.get(applicationContext).status.map { it.changedAt }.distinctUntilChanged().drop(1).collect {
                if (it != 0L && hasWindowFocus()) load()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        stage.awake = true
        val shelf = stage.zoneInFocus() as? Shelf
        if (shelf != null) shelf.focusAt(shelf.index)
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

    internal override fun onLibraryChanged() = load()

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (!stage.back(controls)) super.onBackPressed()
    }

    private fun introduce() = spotlight.say(tv.string(R.string.for_you), tv.string(R.string.for_you_intro))

    private fun load(force: Boolean = false) {
        work?.cancel()
        work = scope.launch {
            val fresh = try {
                withContext(Dispatchers.IO) {
                    val backup = PersonalStore.get(this@RecommendationsActivity).backup()
                    RecommendationInput(backup.personal, backup.marathons, profile.feedback(), LocalDate.now())
                }
            } catch (_: IOException) { null } catch (_: SQLiteException) { null }
            if (fresh == null) return@launch spotlight.say(tv.string(R.string.for_you), tv.string(R.string.personal_read_error))
            if (!force && input?.revision == fresh.revision) return@launch
            input = fresh
            filling?.cancel()
            filling = null
            waiting.clear()
            waiting += RecommendationMode.entries
            shown.clear()
            // The rows that were already there are worked out again.
            fill(maxOf(FIRST_ROWS, shelves.values.indexOfLast { it.items.isNotEmpty() } + 1))
        }
    }

    /** Suggestions are worked out one row at a time, just ahead of the viewer. */
    private fun fill(count: Int) {
        if (filling?.isActive == true) return
        filling = scope.launch {
            var added = 0
            while (added < count && waiting.isNotEmpty()) {
                val mode = waiting.removeFirst()
                val source = input ?: return@launch
                val items = withContext(Dispatchers.IO) { Recommendations(this@RecommendationsActivity, repository, profile).suggest(mode, source, variation, LocalDate.now()) }
                    .let { all -> all.filter { it.title.key !in shown }.takeIf { it.size >= 4 } ?: all }
                items.mapTo(shown) { it.title.key }
                val shelf = shelves.getValue(mode)
                if (items.isEmpty() && shelf.hasFocus()) stage.focus(controls)
                shelf.submit(items.map { card(it, source) })
                if (items.isNotEmpty()) added++
            }
            if (waiting.isEmpty() && shelves.values.all { it.items.isEmpty() }) spotlight.say(tv.string(R.string.for_you), tv.string(R.string.for_you_empty))
        }
    }

    private fun card(item: Recommendation, source: RecommendationInput): CardModel {
        val title = item.title
        val hidden = title.key in source.protected
        return CardModel(
            "${title.key.kind.path}/${title.key.id}", if (hidden) getString(R.string.cinema_spoiler_pending) else title.title, source = item,
            description = if (hidden) null else "${title.title}, ${item.reason}",
            art = { if (hidden) null else repository.artwork(title.backdrop, ArtSize.STILL) ?: repository.artwork(title.poster, ArtSize.POSTER) },
            options = if (hidden) null else ({ menu.open(title, feedback(item, source.interests[title.key])) }),
        ) { confirmSpoilerReveal(this, hidden) { startActivity(TitleActivity.open(this, title)) } }
    }

    private fun feedback(item: Recommendation, current: RecommendationFeedback?): List<SheetRow> {
        fun line(label: Int, symbol: Int, value: Boolean?, apart: Boolean = false) = SheetRow(getString(label), symbol = symbol, apart = apart) {
            profile.setFeedback(item.title, value, LocalDate.now())
            if (value == false) Toast.makeText(this, R.string.for_you_dismissed, Toast.LENGTH_SHORT).show()
            load(force = true)
        }
        return listOfNotNull(
            line(R.string.for_you_interested, R.drawable.ic_thumbs_up, true, apart = true).takeIf { current?.interested != true },
            line(R.string.for_you_dismiss, R.drawable.ic_thumbs_down, false, apart = current?.interested == true).takeIf { current?.interested != false },
            line(R.string.for_you_clear_feedback, R.drawable.ic_eraser, null).takeIf { current != null },
        )
    }

    private companion object {
        const val FIRST_ROWS = 2
    }
}

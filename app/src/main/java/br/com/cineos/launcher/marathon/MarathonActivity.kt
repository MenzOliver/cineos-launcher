package br.com.cineos.launcher.marathon

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.text.InputFilter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import br.com.cineos.launcher.R
import br.com.cineos.launcher.catalog.CatalogTitle
import br.com.cineos.launcher.catalog.MediaKey
import br.com.cineos.launcher.catalog.SearchActivity
import br.com.cineos.launcher.catalog.TitleActivity
import br.com.cineos.launcher.catalog.TmdbRepository
import br.com.cineos.launcher.catalog.TmdbRepository.ArtSize
import br.com.cineos.launcher.personal.pickViewingDate
import br.com.cineos.launcher.personal.PersonalStore
import br.com.cineos.launcher.personal.ratingBadge
import br.com.cineos.launcher.streaming.StreamingPicker
import br.com.cineos.launcher.streaming.StreamingTarget
import br.com.cineos.launcher.ui.Billboard
import br.com.cineos.launcher.ui.CardMark
import br.com.cineos.launcher.ui.CardModel
import br.com.cineos.launcher.ui.CardShape
import br.com.cineos.launcher.ui.Cinema
import br.com.cineos.launcher.ui.CinemaActivity
import br.com.cineos.launcher.ui.CinemaTab
import br.com.cineos.launcher.ui.ControlRow
import br.com.cineos.launcher.ui.Gap
import br.com.cineos.launcher.ui.Hero
import br.com.cineos.launcher.ui.Shelf
import br.com.cineos.launcher.ui.Spotlight
import br.com.cineos.launcher.ui.Stage
import br.com.cineos.launcher.ui.veil
import br.com.cineos.launcher.ui.glassDialog
import br.com.cineos.launcher.ui.Sheet
import br.com.cineos.launcher.ui.SheetArt
import br.com.cineos.launcher.ui.SheetPage
import br.com.cineos.launcher.ui.SheetRow
import br.com.cineos.launcher.ui.posterOf
import br.com.cineos.launcher.ui.sheet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.IOException
import java.time.LocalDate

/** The tab lists the marathons. Opening one shows its route, from the first title to the last. */
class MarathonActivity : CinemaActivity() {
    private val streaming by lazy { StreamingPicker(this, scope) }
    private val scope = MainScope()
    private val tv by lazy { Cinema(this) }
    private val repository by lazy { TmdbRepository.get(this) }
    private val store by lazy { MarathonStore(this) }
    private var orderJob: Job? = null
    private lateinit var stage: Stage
    private lateinit var spotlight: Spotlight
    private lateinit var navigation: ControlRow
    private lateinit var controls: ControlRow
    private lateinit var actions: LinearLayout
    private var shelf: Shelf? = null
    private var starters: Shelf? = null
    private var selectedId: String? = null
    private var shownId: String? = NOT_SHOWN
    private var shown: List<Marathon>? = null
    private var ratings = emptyMap<MediaKey, Double>()
    private var pendingFocus: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selectedId = savedInstanceState?.getString("marathon") ?: intent.getStringExtra("marathon")
        createStage()
        if (savedInstanceState == null) stage.slideIn(CinemaTab.side(intent))
        spotlight.say(tv.string(R.string.cinema_marathons), tv.string(R.string.cinema_marathon_loading))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        selectedId = intent.getStringExtra("marathon")
        if (selectedId == null) stage.focus(navigation)
        stage.slideIn(CinemaTab.side(intent))
        refresh()
    }

    override fun onStart() {
        super.onStart()
        stage.awake = true
    }

    override fun onResume() {
        super.onResume()
        refresh(force = true)
    }

    override fun onStop() {
        stage.awake = false
        spotlight.forget()
        stage.scene.release()
        super.onStop()
    }

    internal override fun onLibraryChanged() = refresh()

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("marathon", selectedId)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        when {
            stage.back(if (selectedId != null) controls else navigation) -> Unit
            selectedId != null -> {
                pendingFocus = selectedId
                selectedId = null
                refresh()
            }
            else -> CinemaTab.HOME.open(this)
        }
    }

    private fun createStage() {
        stage = Stage(tv).apply {
            veil = true
            rest = tv.px(Hero.REST)
            line = tv.px(Hero.LINE)
        }
        // Two lines leave room for the place in the order, even under tall lettering.
        val board = Billboard(tv, lines = 2)
        spotlight = Spotlight(tv, stage.scene, board, scope)
        stage.overlay(board, FrameLayout.LayoutParams(tv.px(Billboard.WIDTH), tv.px(Hero.BOTTOM - Hero.TOP)).apply {
            leftMargin = tv.safe
            topMargin = tv.px(Hero.TOP)
        })
        actions = tv.row()
        stage.overlay(actions, FrameLayout.LayoutParams(-2, -2).apply {
            leftMargin = tv.safe
            topMargin = tv.px(Hero.ACTIONS)
        })
        navigation = stage.navigation(CinemaTab.MARATHONS, { tab, pressed ->
            when {
                tab != CinemaTab.MARATHONS -> tab.open(this, CinemaTab.MARATHONS, pressed)
                selectedId == null -> stage.enterPage()
                else -> {
                    selectedId = null
                    refresh()
                }
            }
        }, ::showControlCenter)
        controls = ControlRow(actions) { (0 until actions.childCount).map(actions::getChildAt) }
        stage.header = listOf(navigation, controls)
        stage.onTravel = { progress ->
            actions.veil((1f - progress * 1.6f).coerceIn(0f, 1f))
            board.translationY = tv.px(Hero.DROP) * progress
        }
        stage.onZone = { zone -> if (zone !is Shelf) present() }
        setContentView(stage)
        stage.focus(navigation)
    }

    private fun refresh(focus: String? = null, force: Boolean = false) {
        if (focus != null) pendingFocus = focus
        val id = selectedId
        marathonWork(this, scope, { store.all() to PersonalStore.get(this).ratings() }, onFailure = {
            spotlight.say(tv.string(R.string.cinema_marathons), tv.string(R.string.cinema_marathon_error))
            setActions(listOf(tv.button(R.string.retry) { refresh() }))
        }) { (all, rated) ->
            if (id != selectedId) return@marathonWork
            val sameRatings = rated == ratings
            ratings = rated
            if (all == shown && sameRatings && shownId == id && pendingFocus == null) {
                if (force) present()
                return@marathonWork
            }
            shown = all
            val current = all.firstOrNull { it.id == id }
            if (current == null) selectedId = null
            val arriving = shownId != (current?.id)
            shownId = current?.id
            if (arriving) {
                if (stage.inDeck) stage.focus(controls)
                stage.clearDeck()
                shelf = null
                starters = null
            }
            if (current == null) showList(all) else showRoute(current)
            // Opening a marathon leads to its next title. Coming back leads to its card.
            val wanted = pendingFocus
            pendingFocus = null
            val row = shelf
            when {
                wanted != null && row != null && row.items.any { it.key == wanted } -> {
                    row.select(wanted)
                    stage.arrived(row)
                }
                arriving && current != null -> stage.focus(controls)
                else -> present()
            }
        }
    }

    private fun setActions(buttons: List<Button>) {
        val position = actions.indexOfChild(actions.focusedChild)
        actions.removeAllViews()
        buttons.forEach { tv.append(actions, it) }
        stage.settle()
        if (position >= 0) actions.getChildAt(position.coerceAtMost(actions.childCount - 1))?.let(controls::take)
    }

    /** What the top of the page says while the focus is not on a card. */
    private fun present() {
        val row = stage.zoneInFocus() as? Shelf
        if (row != null) {
            row.focusAt(row.index)
            return
        }
        val all = shown ?: return
        val saga = all.firstOrNull { it.id == shownId } ?: all.filter { it.next != null && it.completed > 0 }.maxByOrNull { it.progress }
            ?: all.firstOrNull { it.next != null }
        if (saga == null) spotlight.say(tv.string(R.string.cinema_marathons), tv.string(R.string.cinema_marathon_empty))
        else describe(saga)
    }

    private fun describe(saga: Marathon) {
        val count = tv.string(R.string.cinema_marathon_count, saga.completed, saga.items.size)
        val next = saga.next
        val text = when {
            saga.items.isEmpty() -> tv.string(R.string.cinema_marathon_empty_items)
            next == null -> tv.string(R.string.cinema_marathon_finished)
            saga.description.isNotBlank() && !saga.spoilerFree -> saga.description
            else -> tv.string(R.string.cinema_marathon_next, itemName(saga, next))
        }
        val cover = (next?.takeUnless(saga::hides)?.title ?: saga.cover)
        spotlight.say(saga.name, text, count, cover)
    }

    // region The list

    private fun showList(all: List<Marathon>) {
        val active = all.filter { it.next != null && it.completed > 0 }.maxByOrNull { it.progress } ?: all.firstOrNull { it.next != null }
        setActions(listOfNotNull(
            active?.let { saga -> tv.heroAction(R.string.cinema_marathon_continue, R.drawable.ic_play) { open(saga.id) } },
            tv.heroAction(R.string.cinema_marathon_new, R.drawable.ic_plus) {
                editMarathon(this, null) { name, description ->
                    marathonWork(this, scope, { store.create(name, description) }) { open(it.id) }
                }
            },
            tv.heroAction(R.string.marathon_search, R.drawable.ic_search) { startActivity(Intent(this, MarathonGeneratorActivity::class.java)) },
            tv.button(R.string.marathon_import) {
                startActivity(Intent(this, MarathonGeneratorActivity::class.java).putExtra(MarathonGeneratorActivity.OPEN_FILE, true))
            },
        ))
        val row = shelf ?: Shelf(tv, scope, CardShape.WIDE, tv.string(R.string.cinema_my_marathons)).also {
            shelf = it
            stage.add(it)
            it.onSelect = { model, _ -> describe(model.source as Marathon) }
        }
        row.submit(all.map { saga ->
            val cover = saga.next?.takeUnless(saga::hides)?.title ?: saga.cover
            CardModel(saga.id, saga.name, progress = saga.progress, source = saga, artKey = cover?.key,
                description = "${saga.name}, " + tv.string(R.string.cinema_marathon_count, saga.completed, saga.items.size),
                art = { still(cover) }, options = { manage(saga) }) { open(saga.id) }
        })
        val templates = starters ?: Shelf(tv, scope, CardShape.WIDE, tv.string(R.string.marathon_templates)).also {
            starters = it
            stage.add(it)
            it.onSelect = { model, _ ->
                val preset = model.source as MarathonGenerator.Preset
                spotlight.say(preset.name, tv.string(R.string.marathon_template_intro),
                    resources.getQuantityString(R.plurals.marathon_titles, preset.titles.size, preset.titles.size), preset.titles.first())
            }
        }
        templates.submit(MarathonGenerator.presets.mapIndexed { index, preset ->
            CardModel("preset/$index", preset.name, source = preset, art = { still(preset.titles.first()) }) {
                startActivity(Intent(this, MarathonGeneratorActivity::class.java).putExtra(MarathonGeneratorActivity.PRESET, index))
            }
        })
    }

    private fun open(id: String) {
        selectedId = id
        refresh()
    }

    private suspend fun still(title: CatalogTitle?): Bitmap? {
        if (title == null) return null
        val path = title.backdrop ?: repository.cachedBackdrop(title.key) ?: repository.details(title.key).value?.backdrop
        return repository.artwork(path, ArtSize.STILL) ?: repository.artwork(title.poster, ArtSize.POSTER)
    }

    // endregion
    // region The route

    private fun showRoute(saga: Marathon) {
        val next = saga.next
        setActions(listOfNotNull(
            next?.let { tv.heroAction(R.string.cinema_marathon_watch_next, R.drawable.ic_play) { watchItem(saga, it) } },
            tv.heroAction(R.string.cinema_marathon_add, R.drawable.ic_plus) { startActivity(SearchActivity.open(this)) },
            tv.heroAction(R.string.cinema_marathon_manage, R.drawable.ic_sliders_horizontal) { manage(saga) },
        ))
        val row = shelf ?: Shelf(tv, scope, CardShape.ROUTE, tv.string(R.string.cinema_marathon_order)).also {
            shelf = it
            stage.add(it)
        }
        val undated = saga.order == MarathonOrder.RELEASE && saga.items.any { it.date == null }
        row.rename(tv.string(if (undated) R.string.cinema_marathon_missing_dates else saga.order.label))
        row.onSelect = { model, card ->
            val item = model.source as MarathonItem
            val place = tv.string(R.string.cinema_marathon_place, row.index + 1, saga.items.size)
            if (saga.hides(item)) spotlight.say(tv.string(R.string.cinema_spoiler_pending), tv.string(R.string.cinema_spoiler_reveal_message), place)
            else spotlight.show(item.title, place, item.episode?.let { tv.string(R.string.cinema_episode_compact, item.season ?: 0, it) }) { card.bitmap }
        }
        val fresh = row.items.isEmpty()
        row.submit(saga.orderedItems.map { item ->
            val hidden = saga.hides(item)
            CardModel(
                item.key, itemName(saga, item), source = item, dimmed = item.done,
                detail = if (hidden) "" else item.title.year,
                badge = ratings[item.title.key]?.takeIf { item.episode == null && !hidden }?.let(::ratingBadge),
                mark = if (item.done) CardMark.DONE else if (item == next) CardMark.NEXT else null,
                art = { if (hidden) null else still(item.title) }, options = { itemOptions(saga, item) },
            ) { itemOptions(saga, item) }
        }, select = next?.key?.takeIf { fresh })
    }

    // endregion

    private fun itemName(saga: Marathon, item: MarathonItem): String = when {
        saga.hides(item) -> getString(R.string.cinema_spoiler_pending)
        item.season != null && item.episode != null ->
            getString(R.string.cinema_marathon_episode, item.title.title, item.season, item.episode)
        else -> item.title.title
    }

    private fun openItem(saga: Marathon, item: MarathonItem) = confirmSpoilerReveal(this, saga.hides(item)) {
        startActivity(TitleActivity.openMarathonItem(this, item))
    }

    private fun watchItem(saga: Marathon, item: MarathonItem) = confirmSpoilerReveal(this, saga.hides(item)) {
        streaming.open(StreamingTarget(item.title, item.season, item.episode))
    }

    private fun itemOptions(saga: Marathon, item: MarathonItem) {
        val index = saga.items.indexOf(item)
        val hidden = saga.hides(item)
        fun line(label: Int, symbol: Int, apart: Boolean = false, opens: Boolean = false, action: () -> Unit) =
            SheetRow(getString(label), symbol = symbol, apart = apart, opens = opens, action = action)
        val place = getString(R.string.cinema_marathon_place, saga.orderedItems.indexOf(item) + 1, saga.items.size)
        sheet(SheetPage(itemName(saga, item), listOfNotNull(item.title.year.takeUnless { hidden || it.isBlank() }, place).joinToString("   "),
            art = if (hidden) null else posterOf(item.title, repository)) {
            listOfNotNull(
                line(R.string.cinema_watch, R.drawable.ic_play, opens = true) { watchItem(saga, item) },
                line(R.string.cinema_detail, R.drawable.ic_info) { openItem(saga, item) },
                line(if (item.done) R.string.cinema_marathon_mark_pending else R.string.cinema_marathon_mark_done,
                    if (item.done) R.drawable.ic_rotate_ccw else R.drawable.ic_circle_check, apart = true) {
                    editItems(saga, item.key) { list -> list.map { if (it.key == item.key) it.copy(done = !it.done) else it } }
                },
                line(R.string.cinema_marathon_log_both, R.drawable.ic_calendar_check, opens = true) {
                    pickViewingDate(null, R.string.cinema_marathon_log_both, itemName(saga, item)) { date ->
                        marathonWork(this, scope, { store.completeAndLog(saga.id, item.key, date) }) { refresh(item.key) }
                    }
                }.takeIf { !item.done },
                line(R.string.marathon_complete_previous, R.drawable.ic_check_check, opens = true) { completePrevious(saga, item) }
                    .takeIf { saga.orderedItems.takeWhile { it.key != item.key }.any { !it.done } },
                line(R.string.cinema_marathon_earlier, R.drawable.ic_arrow_left, apart = true) { move(saga, item, -1) }
                    .takeIf { saga.order == MarathonOrder.MANUAL && index > 0 },
                line(R.string.cinema_marathon_later, R.drawable.ic_arrow_right, apart = index == 0) { move(saga, item, 1) }
                    .takeIf { saga.order == MarathonOrder.MANUAL && index < saga.items.lastIndex },
                line(R.string.cinema_marathon_remove_item, R.drawable.ic_trash_2, apart = true) {
                    editItems(saga, null) { list -> list.filterNot { it.key == item.key } }
                },
            )
        })
    }

    private fun completePrevious(saga: Marathon, item: MarathonItem) {
        glassDialog(this).setTitle(R.string.marathon_complete_previous)
            .setMessage(R.string.marathon_complete_previous_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                Sheet.of(this)?.dismiss()
                marathonWork(this, scope, {
                    store.update(saga.id) { current -> current.completePrevious(item.key) }
                }) { refresh(item.key) }
            }.show()
    }

    private fun move(saga: Marathon, item: MarathonItem, step: Int) = editItems(saga, item.key) { list ->
        val index = list.indexOfFirst { it.key == item.key }
        val target = index + step
        if (index < 0 || target !in list.indices) list else list.toMutableList().apply { add(target, removeAt(index)) }
    }

    private fun editItems(saga: Marathon, focus: String?, change: (List<MarathonItem>) -> List<MarathonItem>) {
        marathonWork(this, scope, { store.update(saga.id) { it.withItems(change(it.items)) } }) { refresh(focus) }
    }

    private fun manage(saga: Marathon) {
        val cover = saga.next?.takeUnless(saga::hides)?.title ?: saga.cover
        sheet(SheetPage(saga.name, getString(R.string.cinema_marathon_count, saga.completed, saga.items.size),
            art = cover?.let { SheetArt(SheetArt.Shape.WIDE) { still(it) } }) {
            listOf(
                SheetRow(getString(R.string.cinema_marathon_edit), symbol = R.drawable.ic_pencil, opens = true) {
                    editMarathon(this, saga) { name, description ->
                        Sheet.of(this)?.dismiss()
                        marathonWork(this, scope, { store.update(saga.id) { it.copy(name = name, description = description) } }) { refresh() }
                    }
                },
                SheetRow(getString(R.string.cinema_marathon_sort), symbol = R.drawable.ic_arrow_up_down, opens = true) {
                    chooseMarathonOrder(this, saga) { changeOrder(saga, it) }
                },
                SheetRow(getString(if (saga.spoilerFree) R.string.cinema_marathon_unhide else R.string.cinema_marathon_hide),
                    symbol = if (saga.spoilerFree) R.drawable.ic_eye else R.drawable.ic_eye_off) {
                    marathonWork(this, scope, { store.update(saga.id) { it.copy(spoilerFree = !it.spoilerFree) } }) { refresh() }
                },
                SheetRow(getString(R.string.cinema_marathon_delete), symbol = R.drawable.ic_trash_2, apart = true, opens = true) {
                    glassDialog(this).setTitle(R.string.cinema_marathon_delete)
                        .setMessage(getString(R.string.cinema_marathon_delete_confirm, saga.name))
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.cinema_marathon_delete) { _, _ ->
                            Sheet.of(this)?.dismiss()
                            marathonWork(this, scope, { store.remove(saga.id) }) { selectedId = null; refresh() }
                        }.show()
                },
            )
        })
    }

    private fun changeOrder(saga: Marathon, order: MarathonOrder) {
        orderJob?.cancel()
        orderJob = scope.launch {
            try {
                val dates = mutableMapOf<String, LocalDate>()
                if (order == MarathonOrder.RELEASE) {
                    val missing = saga.items.filter { it.date == null }
                    for ((key, titles) in missing.filter { it.episode == null }.groupBy { it.title.key }) {
                        val date = repository.details(key).value?.title?.releaseDate ?: continue
                        titles.forEach { dates[it.key] = date }
                    }
                    for ((group, items) in missing.filter { it.episode != null }.groupBy { it.title.key to checkNotNull(it.season) }) {
                        val episodes = repository.episodes(group.first, group.second).value.orEmpty().associateBy { it.number }
                        items.forEach { item -> episodes[item.episode]?.airDate?.let { dates[item.key] = it } }
                    }
                }
                withContext(Dispatchers.IO) {
                    store.update(saga.id) { entry ->
                        entry.copy(order = order.takeIf { it in entry.orders } ?: entry.order, items = entry.items.map { item ->
                            item.copy(date = item.date ?: dates[item.key])
                        })
                    }
                }
                if (!isFinishing && selectedId == saga.id) refresh()
            } catch (_: IOException) {
                Toast.makeText(this@MarathonActivity, R.string.cinema_marathon_error, Toast.LENGTH_SHORT).show()
            } catch (_: JSONException) {
                Toast.makeText(this@MarathonActivity, R.string.cinema_marathon_error, Toast.LENGTH_SHORT).show()
            } catch (_: android.database.sqlite.SQLiteException) {
                Toast.makeText(this@MarathonActivity, R.string.cinema_marathon_error, Toast.LENGTH_SHORT).show()
            }
        }
    }

    companion object {
        private const val NOT_SHOWN = "none"
        internal fun open(context: Context, id: String) = Intent(context, MarathonActivity::class.java).putExtra("marathon", id)
    }
}

internal fun chooseMarathonOrder(activity: Activity, saga: Marathon, action: (MarathonOrder) -> Unit) {
    activity.sheet(SheetPage(activity.getString(R.string.cinema_marathon_sort), saga.name) {
        saga.orders.map { order ->
            SheetRow(activity.getString(order.label), symbol = order.symbol, checked = order == saga.order) { if (order != saga.order) action(order) }
        }
    })
}

private val MarathonOrder.symbol: Int get() = when (this) {
    MarathonOrder.MANUAL -> R.drawable.ic_move
    MarathonOrder.RELEASE -> R.drawable.ic_calendar_days
    MarathonOrder.CHRONOLOGICAL -> R.drawable.ic_route
}

internal fun confirmSpoilerReveal(activity: Activity, hidden: Boolean, action: () -> Unit) {
    if (!hidden) {
        action()
        return
    }
    glassDialog(activity).setTitle(R.string.cinema_spoiler_reveal)
        .setMessage(R.string.cinema_spoiler_reveal_message)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(R.string.cinema_spoiler_reveal) { _, _ -> action() }.show()
}

internal fun addToMarathon(activity: Activity, scope: CoroutineScope, items: List<MarathonItem>, saved: () -> Unit = {}) {
    val store = MarathonStore(activity)
    var page: SheetPage? = null
    fun save(id: String) = marathonWork(activity, scope, {
        store.update(id) { it.withItems((it.items + items).distinctBy(MarathonItem::key)) }
    }) {
        Toast.makeText(activity, R.string.cinema_marathon_saved, Toast.LENGTH_SHORT).show()
        // When the list came from another page of options, the sheet returns to it.
        if (Sheet.of(activity)?.page === page) Sheet.of(activity)?.back()
        saved()
    }
    marathonWork(activity, scope, store::all) { all ->
        val keys = items.map(MarathonItem::key)
        page = SheetPage(activity.getString(R.string.cinema_marathon_add_to), items.singleOrNull()?.title?.title) {
            all.map { saga ->
                val inside = saga.items.map(MarathonItem::key).containsAll(keys)
                SheetRow(saga.name, activity.resources.getQuantityString(R.plurals.marathon_titles, saga.items.size, saga.items.size),
                    symbol = R.drawable.ic_route, checked = inside, stays = true, tag = saga.id) { save(saga.id) }
            } + SheetRow(activity.getString(R.string.cinema_marathon_new), symbol = R.drawable.ic_plus, apart = true, opens = true) {
                editMarathon(activity, null) { name, description ->
                    marathonWork(activity, scope, { store.create(name, description) }) { save(it.id) }
                }
            }
        }.also { activity.sheet(it) }
    }
}

internal fun editMarathon(activity: Activity, existing: Marathon?, save: (String, String) -> Unit) {
    val tv = Cinema(activity)
    val form = tv.column()
    val title = EditText(activity).apply {
        setHint(R.string.cinema_marathon_name)
        isSingleLine = true
        filters = arrayOf(InputFilter.LengthFilter(70))
        setText(existing?.name.orEmpty())
    }
    val description = EditText(activity).apply {
        setHint(R.string.cinema_marathon_description)
        maxLines = 3
        filters = arrayOf(InputFilter.LengthFilter(350))
        setText(existing?.description.orEmpty())
    }
    tv.add(form, title)
    tv.add(form, description, Gap.BUTTON)
    val dialog = glassDialog(activity)
        .setTitle(if (existing == null) R.string.cinema_marathon_new else R.string.cinema_marathon_edit)
        .setView(form).setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(R.string.save, null).show()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val name = title.text.toString().trim()
        if (name.isBlank()) title.error = activity.getString(R.string.cinema_marathon_name)
        else {
            save(name, description.text.toString().trim())
            dialog.dismiss()
        }
    }
}

internal fun <T> marathonWork(
    activity: Activity, scope: CoroutineScope, work: () -> T,
    onFailure: () -> Unit = { Toast.makeText(activity, R.string.cinema_marathon_error, Toast.LENGTH_SHORT).show() },
    done: (T) -> Unit,
) {
    scope.launch {
        try {
            val value = withContext(Dispatchers.IO) { work() }
            if (!activity.isFinishing) done(value)
        } catch (_: IOException) {
            onFailure()
        } catch (_: JSONException) {
            onFailure()
        } catch (_: android.database.sqlite.SQLiteException) {
            onFailure()
        }
    }
}

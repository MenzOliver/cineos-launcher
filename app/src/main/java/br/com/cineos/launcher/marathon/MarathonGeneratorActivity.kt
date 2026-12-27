package br.com.cineos.launcher.marathon

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.text.TextUtils
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import br.com.cineos.launcher.R
import br.com.cineos.launcher.catalog.CatalogTitle
import br.com.cineos.launcher.catalog.CollectionRef
import br.com.cineos.launcher.catalog.MediaKey
import br.com.cineos.launcher.catalog.TmdbRepository
import br.com.cineos.launcher.catalog.TmdbRepository.ArtSize
import br.com.cineos.launcher.personal.PersonalStore
import br.com.cineos.launcher.personal.ratingBadge
import br.com.cineos.launcher.ui.CardMark
import br.com.cineos.launcher.ui.CardModel
import br.com.cineos.launcher.ui.CardShape
import br.com.cineos.launcher.ui.Cinema
import br.com.cineos.launcher.ui.CinemaActivity
import br.com.cineos.launcher.ui.ControlRow
import br.com.cineos.launcher.ui.Gap
import br.com.cineos.launcher.ui.Shelf
import br.com.cineos.launcher.ui.Stage
import br.com.cineos.launcher.ui.veil
import br.com.cineos.launcher.ui.glassDialog
import br.com.cineos.launcher.ui.SheetPage
import br.com.cineos.launcher.ui.SheetRow
import br.com.cineos.launcher.ui.posterOf
import br.com.cineos.launcher.ui.sheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.IOException
import java.time.format.DateTimeParseException

/** Finds a franchise or reads a file, then lets the viewer choose what enters before anything is saved. */
class MarathonGeneratorActivity : CinemaActivity() {
    private val scope = MainScope()
    private val tv by lazy { Cinema(this) }
    private val repository by lazy { TmdbRepository.get(this) }
    private lateinit var stage: Stage
    private lateinit var title: TextView
    private lateinit var text: TextView
    private lateinit var actions: LinearLayout
    private lateinit var controls: ControlRow
    private var work: Job? = null
    private var light: Job? = null
    private var saving = false
    private var draft: Marathon? = null
    private var ratings = emptyMap<MediaKey, Double>()
    private var direct = false
    private val excluded = mutableSetOf<String>()
    private var query = ""
    private var collections = emptyList<CollectionRef>()
    private var searchMessage: Int? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        createStage()
        val preset = MarathonGenerator.presets.getOrNull(intent.getIntExtra(PRESET, -1))
        if (preset != null) {
            direct = true
            prepare { preset.draft() }
            return
        }
        showSources()
        if (savedInstanceState != null) return
        if (intent.getBooleanExtra(OPEN_FILE, false)) openFile() else searchDialog()
    }

    override fun onStart() {
        super.onStart()
        stage.awake = true
    }

    override fun onStop() {
        stage.awake = false
        super.onStop()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (saving) return
        if (stage.inDeck && stage.back(controls)) return
        work?.cancel()
        if (draft != null && !direct) {
            draft = null
            excluded.clear()
            showSources()
        } else super.onBackPressed()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun createStage() {
        stage = Stage(tv).apply {
            rest = tv.px(206)
            line = tv.px(Gap.SECTION)
            firstRowRests = true
        }
        val header = tv.column()
        title = tv.heading("", 30).apply {
            letterSpacing = -.02f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        text = tv.text("", 15, 500, tv.soft).apply { maxLines = 2 }
        actions = tv.row()
        tv.add(header, title)
        tv.add(header, text, Gap.TEXT)
        header.addView(actions, LinearLayout.LayoutParams(-2, -2).apply { topMargin = tv.px(Gap.BLOCK) })
        stage.overlay(header, FrameLayout.LayoutParams(-1, -2).apply {
            leftMargin = tv.safe
            rightMargin = tv.safe
            topMargin = tv.px(Gap.EDGE)
        })
        controls = ControlRow(actions) { (0 until actions.childCount).map(actions::getChildAt) }
        stage.header = listOf(controls)
        stage.onTravel = { progress ->
            header.veil((1f - progress * 2f).coerceIn(0f, 1f))
            header.translationY = -tv.px(40) * progress
        }
        setContentView(stage)
    }

    private fun setActions(vararg buttons: Button) {
        val tag = actions.focusedChild?.tag
        actions.removeAllViews()
        buttons.forEach { tv.append(actions, it) }
        stage.settle()
        if (!stage.inDeck) (tag?.let { actions.findViewWithTag<View>(it) } ?: actions.getChildAt(0))?.let(controls::take)
    }

    private fun showSources() {
        title.setText(R.string.marathon_generate)
        text.text = searchMessage?.let(::getString) ?: if (query.isBlank()) getString(R.string.marathon_sources_intro)
            else getString(R.string.search_results, query)
        if (stage.inDeck) stage.focus(controls)
        stage.clearDeck()
        setActions(
            tv.heroAction(R.string.marathon_search, R.drawable.ic_search, action = ::searchDialog).apply { tag = "search" },
            tv.button(R.string.marathon_import, action = ::openFile).apply { tag = "file" },
        )
        val found = collections.map { collection ->
            CardModel("collection/${collection.id}", collection.name, art = { repository.artwork(collection.backdrop, ArtSize.STILL) }) {
                prepare {
                    val entries = repository.collection(collection.id).value.orEmpty().distinctBy { it.key }
                    if (entries.isEmpty()) throw IOException("Collection unavailable")
                    Marathon(name = collection.name.take(70), description = "",
                        items = entries.map { MarathonItem(it) }, order = MarathonOrder.RELEASE, spoilerFree = true)
                }
            }
        }
        found.chunked(4).forEachIndexed { index, chunk -> wall(chunk, index) }
        if (found.isNotEmpty()) stage.firstShelf()?.let(stage::focus)
        else wall(MarathonGenerator.presets.mapIndexed { index, preset ->
            CardModel("preset/$index", preset.name, art = { still(preset.titles.first()) }) { prepare { preset.draft() } }
        }, 0, getString(R.string.marathon_templates))
    }

    private fun wall(cards: List<CardModel>, index: Int, heading: String? = null) {
        val shelf = Shelf(tv, scope, CardShape.STILL, heading, grid = true)
        shelf.onSelect = { _, card ->
            light?.cancel()
            card.bitmap?.let { art ->
                light = scope.launch {
                    delay(240)
                    stage.scene.tint(repository.glass(art))
                }
            }
        }
        stage.add(shelf, top = if (index == 0) 0 else Gap.ROW)
        shelf.submit(cards)
    }

    private suspend fun still(title: CatalogTitle): Bitmap? {
        val path = title.backdrop ?: repository.cachedBackdrop(title.key) ?: repository.details(title.key).value?.backdrop
        return repository.artwork(path, ArtSize.STILL) ?: repository.artwork(title.poster, ArtSize.POSTER)
    }

    private fun searchDialog() {
        val form = tv.column()
        val input = EditText(this).apply {
            isSingleLine = true
            filters = arrayOf(android.text.InputFilter.LengthFilter(100))
            setHint(R.string.marathon_search_hint)
            setText(query)
        }
        tv.add(form, input)
        glassDialog(this).setTitle(R.string.marathon_search).setView(form)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.marathon_search) { _, _ ->
                val value = input.text.toString().trim()
                if (value.isBlank()) return@setPositiveButton
                work?.cancel()
                query = value
                collections = emptyList()
                searchMessage = R.string.catalog_loading
                showSources()
                work = scope.launch {
                    val result = repository.searchCollections(value)
                    collections = result.value.orEmpty().take(12)
                    searchMessage = when {
                        result.value == null -> R.string.marathon_search_error
                        collections.isEmpty() -> R.string.marathon_search_empty
                        else -> null
                    }
                    showSources()
                }
            }.show()
    }

    @Suppress("DEPRECATION")
    private fun openFile() {
        work?.cancel()
        val mimeTypes = arrayOf("application/json", "text/plain", "application/octet-stream")
        for (action in listOf(Intent.ACTION_OPEN_DOCUMENT, Intent.ACTION_GET_CONTENT)) {
            try {
                startActivityForResult(Intent(action).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                    .putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes), FILE_REQUEST)
                return
            } catch (_: ActivityNotFoundException) {
                continue
            }
        }
        Toast.makeText(this, R.string.marathon_file_picker_error, Toast.LENGTH_LONG).show()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != FILE_REQUEST || resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        prepare(R.string.marathon_import_error) {
            withContext(Dispatchers.IO) {
                contentResolver.openInputStream(uri)?.use(MarathonGenerator::read)
                    ?: throw IOException("File unavailable")
            }
        }
    }

    private fun prepare(error: Int = R.string.cinema_marathon_error, source: suspend () -> Marathon) {
        work?.cancel()
        work = scope.launch {
            if (stage.inDeck) stage.focus(controls)
            stage.clearDeck()
            title.setText(R.string.marathon_generate)
            text.setText(R.string.catalog_loading)
            setActions(tv.button(android.R.string.cancel) { work?.cancel(); if (direct) finish() else showSources() })
            try {
                val candidate = source()
                draft = withContext(Dispatchers.IO) {
                    val history = PersonalStore.get(this@MarathonGeneratorActivity).snapshot()
                    ratings = history.records.mapNotNull { record -> record.tmdbRating?.let { record.key to it } }.toMap()
                    MarathonGenerator.matchHistory(candidate, history)
                }
                excluded.clear()
                showDraft()
            } catch (_: IOException) { showFailure(error) }
            catch (_: JSONException) { showFailure(error) }
            catch (_: IllegalArgumentException) { showFailure(error) }
            catch (_: DateTimeParseException) { showFailure(error) }
            catch (_: SecurityException) { showFailure(error) }
            catch (_: android.database.sqlite.SQLiteException) { showFailure(R.string.personal_read_error) }
        }
    }

    private fun showFailure(error: Int) {
        Toast.makeText(this, error, Toast.LENGTH_LONG).show()
        direct = false
        showSources()
    }

    private fun showDraft(focus: String? = null) {
        val current = draft ?: return
        val selected = current.items.filterNot { it.key in excluded }
        title.text = current.name
        text.text = listOf(getString(R.string.marathon_selection, selected.size, selected.count { it.done }), current.description)
            .filter(String::isNotBlank).joinToString("    ")
        val cards = current.orderedItems.map { item ->
            val name = if (item.season == null) item.title.title else
                getString(R.string.cinema_marathon_episode, item.title.title, item.season, item.episode)
            val out = item.key in excluded
            CardModel(item.key, name, dimmed = out,
                detail = if (out) getString(R.string.marathon_excluded) else item.title.year,
                badge = ratings[item.title.key]?.takeIf { item.episode == null }?.let(::ratingBadge),
                mark = if (item.done) CardMark.DONE else null,
                art = { still(item.title) }, options = { itemOptions(current, item, name) },
            ) {
                // OK includes or leaves out. The other choices are in the menu of the card.
                if (!excluded.add(item.key)) excluded.remove(item.key)
                showDraft(item.key)
            }
        }
        val rows = cards.chunked(4)
        val shelves = (0 until stage.deck.childCount).map(stage.deck::getChildAt).filterIsInstance<Shelf>()
        if (shelves.size == rows.size) shelves.zip(rows).forEach { (shelf, row) -> shelf.submit(row, focus?.takeIf { key -> row.any { it.key == key } }) }
        else {
            stage.clearDeck()
            rows.forEachIndexed { index, row -> wall(row, index) }
        }
        setActions(
            tv.heroAction(R.string.marathon_save, R.drawable.ic_check) {
                if (selected.isEmpty()) Toast.makeText(this, R.string.marathon_select_one, Toast.LENGTH_SHORT).show()
                else save(current.withItems(selected))
            }.apply { tag = SAVE },
            tv.heroAction(current.order.label, R.drawable.ic_arrow_up_down) {
                chooseMarathonOrder(this, current) {
                    draft = current.withOrder(it)
                    showDraft()
                }
            }.apply { tag = "order" },
            tv.heroAction(R.string.cinema_marathon_edit, R.drawable.ic_pencil) {
                editMarathon(this, current) { name, description ->
                    draft = current.copy(name = name, description = description)
                    showDraft()
                }
            }.apply { tag = "edit" },
        )
        // The focus goes with the title, even when it moved to another row.
        if (focus != null) (0 until stage.deck.childCount).map(stage.deck::getChildAt).filterIsInstance<Shelf>()
            .firstOrNull { it.select(focus) }?.let(stage::arrived)
    }

    private fun itemOptions(current: Marathon, item: MarathonItem, title: String) {
        val index = current.items.indexOf(item)
        fun shift(offset: Int) {
            draft = current.copy(items = current.items.toMutableList().apply { add(index + offset, removeAt(index)) })
            showDraft(item.key)
        }
        sheet(SheetPage(title, art = posterOf(item.title, repository).takeUnless { current.hides(item) }) {
            listOfNotNull(
                SheetRow(getString(if (item.key in excluded) R.string.marathon_include else R.string.marathon_exclude),
                    symbol = if (item.key in excluded) R.drawable.ic_plus else R.drawable.ic_eye_off) {
                    if (!excluded.add(item.key)) excluded.remove(item.key)
                    showDraft(item.key)
                },
                SheetRow(getString(R.string.cinema_marathon_earlier), symbol = R.drawable.ic_arrow_left) { shift(-1) }
                    .takeIf { current.order == MarathonOrder.MANUAL && index > 0 },
                SheetRow(getString(R.string.cinema_marathon_later), symbol = R.drawable.ic_arrow_right) { shift(1) }
                    .takeIf { current.order == MarathonOrder.MANUAL && index < current.items.lastIndex },
            )
        })
    }

    private fun save(preview: Marathon) {
        if (saving) return
        saving = true
        marathonWork(this, scope, { MarathonStore(this).create(preview) }, onFailure = {
            saving = false
            Toast.makeText(this, R.string.cinema_marathon_error, Toast.LENGTH_SHORT).show()
        }) {
            startActivity(MarathonActivity.open(this, it.id).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            finish()
        }
    }

    companion object {
        internal const val OPEN_FILE = "open_marathon_json"
        internal const val PRESET = "marathon_preset"
        private const val FILE_REQUEST = 90
        private const val SAVE = "save"
    }
}

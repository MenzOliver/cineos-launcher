package br.com.cineos.launcher.catalog

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import br.com.cineos.launcher.R
import br.com.cineos.launcher.catalog.TmdbRepository.ArtSize
import br.com.cineos.launcher.ui.CardModel
import br.com.cineos.launcher.ui.CardShape
import br.com.cineos.launcher.ui.Cinema
import br.com.cineos.launcher.ui.CinemaActivity
import br.com.cineos.launcher.ui.ControlRow
import br.com.cineos.launcher.ui.Gap
import br.com.cineos.launcher.ui.Shelf
import br.com.cineos.launcher.ui.Stage
import br.com.cineos.launcher.ui.veil
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONException

/** Search on its own page: the field on top, results below while the words are still being typed. */
class SearchActivity : CinemaActivity() {
    private val scope = MainScope()
    private val tv by lazy { Cinema(this) }
    private val repository by lazy { TmdbRepository.get(this) }
    private val preferences by lazy { getSharedPreferences("cineos-search", MODE_PRIVATE) }
    private val menu by lazy { TitleActions(this, scope) }
    private lateinit var stage: Stage
    private lateinit var field: EditText
    private lateinit var fieldZone: ControlRow
    private lateinit var recentZone: ControlRow
    private lateinit var navigation: ControlRow
    private lateinit var message: TextView
    private lateinit var history: LinearLayout
    private var typing: Job? = null
    private var tint: Job? = null
    private var query = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        stage = Stage(tv).apply {
            rest = tv.px(TOP)
            line = tv.px(40)
            firstRowRests = true
        }
        field = EditText(this).apply {
            setHint(R.string.search_hint)
            isSingleLine = true
            setTextSize(TypedValue.COMPLEX_UNIT_PX, tv.px(24f))
            filters = arrayOf(InputFilter.LengthFilter(120))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setPadding(tv.px(Gap.CARD), tv.px(Gap.BUTTON), tv.px(Gap.CARD), tv.px(Gap.BUTTON))
            setText(savedInstanceState?.getString("query").orEmpty())
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(text: Editable) = schedule(text.toString().trim())
            })
            setOnEditorActionListener { _, action, _ ->
                getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
                // Back on the Fire TV keyboard asks for the previous field. Here it only closes the keyboard.
                if (action != EditorInfo.IME_ACTION_PREVIOUS) enterResults()
                true
            }
            // The field gives the arrows back to the page, except between its own letters.
            setOnKeyListener { _, key, event ->
                val down = event.action == KeyEvent.ACTION_DOWN
                when (key) {
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (down && !(text.isBlank() && stage.focus(recentZone))) enterResults()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> { if (down) stage.focus(navigation); true }
                    // At the ends of the text there is nothing beside the field.
                    KeyEvent.KEYCODE_DPAD_LEFT -> selectionStart == 0 && selectionEnd == 0
                    KeyEvent.KEYCODE_DPAD_RIGHT -> selectionStart == text.length && selectionEnd == text.length
                    else -> false
                }
            }
        }
        val header = tv.column()
        header.addView(field, LinearLayout.LayoutParams(tv.px(560), -2))
        history = tv.row()
        header.addView(history, LinearLayout.LayoutParams(-2, -2).apply { topMargin = tv.px(Gap.BUTTON) })
        stage.overlay(header, FrameLayout.LayoutParams(-1, -2).apply {
            leftMargin = tv.safe
            topMargin = tv.px(78)
        })
        message = tv.text("", 16, color = tv.soft).apply {
            visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        stage.overlay(message, FrameLayout.LayoutParams(tv.px(560), -2).apply {
            leftMargin = tv.safe
            topMargin = tv.px(TOP)
        })
        navigation = stage.navigation(null, { tab, pressed -> tab.open(this, pressed = pressed) }, ::showControlCenter)
        fieldZone = ControlRow(field, preferred = { field }) { listOf(field) }
        recentZone = ControlRow(history) { (0 until history.childCount).map(history::getChildAt) }
        stage.header = listOf(navigation, fieldZone, recentZone)
        stage.onTravel = { progress ->
            header.veil((1f - progress * 1.8f).coerceIn(0f, 1f))
            navigation.area.veil((1f - progress * 2f).coerceIn(0f, 1f))
        }
        setContentView(stage)
        showHistory()
        field.requestFocus()
        if (field.text.isNotEmpty()) schedule(field.text.toString().trim())
        else {
            showTrending()
            field.postDelayed({
                if (hasWindowFocus() && field.isFocused) getSystemService(InputMethodManager::class.java)?.showSoftInput(field, 0)
            }, 350)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("query", field.text.toString())
    }

    override fun onStart() {
        super.onStart()
        stage.awake = true
    }

    override fun onStop() {
        stage.awake = false
        super.onStop()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (stage.inDeck) {
            stage.focusDeckTop()
            field.requestFocus()
            stage.arrived(fieldZone)
        } else super.onBackPressed()
    }

    private var enterWhenReady = false
    /** Ends the pause of [schedule] at once, for whoever says that the text is ready. */
    private var written = Job()

    private fun enterResults() {
        if (typing?.isActive == true) {
            enterWhenReady = true
            written.complete()
            return
        }
        val first = stage.firstShelf()
        if (first != null) {
            if (query.isNotEmpty()) remember(query)
            stage.focus(first)
        } else if (history.isShown && history.childCount > 0) history.getChildAt(0).requestFocus()
    }

    private fun schedule(text: String) {
        if (text == query) return
        typing?.cancel()
        enterWhenReady = false
        val ready = Job().also { written = it }
        typing = scope.launch {
            withTimeoutOrNull(TYPING_PAUSE) { ready.join() }
            query = text
            if (text.isEmpty()) return@launch showTrending()
            if (text.length < 2) return@launch say(tv.string(R.string.search_typing))
            val result = repository.page(null, text, 1)
            val titles = result.value?.titles.orEmpty()
            if (titles.isEmpty()) say(result.error?.let { tv.string(it.message()) } ?: tv.string(R.string.search_nothing, text))
            else grid(tv.string(R.string.search_results, text), titles) { repository.page(null, text, it).value }
        }
    }

    private fun showTrending() {
        typing?.cancel()
        typing = scope.launch {
            val titles = repository.trending()
            if (query.isEmpty() && titles.isNotEmpty()) grid(tv.string(R.string.cinema_reason_trending), titles.take(COLUMNS * 2), null)
        }
    }

    private fun say(text: String) {
        stage.clearDeck()
        message.text = text
        message.visibility = View.VISIBLE
    }

    private fun grid(heading: String, first: List<CatalogTitle>, more: (suspend (Int) -> CatalogPage?)?) {
        message.visibility = View.GONE
        stage.clearDeck()
        val titles = first.toMutableList()
        val rows = mutableListOf<Shelf>()
        var page = 2
        var loading = false
        fun render() {
            titles.chunked(COLUMNS).forEachIndexed { index, chunk ->
                val shelf = rows.getOrNull(index) ?: Shelf(tv, scope, CardShape.POSTER, if (index == 0) heading else null, grid = true).also {
                    rows += it
                    stage.add(it, top = if (index == 0) 0 else Gap.ROW)
                    it.onSelect = { _, card -> light(card.bitmap) }
                }
                shelf.submit(chunk.map(::card))
            }
            stage.illuminate()
        }
        stage.onZone = { zone ->
            if (more != null && !loading && page <= 5 && rows.indexOf(zone) >= rows.size - 2) {
                loading = true
                scope.launch {
                    val next = more(page)?.titles.orEmpty()
                    loading = false
                    page++
                    val known = titles.mapTo(hashSetOf()) { it.key }
                    if (rows.firstOrNull()?.isAttachedToWindow == true && titles.addAll(next.filter { known.add(it.key) })) render()
                }
            }
        }
        render()
        if (enterWhenReady) {
            enterWhenReady = false
            stage.firstShelf()?.let(stage::focus)
        }
    }

    /** The room takes the colour of the poster in focus. */
    private fun light(art: android.graphics.Bitmap?) {
        tint?.cancel()
        if (art == null) return
        tint = scope.launch {
            delay(260)
            stage.scene.tint(repository.glass(art))
        }
    }

    private fun card(title: CatalogTitle) = CardModel(
        key = "${title.key.kind.path}/${title.key.id}", title = title.title, source = title,
        description = listOf(title.title, title.year).filter(String::isNotBlank).joinToString(", "),
        art = { repository.artwork(title.poster, ArtSize.POSTER) }, options = { menu.open(title) },
    ) {
        if (query.isNotEmpty()) remember(query)
        startActivity(TitleActivity.open(this, title))
    }

    private fun recent(): List<String> = try {
        JSONArray(preferences.getString("recent", "[]")).let { list -> List(list.length()) { list.getString(it) } }
    } catch (_: JSONException) {
        emptyList()
    }

    private fun remember(text: String) {
        val list = (listOf(text) + recent().filterNot { it.equals(text, ignoreCase = true) }).take(5)
        preferences.edit().putString("recent", JSONArray(list).toString()).apply()
        showHistory()
    }

    private fun showHistory() {
        if (history.hasFocus()) return
        history.removeAllViews()
        recent().forEach { text ->
            tv.append(history, tv.button(text.take(26), subtle = true) {
                field.setText(text)
                field.setSelection(field.length())
                field.requestFocus()
                written.complete()
            }, Gap.LINE)
        }
        // The first word starts on the left edge of the page, like everything else.
        (history.layoutParams as LinearLayout.LayoutParams).marginStart = -tv.tuck
        history.visibility = if (history.childCount == 0) View.GONE else View.VISIBLE
    }

    companion object {
        private const val COLUMNS = 7
        private const val TOP = 204
        /** On the keyboard of the TV, the arrows take a while from one letter to the next. */
        private const val TYPING_PAUSE = 900L

        internal fun open(context: Context): Intent = Intent(context, SearchActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
    }
}

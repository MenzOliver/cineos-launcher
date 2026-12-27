package br.com.cineos.launcher.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.text.TextUtils
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import br.com.cineos.launcher.R
import android.graphics.drawable.Drawable

/** Sections on the left, what they contain on the right. Moving through the sections already shows their contents. */
@SuppressLint("ViewConstructor")
internal class SettingsPage(private val tv: Cinema) : FrameLayout(tv.context) {
    class Section(
        val key: String, val title: CharSequence, val summary: CharSequence, val text: CharSequence, val symbol: Int,
        val extra: (() -> View)? = null,
        /** Takes the whole side of the screen, for what a list of lines cannot do. */
        val panel: (() -> OrderPanel)? = null,
        val rows: () -> List<SheetRow>,
    )

    private val scene = SceneView(context, tv.surface)
    private val index = SheetList(tv, grouped = false)
    private val detail = SheetList(tv)
    private val title = tv.heading("", 24)
    private val text = tv.text("", 14, color = tv.soft).apply {
        setLineSpacing(tv.px(Gap.LINE).toFloat(), 1f)
        maxLines = 4
        ellipsize = TextUtils.TruncateAt.END
    }
    private val extra = FrameLayout(context)
    private val words = tv.column()
    private val pane = tv.column()
    private var panel: OrderPanel? = null
    private var sections = emptyList<Section>()
    private var current: String? = null
    /** The section that is open, to be given back when the page is built again. */
    var section: String?
        get() = current
        set(value) { current = value }

    init {
        addView(scene, LayoutParams(-1, -1))
        addView(tv.heading(tv.string(R.string.launcher_settings), 30).apply { letterSpacing = -.02f }, LayoutParams(-2, -2).apply {
            leftMargin = tv.safe
            topMargin = tv.px(Gap.SECTION)
        })
        addView(index, LayoutParams(tv.px(282), -1).apply {
            leftMargin = tv.safe - tv.px(Gap.BUTTON)
            topMargin = tv.px(84)
            bottomMargin = tv.px(Gap.BLOCK)
        })
        pane.apply {
            background = glassPanel(this, tv.px(20).toFloat(), Pane.DENSE)
            // A long list passes behind the title, never over it.
            clipChildren = true
            setPadding(tv.px(Gap.BLOCK), tv.px(Gap.ROW), tv.px(Gap.BLOCK), tv.px(Gap.BLOCK))
        }
        val inset = tv.px(Gap.BLOCK)
        for (view in listOf<View>(title, text, extra)) words.addView(view, LinearLayout.LayoutParams(-1, -2).apply {
            leftMargin = inset
            rightMargin = inset
            topMargin = tv.px(when (view) { title -> 0; text -> Gap.TEXT; else -> Gap.ROW })
        })
        pane.addView(words, LinearLayout.LayoutParams(-1, -2))
        pane.addView(detail, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = tv.px(Gap.BUTTON) })
        addView(pane, LayoutParams(-1, -1).apply {
            leftMargin = tv.px(352)
            rightMargin = tv.safe
            topMargin = tv.px(Gap.SECTION)
            bottomMargin = tv.px(Gap.SECTION)
        })
    }

    /** The room keeps the light of the page behind it, and answers at once when another backdrop is chosen. */
    fun light(glass: Bitmap) {
        scene.tint(glass)
        panel?.light()
    }

    /** The picture of a line of the open section, when it is ready. */
    fun picture(tag: Any, art: Drawable) = detail.icon(tag, art)

    override fun setVisibility(visibility: Int) {
        if (visibility == View.VISIBLE && this.visibility != View.VISIBLE) SceneView.lastGlass?.let(::light)
        if (visibility != View.VISIBLE) panel?.back()
        super.setVisibility(visibility)
    }

    fun show(next: List<Section>) {
        sections = next
        index.show(next.map { section ->
            SheetRow(section.title, section.summary, symbol = section.symbol, tag = section.key, onFocus = { open(section.key) }) { enter() }
        })
        open(current ?: next.first().key, force = true)
    }

    private fun open(key: String, force: Boolean = false) {
        if (current == key && !force) return
        current = key
        val section = sections.firstOrNull { it.key == key } ?: return
        index.mark(key)
        title.text = section.title
        text.text = section.text
        extra.removeAllViews()
        section.extra?.let { extra.addView(it()) }
        extra.visibility = if (section.extra == null) View.GONE else View.VISIBLE
        val wanted = section.panel
        // The panel keeps its own state, so a refresh of the page does not build it again.
        if (wanted == null || panel == null) {
            panel?.let(pane::removeView)
            panel = wanted?.invoke()?.also { pane.addView(it, LinearLayout.LayoutParams(-1, 0, 1f)) }
        }
        for (view in listOf<View>(words, detail)) view.visibility = if (panel == null) View.VISIBLE else View.GONE
        detail.show(if (panel == null) section.rows() else emptyList())
    }

    fun focusCurrent() {
        panel?.back()
        (index.findViewWithTag<View>(current) ?: index.first())?.requestFocus()
    }

    private fun enter(): Boolean = panel?.enter() ?: (detail.checked() ?: detail.first())?.requestFocus() == true

    fun back(): Boolean {
        if (panel?.back() == true) return true
        if (!pane.hasFocus()) return false
        focusCurrent()
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val sideways = event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
        if (!sideways || !event.hasNoModifiers()) return super.dispatchKeyEvent(event)
        if (panel?.hasFocus() == true && panel?.dispatchKeyEvent(event) == true) return true
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && index.hasFocus()) enter()
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT && pane.hasFocus()) focusCurrent()
        }
        return true
    }
}

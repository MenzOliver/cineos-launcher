package br.com.cineos.launcher.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.StateListDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.View
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import br.com.cineos.launcher.R
import br.com.cineos.launcher.catalog.CatalogTitle
import br.com.cineos.launcher.catalog.TmdbRepository
import br.com.cineos.launcher.catalog.TmdbRepository.ArtSize
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** One line of a sheet. A [heading] only names the lines below it. */
internal class SheetRow(
    val label: CharSequence,
    val detail: CharSequence? = null,
    /** A picture, such as the logo of a service. */
    val icon: Drawable? = null,
    /** Keeps the place of a picture that is still loading. */
    val illustrated: Boolean = icon != null,
    /** Pictures of screens are wide. Logos are square. */
    val wide: Boolean = false,
    /** A line drawing that takes the colour of the words. */
    val symbol: Int = 0,
    /** What is chosen now, at the end of the line. */
    val value: CharSequence? = null,
    val checked: Boolean = false,
    val heading: Boolean = false,
    /** Starts another group. */
    val apart: Boolean = false,
    /** Leads to another page of the same sheet, and shows an arrow. */
    val opens: Boolean = false,
    /** The sheet is still there after the action, with the new state of the line. */
    val stays: Boolean = opens,
    val faded: Boolean = false,
    /** Something to adjust with the arrows, in the place of a line. */
    val control: View? = null,
    val options: (() -> Unit)? = null,
    val tag: Any? = null,
    val onFocus: (() -> Unit)? = null,
    val action: () -> Unit = {},
)

/** The list used by sheets and settings. Lines that belong together share a surface, and the one in focus is solid. */
internal class SheetList(
    private val tv: Cinema, private val grouped: Boolean = true, private val choose: (SheetRow) -> Unit = { it.action() },
) : CinemaScroll(tv.context, tv.px(Gap.BUTTON)) {
    private val content = tv.column().apply { setPadding(0, tv.px(Gap.LINE), 0, tv.px(Gap.LINE)) }
    private val lines = mutableListOf<View>()
    private val pictures = mutableMapOf<Any, ImageView>()
    private var start: View? = null

    init {
        isFocusable = false
        isVerticalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        isVerticalFadingEdgeEnabled = true
        setFadingEdgeLength(tv.px(16))
        addView(content, LayoutParams(-1, -2))
    }

    fun show(rows: List<SheetRow>, focused: Any? = null): SheetList = apply {
        val previous = findFocus()
        val place = lines.indexOf(previous)
        // The list holds the focus while its lines are replaced, so it never escapes to another part of the page.
        if (previous != null) {
            descendantFocusability = FOCUS_BEFORE_DESCENDANTS
            isFocusable = true
            requestFocus()
        }
        content.removeAllViews()
        lines.clear()
        pictures.clear()
        start = null
        var group: LinearLayout? = null
        var space = 0
        for (row in rows) {
            if (row.heading) {
                group = null
                content.addView(tv.text(row.label, 13, 600, tv.muted).apply {
                    isAccessibilityHeading = true
                    setPadding(tv.px(Gap.BLOCK), if (content.childCount == 0) 0 else tv.px(Gap.BLOCK), tv.px(Gap.BLOCK), tv.px(Gap.TEXT))
                }, LinearLayout.LayoutParams(-1, -2))
                space = 0
                continue
            }
            val view = row.control?.apply {
                tag = row.tag ?: row.label
                group = null
            } ?: line(row)
            lines += view
            if (start == null && !row.faded) start = view
            val box = if (row.control != null) null else group?.takeUnless { row.apart } ?: tv.column().also { created ->
                if (grouped) {
                    created.background = tv.shape(GROUP, 14)
                    tv.px(Gap.LINE).let { created.setPadding(it, it, it, it) }
                }
                content.addView(created, LinearLayout.LayoutParams(-1, -2).apply { topMargin = space })
                group = created
            }
            if (box == null) content.addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = space })
            else box.addView(view, LinearLayout.LayoutParams(-1, -2))
            space = tv.px(Gap.BUTTON)
        }
        descendantFocusability = FOCUS_AFTER_DESCENDANTS
        if (previous != null || focused != null) {
            val target = find(focused ?: previous?.tag) ?: lines.getOrNull(place.coerceAtMost(lines.lastIndex)) ?: first()
            target?.requestFocus()
        }
        isFocusable = false
    }

    fun icon(tag: Any, icon: Drawable) {
        pictures[tag]?.setImageDrawable(icon)
    }

    /** Shows which line the other side of the screen is about. */
    fun mark(tag: Any?) = lines.forEach { it.isActivated = it.tag == tag }

    fun find(tag: Any?): View? = if (tag == null) null else lines.firstOrNull { it.tag == tag }
    /** Where the list starts: the first line that leads somewhere on this TV. */
    fun first(): View? = start ?: lines.firstOrNull()
    fun checked(): View? = lines.firstOrNull { it.isActivated }

    private fun line(row: SheetRow): View = tv.row().apply {
        fun colors(rest: Int, focused: Int) = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()), intArrayOf(focused, rest))
        val strong = colors(if (row.faded) tv.muted else tv.ink, tv.surface)
        val quiet = colors(tv.muted, 0xB317130E.toInt())
        id = generateViewId()
        tag = row.tag ?: row.label
        minimumHeight = tv.px(40)
        // An index shows all of its lines at once.
        tv.px(if (grouped) Gap.TEXT else Gap.LINE).let { setPadding(tv.px(Gap.BUTTON), it, tv.px(Gap.BUTTON), it) }
        isActivated = row.checked
        isFocusable = true
        isClickable = true
        defaultFocusHighlightEnabled = false
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), tv.shape(tv.ink, 10))
            addState(intArrayOf(android.R.attr.state_activated), tv.shape(0x1FEBE1D8, 10))
            addState(intArrayOf(), tv.shape(Color.TRANSPARENT, 10))
        }
        fun glyph(symbol: Int, size: Int, tint: ColorStateList) = tv.image(ImageView.ScaleType.FIT_CENTER).apply {
            setImageResource(symbol)
            imageTintList = tint
            isDuplicateParentStateEnabled = true
            layoutParams = LinearLayout.LayoutParams(tv.px(size), tv.px(size))
        }
        fun atEnd(view: View) = addView(view, (view.layoutParams as? LinearLayout.LayoutParams ?: LinearLayout.LayoutParams(-2, -2))
            .apply { marginStart = tv.px(if (view is ImageView && childCount > 2) Gap.TEXT else Gap.BUTTON) })
        if (row.illustrated) addView(tv.image(if (row.wide) ImageView.ScaleType.FIT_XY else ImageView.ScaleType.FIT_CENTER).apply {
            setImageDrawable(row.icon ?: tv.shape(0x1FEBE1D8, 7))
            if (row.faded) imageAlpha = 120
            pictures[row.tag ?: row.label] = this
        }, LinearLayout.LayoutParams(tv.px(if (row.wide) 64 else 32), tv.px(if (row.wide) 36 else 32)).apply { marginEnd = tv.px(Gap.BUTTON) })
        else if (row.symbol != 0) addView(glyph(row.symbol, 18, colors(tv.soft, tv.surface)).apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = tv.px(Gap.BUTTON)
        })
        addView(tv.column().apply {
            isDuplicateParentStateEnabled = true
            tv.add(this, tv.text(row.label, 15, 550).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(strong)
                isDuplicateParentStateEnabled = true
            })
            row.detail?.takeIf { it.isNotBlank() }?.let { detail ->
                tv.add(this, tv.text(detail, 12, 400).apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(quiet)
                    isDuplicateParentStateEnabled = true
                }, Gap.LINE)
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        row.value?.takeIf { it.isNotBlank() }?.let { value ->
            atEnd(tv.text(value, 13, 500).apply {
                maxLines = 1
                maxWidth = tv.px(132)
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(quiet)
                isDuplicateParentStateEnabled = true
            })
        }
        if (row.checked) atEnd(glyph(R.drawable.ic_check, 18, strong))
        else if (row.opens) atEnd(glyph(R.drawable.ic_chevron_right, 16, quiet))
        contentDescription = listOfNotNull(row.label, row.detail, row.value).filter { it.isNotBlank() }.joinToString(", ")
        setOnClickListener { choose(row) }
        holdable(this, row.options)
        row.onFocus?.let { arrived -> setOnFocusChangeListener { _, focused -> if (focused) arrived() } }
    }

    private companion object {
        /** Just enough to tell where a group ends, over the dark glass. */
        const val GROUP = 0x12EBE1D8
    }
}

/** The picture at the top of a sheet, so it is clear what the options are about. */
internal class SheetArt(val shape: Shape, val load: suspend () -> Bitmap?) {
    enum class Shape(val width: Int, val height: Int) { POSTER(44, 66), WIDE(80, 45), BANNER(0, 116) }
}

internal fun posterOf(title: CatalogTitle, repository: TmdbRepository) = title.poster?.let { path ->
    SheetArt(SheetArt.Shape.POSTER) { repository.artwork(path, ArtSize.POSTER) }
}

/** What a sheet shows at one moment. [rows] is asked again whenever the page comes back, so it is always up to date. */
internal class SheetPage(
    val title: CharSequence,
    val text: CharSequence? = null,
    val art: SheetArt? = null,
    val footnote: CharSequence? = null,
    val textLines: Int = 5,
    /** Work that only matters while the page exists, such as loading the logos of its lines. */
    val work: (suspend (SheetList) -> Unit)? = null,
    /** Called when the page is left for good. */
    val onLeave: () -> Unit = {},
    val rows: () -> List<SheetRow>,
)

/** Opens a page on the right. When a sheet is already open, it becomes its next page, and Back returns to the previous one. */
internal fun Activity.sheet(page: SheetPage): Sheet {
    Sheet.of(this)?.let { open -> return open.apply { push(page) } }
    return Sheet(this).apply {
        push(page)
        show()
    }
}

/**
 * Options on the right edge, with the page they are about still in view on the left. Pages follow one
 * another inside the same pane of glass. Back undoes one step at a time, so no button is needed for it.
 */
internal class Sheet(private val activity: Activity) : Dialog(activity, R.style.Theme_CineOS_Dialog) {
    private val tv = Cinema(activity)
    private val frame = FrameLayout(activity)
    private val scope = MainScope()
    private val leaves = ArrayDeque<Leaf>()
    private var covers = 0
    /** From Android 10 on, [isShowing] is false while a question covers the sheet, although it is still there. */
    private var open = false
    private var turning: ValueAnimator? = null
    val list: SheetList get() = leaves.last().list
    val page: SheetPage? get() = leaves.lastOrNull()?.page

    init {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setContentView(frame)
        glassSheet(activity, this, activity.sheetWidth())
    }

    fun push(page: SheetPage) {
        leaves.lastOrNull()?.rest()
        leaves.addLast(Leaf(page))
        turn(if (leaves.size > 1) 1 else 0)
    }

    /** The answer takes the place of the page that was waiting for it. */
    fun replace(page: SheetPage) {
        leaves.removeLastOrNull()?.close(answered = true)
        leaves.addLast(Leaf(page))
        turn(1)
    }

    fun back() {
        if (leaves.size < 2) return dismiss()
        leaves.removeLast().close()
        leaves.last().refresh()
        turn(-1)
    }

    /** Returns to a page that is still in the sheet, whatever was opened after it. */
    fun backTo(page: SheetPage) {
        if (leaves.none { it.page === page }) return
        if (leaves.last().page === page) return refresh()
        while (leaves.last().page !== page) leaves.removeLast().close()
        leaves.last().refresh()
        turn(-1)
    }

    fun refresh() {
        leaves.lastOrNull()?.refresh()
    }

    private fun turn(direction: Int) {
        turning?.end()
        val leaf = leaves.last()
        frame.removeAllViews()
        frame.addView(leaf.view, FrameLayout.LayoutParams(-1, -1))
        leaf.focus()
        if (direction == 0 || !Motion.enabled) return
        val reach = direction * tv.px(36f)
        turning = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Motion.SWAP
            interpolator = Motion.OUT
            addUpdateListener {
                val share = it.animatedValue as Float
                leaf.view.translationX = reach * (1f - share)
                leaf.view.veil(share)
            }
            start()
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() = back()

    override fun onStart() {
        super.onStart()
        open = true
        current = this
        window?.decorView?.let { FocusTrace.watch(it, "Painel") }
    }

    override fun onStop() {
        super.onStop()
        open = false
        if (current === this) current = null
        turning?.cancel()
        leaves.forEach { it.close() }
        scope.cancel()
    }

    /** Questions and forms open in the middle of the screen. The sheet waits out of sight and comes back after them. */
    fun cover() {
        covers++
        leaves.lastOrNull()?.rest()
        hide()
    }

    fun uncover() {
        // The answer runs first, and it may close the sheet.
        Handler(Looper.getMainLooper()).post {
            covers--
            if (covers > 0 || !open || activity.isFinishing || activity.isDestroyed) return@post
            show()
            leaves.last().run {
                refresh()
                focus()
            }
        }
    }

    private inner class Leaf(val page: SheetPage) {
        private var asked = 0L
        val list = SheetList(tv) { row ->
            // The next page may take a moment to read its data. A second press meanwhile is not a second request.
            val now = SystemClock.uptimeMillis()
            if (row.opens && now - asked < REPEAT) return@SheetList
            if (row.opens) asked = now
            if (!row.stays) dismiss()
            row.action()
        }
        val view = layout()
        private var focused: Any? = null
        private val jobs = mutableListOf<Job>()

        init {
            list.show(page.rows())
            page.art?.let { art -> jobs += scope.launch { art.load()?.let(::illustrate) } }
            page.work?.let { work -> jobs += scope.launch { work(list) } }
        }

        private lateinit var picture: ImageView

        private fun layout(): View = tv.column().apply {
            // The header and the footnote stay where they are, and the list passes behind neither of them.
            clipChildren = true
            setPadding(tv.px(Gap.BLOCK), tv.px(Gap.ROW), tv.px(Gap.BLOCK), tv.px(Gap.BUTTON))
            val inset = tv.px(Gap.BLOCK)
            val shape = page.art?.shape
            val words = tv.column().apply {
                tv.add(this, tv.heading(page.title, if (shape == SheetArt.Shape.POSTER) 20 else 22).apply {
                    maxLines = 3
                    ellipsize = TextUtils.TruncateAt.END
                })
                page.text?.takeIf { it.isNotBlank() }?.let {
                    tv.add(this, tv.text(it, 13, color = tv.muted).apply {
                        maxLines = page.textLines
                        ellipsize = TextUtils.TruncateAt.END
                        setLineSpacing(tv.px(Gap.LINE).toFloat(), 1f)
                    }, Gap.TEXT)
                }
            }
            if (shape != null) picture = tv.image().apply { setImageDrawable(tv.shape(0x1FEBE1D8, CORNER)) }
            when (shape) {
                null -> Unit
                SheetArt.Shape.BANNER -> addView(picture, LinearLayout.LayoutParams(-1, tv.px(shape.height)).apply { bottomMargin = tv.px(Gap.BLOCK) })
                else -> addView(tv.row().apply {
                    setPadding(inset, 0, inset, 0)
                    addView(picture, LinearLayout.LayoutParams(tv.px(shape.width), tv.px(shape.height)).apply { marginEnd = tv.px(Gap.BUTTON) })
                    addView(words, LinearLayout.LayoutParams(0, -2, 1f))
                }, LinearLayout.LayoutParams(-1, -2))
            }
            if (words.parent == null) addView(words.apply { setPadding(inset, 0, inset, 0) }, LinearLayout.LayoutParams(-1, -2))
            addView(list, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = tv.px(Gap.BUTTON) })
            page.footnote?.let {
                tv.add(this, tv.text(it, 12, color = tv.muted).apply { setPadding(inset, 0, inset, tv.px(Gap.LINE)) }, Gap.TEXT)
            }
        }

        private fun illustrate(art: Bitmap) {
            picture.scaleType = ImageView.ScaleType.FIT_XY
            picture.setImageDrawable(RoundedArt(art, tv.px(CORNER).toFloat(), crop = true))
        }

        fun rest() {
            focused = list.findFocus()?.tag ?: focused
        }

        fun refresh() {
            asked = 0L
            list.show(page.rows())
        }

        fun focus() {
            (list.find(focused) ?: list.checked() ?: list.first())?.requestFocus()
        }

        fun close(answered: Boolean = false) {
            jobs.forEach(Job::cancel)
            if (!answered) page.onLeave()
        }
    }

    companion object {
        private const val CORNER = 7
        private const val REPEAT = 600L
        private var current: Sheet? = null

        /** The sheet that is open over this screen, even while a question covers it. */
        fun of(activity: Activity): Sheet? = current?.takeIf { it.activity === activity && it.open }
    }
}

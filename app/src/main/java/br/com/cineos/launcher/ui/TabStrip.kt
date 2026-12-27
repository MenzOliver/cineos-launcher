package br.com.cineos.launcher.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/** Paints something of its own besides its background, and fades it together with the views inside. */
internal interface Veiled {
    fun veiled(value: Float)
}

/** Strength of the floating glass while nothing on it is in use. */
internal const val GLASS_AT_REST = 150

/**
 * Tabs in a groove cut into the glass, or on glass that floats over the art in the main bar. A thumb slides to the
 * tab in focus, and the page follows as soon as the thumb stops, without a press. [open] tells the tab and whether it was pressed. A press on the tab that
 * is already open is meant to go into the page.
 */
@SuppressLint("ViewConstructor")
internal class TabStrip(
    private val tv: Cinema, private val pause: Long, private val pane: Pane = Pane.CARVED,
    private val open: (key: Any, pressed: Boolean) -> Unit,
) : LinearLayout(tv.context), Veiled {
    class Tab(val key: Any, val label: CharSequence, val id: Int = NO_ID)

    private var tabs = emptyList<Tab>()
    var selected: Any? = null
        private set
    /** The front of the thumb leads and the back follows, so it stretches a little on the way. */
    private val left = Glide(LEAD) { invalidate() }
    private val right = Glide(LEAD) { invalidate() }
    private var placed = false
    private var glow = 0f
        set(value) {
            field = value
            if (pane == Pane.LIGHT) background.alpha = (GLASS_AT_REST + (255 - GLASS_AT_REST) * value).roundToInt()
            invalidate()
        }
    private var light: ValueAnimator? = null
    private var share = 1f
    private var asked: Any? = null
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumb = RectF()
    private val edge = tv.px(Gap.LINE)
    private val rest = Runnable {
        val key = focusedChild?.tag ?: return@Runnable
        if (key == selected || !hasWindowFocus()) return@Runnable
        asked = key
        open(key, false)
    }

    val items: List<View> get() = (0 until childCount).map(::getChildAt)

    init {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(edge, edge, edge, edge)
        background = glassPanel(this, tv.px(100).toFloat(), pane)
        glow = 0f
    }

    fun submit(next: List<Tab>, selected: Any?) {
        this.selected = selected
        asked = null
        if (next.map { it.key to it.label.toString() } != tabs.map { it.key to it.label.toString() }) {
            val focused = focusedChild?.tag
            removeAllViews()
            next.forEach { addView(tab(it), LayoutParams(-2, -2).apply { if (childCount > 0) leftMargin = edge }) }
            placed = false
            if (focused != null) (find(focused) ?: find(selected))?.requestFocus()
        }
        tabs = next
        for (view in items) view.isActivated = view.tag == selected
        aim()
    }

    fun select(key: Any?) = submit(tabs, key)
    fun find(key: Any?): View? = items.firstOrNull { it.tag == key }

    /** Puts the thumb back on the open tab, for a page that is out of sight. */
    fun settle() {
        removeCallbacks(rest)
        asked = null
        if (hasFocus()) find(selected)?.requestFocus()
        placed = false
        aim()
    }

    private fun tab(item: Tab) = TextView(context).apply {
        id = if (item.id == NO_ID) generateViewId() else item.id
        tag = item.key
        text = item.label
        val style = tv.paint(14, 600)
        typeface = style.typeface
        setTextSize(TypedValue.COMPLEX_UNIT_PX, style.textSize)
        includeFontPadding = false
        gravity = Gravity.CENTER
        maxLines = 1
        setPadding(tv.px(Gap.BUTTON), tv.px(9), tv.px(Gap.BUTTON), tv.px(9))
        isFocusable = true
        isClickable = true
        defaultFocusHighlightEnabled = false
        setTextColor(ColorStateList(arrayOf(intArrayOf(android.R.attr.state_activated), intArrayOf()), intArrayOf(tv.ink, tv.soft)))
        setOnClickListener {
            this@TabStrip.removeCallbacks(rest)
            open(item.key, true)
        }
        setOnFocusChangeListener { _, _ -> this@TabStrip.follow() }
    }

    private fun follow() {
        removeCallbacks(rest)
        val key = focusedChild?.takeIf { it.isFocused }?.tag
        if (key != null) {
            // With a page already on its way, the arrow is for that page. Asking for another one here would undo it.
            val leaving = asked != null && asked != selected
            if (leaving) carried = Carried(key, SystemClock.uptimeMillis())
            if (key != selected) postDelayed(rest, if (leaving) CARRY else pause)
        }
        // The strip still counts as focused while a tab is losing the focus to its neighbour.
        post(::aim)
    }

    private fun aim() {
        shine(if (hasFocus()) 1f else 0f)
        val target = focusedChild?.takeIf { it.isFocused } ?: find(selected)
        if (target == null) {
            placed = false
            invalidate()
            return
        }
        if (target.width == 0 || target.isLayoutRequested) return
        val from = target.left.toFloat()
        val to = target.right.toFloat()
        if (!placed || !isShown) {
            placed = true
            left.jump(from)
            right.jump(to)
            return
        }
        if (left.target == from && right.target == to) return
        val forward = from > left.value
        left.response = if (forward) TRAIL else LEAD
        right.response = if (forward) LEAD else TRAIL
        left.glide(from)
        right.glide(to)
    }

    private fun shine(to: Float) {
        if (glow == to && light?.isRunning != true) return
        light?.cancel()
        if (!Motion.enabled || !isShown) {
            glow = to
            return
        }
        light = ValueAnimator.ofFloat(glow, to).apply {
            duration = Motion.PRESS
            addUpdateListener { glow = it.animatedValue as Float }
            start()
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (changed) placed = false
        aim()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) {
            removeCallbacks(rest)
            return
        }
        asked = null
        // An arrow pressed while the next page was on its way belongs to that page, and to the tabs in use there.
        if (!hasFocus()) return
        val next = carried ?: return
        carried = null
        if (SystemClock.uptimeMillis() - next.time < CARRY && next.key != selected) find(next.key)?.requestFocus()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(rest)
        left.stop()
        right.stop()
        super.onDetachedFromWindow()
    }

    override fun veiled(value: Float) {
        if (share == value) return
        share = value
        invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!placed || share <= 0f) return
        thumb.set(left.value, edge.toFloat(), right.value, (height - edge).toFloat())
        val round = thumb.height() / 2
        fill.color = tv.ink
        fill.alpha = ((REST + (1f - REST) * glow) * share * 255).roundToInt()
        canvas.drawRoundRect(thumb, round, round, fill)
        if (glow <= 0f) return
        // The words change colour exactly where the thumb covers them, like ink under a lens.
        canvas.save()
        canvas.clipRect(thumb)
        for (index in 0 until childCount) {
            val tab = getChildAt(index) as TextView
            if (tab.right < thumb.left || tab.left > thumb.right) continue
            val words = tab.layout ?: continue
            val color = words.paint.color
            canvas.save()
            canvas.translate((tab.left + tab.totalPaddingLeft).toFloat(), (tab.top + tab.totalPaddingTop).toFloat())
            words.paint.color = tv.surface and 0xFFFFFF or ((glow * share * 255).roundToInt() shl 24)
            words.draw(canvas)
            words.paint.color = color
            canvas.restore()
        }
        canvas.restore()
    }

    private class Carried(val key: Any, val time: Long)

    private companion object {
        const val LEAD = .20f
        const val TRAIL = .30f
        /** Strength of the thumb over the open tab while the focus is somewhere else. */
        const val REST = .22f
        /** How long an arrow waits for the page that is opening. */
        const val CARRY = 2000L
        var carried: Carried? = null
    }
}

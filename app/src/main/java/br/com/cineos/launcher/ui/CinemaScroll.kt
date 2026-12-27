package br.com.cineos.launcher.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Rect
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.OverScroller
import android.widget.ScrollView
import android.widget.LinearLayout
import br.com.cineos.launcher.R
import kotlin.math.abs

internal fun <T : View> T.inScrollSection(anchor: View = this): T = apply {
    setTag(R.id.cinema_scroll_section, anchor)
}

/** Keeps the focused item and its highlight inside the TV viewport. */
internal open class CinemaScroll(context: Context, private val safeY: Int) : ScrollView(context) {
    // OverScroller uses the same viscous-fluid interpolation as the platform ScrollView.
    private val focusScroll = OverScroller(context)
    private val focusBounds = Rect()
    private val sectionBounds = Rect()
    private var snappedSection: View? = null
    private var navigationX: Int? = null
    private var revealPending = false
    var focusOrder: (() -> List<List<View>>)? = null
    private val reveal = Runnable {
        if (isLayoutRequested) return@Runnable
        revealPending = false
        val focused = findFocus()
        if (focused != null && focused !== this && focused.isShown) revealFocus(focused)
    }

    init {
        isSmoothScrollingEnabled = true
        clipChildren = true
        clipToPadding = true
    }

    override fun requestChildFocus(child: View, focused: View?) {
        if (focused == null) {
            super.requestChildFocus(child, null)
            return
        }
        val revealOnFocus = focused.revealOnFocusHint
        // The stock request jumps directly. Keep focus bookkeeping and reveal after layout.
        focused.revealOnFocusHint = false
        try {
            super.requestChildFocus(child, focused)
        } finally {
            focused.revealOnFocusHint = revealOnFocus
        }
        if (revealOnFocus) {
            revealPending = true
            postReveal()
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (revealPending) postReveal()
    }

    private fun postReveal() {
        removeCallbacks(reveal)
        postOnAnimation(reveal)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN &&
            (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) navigationX = null
        return super.dispatchKeyEvent(event)
    }

    protected fun columnFor(view: View): Int = navigationX ?: centerX(view).also { navigationX = it }

    protected fun centerX(view: View): Int {
        view.getDrawingRect(sectionBounds)
        offsetDescendantRectToMyCoords(view, sectionBounds)
        return sectionBounds.centerX()
    }

    override fun executeKeyEvent(event: KeyEvent): Boolean {
        val direction = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> FOCUS_LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> FOCUS_RIGHT
            KeyEvent.KEYCODE_DPAD_UP -> FOCUS_UP
            KeyEvent.KEYCODE_DPAD_DOWN -> FOCUS_DOWN
            else -> return super.executeKeyEvent(event)
        }
        if (event.action != KeyEvent.ACTION_DOWN || !event.hasNoModifiers()) return super.executeKeyEvent(event)
        val current = findFocus() ?: return false
        if (requestLinkedFocus(current, direction)) return true
        if (direction == FOCUS_UP || direction == FOCUS_DOWN) return arrowScroll(direction)
        if (focusSibling(current, if (direction == FOCUS_LEFT) -1 else 1)) return true
        val row = focusRowOf(current)
        val x = centerX(current)
        getFocusables(FOCUS_FORWARD).asSequence()
            .filter { it.isShown && it.isEnabled && focusRowOf(it) === row }
            .map { it to (centerX(it) - x) * if (direction == FOCUS_LEFT) -1 else 1 }
            .filter { it.second > 0 }.minByOrNull { it.second }?.first?.requestFocus()
        return true
    }

    /** Long rails move by position instead of measuring every card on the page. */
    private fun focusSibling(current: View, step: Int): Boolean {
        val rail = current.parent as? LinearLayout ?: return false
        if (rail.orientation != LinearLayout.HORIZONTAL || rail.getTag(R.id.cinema_focus_row) == null) return false
        var index = rail.indexOfChild(current) + step
        while (index in 0 until rail.childCount) {
            val sibling = rail.getChildAt(index)
            if (canFocus(sibling)) return sibling.requestFocus()
            index += step
        }
        return false
    }

    override fun arrowScroll(direction: Int): Boolean {
        val current = findFocus() ?: return super.arrowScroll(direction)
        val row = focusRowOf(current)
        val step = if (direction == FOCUS_DOWN) 1 else -1
        val x = columnFor(current)
        focusOrder?.invoke()?.map { row -> row.filter(::canFocus) }?.filter { it.isNotEmpty() }?.let { rows ->
            val index = rows.indexOfFirst { current in it }
            if (index >= 0) {
                rows.getOrNull(index + step)?.minByOrNull { abs(centerX(it) - x) }?.requestFocus(direction)
                return true
            }
        }
        val top = topOf(row)
        val target = getFocusables(direction)
            .filter { it !== this && it.isShown && it.isEnabled }
            .groupBy(::focusRowOf)
            .entries.map { it.value to (topOf(it.key) - top) * step }
            .filter { it.second > 0 }.minByOrNull { it.second }?.first
            ?.minByOrNull { abs(centerX(it) - x) }
        target?.requestFocus(direction)
        return true
    }

    protected fun requestLinkedFocus(current: View, direction: Int): Boolean {
        val id = when (direction) {
            FOCUS_LEFT -> current.nextFocusLeftId
            FOCUS_RIGHT -> current.nextFocusRightId
            FOCUS_UP -> current.nextFocusUpId
            FOCUS_DOWN -> current.nextFocusDownId
            else -> View.NO_ID
        }
        if (id == View.NO_ID) return false
        val target = findViewById<View>(id)
        return target != null && canFocus(target) && target.requestFocus(direction)
    }

    fun focusRows(container: View): List<List<View>> =
        container.getFocusables(FOCUS_FORWARD).filter(::canFocus).groupBy(::focusRowOf).values.toList()

    private fun canFocus(view: View) = view.isFocusable && view.isEnabled && view.isShown

    private fun focusRowOf(view: View): View {
        var row: View? = null
        var ancestor: View? = view
        while (ancestor != null && ancestor !== this) {
            val marker = ancestor.getTag(R.id.cinema_focus_row) as? View
            if (marker != null) return marker
            if (row == null && ancestor is LinearLayout && ancestor.orientation == LinearLayout.HORIZONTAL) row = ancestor
            ancestor = ancestor.parent as? View
        }
        return row ?: view
    }

    private fun topOf(view: View): Int {
        view.getDrawingRect(sectionBounds)
        offsetDescendantRectToMyCoords(view, sectionBounds)
        return sectionBounds.top
    }

    private fun revealFocus(focused: View) {
        focused.getDrawingRect(focusBounds)
        offsetDescendantRectToMyCoords(focused, focusBounds)
        // Unmarked rows share the page's leading visual block.
        val section = generateSequence<View>(focused) { it.parent as? View }.takeWhile { it !== this }
            .firstNotNullOfOrNull { it.getTag(R.id.cinema_scroll_section) as? View }
            ?: getChildAt(0) ?: return
        val previous = if (focusScroll.isFinished) scrollY else focusScroll.finalY
        val enteringSection = snappedSection != null && section !== snappedSection
        val preferred = if (enteringSection) topOf(section) - safeY else previous
        snappedSection = section
        val first = focusBounds.bottom - height + safeY
        val last = focusBounds.top - safeY
        val target = when {
            first > last -> last
            else -> preferred.coerceIn(first, last)
        }
        animateFocusScroll(adjustFocusDestination(target, focusBounds, enteringSection))
    }

    protected open fun adjustFocusDestination(target: Int, focusedBounds: Rect, enteringSection: Boolean): Int = target

    internal fun stopFocusScroll() {
        revealPending = false
        removeCallbacks(reveal)
        focusScroll.forceFinished(true)
    }

    protected fun animateFocusScroll(target: Int) {
        revealPending = false
        removeCallbacks(reveal)
        val end = target.coerceIn(0, (getChildAt(0)?.bottom?.minus(height) ?: 0).coerceAtLeast(0))
        if (!focusScroll.isFinished && focusScroll.finalY == end) return
        focusScroll.forceFinished(true)
        if (end == scrollY) return
        if (!ValueAnimator.areAnimatorsEnabled()) {
            scrollTo(scrollX, end)
            return
        }
        focusScroll.startScroll(0, scrollY, 0, end - scrollY, 300)
        postInvalidateOnAnimation()
    }

    override fun computeScroll() {
        if (focusScroll.computeScrollOffset()) {
            scrollTo(scrollX, focusScroll.currY)
            if (!focusScroll.isFinished) postInvalidateOnAnimation()
        } else {
            super.computeScroll()
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            navigationX = null
            revealPending = false
            focusScroll.forceFinished(true)
            removeCallbacks(reveal)
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        revealPending = false
        snappedSection = null
        removeCallbacks(reveal)
        focusScroll.forceFinished(true)
        super.onDetachedFromWindow()
    }
}

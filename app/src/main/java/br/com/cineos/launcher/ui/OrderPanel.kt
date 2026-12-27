package br.com.cineos.launcher.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import br.com.cineos.launcher.R
import br.com.cineos.launcher.apps.OrderedPage
import br.com.cineos.launcher.apps.PageOrder
import br.com.cineos.launcher.apps.PagePart

/**
 * The parts of each page, in order, beside a miniature of the page. OK picks a line up, the arrows carry it,
 * and the miniature moves together. Nothing is saved until OK puts it down.
 */
@SuppressLint("ViewConstructor")
internal class OrderPanel(private val tv: Cinema) : LinearLayout(tv.context) {
    private val order = PageOrder(context)
    private var page = OrderedPage.HOME
    private var parts = order.read(page)
    private var held: PagePart? = null
    private var before = parts
    private var lastMove = 0L

    private val hint = tv.text("", 14, color = tv.soft).apply {
        minLines = 2
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        setLineSpacing(tv.px(Gap.LINE).toFloat(), 1f)
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val pages = TabStrip(tv, PAGE_REST) { key, pressed ->
        show(key as OrderedPage)
        if (pressed) lines.first { it.part == parts.first() }.requestFocus()
    }
    private val list = FrameLayout(context).apply {
        background = tv.shape(0x12EBE1D8, 14)
        clipChildren = false
    }
    private var lines = emptyList<Line>()
    private val restore = Line(null)
    private val preview = PagePreview(tv)

    init {
        orientation = HORIZONTAL
        clipChildren = false
        clipToPadding = false
        val inset = tv.px(Gap.BLOCK)
        val left = tv.column()
        tv.add(left, tv.heading(tv.string(R.string.settings_order), 24).apply { setPadding(inset, 0, 0, 0) })
        tv.add(left, hint.apply { setPadding(inset, 0, inset, 0) }, Gap.TEXT)
        pages.submit(OrderedPage.entries.map { TabStrip.Tab(it, tv.string(it.label)) }, page)
        left.addView(pages, LayoutParams(-2, -2).apply { topMargin = tv.px(Gap.BUTTON) })
        left.addView(list, LayoutParams(-1, -2).apply { topMargin = tv.px(Gap.BUTTON) })
        left.addView(restore, LayoutParams(-1, tv.px(ROW)).apply {
            topMargin = tv.px(Gap.TEXT)
            leftMargin = tv.px(Gap.LINE)
            rightMargin = tv.px(Gap.LINE)
        })
        addView(left, LayoutParams(0, -2, 1f))
        addView(preview, LayoutParams(tv.px(152), -1).apply { marginStart = tv.px(Gap.CARD) })
        say()
        fill()
    }

    fun light() = preview.invalidate()

    private fun say() {
        hint.text = held?.let { tv.string(R.string.settings_order_moving, tv.string(it.label)) } ?: tv.string(R.string.settings_order_text)
    }

    private fun show(next: OrderedPage) {
        if (next == page) return
        page = next
        pages.select(next)
        parts = order.read(next)
        fill()
    }

    /** New lines for a page that has just been chosen. */
    private fun fill() {
        list.removeAllViews()
        lines = parts.map(::Line)
        lines.forEach { list.addView(it, FrameLayout.LayoutParams(-1, tv.px(ROW)).apply { leftMargin = tv.px(Gap.LINE); rightMargin = leftMargin }) }
        list.layoutParams?.height = tv.px(ROW * parts.size + 2 * Gap.LINE)
        list.requestLayout()
        place(animated = false)
        preview.show(page, parts)
    }

    private fun place(animated: Boolean) {
        lines.forEach { line ->
            val index = parts.indexOf(line.part)
            line.number(index)
            val y = tv.px(Gap.LINE) + index * tv.px(ROW).toFloat()
            line.animate().cancel()
            if (animated && Motion.enabled) line.animate().translationY(y).setDuration(Motion.FOCUS).setInterpolator(Motion.OUT).start()
            else line.translationY = y
        }
        restore.isEnabled = parts != page.parts
        restore.alpha = if (restore.isEnabled) 1f else .45f
    }

    private fun press(line: Line) {
        val part = line.part
        when {
            part == null -> {
                parts = page.parts
                order.write(page, parts)
                // This line is about to be disabled, and a disabled view would let the focus go anywhere.
                lines.first { it.part == parts.first() }.requestFocus()
                place(animated = true)
                preview.show(page, parts)
            }
            held == null -> {
                held = part
                before = parts
            }
            else -> {
                held = null
                order.write(page, parts)
            }
        }
        lifted()
    }

    private fun lifted() {
        lines.forEach { it.lift(it.part == held) }
        preview.mark((findFocus() as? Line)?.part, held != null)
        say()
    }

    private fun carry(step: Int): Boolean {
        val part = held ?: return false
        val from = parts.indexOf(part)
        val to = from + step
        if (to !in parts.indices) return false
        parts = parts.toMutableList().apply { add(to, removeAt(from)) }
        place(animated = true)
        preview.show(page, parts)
        lines.first { it.part == part }.run {
            contentDescription = tv.string(R.string.settings_order_place, tv.string(part.label), to + 1, parts.size)
            announceForAccessibility(contentDescription)
        }
        return true
    }

    /** Back puts a carried line where it was. */
    fun back(): Boolean {
        if (held == null) return false
        held = null
        parts = before
        place(animated = true)
        preview.show(page, parts)
        lifted()
        return true
    }

    fun enter(): Boolean = pages.find(page)?.requestFocus() == true

    /** Leaves the page as it is saved when another section takes this place. */
    override fun onDetachedFromWindow() {
        back()
        super.onDetachedFromWindow()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val vertical = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> -1
            KeyEvent.KEYCODE_DPAD_DOWN -> 1
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> 0
            else -> return super.dispatchKeyEvent(event)
        }
        if (event.action != KeyEvent.ACTION_DOWN) return true
        if (event.repeatCount > 0 && event.eventTime - lastMove < 110) return true
        lastMove = event.eventTime
        val side = if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
        if (held != null) {
            if (vertical != 0) carry(vertical)
            return true
        }
        if (pages.hasFocus()) {
            if (vertical > 0) lines.first { it.part == parts.first() }.requestFocus()
            if (vertical != 0) return true
            val tabs = pages.items
            val next = tabs.getOrNull(tabs.indexOf(pages.focusedChild) + side)
            // The first tab gives the way back to the sections of Settings.
            return if (next == null) side > 0 else next.requestFocus()
        }
        if (vertical == 0) return side > 0
        val line = findFocus() as? Line ?: return true
        val index = line.part?.let(parts::indexOf) ?: parts.size
        when (val target = index + vertical) {
            -1 -> pages.find(page)?.requestFocus()
            in parts.indices -> lines.first { it.part == parts[target] }.requestFocus()
            parts.size -> if (restore.isEnabled) restore.requestFocus()
        }
        return true
    }

    /** A part of the page, or the way back to the original order when there is no [part]. */
    private inner class Line(val part: PagePart?) : LinearLayout(tv.context) {
        private fun colors(rest: Int, focused: Int) = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()), intArrayOf(focused, rest))
        private val place: TextView = tv.text("", 13, 600).apply {
            fontFeatureSettings = "tnum"
            setTextColor(colors(tv.muted, 0xB317130E.toInt()))
            isDuplicateParentStateEnabled = true
        }
        private val grip = tv.image(ImageView.ScaleType.FIT_CENTER).apply {
            setImageResource(if (part == null) R.drawable.ic_rotate_ccw else R.drawable.ic_grip_vertical)
            imageTintList = colors(tv.muted, tv.surface)
            isDuplicateParentStateEnabled = true
        }

        init {
            id = generateViewId()
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(tv.px(Gap.BUTTON), 0, tv.px(Gap.BUTTON), 0)
            isFocusable = true
            isClickable = true
            defaultFocusHighlightEnabled = false
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), tv.shape(tv.ink, 10))
                addState(intArrayOf(), tv.shape(Color.TRANSPARENT, 10))
            }
            val name = tv.text(tv.string(part?.label ?: R.string.settings_order_restore), 14, 550).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(colors(tv.ink, tv.surface))
                isDuplicateParentStateEnabled = true
            }
            val glyph = LayoutParams(tv.px(16), tv.px(16))
            if (part == null) addView(grip, glyph.apply { marginEnd = tv.px(Gap.TEXT) }) else addView(place, LayoutParams(tv.px(18), -2))
            addView(name, LayoutParams(0, -2, 1f))
            if (part != null) addView(grip, glyph.apply { marginStart = tv.px(Gap.TEXT) })
            contentDescription = name.text
            setOnClickListener { press(this) }
            setOnFocusChangeListener { _, focused -> if (focused) preview.mark(part, held != null) else if (part != null) preview.mark(null, false) }
        }

        fun number(index: Int) {
            place.text = (index + 1).toString()
            if (part != null) contentDescription = tv.string(R.string.settings_order_place, tv.string(part.label), index + 1, parts.size)
        }

        fun lift(up: Boolean) {
            grip.setImageResource(if (up) R.drawable.ic_chevrons_up_down else R.drawable.ic_grip_vertical)
            translationZ = if (up) tv.px(6f) else 0f
            val size = if (up) 1.02f else 1f
            animate().scaleX(size).scaleY(size).setDuration(Motion.FOCUS).setInterpolator(Motion.OUT).start()
        }
    }

    private companion object {
        const val ROW = 32
        const val PAGE_REST = 160L
    }
}

/** The whole page in small, from the navigation bar to its last row. Cards are plain greys, so only their place matters. */
@SuppressLint("ViewConstructor")
private class PagePreview(private val tv: Cinema) : View(tv.context) {
    private var page = OrderedPage.HOME
    private var parts = emptyList<PagePart>()
    private var from = emptyMap<PagePart, Float>()
    private var to = emptyMap<PagePart, Float>()
    private var share = 1f
    private var moving: ValueAnimator? = null
    private var marked: PagePart? = null
    private var carried = false

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val image = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val label = tv.paint(9, 600)
    private val numeral = tv.paint(20, 800)
    private val box = RectF()
    private val matrix = Matrix()
    private val frame = Path()
    private val corner = tv.px(12f)
    private val margin = tv.px(10f)

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun show(next: OrderedPage, order: List<PagePart>) {
        val same = next == page && parts.isNotEmpty()
        from = if (same) order.associateWith(::spot) else emptyMap()
        if (!same) marked = null
        page = next
        parts = order
        to = targets()
        moving?.cancel()
        share = 1f
        if (same && Motion.enabled && isShown) moving = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Motion.SWAP
            interpolator = Motion.OUT
            addUpdateListener {
                share = it.animatedValue as Float
                invalidate()
            }
            start()
        }
        invalidate()
    }

    fun mark(part: PagePart?, carried: Boolean) {
        marked = part
        this.carried = carried
        if (page == OrderedPage.LIBRARY) show(page, parts)
        invalidate()
    }

    private fun spot(part: PagePart): Float {
        val end = to[part] ?: return 0f
        return (from[part] ?: end).let { it + (end - it) * share }
    }

    private val PagePart.high get() = tv.px(if (shape == CardShape.POSTER || shape == CardShape.SHELF) 29f else 20f)
    private val PagePart.wide get() = tv.px(if (shape == CardShape.POSTER || shape == CardShape.SHELF) 19.4f else 35f)

    /** Where each part goes: rows from top to bottom, or the tabs of Biblioteca from left to right. */
    private fun targets(): Map<PagePart, Float> {
        val places = mutableMapOf<PagePart, Float>()
        if (page == OrderedPage.LIBRARY) {
            var x = 0f
            for (part in parts) {
                places[part] = x
                x += label.measureText(tv.string(part.label)) + tv.px(14f)
            }
            // The strip slides under the frame so that the tab in question is always in view.
            val shown = marked ?: parts.firstOrNull() ?: return places
            val room = tv.px(152f) - 2 * margin
            val shift = ((places[shown] ?: 0f) + label.measureText(tv.string(shown.label)) / 2 - room / 2).coerceIn(0f, (x - room).coerceAtLeast(0f))
            return places.mapValues { it.value - shift }
        }
        var y = tv.px(100f)
        for (part in parts) {
            places[part] = y
            y += tv.px(13f) + part.high + tv.px(9f)
        }
        return places
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        frame.reset()
        frame.addRoundRect(0f, 0f, w.toFloat(), h.toFloat(), corner, corner, Path.Direction.CW)
    }

    private fun bar(canvas: Canvas, x: Float, y: Float, w: Float, h: Float, color: Int, round: Float = h / 2) {
        fill.style = Paint.Style.FILL
        fill.color = color
        box.set(x, y, x + w, y + h)
        canvas.drawRoundRect(box, round, round, fill)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        canvas.save()
        canvas.clipPath(frame)
        val room = SceneView.lastGlass
        if (room == null) canvas.drawColor(tv.low) else {
            matrix.setScale(w / room.width * 2.2f, height.toFloat() / room.height)
            canvas.drawBitmap(room, matrix, image)
        }
        canvas.drawColor(0x5917130E)
        bar(canvas, margin, tv.px(9f), tv.px(76f), tv.px(9f), 0x4DEBE1D8)
        bar(canvas, w - margin - tv.px(20f), tv.px(9f), tv.px(20f), tv.px(9f), 0x4DEBE1D8)
        bar(canvas, margin, tv.px(38f), tv.px(62f), tv.px(11f), 0xCCEBE1D8.toInt(), tv.px(3f))
        bar(canvas, margin, tv.px(55f), tv.px(78f), tv.px(3f), 0x66EBE1D8)
        bar(canvas, margin, tv.px(61f), tv.px(66f), tv.px(3f), 0x66EBE1D8)
        if (page == OrderedPage.LIBRARY) drawTabs(canvas) else {
            for (index in 0 until 3) bar(canvas, margin + index * tv.px(27f), tv.px(73f), tv.px(24f), tv.px(9f), if (index == 0) 0xCCEBE1D8.toInt() else 0x33EBE1D8)
            // The one being carried passes in front of the others.
            parts.filter { it != marked }.forEach { drawRow(canvas, it, spot(it)) }
            marked?.takeIf { it in parts }?.let { drawRow(canvas, it, spot(it)) }
        }
        canvas.restore()
        fill.style = Paint.Style.STROKE
        fill.strokeWidth = tv.px(1f)
        fill.color = 0x47EBE1D8
        box.set(0f, 0f, w, height.toFloat())
        box.inset(fill.strokeWidth / 2, fill.strokeWidth / 2)
        canvas.drawRoundRect(box, corner, corner, fill)
    }

    private fun drawRow(canvas: Canvas, part: PagePart, y: Float) {
        val active = part == marked
        val strength = if (marked == null || active) 1f else .5f
        if (active) {
            val pad = tv.px(4f)
            bar(canvas, margin - pad, y - pad, width.toFloat(), tv.px(13f) + part.high + 2 * pad, if (carried) 0xF22E2923.toInt() else 0x2EEBE1D8, tv.px(6f))
        }
        label.color = tv.ink
        label.alpha = (255 * strength).toInt()
        canvas.drawText(tv.string(part.label), margin, y - label.ascent(), label)
        drawCards(canvas, part, y + tv.px(13f), strength)
        if (active) {
            fill.style = Paint.Style.STROKE
            fill.strokeWidth = tv.px(1.5f)
            fill.color = tv.ink
            val pad = tv.px(4f)
            box.set(margin - pad, y - pad, width + tv.px(8f), y + tv.px(13f) + part.high + pad)
            canvas.drawRoundRect(box, tv.px(6f), tv.px(6f), fill)
        }
    }

    private fun drawCards(canvas: Canvas, part: PagePart, y: Float, strength: Float) {
        val lead = if (part.numbered) tv.px(10f) else 0f
        val step = part.wide + lead + tv.px(4f)
        var index = 0
        var x = margin
        while (x < width) {
            if (part.numbered) {
                numeral.color = tv.ink
                numeral.alpha = (150 * strength).toInt()
                canvas.drawText("${index + 1}", x - tv.px(1f), y + part.high, numeral)
            }
            box.set(x + lead, y, x + lead + part.wide, y + part.high)
            drawCard(canvas, index, strength)
            x += step
            index++
        }
    }

    private fun drawCard(canvas: Canvas, index: Int, strength: Float) {
        fill.style = Paint.Style.FILL
        fill.color = GREYS[index % GREYS.size]
        fill.alpha = (255 * strength).toInt()
        canvas.drawRoundRect(box, tv.px(2f), tv.px(2f), fill)
    }

    private fun drawTabs(canvas: Canvas) {
        val y = tv.px(76f)
        bar(canvas, -corner, y, width + 2 * corner, tv.px(16f), 0x8017130E.toInt())
        val shown = marked ?: parts.firstOrNull() ?: return
        for (part in parts.filter { it != shown } + shown) {
            val x = margin + spot(part)
            val name = tv.string(part.label)
            if (part == shown) bar(canvas, x - tv.px(6f), y + tv.px(1.5f), label.measureText(name) + tv.px(12f), tv.px(13f), if (marked == null) 0x4DEBE1D8 else tv.ink)
            label.color = if (part == shown && marked != null) tv.surface else tv.soft
            canvas.drawText(name, x, y + tv.px(8f) - (label.ascent() + label.descent()) / 2, label)
        }
        // Below, the titles of the tab in question, as they would be on the page.
        val columns = ((width - margin) / (shown.wide + tv.px(4f))).toInt() + 1
        for (row in 0 until 9) for (column in 0 until columns) {
            val index = row * columns + column
            val top = tv.px(102f) + row * (shown.high + tv.px(5f))
            if (top > height) return
            box.set(margin + column * (shown.wide + tv.px(4f)), top, margin + column * (shown.wide + tv.px(4f)) + shown.wide, top + shown.high)
            // The wall gets fainter downwards, so the eye stays on the tabs.
            drawCard(canvas, index, 1f - row * .1f)
        }
    }
    private companion object {
        /** Neighbours never share a tone, so each card is seen on its own. */
        val GREYS = intArrayOf(0xFF7A7A7A.toInt(), 0xFF5C5C5C.toInt(), 0xFF8C8C8C.toInt(), 0xFF6A6A6A.toInt(), 0xFF505050.toInt())
    }
}

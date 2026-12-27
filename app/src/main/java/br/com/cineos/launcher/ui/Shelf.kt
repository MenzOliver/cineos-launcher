package br.com.cineos.launcher.ui

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.view.ViewGroup
import kotlinx.coroutines.CoroutineScope
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/** A stop on the vertical path of the remote. A page is a list of zones from top to bottom. */
internal interface Zone {
    val area: View
    fun ready(): Boolean = area.present
    /** Takes the focus. [x] is where the previous focus was, for zones that keep the column. */
    fun enter(x: Int?): Boolean
    fun step(direction: Int): Boolean
    /** Horizontal centre of the focused item once every movement has finished. */
    fun column(): Int?
}

/**
 * A row of cards on a fixed focus line. The focused card waits at the left edge and the row slides
 * beneath it. Only the cards around the screen exist, and they are reused as the row moves.
 */
@SuppressLint("ViewConstructor")
internal class Shelf(
    private val tv: Cinema,
    private val scope: CoroutineScope,
    val shape: CardShape,
    heading: CharSequence? = null,
    private val numbered: Boolean = false,
    /** Grids keep the column when the focus changes row. Shelves return to the card where they were left. */
    private val grid: Boolean = false,
    private val inset: Int = tv.safe,
    private val viewport: Int = tv.width,
    private val gap: Int = tv.px(Gap.CARD),
    headingSize: Int = 18,
) : ViewGroup(tv.context), Zone {
    override val area: View get() = this
    private val title = tv.heading(heading ?: "", headingSize).apply {
        maxLines = 1
        visibility = if (heading.isNullOrEmpty()) GONE else VISIBLE
    }
    private val bleed = tv.px(ArtCard.BLEED)
    private val lead = if (numbered) tv.px(ArtCard.NUMERAL_WIDTH) else 0
    private val cardWidth = tv.px(shape.width) + lead
    private val stride = cardWidth + gap
    private val viewWidth = cardWidth + 2 * bleed
    private val viewHeight = tv.px(shape.height + shape.caption) + 2 * bleed
    private val visibleCount = ceil(viewport.toFloat() / stride).toInt()
    private val pool = visibleCount + 4
    private val strip = Strip()
    private val cards = arrayOfNulls<ArtCard>(pool)
    private val places = IntArray(pool) { -1 }
    private val glide = Glide(.34f) { position ->
        strip.translationX = inset - bleed - position
        arrange()
    }

    var items: List<CardModel> = emptyList()
        private set
    var index = 0
        private set
    var onSelect: ((CardModel, ArtCard) -> Unit)? = null
    var onNearEnd: (() -> Unit)? = null

    /** Art is only kept for shelves close to the screen. */
    var live = false
        set(value) {
            if (field == value) return
            field = value
            for (slot in cards.indices) if (places[slot] >= 0) cards[slot]?.run { if (value) load() else clearArt() }
        }

    val heading: CharSequence get() = title.text

    init {
        clipChildren = false
        clipToPadding = false
        addView(title)
        addView(strip)
        strip.translationX = (inset - bleed).toFloat()
        visibility = GONE
    }

    fun rename(text: CharSequence) {
        if (title.text.toString() == text.toString()) return
        title.text = text
        title.visibility = if (text.isEmpty()) GONE else VISIBLE
    }

    fun submit(next: List<CardModel>, select: String? = null) {
        val key = select ?: items.getOrNull(index)?.key
        val focused = hasFocus()
        items = next
        visibility = if (next.isEmpty()) GONE else VISIBLE
        if (next.isEmpty()) {
            index = 0
            places.fill(-1)
            // A shorter row may come next, and it must not find the old cards at its end.
            cards.forEach { it?.run {
                clearArt()
                visibility = INVISIBLE
            } }
            return
        }
        val found = next.indexOfFirst { it.key == key }
        index = if (found >= 0) found else index.coerceIn(0, next.lastIndex)
        val target = scrollFor(index)
        if (glide.target != target) glide.jump(target)
        arrange(rebind = true)
        for (slot in cards.indices) if (places[slot] > next.lastIndex) {
            places[slot] = -1
            cards[slot]?.run {
                clearArt()
                visibility = INVISIBLE
            }
        }
        if (focused) focusAt(index)
    }

    fun current(): ArtCard? = cards[index % pool]?.takeIf { places[index % pool] == index }
    fun selected(): CardModel? = items.getOrNull(index)

    fun select(key: String): Boolean {
        val found = items.indexOfFirst { it.key == key }
        return found >= 0 && focusAt(found)
    }

    fun focusAt(position: Int): Boolean {
        if (position !in items.indices) return false
        index = position
        val target = scrollFor(position)
        // Far jumps start close to the end, so the row never races through cards nobody asked for.
        if (abs(target - glide.value) > stride * 2) glide.jump(target + if (target < glide.value) stride * 1.5f else -stride * 1.5f)
        glide.glide(target)
        arrange()
        val card = current() ?: return false
        val taken = card.isFocused || card.requestFocus()
        if (taken) {
            onSelect?.invoke(items[position], card)
            if (position >= items.size - 6) onNearEnd?.invoke()
        }
        return taken
    }

    override fun ready() = items.isNotEmpty() && present

    override fun enter(x: Int?): Boolean {
        if (!grid || x == null) return focusAt(index.coerceIn(0, items.lastIndex.coerceAtLeast(0)))
        val nearest = ((x - inset - lead - tv.px(shape.width) / 2f) / stride).roundToInt()
        return focusAt(nearest.coerceIn(0, items.lastIndex))
    }

    override fun step(direction: Int): Boolean = focusAt(index + direction)

    override fun column(): Int = (inset + index * stride - scrollFor(index)).roundToInt() + lead + tv.px(shape.width) / 2

    private fun scrollFor(position: Int): Float {
        val content = items.size * stride - gap
        val limit = (content - (viewport - 2 * inset)).coerceAtLeast(0)
        return (position * stride).coerceAtMost(limit).toFloat()
    }

    private fun arrange(rebind: Boolean = false) {
        if (items.isEmpty()) return
        val from = minOf(glide.value, glide.target)
        val first = ((from / stride).toInt() - 1).coerceIn(0, (items.size - pool).coerceAtLeast(0))
        for (position in first until minOf(first + pool, items.size)) {
            val slot = position % pool
            if (!rebind && places[slot] == position) continue
            val card = cards[slot] ?: ArtCard(tv, shape, scope).also { created ->
                cards[slot] = created
                strip.attach(created)
                created.setOnClickListener { created.model?.open?.invoke() }
            }
            places[slot] = position
            card.visibility = VISIBLE
            card.bind(items[position], live)
            val x = position * stride
            if (card.left != x || card.width != viewWidth) {
                card.measure(MeasureSpec.makeMeasureSpec(viewWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(viewHeight, MeasureSpec.EXACTLY))
                card.layout(x, 0, x + viewWidth, viewHeight)
            }
            if (numbered) card.realign()
        }
        if (shape == CardShape.ROUTE) strip.invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        var height = 0
        if (title.visibility != GONE) {
            title.measure(MeasureSpec.makeMeasureSpec(width - 2 * inset, MeasureSpec.AT_MOST), free)
            height += title.measuredHeight + tv.px(Gap.BLOCK)
        }
        strip.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(viewHeight, MeasureSpec.EXACTLY))
        setMeasuredDimension(width, height + viewHeight - 2 * bleed)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        var top = 0
        if (title.visibility != GONE) {
            title.layout(inset, 0, inset + title.measuredWidth, title.measuredHeight)
            top = title.measuredHeight + tv.px(Gap.BLOCK)
        }
        strip.layout(0, top - bleed, strip.measuredWidth, top - bleed + strip.measuredHeight)
    }

    override fun hasOverlappingRendering() = false

    /** Cards are placed by hand, so sliding the row never asks the page for a new layout. */
    private inner class Strip : ViewGroup(tv.context) {
        init {
            clipChildren = false
            clipToPadding = false
        }

        fun attach(card: ArtCard) {
            addViewInLayout(card, -1, LayoutParams(viewWidth, viewHeight), true)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) = Unit
        override fun hasOverlappingRendering() = false

        override fun dispatchDraw(canvas: Canvas) {
            if (shape == CardShape.ROUTE) drawRoute(canvas)
            super.dispatchDraw(canvas)
        }

        /** One line joins the titles in order. The part already watched is amber. */
        private fun drawRoute(canvas: Canvas) {
            val y = bleed + tv.px(shape.height + 15).toFloat()
            val radius = tv.px(4.5f)
            for (slot in places) {
                val item = items.getOrNull(slot) ?: continue
                val x = bleed + slot * stride + radius
                val done = item.mark == CardMark.DONE
                route.style = Paint.Style.STROKE
                route.strokeWidth = tv.px(2).toFloat()
                if (slot < items.lastIndex) {
                    route.color = if (done && items[slot + 1].mark == CardMark.DONE) tv.amber else 0x47EBE1D8
                    canvas.drawLine(x + radius, y, x + stride - radius, y, route)
                }
                route.color = if (done) tv.amber else if (item.mark == CardMark.NEXT) tv.ink else 0x80EBE1D8.toInt()
                if (done || item.mark == CardMark.NEXT) route.style = Paint.Style.FILL
                canvas.drawCircle(x, y, if (item.mark == CardMark.NEXT) radius * 1.35f else radius, route)
            }
        }
    }

    private val route by lazy { Paint(Paint.ANTI_ALIAS_FLAG) }
}

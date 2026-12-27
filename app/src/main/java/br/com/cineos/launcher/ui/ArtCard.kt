package br.com.cineos.launcher.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.KeyEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Sizes shared by every shelf. With [Gap.CARD] between them, four, seven, eight or six cards fill the
 * width of the page, and the next one peeks in about as much as the one that has just left.
 */
internal enum class CardShape(val width: Int, val height: Int, val caption: Int, val radius: Int, val zoom: Float) {
    WIDE(200, 112, 23, 7, 1.05f),
    STILL(200, 112, 38, 7, 1.05f),
    /** Leaves room under the art for the line that joins the titles of a marathon. */
    ROUTE(200, 112, 42, 7, 1.05f),
    POSTER(106, 159, 0, 6, 1.07f),
    SHELF(106, 159, 38, 6, 1.07f),
    PERSON(90, 112, 38, 7, 1.07f),
    APP(126, 71, 23, 9, 1.06f),
    DOCK(82, 46, 0, 7, 1.06f),
}

internal enum class CardMark { DONE, NEXT, HIDDEN }

internal class CardModel(
    val key: String,
    val title: String,
    val detail: String = "",
    val progress: Int? = null,
    val badge: String? = null,
    val mark: CardMark? = null,
    val numeral: String? = null,
    val source: Any? = null,
    /** App banners already carry the name, and must be shown whole. */
    val fit: Boolean = false,
    val dimmed: Boolean = false,
    /** Which picture the card shows, when it can change without any of its words changing. */
    val artKey: Any? = null,
    val description: String? = null,
    val art: suspend () -> Bitmap? = { null },
    val options: (() -> Unit)? = null,
    val open: () -> Unit,
) {
    fun sameFace(other: CardModel?) = other != null && key == other.key && title == other.title && detail == other.detail &&
        progress == other.progress && badge == other.badge && mark == other.mark && numeral == other.numeral &&
        dimmed == other.dimmed && fit == other.fit && artKey == other.artKey
}

/** One view paints the whole card: art, corners, caption, progress and focus. No clipping and no child views. */
@SuppressLint("ViewConstructor")
internal class ArtCard(
    private val tv: Cinema, val shape: CardShape, private val scope: CoroutineScope,
) : View(tv.context) {
    var model: CardModel? = null
        private set
    var bitmap: Bitmap? = null
        private set
    private var job: Job? = null
    private var shown = 1f
    private var fade: ValueAnimator? = null
    private val art = RectF()
    private val ring = RectF()
    private val bar = RectF()
    private val matrix = Matrix()
    private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val radius = tv.px(shape.radius).toFloat()
    private val stroke = tv.px(2.5f)
    private val gap = tv.px(2.5f)
    private val titlePaint = tv.paint(12, 600)
    private val detailPaint = tv.paint(12, 400)
    private var titleLine: CharSequence = ""
    private var detailLine: CharSequence = ""
    /** How much of the name and of the detail does not fit under the card. */
    private var titleRest = 0f
    private var detailRest = 0f
    private var focusedAt = 0L
    /** The next step of a name that is moving. A card that loses the focus has none left. */
    private val turn = Runnable { invalidate() }
    private var titleEdges: Shader? = null
    private var detailEdges: Shader? = null
    /** Width in which moving words fade at the edges of the card. */
    private val soft = tv.px(12f)
    private var placeholder: StaticLayout? = null

    init {
        id = generateViewId()
        isFocusable = true
        isClickable = true
        defaultFocusHighlightEnabled = false
        pivotX = 0f
    }

    /** The view is larger than the art, so the ring and the zoom never need a clipping exception. */
    val lead: Int get() = if (model?.numeral != null) tv.px(NUMERAL_WIDTH) else 0

    fun bind(next: CardModel, live: Boolean) {
        val previous = model
        if (previous != null && previous.sameFace(next)) {
            model = next
            if (live && bitmap == null && job?.isActive != true) load()
            return
        }
        clearArt()
        model = next
        val width = tv.px(shape.width).toFloat()
        titleLine = if (shape.caption == 0) "" else TextUtils.ellipsize(next.title, titlePaint, width, TextUtils.TruncateAt.END)
        detailLine = if (shape.caption < 30 || shape == CardShape.ROUTE) "" else TextUtils.ellipsize(next.detail, detailPaint, width, TextUtils.TruncateAt.END)
        titleRest = if (titleLine.isEmpty() || titleLine == next.title) 0f else titlePaint.measureText(next.title) - width + soft
        detailRest = if (detailLine.isEmpty() || detailLine == next.detail) 0f else detailPaint.measureText(next.detail) - width + soft
        focusedAt = SystemClock.uptimeMillis()
        placeholder = null
        contentDescription = next.description
            ?: listOfNotNull(next.title, next.detail.takeIf(String::isNotBlank), next.badge).joinToString(", ")
        invalidate()
        if (live) load()
    }

    fun load() {
        val current = model ?: return
        if (bitmap != null || job?.isActive == true) return
        // Undispatched, so a picture that is still in memory is there on the first frame.
        job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val asked = System.nanoTime()
            val loaded = current.art()
            if (loaded == null || model?.key != current.key) return@launch
            place(loaded, animate = System.nanoTime() - asked > 4_000_000L)
        }
    }

    private fun place(loaded: Bitmap, animate: Boolean) {
        bitmap = loaded
        artPaint.shader = BitmapShader(loaded, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        aim()
        fade?.cancel()
        if (animate && Motion.enabled && isShown) {
            shown = 0f
            fade = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 200
                addUpdateListener {
                    shown = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else shown = 1f
        invalidate()
    }

    fun clearArt() {
        job?.cancel()
        job = null
        fade?.cancel()
        if (bitmap != null) {
            bitmap = null
            artPaint.shader = null
            invalidate()
        }
    }

    private fun aim() {
        val image = bitmap ?: return
        if (art.isEmpty) return
        val sx = art.width() / image.width
        val sy = art.height() / image.height
        val scale = if (model?.fit == true) minOf(sx, sy) else max(sx, sy)
        matrix.setScale(scale, scale)
        matrix.postTranslate(art.left + (art.width() - image.width * scale) / 2, art.top + (art.height() - image.height * scale) *
            if (sy < sx && image.height > image.width) .3f else .5f)
        artPaint.shader?.setLocalMatrix(matrix)
        shadePaint.shader = LinearGradient(0f, art.bottom - tv.px(26), 0f, art.bottom, 0, 0xB317130E.toInt(), Shader.TileMode.CLAMP)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val bleed = tv.px(BLEED).toFloat()
        val left = bleed + lead
        art.set(left, bleed, left + tv.px(shape.width), bleed + tv.px(shape.height))
        pivotX = art.centerX()
        pivotY = art.centerY()
        titleEdges = null
        detailEdges = null
        ring.set(art)
        val clear = 2 * gap + stroke
        ring.inset(-clear, -clear)
        behind.reset()
        behind.addRoundRect(ring, radius + clear, radius + clear, Path.Direction.CW)
        aim()
    }

    /** A numeral changes the width of the card, so the art moves with it. */
    fun realign() = onSizeChanged(width, height, width, height)

    override fun onFocusChanged(gain: Boolean, direction: Int, previous: Rect?) {
        super.onFocusChanged(gain, direction, previous)
        focusedAt = SystemClock.uptimeMillis()
        removeCallbacks(turn)
        scale()
        invalidate()
    }

    override fun dispatchSetPressed(pressed: Boolean) {
        super.dispatchSetPressed(pressed)
        scale()
    }

    /** Holding OK opens the options while the key is still down. A short press opens the card on release. */
    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        if (!code.confirms) return code == KeyEvent.KEYCODE_MENU && model?.options != null || super.onKeyDown(code, event)
        if (event.repeatCount == 0) isPressed = true
        else if (isPressed) model?.options?.let { options ->
            isPressed = false
            options()
        }
        return true
    }

    override fun onKeyUp(code: Int, event: KeyEvent): Boolean {
        if (code == KeyEvent.KEYCODE_MENU) {
            val options = model?.options ?: return super.onKeyUp(code, event)
            if (!event.isCanceled) options()
            return true
        }
        if (!code.confirms) return super.onKeyUp(code, event)
        if (isPressed) {
            isPressed = false
            if (!event.isCanceled) performClick()
        }
        return true
    }

    override fun isLongClickable() = model?.options != null

    private fun scale() {
        val size = (if (isFocused) shape.zoom else 1f) * if (isPressed) .97f else 1f
        animate().scaleX(size).scaleY(size).setDuration(if (isPressed) Motion.PRESS else Motion.FOCUS)
            .setInterpolator(Motion.OUT).start()
    }

    override fun onDraw(canvas: Canvas) {
        val item = model ?: return
        item.numeral?.let { drawNumeral(canvas, it) }
        val image = bitmap
        if (image == null || shown < 1f || item.fit) {
            fill.style = Paint.Style.FILL
            fill.color = if (item.fit && image != null) 0xFF2C2822.toInt() else 0x1AEBE1D8
            canvas.drawRoundRect(art, radius, radius, fill)
        }
        if (image == null) drawPlaceholder(canvas, item)
        else {
            artPaint.alpha = (shown * if (!item.dimmed) 255 else if (isFocused) 180 else 118).roundToInt()
            if (item.fit) {
                val inset = (art.width() - image.width * art.height() / image.height).coerceAtLeast(0f) / 2
                bar.set(art.left + inset, art.top, art.right - inset, art.bottom)
                canvas.drawRoundRect(bar, if (inset > 1f) 0f else radius, if (inset > 1f) 0f else radius, artPaint)
            } else canvas.drawRoundRect(art, radius, radius, artPaint)
        }
        item.progress?.let { drawProgress(canvas, it) }
        item.badge?.let { drawBadge(canvas, it, item.mark == CardMark.NEXT) }
        if (item.mark == CardMark.DONE && shape != CardShape.ROUTE) drawCheck(canvas)
        drawCaption(canvas)
        if (isFocused) {
            val reach = gap + stroke / 2
            ring.set(art)
            ring.inset(-reach, -reach)
            fill.style = Paint.Style.STROKE
            fill.strokeWidth = stroke
            fill.color = tv.ink
            canvas.drawRoundRect(ring, radius + reach, radius + reach, fill)
        }
    }

    private fun drawPlaceholder(canvas: Canvas, item: CardModel) {
        if (item.title.isEmpty()) return
        val inset = tv.px(Gap.BUTTON)
        val width = (art.width() - 2 * inset).toInt().coerceAtLeast(1)
        val layout = placeholder ?: run {
            val paint = TextPaint(titlePaint).apply { color = tv.muted }
            StaticLayout.Builder.obtain(item.title, 0, item.title.length, paint, width)
                .setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(4).setEllipsize(TextUtils.TruncateAt.END).build()
                .also { placeholder = it }
        }
        if (layout.height > art.height()) return
        canvas.save()
        canvas.translate(art.left + inset, art.centerY() - layout.height / 2f)
        layout.draw(canvas)
        canvas.restore()
    }

    private fun drawCaption(canvas: Canvas) {
        if (shape.caption == 0) return
        val focused = isFocused
        titlePaint.color = if (focused) tv.ink else tv.soft
        val top = art.bottom + tv.px(if (shape == CardShape.ROUTE) Gap.ROW else Gap.TEXT) + if (focused) tv.px(Gap.LINE) else 0
        val base = top - titlePaint.fontMetrics.ascent
        val passed = if (focused) reading() else 0f
        drawLine(canvas, titleLine, model?.title.orEmpty(), base, titlePaint, passed, titleRest)
        if (detailLine.isNotEmpty()) {
            detailPaint.color = tv.muted
            drawLine(canvas, detailLine, model?.detail.orEmpty(), base + tv.px(15), detailPaint, passed, detailRest)
        }
    }

    private fun drawLine(canvas: Canvas, cut: CharSequence, whole: String, base: Float, paint: Paint, passed: Float, rest: Float) {
        if (passed <= 0f || rest <= 0f) return canvas.drawText(cut, 0, cut.length, art.left, base, paint)
        // The same two gradients serve every step, so the movement creates nothing.
        paint.shader = if (paint === titlePaint) titleEdges ?: edges(paint.color).also { titleEdges = it }
            else detailEdges ?: edges(paint.color).also { detailEdges = it }
        canvas.drawText(whole, art.left - passed.coerceAtMost(rest), base, paint)
        paint.shader = null
    }

    private fun edges(color: Int): Shader {
        val edge = soft / art.width()
        val clear = color and 0xFFFFFF
        return LinearGradient(art.left, 0f, art.right, 0f, intArrayOf(clear, color, color, clear),
            floatArrayOf(0f, edge, 1 - edge, 1f), Shader.TileMode.CLAMP)
    }

    /**
     * How far the words of the focused card have moved. A name that does not fit waits, slides to its end,
     * waits again and starts over. After a few rounds it rests, so an idle screen does no work.
     */
    private fun reading(): Float {
        val rest = max(titleRest, detailRest)
        if (rest <= 0f) return 0f
        val travel = if (Motion.enabled) (rest / tv.px(READING) * 1000).toLong() + 1 else 1L
        val round = WAIT + travel + WAIT_END
        val elapsed = SystemClock.uptimeMillis() - focusedAt
        if (elapsed >= round * ROUNDS) return 0f
        val time = elapsed % round
        val moving = time - WAIT
        removeCallbacks(turn)
        when {
            moving < 0 -> postDelayed(turn, -moving)
            moving < travel -> postOnAnimation(turn)
            else -> postDelayed(turn, round - time)
        }
        return rest * (moving.toFloat() / travel).coerceIn(0f, 1f)
    }

    private fun drawProgress(canvas: Canvas, value: Int) {
        if (bitmap != null) canvas.drawRoundRect(art, radius, radius, shadePaint)
        val inset = tv.px(Gap.TEXT).toFloat()
        val height = tv.px(3).toFloat()
        bar.set(art.left + inset, art.bottom - inset - height, art.right - inset, art.bottom - inset)
        fill.style = Paint.Style.FILL
        fill.color = 0x66EBE1D8
        canvas.drawRoundRect(bar, height, height, fill)
        bar.right = bar.left + bar.width() * value.coerceIn(0, 100) / 100f
        fill.color = tv.amber
        canvas.drawRoundRect(bar, height, height, fill)
    }

    private fun drawBadge(canvas: Canvas, label: String, next: Boolean) {
        val paint = badgePaint
        val padding = tv.px(Gap.TEXT).toFloat()
        val height = tv.px(18).toFloat()
        val width = paint.measureText(label) + 2 * padding
        val margin = tv.px(Gap.TEXT)
        bar.set(art.right - margin - width, art.top + margin, art.right - margin, art.top + margin + height)
        fill.style = Paint.Style.FILL
        fill.color = 0xE617130E.toInt()
        canvas.drawRoundRect(bar, tv.px(5).toFloat(), tv.px(5).toFloat(), fill)
        paint.color = if (next) tv.ink else tv.amber
        canvas.drawText(label, bar.left + padding, bar.centerY() - (paint.ascent() + paint.descent()) / 2, paint)
    }

    private val badgePaint = tv.paint(12, 650)
    private val check = Path()

    private fun drawCheck(canvas: Canvas) {
        val size = tv.px(18).toFloat()
        val margin = tv.px(Gap.TEXT)
        val left = art.left + margin
        val top = art.top + margin
        fill.style = Paint.Style.FILL
        fill.color = 0xE617130E.toInt()
        canvas.drawCircle(left + size / 2, top + size / 2, size / 2, fill)
        check.reset()
        check.moveTo(left + size * .28f, top + size * .52f)
        check.lineTo(left + size * .44f, top + size * .67f)
        check.lineTo(left + size * .73f, top + size * .35f)
        fill.style = Paint.Style.STROKE
        fill.strokeWidth = tv.px(2).toFloat()
        fill.color = tv.ink
        canvas.drawPath(check, fill)
    }

    private fun drawNumeral(canvas: Canvas, value: String) {
        val image = numerals.getOrPut(value) { numeral(value) }
        numeralPaint.alpha = if (isFocused) 255 else 150
        canvas.save()
        // The number goes behind the card. With the ring around it, it stops before the ring instead of showing inside.
        if (isFocused) canvas.clipOutPath(behind)
        canvas.drawBitmap(image, art.left - image.width + tv.px(if (value == "1") 2 else NUMERAL_TUCK), art.bottom - image.height, numeralPaint)
        canvas.restore()
    }

    private val behind = Path()

    /** Glyphs this large are drawn as paths, which is slow while the row moves. Painting each number once avoids it. */
    private fun numeral(value: String): Bitmap {
        val paint = tv.paint(if (value.length > 1) 128 else 150, 800).apply {
            letterSpacing = -.07f
            strokeWidth = tv.px(2).toFloat()
            strokeJoin = Paint.Join.ROUND
        }
        val edge = tv.px(3)
        // Two digits get narrower and then smaller, so they never reach the card on their left.
        val room = tv.px(NUMERAL_WIDTH + NUMERAL_TUCK) - 2f * edge
        val natural = Rect().also { paint.getTextBounds(value, 0, value.length, it) }.width()
        if (natural > room) {
            paint.textScaleX = (room / natural).coerceAtLeast(.8f)
            paint.textSize *= (room / (natural * paint.textScaleX)).coerceAtMost(1f)
        }
        val box = Rect().also { paint.getTextBounds(value, 0, value.length, it) }
        val image = Bitmap.createBitmap(box.width() + 2 * edge, box.height() + 2 * edge, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        // The font builds some digits from parts that overlap. Joined, only their outline is drawn.
        val outline = Path().apply {
            paint.getTextPath(value, 0, value.length, edge - box.left.toFloat(), edge - box.top.toFloat(), this)
            op(Path(this), Path.Op.UNION)
        }
        paint.color = 0xB317130E.toInt()
        canvas.drawPath(outline, paint)
        paint.style = Paint.Style.STROKE
        paint.color = tv.ink
        canvas.drawPath(outline, paint)
        return image
    }

    private val numeralPaint by lazy { Paint(Paint.FILTER_BITMAP_FLAG) }

    override fun hasOverlappingRendering() = false

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = Button::class.java.name
    }

    companion object {
        /** Room around the art for the ring and the zoom. */
        const val BLEED = 12
        const val NUMERAL_WIDTH = 74
        /** How much of a number is hidden by its own card. The 1 is little more than its stem, so it stays whole. */
        private const val NUMERAL_TUCK = 14
        /** Speed of a long name, per second, and its pauses in milliseconds. */
        private const val READING = 36f
        private const val WAIT = 900L
        private const val WAIT_END = 1500L
        private const val ROUNDS = 3
        private val numerals = mutableMapOf<String, Bitmap>()
    }
}

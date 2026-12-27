package br.com.cineos.launcher.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LightingColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.view.Choreographer
import android.view.View
import android.view.animation.AnimationUtils
import br.com.cineos.launcher.R
import java.io.File
import java.io.IOException
import java.lang.ref.WeakReference
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A film still with its edges already faded, and the pane of glass made from the same still. */
internal class SceneArt(val picture: Bitmap?, val glass: Bitmap, val fullBleed: Boolean = false) {
    val bytes: Int get() = (picture?.allocationByteCount ?: 0) + glass.allocationByteCount
}

/** Pixel work for the backdrop. Everything here runs off the main thread. */
internal object SceneLab {
    private const val WIDTH = 96
    private const val HEIGHT = 54
    private const val RADIUS = 4
    private const val SCALE = 4
    private const val CEILING = 88
    private const val NEUTRAL = 58
    private const val GRID = 9

    /**
     * Blurs a tiny copy three times, sinks it into the CineOS surface and spreads it over a larger
     * bitmap with fine grain. The GPU stretches the result to the whole screen for the price of one image.
     */
    fun glass(source: Bitmap, surface: Int): Bitmap {
        val small = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val readable = if (source.config == Bitmap.Config.HARDWARE) source.copy(Bitmap.Config.ARGB_8888, false) else source
        val crop = coverCrop(readable.width, readable.height, WIDTH, HEIGHT)
        Canvas(small).drawBitmap(readable, crop, Rect(0, 0, WIDTH, HEIGHT), Paint(Paint.FILTER_BITMAP_FLAG))
        val size = WIDTH * HEIGHT
        val pixels = IntArray(size)
        small.getPixels(pixels, 0, WIDTH, 0, 0, WIDTH, HEIGHT)
        small.recycle()
        val buffer = IntArray(size)
        repeat(3) {
            boxPass(pixels, buffer, WIDTH, HEIGHT, 1, WIDTH)
            boxPass(buffer, pixels, HEIGHT, WIDTH, WIDTH, 1)
        }
        sink(pixels, surface)
        return spread(pixels)
    }

    /**
     * The light an app casts on the room. Logos are mostly flat white or black, so only their colour
     * is used, as a glow that falls off from the top. A logo without colour leaves the room as it is.
     */
    fun glow(logo: Bitmap, surface: Int): Bitmap {
        val readable = if (logo.config == Bitmap.Config.HARDWARE) logo.copy(Bitmap.Config.ARGB_8888, false) else logo
        val colors = IntArray(WIDTH * HEIGHT)
        Bitmap.createScaledBitmap(readable, WIDTH, HEIGHT, true).getPixels(colors, 0, WIDTH, 0, 0, WIDTH, HEIGHT)
        var red = 0L
        var green = 0L
        var blue = 0L
        var total = 0L
        for (color in colors) {
            val r = color shr 16 and 255
            val g = color shr 8 and 255
            val b = color and 255
            val weight = ((max(r, max(g, b)) - minOf(r, g, b)) * (color ushr 24) shr 8).toLong()
            red += r * weight
            green += g * weight
            blue += b * weight
            total += weight
        }
        val strength = (total / (WIDTH * HEIGHT * 24f)).coerceAtMost(1f) * .36f
        val r = if (total > 0) (red / total).toInt() else 0
        val g = if (total > 0) (green / total).toInt() else 0
        val b = if (total > 0) (blue / total).toInt() else 0
        for (i in colors.indices) {
            val x = (i % WIDTH) / WIDTH.toFloat() - .32f
            val y = (i / WIDTH) / HEIGHT.toFloat() + .1f
            val share = strength * exp(-(x * x * 1.6f + y * y * 1.9f))
            fun mix(from: Int, to: Int) = (from + (to - from) * share).roundToInt().coerceIn(0, CEILING)
            colors[i] = (255 shl 24) or (mix(Color.red(surface), r) shl 16) or (mix(Color.green(surface), g) shl 8) or mix(Color.blue(surface), b)
        }
        return spread(colors)
    }

    /** Fades the left, top and bottom of a still so it dissolves into its own glass. [still] is changed in place. */
    fun picture(still: Bitmap, fullBleed: Boolean = false): Bitmap {
        still.setHasAlpha(true)
        val canvas = Canvas(still)
        val w = still.width.toFloat()
        val h = still.height.toFloat()
        val paint = Paint(Paint.DITHER_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
        fun mask(x: Float, y: Float, stops: FloatArray, alphas: IntArray) {
            paint.shader = LinearGradient(0f, 0f, x, y, IntArray(alphas.size) { alphas[it] shl 24 }, stops, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, w, h, paint)
        }
        if (fullBleed) mask(w, 0f, floatArrayOf(0f, .25f, .62f), intArrayOf(64, 118, 255))
        else mask(w, 0f, floatArrayOf(0f, .16f, .32f, .48f, .62f), intArrayOf(0, 16, 78, 188, 255))
        mask(0f, h, floatArrayOf(0f, .07f, .2f, .42f, .66f, .84f, .97f), intArrayOf(96, 150, 255, 255, 138, 44, 0))
        val ready = still.copy(Bitmap.Config.HARDWARE, false) ?: return still
        still.recycle()
        return ready
    }

    /** What a still looks like from afar: the light of each part, without its brightness or its contrast. */
    fun imprint(still: Bitmap): FloatArray? {
        val tiny = Bitmap.createScaledBitmap(still, GRID * 2, GRID, true)
        val pixels = IntArray(GRID * 2 * GRID)
        tiny.getPixels(pixels, 0, GRID * 2, 0, 0, GRID * 2, GRID)
        val light = FloatArray(pixels.size) { (Color.red(pixels[it]) * 77 + Color.green(pixels[it]) * 151 + Color.blue(pixels[it]) * 28) / 256f }
        val mean = light.average().toFloat()
        val length = sqrt(light.fold(0f) { sum, value -> sum + (value - mean) * (value - mean) })
        // An almost plain image says nothing about the film.
        if (length / sqrt(light.size.toFloat()) < 6f) return null
        return FloatArray(light.size) { (light[it] - mean) / length }
    }

    /** From -1 to 1. The same photo in another crop or colour stays high, and another moment of the film stays near 0. */
    fun likeness(one: FloatArray, other: FloatArray): Float {
        var sum = 0f
        for (i in one.indices) sum += one[i] * other[i]
        return sum
    }

    private fun coverCrop(w: Int, h: Int, toW: Int, toH: Int): Rect {
        val wide = w * toH > h * toW
        val cropW = if (wide) h * toW / toH else w
        val cropH = if (wide) h else w * toH / toW
        val left = (w - cropW) / 2
        // Posters keep the upper part, where the faces are.
        val top = if (h > w) (h - cropH) / 4 else (h - cropH) / 2
        return Rect(left, top, left + cropW, top + cropH)
    }

    /** Keeps the hue of the film and removes its glare, so cream text always reads on top. */
    private fun sink(pixels: IntArray, surface: Int) {
        val sr = Color.red(surface)
        val sg = Color.green(surface)
        val sb = Color.blue(surface)
        for (i in pixels.indices) {
            val color = pixels[i]
            var r = color shr 16 and 255
            var g = color shr 8 and 255
            var b = color and 255
            val peak = max(r, max(g, b))
            // Snow and white walls would light the room in plain grey, so light without colour stays lower.
            val ceiling = NEUTRAL + (CEILING - NEUTRAL) * minOf(256, (peak - minOf(r, g, b)) * 640 / max(peak, 1)) / 256
            val grey = (r * 77 + g * 151 + b * 28) shr 8
            r = (grey + (r - grey) * 5 / 4).coerceIn(0, 255)
            g = (grey + (g - grey) * 5 / 4).coerceIn(0, 255)
            b = (grey + (b - grey) * 5 / 4).coerceIn(0, 255)
            // More light at the top of the screen, less behind the rows.
            val share = 138 - 62 * (i / WIDTH) / HEIGHT
            r = (sr * (256 - share) + r * share) shr 8
            g = (sg * (256 - share) + g * share) shr 8
            b = (sb * (256 - share) + b * share) shr 8
            val top = max(r, max(g, b))
            if (top > ceiling) {
                r = r * ceiling / top
                g = g * ceiling / top
                b = b * ceiling / top
            }
            pixels[i] = (255 shl 24) or (r shl 16) or (g shl 8) or b
        }
    }

    private fun spread(pixels: IntArray): Bitmap {
        val width = WIDTH * SCALE
        val height = HEIGHT * SCALE
        val output = IntArray(width * height)
        var seed = 0x2545F491
        for (y in 0 until height) {
            val fy = y * (HEIGHT - 1) * 256 / (height - 1)
            val y0 = fy shr 8
            val y1 = minOf(y0 + 1, HEIGHT - 1)
            val wy = fy and 255
            for (x in 0 until width) {
                val fx = x * (WIDTH - 1) * 256 / (width - 1)
                val x0 = fx shr 8
                val x1 = minOf(x0 + 1, WIDTH - 1)
                val wx = fx and 255
                val a = pixels[y0 * WIDTH + x0]
                val b = pixels[y0 * WIDTH + x1]
                val c = pixels[y1 * WIDTH + x0]
                val d = pixels[y1 * WIDTH + x1]
                // Rounding by a random fraction hides the bands that dark gradients show on a TV.
                seed = seed xor (seed shl 13)
                seed = seed xor (seed ushr 17)
                seed = seed xor (seed shl 5)
                val grain = seed and 0xFFFF
                val p = (256 - wx) * (256 - wy)
                val q = wx * (256 - wy)
                val r = (256 - wx) * wy
                val s = wx * wy
                fun channel(shift: Int) = (((a shr shift and 255) * p + (b shr shift and 255) * q +
                    (c shr shift and 255) * r + (d shr shift and 255) * s + grain) shr 16).coerceAtMost(255)
                output[y * width + x] = (255 shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
            }
        }
        return Bitmap.createBitmap(output, width, height, Bitmap.Config.ARGB_8888).apply { setHasAlpha(false) }
    }

    private fun boxPass(input: IntArray, output: IntArray, length: Int, lines: Int, stride: Int, step: Int) {
        val diameter = RADIUS * 2 + 1
        for (line in 0 until lines) {
            val base = line * step
            var red = 0
            var green = 0
            var blue = 0
            for (i in -RADIUS..RADIUS) {
                val color = input[base + i.coerceIn(0, length - 1) * stride]
                red += color shr 16 and 255
                green += color shr 8 and 255
                blue += color and 255
            }
            for (i in 0 until length) {
                output[base + i * stride] = (255 shl 24) or (red / diameter shl 16) or (green / diameter shl 8) or (blue / diameter)
                val add = input[base + (i + RADIUS + 1).coerceAtMost(length - 1) * stride]
                val remove = input[base + (i - RADIUS).coerceAtLeast(0) * stride]
                red += (add shr 16 and 255) - (remove shr 16 and 255)
                green += (add shr 8 and 255) - (remove shr 8 and 255)
                blue += (add and 255) - (remove and 255)
            }
        }
    }
}

/**
 * The picture behind every page. It works like a lens. While the focus travels, the still melts
 * into its own glass, which costs a single stretched thumbnail per frame. When the focus rests on
 * a title, that title comes into focus.
 */
internal class SceneView(context: Context, private val surface: Int) : View(context) {
    private var glass: Bitmap? = null
    private var previousGlass: Bitmap? = null
    private var glassMix = 1f
    private var picture: Layer? = null
    /** The still that is dissolving into [picture]. */
    private var previousPicture: Layer? = null
    private var pictureMix = 1f
    private var dissolving: ValueAnimator? = null
    private var sharpness = 0f
    private var waiting: SceneArt? = null
    private var glassAnimator: ValueAnimator? = null
    private var lens: ValueAnimator? = null
    private var lensTarget = 0f
    private var current: SceneArt? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val bounds = RectF()

    /** From 0, picture in focus, to 1, only glass. Pages raise it as their content covers the picture. */
    var depth = 0f
        set(value) {
            val next = value.coerceIn(0f, 1f)
            if (field == next) return
            field = next
            if (picture != null) invalidate()
        }

    init {
        id = R.id.cinema_scene
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        glass = lastGlass
    }

    /** One still and its own slow approach. [outward] starts close and moves away, so two in a row never repeat the gesture. A still that will not move is never [outward], because it would stay cropped. */
    private inner class Layer(val image: Bitmap, val fullBleed: Boolean, val outward: Boolean = false) {
        private val born = clock()
        val pivotX = if (outward) .6f else .46f
        val pivotY = if (outward) .44f else .36f

        /** It eases in, turns around and comes back, so it has no end to bump into. */
        fun zoom(): Float {
            if (fullBleed) return 1f
            val turn = cos((clock() - born) * PI / APPROACH_TIME).toFloat()
            return 1f + APPROACH * (if (outward) 1f + turn else 1f - turn) / 2f
        }
    }

    /** Moves the camera slowly over the still. It costs a frame of the whole screen each time, so only the top of the home uses it. */
    var moving = false
        set(value) {
            val next = value && Motion.enabled
            if (field == next) return
            if (next) since = AnimationUtils.currentAnimationTimeMillis() else moved = clock()
            field = next
            Choreographer.getInstance().removeFrameCallback(beat)
            if (next) Choreographer.getInstance().postFrameCallback(beat)
        }
    private var moved = 0L
    private var since = 0L
    /** Only runs while the camera moves, so a page that stops goes on from the same point. */
    private fun clock() = if (moving) moved + AnimationUtils.currentAnimationTimeMillis() - since else moved

    /** Half of the frames of the screen are enough for a movement this slow, and leave the rest for the remote. */
    private val beat = object : Choreographer.FrameCallback {
        override fun doFrame(now: Long) {
            if (!moving) return
            if (picture != null && depth < 1f) invalidate()
            Choreographer.getInstance().postFrameCallbackDelayed(this, HALF_RATE)
        }
    }

    override fun onDetachedFromWindow() {
        moving = false
        super.onDetachedFromWindow()
    }

    /** Plain pages of text lower the light, so the backdrop stays behind the words. */
    fun dim() {
        paint.colorFilter = LightingColorFilter(0xFF7A7A7A.toInt(), 0x0C0A07)
        invalidate()
    }

    var onTint: ((Bitmap) -> Unit)? = null

    /** The texture that floating panels sample. */
    val glassTexture: Bitmap? get() = if (mixing) blend ?: previousGlass else glass
    /** In a slow change the panes go along with the room. In a quick one, nobody would see the steps. */
    val mixing: Boolean get() = slow && previousGlass != null && glassMix < 1f
    private var slow = false

    /** With [keepLight], the room already has the colours of this still and does not change them again. */
    fun show(art: SceneArt?, keepLight: Boolean = false) {
        endDissolve()
        if (art === current && waiting == null) {
            if (art?.picture != null && sharpness < 1f) focus(1f, Motion.ART)
            return
        }
        current = art
        if (art != null && !keepLight) tint(art.glass)
        waiting = art
        if (picture != null && sharpness > 0f) soften() else reveal()
    }

    /** One still melts slowly into the next, without the lens in between. For changes that come by themselves. */
    fun dissolve(art: SceneArt) {
        val old = picture
        if (old == null || art.picture == null || art === current || waiting != null || sharpness < 1f || !Motion.enabled || !isShown) return show(art)
        endDissolve()
        current = art
        previousPicture = old
        picture = Layer(art.picture, art.fullBleed, outward = moving && !old.outward)
        pictureMix = 0f
        tint(art.glass, Motion.DRIFT, Motion.EASE)
        dissolving = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Motion.DRIFT
            interpolator = Motion.EASE
            addUpdateListener {
                pictureMix = it.animatedValue as Float
                if (pictureMix == 1f) previousPicture = null
                invalidate()
            }
            start()
        }
    }

    private fun endDissolve() {
        dissolving?.cancel()
        dissolving = null
        previousPicture = null
        pictureMix = 1f
    }

    /** Changes only the colour of the room, for titles that have no still yet. */
    fun tint(next: Bitmap, time: Long = Motion.ART, pace: TimeInterpolator = Motion.OUT) {
        if (next === glass) return
        glassAnimator?.cancel()
        previousGlass = glass
        glass = next
        slow = time > Motion.ART
        lastGlass = next
        onTint?.invoke(next)
        if (previousGlass == null || !Motion.enabled || !isShown) {
            previousGlass = null
            glassMix = 1f
            invalidate()
        } else {
            glassMix = 0f
            glassAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = time
                interpolator = pace
                addUpdateListener {
                    glassMix = it.animatedValue as Float
                    if (glassMix == 1f) previousGlass = null
                    invalidate()
                    if (slow) panes.forEach { it.get()?.invalidate() }
                }
                start()
            }
        }
        panes.forEach { it.get()?.invalidate() }
    }

    private val panes = mutableListOf<WeakReference<View>>()

    /** A pane redraws when the light of the room changes. */
    fun follow(pane: View) {
        panes.removeAll { it.get() == null || it.get() === pane }
        panes += WeakReference(pane)
    }

    /** Takes the picture out of focus while the viewer is still choosing. */
    fun soften() = focus(0f, SOFTEN)

    /** Gives the picture back to the system while another page or app is in front. */
    fun release() {
        lens?.cancel()
        glassAnimator?.cancel()
        endDissolve()
        previousGlass = null
        glassMix = 1f
        picture = null
        waiting = null
        current = null
        sharpness = 0f
        invalidate()
    }

    private fun reveal() {
        val art = waiting ?: return
        waiting = null
        picture = art.picture?.let { Layer(it, art.fullBleed) }
        sharpness = 0f
        if (art.picture != null) focus(1f, Motion.ART) else invalidate()
    }

    private fun focus(to: Float, time: Long) {
        // Holding an arrow asks for the same thing at every step.
        if (lensTarget == to && lens?.isRunning == true) return
        lensTarget = to
        lens?.cancel()
        if (sharpness == to || !Motion.enabled || !isShown) {
            sharpness = to
            settle(to)
            invalidate()
            return
        }
        lens = ValueAnimator.ofFloat(sharpness, to).apply {
            duration = time
            interpolator = Motion.OUT
            addUpdateListener {
                sharpness = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) { cancelled = true }
                override fun onAnimationEnd(animation: Animator) { if (!cancelled) settle(to) }
            })
            start()
        }
    }

    private fun settle(to: Float) {
        if (to == 0f && waiting != null) reveal()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        bounds.set(0f, 0f, w, h)
        val room = glass
        paint.alpha = 255
        if (room == null) canvas.drawColor(surface)
        else canvas.drawBitmap(if (previousGlass != null && glassMix < 1f) blended(room) else room, null, bounds, paint)
        val still = picture ?: return
        val visible = sharpness * (1f - depth)
        if (visible <= .004f) return
        // A slight pull towards the viewer while the lens finds the picture.
        val breath = 1f + .025f * (1f - sharpness)
        fun draw(layer: Layer, share: Float) {
            val alpha = (visible * share * 255).roundToInt()
            if (alpha == 0) return
            val image = layer.image
            val artWidth = (if (layer.fullBleed) w else w * ART_WIDTH) * breath
            val artHeight = artWidth * image.height / image.width
            // Growing around a point inside the still keeps the top and the right of the screen covered.
            val zoom = layer.zoom()
            val left = w - artWidth - artWidth * layer.pivotX * (zoom - 1f)
            val top = -artHeight * layer.pivotY * (zoom - 1f)
            bounds.set(left, top, left + artWidth * zoom, top + artHeight * zoom)
            paint.alpha = alpha
            canvas.drawBitmap(image, null, bounds, paint)
        }
        previousPicture?.let { draw(it, 1f - pictureMix) }
        draw(still, pictureMix)
    }

    /**
     * Mixes the two lights in a tiny bitmap, so the screen is still covered only once per frame.
     * Blending them on the GPU doubled the work of every frame, and the Fire TV could not keep up.
     */
    private fun blended(room: Bitmap): Bitmap {
        val target = blend ?: Bitmap.createBitmap(192, 108, Bitmap.Config.ARGB_8888).also {
            it.setHasAlpha(false)
            blend = it
        }
        val canvas = Canvas(target)
        val box = Rect(0, 0, target.width, target.height)
        paint.alpha = 255
        previousGlass?.let { canvas.drawBitmap(it, null, box, paint) }
        paint.alpha = (glassMix * 255).roundToInt()
        canvas.drawBitmap(room, null, box, paint)
        paint.alpha = 255
        return target
    }

    private var blend: Bitmap? = null

    override fun hasOverlappingRendering() = false
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = invalidate()

    companion object {
        /** The still keeps to the right, so faces stay clear of the text and the source is stretched less. */
        const val ART_WIDTH = .82f
        private const val SOFTEN = 200L
        /** How much closer the camera gets, and how long it takes to get there. */
        private const val APPROACH = .09f
        private const val APPROACH_TIME = 12_000f
        /** A little more than one frame, so the next one that counts is the second. */
        private const val HALF_RATE = 20L

        /** Lets the next page open under the same light. */
        @Volatile var lastGlass: Bitmap? = null
            private set

        private fun memory(context: Context) = File(context.cacheDir, "last-light.jpg")

        /** The launcher opens with the light it had when it was left, before any picture is ready. */
        fun recall(context: Context) {
            if (lastGlass == null) lastGlass = BitmapFactory.decodeFile(memory(context).path)
        }

        fun remember(context: Context) {
            val glass = lastGlass ?: return
            try {
                memory(context).outputStream().use { glass.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            } catch (_: IOException) {
                return
            }
        }
    }
}

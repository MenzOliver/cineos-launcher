package br.com.cineos.launcher.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import br.com.cineos.launcher.R
import kotlin.math.roundToInt

/** How a pane sits on the page: floating over a picture, holding text, or cut into it as a groove. */
internal enum class Pane { LIGHT, DENSE, CARVED }

/**
 * A pane of glass over the backdrop. It draws the part of the blurred still that sits behind it,
 * so nothing is blurred while the screen is moving. Only surfaces that float above art use it.
 */
internal class GlassPane(
    private val panel: View,
    private val radius: Float,
    private val pane: Pane,
    private val scene: () -> SceneView?,
) : Drawable() {
    private val box = RectF()
    private val rim = RectF()
    private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val matrix = Matrix()
    private val position = IntArray(2)
    private var texture: Bitmap? = null
    private var source: SceneView? = null
    private val stroke = (panel.resources.displayMetrics.widthPixels / 1280f).coerceAtLeast(1f)

    override fun onBoundsChange(bounds: Rect) {
        box.set(bounds)
        rim.set(box)
        rim.inset(stroke / 2, stroke / 2)
        edge.strokeWidth = stroke
        val top = box.top
        val bottom = box.bottom.coerceAtLeast(top + 1)
        fun fall(vararg colors: Int, stops: FloatArray? = null) = LinearGradient(0f, top, 0f, bottom, colors, stops, Shader.TileMode.CLAMP)
        when (pane) {
            // Dense panes carry paragraphs. Light ones only need to separate themselves from the picture.
            Pane.DENSE -> sheen.shader = fall(0x4017130E, 0x8C17130E.toInt())
            Pane.LIGHT -> sheen.shader = fall(0x24EBE1D8, 0x0DEBE1D8)
            // The upper lip throws its shadow into the groove, and the lower one catches the light.
            Pane.CARVED -> sheen.shader = fall(0xB3080604.toInt(), 0x6B0E0B08, 0x4D17130E, stops = floatArrayOf(0f, .24f, 1f))
        }
        edge.shader = if (pane == Pane.CARVED) fall(0xB3000000.toInt(), 0x26EBE1D8, 0x80EBE1D8.toInt(), stops = floatArrayOf(0f, .55f, 1f))
            else fall(0x52EBE1D8, 0x14EBE1D8)
    }

    override fun draw(canvas: Canvas) {
        if (glassPaint.alpha == 0) return
        val room = source ?: scene()?.also {
            source = it
            it.follow(panel)
        }
        val glass = room?.glassTexture ?: SceneView.lastGlass
        if (glass == null) {
            glassPaint.shader = null
            glassPaint.color = 0x2C2822 or (glassPaint.alpha shl 24)
        } else {
            // The mixed light is one small bitmap painted again at every step. The GPU keeps the first version it saw of it,
            // so each step is handed over as a picture of its own.
            val mixing = room?.mixing == true
            if (texture !== glass || mixing) {
                texture = glass
                glassPaint.shader = BitmapShader(if (mixing) glass.copy(Bitmap.Config.ARGB_8888, false) else glass, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            }
            val metrics = panel.resources.displayMetrics
            val width = room?.width?.takeIf { it > 0 } ?: metrics.widthPixels
            val height = room?.height?.takeIf { it > 0 } ?: metrics.heightPixels
            panel.getLocationOnScreen(position)
            matrix.setScale(width.toFloat() / glass.width, height.toFloat() / glass.height)
            matrix.postTranslate(-position[0].toFloat(), -position[1].toFloat())
            glassPaint.shader.setLocalMatrix(matrix)
        }
        canvas.drawRoundRect(box, radius, radius, glassPaint)
        canvas.drawRoundRect(box, radius, radius, sheen)
        canvas.drawRoundRect(rim, radius, radius, edge)
    }

    override fun getOutline(outline: Outline) = outline.setRoundRect(bounds, radius)
    private var strength = 255
    private var share = 1f

    override fun setAlpha(alpha: Int) {
        strength = alpha
        paint()
    }

    override fun getAlpha() = strength

    /** The opacity the page gives to the group, on top of the strength of the glass itself. */
    fun veil(value: Float) {
        share = value
        paint()
    }

    private fun paint() {
        val alpha = (strength * share).roundToInt()
        if (glassPaint.alpha == alpha) return
        glassPaint.alpha = alpha
        sheen.alpha = alpha
        edge.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) = Unit
    @Deprecated("Required by Drawable") override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

internal fun glassPanel(view: View, radius: Float, pane: Pane = Pane.LIGHT): Drawable =
    GlassPane(view, radius, pane) {
        // The launcher keeps several pages in one window, each with its own backdrop. The nearest one counts.
        generateSequence(view) { it.parent as? View }.firstNotNullOfOrNull { it.findViewById<SceneView>(R.id.cinema_scene) }
    }

internal fun glassDialog(activity: Activity, width: Int? = null) = GlassDialogBuilder(activity, width)

/** Places a dialog over the page as a pane of the same glass. */
internal fun glassWindow(
    activity: Activity,
    dialog: Dialog,
    width: Int,
    height: Int = ViewGroup.LayoutParams.WRAP_CONTENT,
    gravity: Int = Gravity.CENTER,
    offsetX: Int = 0,
    offsetY: Int = 0,
    dimAmount: Float = .5f,
    radius: Float = Cinema(activity).px(20).toFloat(),
    animation: Int = R.style.Animation_CineOS_Dialog,
) {
    val window = dialog.window ?: return
    window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
    window.setWindowAnimations(animation)
    window.setGravity(gravity)
    window.attributes = window.attributes.apply {
        x = offsetX
        y = offsetY
    }
    window.setDimAmount(dimAmount)
    window.setLayout(width, height)
    val content = window.decorView.findViewById<View>(android.R.id.content) ?: return
    val scene = activity.findViewById<SceneView>(R.id.cinema_scene)
    content.background = GlassPane(content, radius, Pane.DENSE) { scene }
    content.clipToOutline = true
}

/** A sheet on the right keeps the title being edited in view on the left. */
internal fun glassSheet(activity: Activity, dialog: Dialog, width: Int) {
    val tv = Cinema(activity)
    val margin = tv.px(Gap.BLOCK)
    glassWindow(
        activity, dialog, width, activity.resources.displayMetrics.heightPixels - 2 * margin,
        gravity = Gravity.END or Gravity.CENTER_VERTICAL, offsetX = margin, dimAmount = .42f,
        animation = R.style.Animation_CineOS_Sheet,
    )
}

internal fun Activity.sheetWidth() = (resources.displayMetrics.widthPixels * .37f).roundToInt()

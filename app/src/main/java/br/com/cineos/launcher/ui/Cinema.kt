package br.com.cineos.launcher.ui

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.StateListAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextClock
import android.widget.TextView
import br.com.cineos.launcher.Dates
import br.com.cineos.launcher.MainActivity
import br.com.cineos.launcher.R
import br.com.cineos.launcher.catalog.CatalogActivity
import br.com.cineos.launcher.catalog.MediaKind
import br.com.cineos.launcher.catalog.SearchActivity
import br.com.cineos.launcher.marathon.MarathonActivity
import br.com.cineos.launcher.personal.PersonalActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.roundToInt

internal enum class CinemaTab(val label: Int, val focusId: Int) {
    HOME(R.string.home, R.id.cinema_tab_home),
    MOVIES(R.string.catalog_movies, R.id.cinema_tab_movies),
    SERIES(R.string.catalog_series, R.id.cinema_tab_series),
    LIBRARY(R.string.personal_library, R.id.cinema_tab_library),
    MARATHONS(R.string.cinema_marathons, R.id.cinema_tab_marathons),
    APPS(R.string.apps_tab_label, R.id.cinema_tab_apps);

    /** With [from], the page comes in from the side of its tab. It is only [pressed] when OK chose it. */
    fun open(activity: Activity, from: CinemaTab? = null, pressed: Boolean = true) {
        val intent = when (this) {
            HOME, APPS -> MainActivity.route(activity, this)
            MOVIES, SERIES -> CatalogActivity.open(activity, if (this == MOVIES) MediaKind.MOVIE else MediaKind.SERIES)
            LIBRARY -> Intent(activity, PersonalActivity::class.java)
            MARATHONS -> Intent(activity, MarathonActivity::class.java)
        }
        intent.putExtra(SIDE, if (from == null) 0 else ordinal.compareTo(from.ordinal)).putExtra(PRESSED, pressed)
        activity.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    companion object {
        private const val SIDE = "cineos-side"
        private const val PRESSED = "cineos-pressed"

        /** Where the page comes from: -1 for the left, 1 for the right and 0 when it was not opened by its tab. */
        fun side(intent: Intent) = intent.getIntExtra(SIDE, 0)
        fun pressed(intent: Intent) = intent.getBooleanExtra(PRESSED, true)
    }
}

internal fun Activity.cinemaSettings() = startActivity(MainActivity.settingsRoute(this))

/** How long the focus rests on a tab before its page opens. Passing by does not open anything. */
private const val TAB_REST = 200L

/**
 * The only distances between things, in the unit of the project: two pixels each on a 1080p TV.
 * Whatever belongs together sits closer. Sizes, strokes and positions on the page are not gaps.
 */
internal object Gap {
    /** A label and its detail, or tabs side by side. */
    const val LINE = 4
    /** Lines of the same text, or an icon and its label. */
    const val TEXT = 8
    /** Buttons side by side. */
    const val BUTTON = 12
    /** A heading and its cards, a text and its buttons, or a label and the edge of its button. */
    const val BLOCK = 16
    /** One card and the next. */
    const val CARD = 20
    /** The end of a row and the heading of the next, or a panel and its content. */
    const val ROW = 24
    /** Parts of a page that do not depend on each other. */
    const val SECTION = 32
    /** The sides of the page. */
    const val EDGE = 48
}

/** Where things rest on the pages led by the art of a title. */
internal object Hero {
    const val TOP = 62
    const val BOTTOM = 262
    const val ACTIONS = BOTTOM + Gap.BLOCK
    /** Leaves the names under the first row inside the margin of the screen. */
    const val REST = 316
    const val LINE = 294
    /** How far the text follows the shelves down when the buttons leave. */
    const val DROP = LINE - Gap.CARD - BOTTOM
}

internal class Cinema(val context: Context) {
    private val scale = context.resources.displayMetrics.widthPixels / 960f
    val width = context.resources.displayMetrics.widthPixels
    /** One left edge for titles, headings, buttons and the first card of every shelf. */
    val safe = px(Gap.EDGE)
    /** A button starts this much before the edge, so its label is what sits on it. */
    val tuck = px(Gap.BLOCK)
    val safeY = px(27)
    val surface = context.getColor(R.color.cinema_surface)
    val low = context.getColor(R.color.cinema_surface_low)
    val card = context.getColor(R.color.cinema_surface_card)
    val high = context.getColor(R.color.cinema_surface_high)
    val ink = context.getColor(R.color.cinema_on_surface)
    val muted = context.getColor(R.color.cinema_on_surface_variant)
    val inverse = context.getColor(R.color.cinema_inverse)
    val amber = context.getColor(R.color.cinema_primary)
    val outline = context.getColor(R.color.cinema_outline)
    /** Cream at reduced strength. Both stay above 6:1 on the darkest part of the glass. */
    val soft = 0xD9EBE1D8.toInt()
    private val font = context.resources.getFont(R.font.inter)

    fun px(size: Int) = (size * scale).roundToInt()
    fun px(size: Float) = size * scale
    fun paint(size: Int, weight: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        textSize = size * scale * context.resources.configuration.fontScale
        typeface = Typeface.create(font, weight, false)
        color = ink
    }
    fun string(id: Int, vararg args: Any) = context.getString(id, *args)
    fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; clipChildren = false; clipToPadding = false }
    fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }
    fun text(value: CharSequence, size: Int, weight: Int = 400, color: Int = ink) = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_PX, size * scale * resources.configuration.fontScale)
        typeface = Typeface.create(font, weight, false)
        includeFontPadding = false
        setTextColor(color)
        text = value
        isFocusable = false
        setTextIsSelectable(false)
    }
    fun heading(value: CharSequence, size: Int = 18) = text(value, size, 650).apply { isAccessibilityHeading = true }
    fun shape(color: Int, radius: Int = 9, stroke: Int? = null) = GradientDrawable().apply {
        cornerRadius = px(radius).toFloat()
        setColor(color)
        if (stroke != null) setStroke(px(1), stroke)
    }
    fun gradient(orientation: GradientDrawable.Orientation, vararg colors: Int) = GradientDrawable(orientation, colors)

    fun button(
        label: Int, selected: Boolean = false, subtle: Boolean = false, action: () -> Unit,
    ): Button = button(string(label), selected, subtle, action)

    fun heroAction(
        label: Int, icon: Int, selected: Boolean = false, accessibilityLabel: Int = label, action: () -> Unit,
    ): Button = button(string(label), selected, action = action).apply {
        contentDescription = string(accessibilityLabel)
        icon(this, icon)
    }

    fun icon(button: Button, icon: Int) {
        val symbol = context.getDrawable(icon)?.mutate()?.apply { setBounds(0, 0, px(17), px(17)) }
        button.setCompoundDrawablesRelative(symbol, null, null, null)
        button.compoundDrawableTintList = button.textColors
        button.compoundDrawablePadding = px(Gap.TEXT)
    }

    /**
     * Solid cream belongs to the focus alone. At rest a button is a faint surface, or only its text
     * when it is [subtle]. A selected one keeps cream text over a stronger surface.
     */
    fun button(label: CharSequence, selected: Boolean = false, subtle: Boolean = false, action: () -> Unit): Button =
        Button(context, null, 0, R.style.Widget_CineOS_Navigation).apply {
            id = View.generateViewId()
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 14 * scale * resources.configuration.fontScale)
            typeface = Typeface.create(font, 600, false)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            minimumWidth = 0
            minWidth = 0
            minimumHeight = 0
            minHeight = px(36)
            setPadding(tuck, px(Gap.LINE), tuck, px(Gap.LINE))
            isActivated = selected
            defaultFocusHighlightEnabled = false
            setTextColor(ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf(android.R.attr.state_activated),
                    intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
                intArrayOf(surface, ink, 0x66EBE1D8, soft),
            ))
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), shape(ink, 100))
                addState(intArrayOf(android.R.attr.state_activated), shape(0x38EBE1D8, 100))
                addState(intArrayOf(), shape(if (subtle) Color.TRANSPARENT else 0x1FEBE1D8, 100))
            }
            pressable(this)
            // The label never touches the edge of its surface, so both can fade without an extra layer.
            forceHasOverlappingRendering(false)
            setOnClickListener { action() }
        }

    /** OK answers on the way down, before the next screen is ready. */
    @SuppressLint("ClickableViewAccessibility")
    private fun pressable(view: View) {
        view.stateListAnimator = StateListAnimator().apply {
            fun scale(size: Float, time: Long) = AnimatorSet().apply {
                playTogether(ObjectAnimator.ofFloat(view, View.SCALE_X, size), ObjectAnimator.ofFloat(view, View.SCALE_Y, size))
                duration = time
                interpolator = Motion.OUT
            }
            addState(intArrayOf(android.R.attr.state_pressed), scale(.96f, Motion.PRESS))
            addState(intArrayOf(), scale(1f, Motion.FOCUS))
        }
    }

    /** Tabs, search and clock float on glass, which gets brighter while they are in use. */
    fun navigation(active: CinemaTab?, navigate: (CinemaTab, Boolean) -> Unit, search: () -> Unit, openControls: () -> Unit,
                   bind: (TabStrip, List<View>) -> Unit): LinearLayout =
        row().apply {
            setTag(R.id.cinema_focus_row, this)
            val tabs = TabStrip(this@Cinema, TAB_REST, Pane.LIGHT) { tab, pressed -> navigate(tab as CinemaTab, pressed) }
            tabs.submit(CinemaTab.entries.map { TabStrip.Tab(it, string(it.label), it.focusId) }, active)
            val tools = row().apply { px(Gap.LINE).let { setPadding(it, it, it, it) } }
            tools.background = glassPanel(tools, px(100).toFloat()).apply { alpha = GLASS_AT_REST }
            fun glow() {
                val glass = tools.background
                val end = if (tools.hasFocus()) 255 else GLASS_AT_REST
                if (glass.alpha != end) ObjectAnimator.ofInt(glass, "alpha", glass.alpha, end).setDuration(Motion.SWAP).start()
            }
            // The label of the first tab, not its container, sits on the left edge of the page.
            addView(tabs, LinearLayout.LayoutParams(-2, -2).apply { marginStart = -tuck })
            addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            tools.addView(iconButton(R.drawable.ic_search, R.string.catalog_search, action = search).apply { id = R.id.cinema_search })
            append(tools, controlCenterButton(openControls), Gap.LINE)
            val controls = tabs.items + listOf(tools.getChildAt(0), tools.getChildAt(1))
            // The group still counts as focused while its item is losing the focus.
            for (index in 0 until tools.childCount) tools.getChildAt(index).setOnFocusChangeListener { _, _ -> post { glow() } }
            controls.forEachIndexed { index, item ->
                item.nextFocusLeftId = controls[(index + controls.size - 1) % controls.size].id
                item.nextFocusRightId = controls[(index + 1) % controls.size].id
            }
            // Labels and icons, not their containers, sit on the margins of the page.
            addView(tools, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = -tuck })
            bind(tabs, controls)
        }

    /** Over the art, a button that is [resting] keeps a faint surface, like the ones with words. */
    fun iconButton(icon: Int, label: Int, resting: Boolean = false, action: () -> Unit): ImageView = image(ImageView.ScaleType.FIT_CENTER).apply {
        id = View.generateViewId()
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = string(label)
        setImageResource(icon)
        imageTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()), intArrayOf(surface, soft))
        val inset = px(9)
        setPadding(inset, inset, inset, inset)
        minimumWidth = px(35)
        minimumHeight = px(35)
        layoutParams = LinearLayout.LayoutParams(px(35), px(35))
        isFocusable = true
        isClickable = true
        defaultFocusHighlightEnabled = false
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), shape(ink, 100))
            addState(intArrayOf(), shape(if (resting) 0x1FEBE1D8 else Color.TRANSPARENT, 100))
        }
        pressable(this)
        setOnClickListener { action() }
    }

    fun controlCenterButton(open: () -> Unit): View {
        val colors = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()), intArrayOf(surface, soft))
        return row().apply {
            setPadding(px(Gap.BUTTON), px(Gap.TEXT), px(Gap.BUTTON), px(Gap.TEXT))
            contentDescription = string(R.string.control_center)
            addView(TextClock(context).apply {
                format12Hour = Dates.clock
                format24Hour = Dates.DAY_CLOCK
                fontFeatureSettings = "tnum"
                includeFontPadding = false
                typeface = Typeface.create(font, 600, false)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 14 * scale)
                setTextColor(colors)
                isDuplicateParentStateEnabled = true
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
            addView(image(ImageView.ScaleType.FIT_CENTER).apply {
                setImageResource(R.drawable.ic_sliders_horizontal)
                imageTintList = colors
                isDuplicateParentStateEnabled = true
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(px(17), px(17)).apply { marginStart = px(Gap.TEXT) })
            isFocusable = true
            isClickable = true
            defaultFocusHighlightEnabled = false
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), shape(ink, 100))
                addState(intArrayOf(), shape(Color.TRANSPARENT, 100))
            }
            pressable(this)
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            id = R.id.cinema_control_center
            setOnClickListener { open() }
        }
    }

    fun add(parent: LinearLayout, view: View, top: Int = 0) {
        parent.addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(top) })
    }
    fun append(parent: LinearLayout, child: View, gap: Int = Gap.BUTTON) {
        parent.addView(child, LinearLayout.LayoutParams(-2, -2).apply { if (parent.childCount > 0) leftMargin = px(gap) })
    }
    fun image(scale: ImageView.ScaleType = ImageView.ScaleType.CENTER_CROP) = ImageView(context).apply {
        scaleType = scale
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
}

/** A small picture with round corners, painted without clipping. With [crop], what does not fit the shape of its place is cut. */
internal class RoundedArt(private val bitmap: Bitmap, private val radius: Float, private val crop: Boolean = false) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    }
    private val box = RectF()

    override fun onBoundsChange(bounds: Rect) {
        box.set(bounds)
        val whole = RectF(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat())
        if (crop && bounds.height() > 0) {
            val ratio = box.width() / box.height()
            whole.inset((whole.width() - whole.height() * ratio).coerceAtLeast(0f) / 2, (whole.height() - whole.width() / ratio).coerceAtLeast(0f) / 2)
        }
        paint.shader.setLocalMatrix(Matrix().apply { setRectToRect(whole, box, Matrix.ScaleToFit.FILL) })
    }

    override fun getIntrinsicWidth() = bitmap.width
    override fun getIntrinsicHeight() = bitmap.height
    override fun draw(canvas: Canvas) = canvas.drawRoundRect(box, radius, radius, paint)
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter }
    @Deprecated("Required by Drawable") override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/** Pages that are mostly words, under the same light as the rest of the launcher. */
internal class PlainPage(tv: Cinema) : FrameLayout(tv.context) {
    val body = tv.column()

    init {
        addView(SceneView(context, tv.surface).apply { dim() }, LayoutParams(-1, -1))
        addView(body, LayoutParams(tv.px(600), -2).apply {
            leftMargin = tv.safe
            topMargin = tv.px(96)
        })
    }
}

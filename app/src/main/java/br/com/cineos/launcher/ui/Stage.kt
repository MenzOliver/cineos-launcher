package br.com.cineos.launcher.ui

import android.animation.ObjectAnimator
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Rect
import android.view.KeyEvent
import android.view.SoundEffectConstants
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import br.com.cineos.launcher.R
import br.com.cineos.launcher.catalog.SearchActivity
import kotlin.math.abs

/** Buttons side by side. Coming back, the focus returns to the one that was left. */
internal class ControlRow(
    override val area: View,
    private val preferred: (() -> View?)? = null,
    private val controls: () -> List<View>,
) : Zone {
    private var last: View? = null
    private fun active() = controls().filter { it.present && it.isFocusable && it.isEnabled }

    override fun ready() = area.present && active().isNotEmpty()

    override fun enter(x: Int?): Boolean {
        val options = active()
        val target = preferred?.invoke()?.takeIf { it in options } ?: last?.takeIf { it in options }
            ?: options.firstOrNull() ?: return false
        return take(target)
    }

    override fun step(direction: Int): Boolean {
        val current = area.findFocus() ?: return false
        val link = if (direction < 0) current.nextFocusLeftId else current.nextFocusRightId
        // Pages of the same window repeat the ids of the navigation bar, so only this row counts.
        if (link != View.NO_ID) area.findViewById<View>(link)?.let { if (it.present) return take(it) }
        val options = active()
        val index = options.indexOf(current)
        return index >= 0 && options.getOrNull(index + direction)?.let(::take) == true
    }

    fun take(view: View): Boolean {
        if (!view.requestFocus()) return false
        last = view
        return true
    }

    override fun column(): Int? = area.findFocus()?.let { view ->
        val position = IntArray(2)
        view.getLocationInWindow(position)
        position[0] + view.width / 2
    }
}

/**
 * The structure of every page: the backdrop, a deck of shelves that travels as one piece, and the
 * controls above it. All arrows pass through here, so where the focus goes never depends on
 * geometry guesses made by the system.
 */
@SuppressLint("ViewConstructor")
internal open class Stage(val tv: Cinema) : FrameLayout(tv.context) {
    val scene = SceneView(context, tv.surface)
    val deck = Deck()
    /** Fixed zones above the deck, from top to bottom. */
    var header: List<Zone> = emptyList()
    private var bar: Zone? = null
    /** While this holds, the deck is up when the focus is on the navigation bar. Otherwise the page stays at rest. */
    var barRaises: () -> Boolean = { false }
    /** Sends an arrow somewhere other than the next zone of the path. */
    var route: ((Zone, Int) -> Zone?)? = null
    /** Position of the deck while the focus is in the header. */
    var rest = tv.px(330)
    /** Focus line: the top of the row in use always stops here. */
    var line = tv.px(300)
    /** Grids keep their first row at rest, with the page title still in view. */
    var firstRowRests = false
    /** Rows that pass the focus line give their place to the text above it. */
    var veil = false
    /** From 0, page at rest, to 1, content in front. */
    var onTravel: ((Float) -> Unit)? = null
    var onEdge: ((Zone, Int) -> Boolean)? = null
    var onZone: ((Zone) -> Unit)? = null

    private val zones = linkedMapOf<Zone, View>()
    private val anchors = mutableMapOf<Zone, View>()
    private var column: Int? = null
    private var lastMove = 0L
    private var held = false
    private val glide = Glide(.40f, ::place)
    private var settled = false
    private var sorted = false

    init {
        clipChildren = false
        addView(scene, LayoutParams(-1, -1))
        addView(deck, LayoutParams(-1, -2))
    }

    /**
     * Adds a block to the deck. A block without a zone is only passed by. With an [anchor], the line
     * holds that other block, so a row and the controls right above it stay on screen together.
     */
    fun add(block: View, zone: Zone? = block as? Zone, top: Int = Gap.ROW, at: Int = -1, anchor: View? = null) {
        deck.addView(block, at, LinearLayout.LayoutParams(-1, -2).apply { topMargin = tv.px(top) })
        if (zone != null) zones[zone] = block
        if (zone != null && anchor != null) anchors[zone] = anchor
    }

    fun remove(block: View) {
        deck.removeView(block)
        deck.draws(block, true)
        zones.entries.removeAll { it.value === block }
        anchors.keys.retainAll(zones.keys)
    }

    /** Puts the blocks of the deck in this order. The ones left out stay at the end. */
    fun sort(blocks: List<View>) {
        val wanted = blocks + (0 until deck.childCount).map(deck::getChildAt).filter { it !in blocks }
        wanted.forEachIndexed { index, block ->
            // A block that is already in its place is not touched, so it keeps the focus.
            if (deck.getChildAt(index) !== block) {
                val params = block.layoutParams
                deck.removeView(block)
                deck.addView(block, index, params)
                sorted = true
            }
        }
    }

    fun clearDeck() {
        deck.reset()
        zones.clear()
        anchors.clear()
        glide.jump(rest.toFloat())
    }

    private fun path(): List<Zone> = header.filter { it.ready() } +
        zones.entries.filter { it.key.ready() }.sortedBy { deck.indexOfChild(it.value) }.map { it.key }

    fun zoneInFocus(): Zone? {
        val focus = findFocus() ?: return null
        val branch = generateSequence(focus) { it.parent as? View }.takeWhile { it !== this }.toSet()
        return (header + zones.keys).firstOrNull { it.area in branch }
    }

    val inDeck: Boolean get() = zoneInFocus()?.let { it in zones } == true

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val direction = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> FOCUS_LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> FOCUS_RIGHT
            KeyEvent.KEYCODE_DPAD_UP -> FOCUS_UP
            KeyEvent.KEYCODE_DPAD_DOWN -> FOCUS_DOWN
            else -> return super.dispatchKeyEvent(event)
        }
        if (!event.hasNoModifiers() || findFocus() is EditText) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN) {
            held = event.repeatCount > 0
            val vertical = direction == FOCUS_UP || direction == FOCUS_DOWN
            // A held arrow moves at a pace the eye can follow. Nothing is queued for later.
            if (!held || event.eventTime - lastMove >= if (vertical) 150 else 85) {
                lastMove = event.eventTime
                move(direction)
            }
        }
        return true
    }

    private fun move(direction: Int) {
        val zone = zoneInFocus() ?: return focusDefault()
        val moved = if (direction == FOCUS_LEFT || direction == FOCUS_RIGHT) {
            val step = if (direction == FOCUS_LEFT) -1 else 1
            zone.step(step).also { if (it) column = zone.column() } || (!held && onEdge?.invoke(zone, step) == true)
        } else vertical(zone, if (direction == FOCUS_UP) -1 else 1)
        if (moved) playSoundEffect(SoundEffectConstants.getContantForFocusDirection(direction))
        else if (!held) nudge(direction)
    }

    private fun vertical(zone: Zone, step: Int): Boolean {
        val path = path()
        val x = column ?: zone.column().also { column = it }
        if (held && step < 0 && zone === bar) return false
        val detour = route?.invoke(zone, step)?.let(path::indexOf) ?: -1
        var index = if (detour >= 0) detour else path.indexOf(zone) + step
        while (index in path.indices) {
            val next = path[index]
            // Holding up stops below the tabs. Leaving the page takes a new press.
            if (held && step < 0 && next === bar) return false
            if (next.enter(x)) {
                arrived(next)
                column = x
                return true
            }
            index += step
        }
        return false
    }

    /** The end of a path answers too, so a key press never seems lost. */
    private fun nudge(direction: Int) {
        val focus = findFocus() ?: return
        if (!Motion.enabled) return
        val sideways = direction == FOCUS_LEFT || direction == FOCUS_RIGHT
        val reach = tv.px(4) * if (direction == FOCUS_LEFT || direction == FOCUS_UP) -1f else 1f
        ObjectAnimator.ofFloat(focus, if (sideways) View.TRANSLATION_X else View.TRANSLATION_Y, 0f, reach, 0f)
            .setDuration(170).start()
    }

    fun focus(zone: Zone): Boolean {
        if (!zone.ready() || !zone.enter(null)) return false
        arrived(zone)
        return true
    }

    fun firstShelf(): Zone? = path().firstOrNull { it in zones }

    /** Leaves the first row ready for the next visit. */
    fun focusDeckTop() {
        (zoneInFocus() as? Shelf)?.focusAt(0)
        glide.glide(rest.toFloat())
    }

    // When the system looks for a place for the focus, the page decides, not the order of its views.
    override fun onRequestFocusInDescendants(direction: Int, previous: Rect?): Boolean {
        focusDefault()
        return hasFocus()
    }

    open fun focusDefault() {
        path().firstOrNull()?.let(::focus)
    }

    /** Called when something other than an arrow moved the focus. */
    fun arrived(zone: Zone) {
        column = null
        glide.glide(targetFor(zone).toFloat())
        illuminate()
        onZone?.invoke(zone)
    }

    private fun targetFor(zone: Zone?): Int {
        if (zone != null && zone === bar && barRaises()) return line - (deck.firstVisible()?.top ?: 0)
        val block = zone?.let(zones::get) ?: return rest
        if (firstRowRests && deck.firstVisible() === block) return rest
        val target = line - (anchors[zone]?.takeIf { it.visibility != GONE } ?: block).top
        if (veil || height == 0) return target
        // The end of the page stops at the bottom margin instead of pulling an empty screen behind it.
        return target.coerceAtLeast(minOf(rest, height - tv.px(Gap.SECTION) - deck.height))
    }

    /** Skips the travel, for a page that was out of sight. */
    open fun snap() = glide.jump(glide.target)

    /** Buttons that were just rebuilt take the opacity the page has at this point of the travel. */
    fun settle() = place(glide.value)

    private fun place(position: Float) {
        deck.translationY = position
        for (index in 0 until deck.childCount) {
            val block = deck.getChildAt(index)
            if (!veil) continue
            val gone = (line - (position + block.top)) / tv.px(46)
            deck.draws(block, gone < 1f && position + block.top < height.coerceAtLeast(1))
            block.veil((1f - gone).coerceIn(0f, 1f))
        }
        onTravel?.invoke(((rest - position) / (rest - line).coerceAtLeast(1)).coerceIn(0f, 1f))
    }

    /** Loads the art of the rows that are about to be seen and lets go of the rest. */
    fun illuminate() {
        val top = glide.target
        val screen = height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        for (index in 0 until deck.childCount) {
            val block = deck.getChildAt(index)
            val y = top + block.top
            val near = isShown && awake && y < screen * 1.35f && y + block.height > -screen * .15f
            if (block is Shelf) block.live = near
            // Rows on their way in or out are drawn too. The others do not cost anything.
            val now = glide.value + block.top
            if (!veil) deck.draws(block, near || (now < screen && now + block.height > 0))
        }
    }

    /** Off while another screen is in front, so its art does not stay in memory. */
    var awake = true
        set(value) {
            if (field == value) return
            field = value
            if (!value) settleBar()
            illuminate()
        }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val target = targetFor(zoneInFocus()).toFloat()
        if (!settled) {
            settled = true
            glide.jump(target)
        } else if (glide.target != target) {
            // Rows that arrive above the focused one must not push it away from the viewer.
            if (inDeck) glide.jump(glide.value + target - glide.target).also { glide.glide(target) } else glide.glide(target)
        }
        // Rows in another place have another distance to the line, even when nothing travels.
        if (sorted) settle()
        sorted = false
        illuminate()
    }

    // Cards are placed by this class, never by the reveal requests of a scroll container.
    override fun requestChildRectangleOnScreen(child: View, rectangle: Rect, immediate: Boolean) = false

    /** As tall as its content, whatever the size of the screen. */
    inner class Deck : LinearLayout(tv.context) {
        init {
            orientation = VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))

        private val hidden = hashSetOf<View>()

        fun reset() {
            removeAllViews()
            hidden.clear()
        }

        fun shows(block: View) = block !in hidden

        fun draws(block: View, show: Boolean) {
            if (if (show) hidden.remove(block) else hidden.add(block)) invalidate()
        }

        override fun drawChild(canvas: Canvas, child: View, time: Long) = child !in hidden && super.drawChild(canvas, child, time)

        fun firstVisible(): View? = (0 until childCount).map(::getChildAt).firstOrNull { it.visibility != GONE && zones.containsValue(it) }
        override fun hasOverlappingRendering() = false
    }

    /** Back first returns to the start of a long row, then to the top of the page. */
    fun back(home: Zone): Boolean {
        val zone = zoneInFocus() ?: return false
        if (zone is Shelf && zone in zones && zone.index > 6) {
            zone.focusAt(0)
            return true
        }
        return zone !== home && focus(home)
    }

    fun overlay(view: View, params: LayoutParams) {
        addView(view, params)
        (view as? ViewGroup)?.clipChildren = false
    }

    /** The navigation bar of a page, already connected to the remote. */
    fun navigation(active: CinemaTab?, navigate: (CinemaTab, Boolean) -> Unit, controls: () -> Unit): ControlRow {
        lateinit var items: List<View>
        val search = { if (active == null) enterPage() else context.startActivity(SearchActivity.open(context)) }
        val bar = tv.navigation(active, navigate, search, controls) { tabs, all ->
            strip = tabs
            items = all
        }
        overlay(bar, LayoutParams(-1, -2).apply {
            topMargin = tv.px(20)
            leftMargin = tv.safe
            rightMargin = tv.safe
        })
        // Search has no tab, and its place on the bar is the magnifier.
        return ControlRow(bar, preferred = { bar.findViewById(active?.focusId ?: R.id.cinema_search) }) { items }.also { this.bar = it }
    }

    private var strip: TabStrip? = null

    /** The thumb of the bar goes back to the tab of this page while another one is in front. */
    fun settleBar() {
        strip?.settle()
    }

    private var moving = emptyList<View>()
    private var distance = 1f
    private val sideways = Glide(.36f) { position ->
        moving.forEach { it.translationX = position }
        // A page that travels upwards takes care of the opacity of its rows by itself.
        // Rows far below are not drawn, so they only need the last step.
        if (!veil) for (index in 0 until deck.childCount) deck.getChildAt(index).let {
            if (position == 0f || deck.shows(it)) it.veil((1f - abs(position) / distance).coerceIn(0f, 1f))
        }
    }

    /** The content comes in from the side the viewer is going to. The bar, the light of the room and [still] stay. */
    fun slideIn(side: Int, still: View? = null) {
        if (side == 0 || !Motion.enabled) return
        sideways.jump(0f)
        moving = (0 until childCount).map(::getChildAt).filter { it !== scene && it !== bar?.area && it !== still }
        distance = tv.px(110f)
        sideways.jump(side * distance)
        sideways.glide(0f)
    }

    /** OK on the tab that is already open goes into its page. */
    fun enterPage() {
        zoneInFocus()?.let { vertical(it, 1) }
    }

    init {
        id = R.id.cinema_stage
    }
}

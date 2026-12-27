package br.com.cineos.launcher.ui

import android.animation.ObjectAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import br.com.cineos.launcher.Locality
import br.com.cineos.launcher.R
import br.com.cineos.launcher.catalog.TmdbRepository
import br.com.cineos.launcher.ui.CinematicHome.Place
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The first walk through the launcher, over the Início itself. A small card says what can be done from the place that has
 * the focus and which key leads on, and it follows the viewer there. Nothing below it is a copy, so every key does what it
 * always does. It opens by itself once, and from Configurações whenever it is wanted.
 */
internal class Tour(
    private val activity: CinemaActivity,
    private val tv: Cinema,
    private val home: CinematicHome,
    root: FrameLayout,
    private val scope: CoroutineScope,
    from: String?,
    private val connect: () -> Unit,
    private val done: () -> Unit,
) {
    private class Line(val symbol: Int, val text: Int)

    /** With [asks], the card has buttons and holds the focus. Without it, the page does, and the card only watches. */
    private enum class Step(val title: Int, val asks: Boolean, vararg val lines: Line) {
        WELCOME(R.string.tutorial_welcome, true),
        DOCK(R.string.tutorial_dock, false,
            Line(R.drawable.ic_move_horizontal, R.string.tutorial_dock_arrows),
            Line(R.drawable.ic_circle_dot, R.string.tutorial_dock_ok)),
        ROWS(R.string.tutorial_rows, false,
            Line(R.drawable.ic_move, R.string.tutorial_rows_arrows),
            Line(R.drawable.ic_circle_dot, R.string.tutorial_rows_ok)),
        BAR(R.string.tutorial_bar, false,
            Line(R.drawable.ic_move_horizontal, R.string.tutorial_bar_tabs),
            Line(R.drawable.ic_clock, R.string.tutorial_bar_clock)),
        CATALOG(R.string.guide_catalog, true),
        READY(R.string.tutorial_ready, true,
            Line(R.drawable.ic_play, R.string.tutorial_ready_watch),
            Line(R.drawable.ic_check_check, R.string.tutorial_ready_finished),
            Line(R.drawable.ic_graduation_cap, R.string.tutorial_ready_again)),
    }

    /** The key that leads on, and the way its arrow points. */
    private enum class Key(val symbol: Int, val title: Int, val text: Int, val x: Int, val y: Int) {
        DOWN(R.drawable.ic_arrow_down, R.string.tutorial_down, R.string.tutorial_down_text, 0, 1),
        UP(R.drawable.ic_arrow_up, R.string.tutorial_up, R.string.tutorial_up_text, 0, -1),
        BACK(R.drawable.ic_undo_2, R.string.tutorial_back, R.string.tutorial_back_text, -1, 0),
    }

    private val card = tv.column().apply {
        background = glassPanel(this, tv.px(20).toFloat(), Pane.DENSE)
        tv.px(Gap.CARD).let { setPadding(it, it, it, it) }
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private var step = from?.let(Step::valueOf) ?: Step.WELCOME
    private var first: Button? = null
    private val repository = TmdbRepository.get(activity)
    /** With a token in the APK, there is nothing to set up on the way. */
    private var connected = repository.ready
    /** Without shelves to go down to, the walk goes straight up. */
    private var shelves = home.hasShelves
    private var browsed = false

    /** Where the walk is, for the page to go on from there when it is built again. */
    val place: String get() = step.name

    init {
        root.addView(card, FrameLayout.LayoutParams(tv.px(WIDTH), -2, Gravity.END).apply {
            topMargin = tv.px(TOP)
            rightMargin = tv.safe
        })
        home.onPlace = ::arrived
        home.onFilled = {
            // By now, TMDB may have refused the token of the APK.
            refresh()
            if (shelves != home.hasShelves) {
                shelves = home.hasShelves
                if (!step.asks) show()
            }
        }
        go(step, side = 1)
        refresh()
    }

    /** The card belongs to the Início, so it waits while another page of the launcher is in front. */
    fun appear(here: Boolean) {
        card.visibility = if (here) View.VISIBLE else View.GONE
        if (here && step.asks) first?.requestFocus()
    }

    /** Asked for again from Configurações, before its end. */
    fun restart() = go(Step.WELCOME)

    /** The token may have come from the phone, from the remote or from another page. With it, the last step opens by itself. */
    fun refresh() {
        scope.launch {
            val now = repository.configured()
            if (now == connected) return@launch
            connected = now
            if (step == Step.CATALOG && now) go(Step.READY) else show()
        }
    }

    /** On the page, Back does what it always does. The card only answers when there is nothing left to undo. */
    fun back() = when (step) {
        Step.WELCOME -> finish()
        Step.CATALOG -> go(Step.BAR)
        Step.READY -> go(if (connected) Step.BAR else Step.CATALOG)
        Step.DOCK -> if (!home.showTop()) go(Step.WELCOME) else Unit
        Step.ROWS, Step.BAR -> {
            if (!shelves) browsed = true
            if (!home.showTop()) go(ending()) else Unit
        }
    }

    private fun arrived(place: Place) {
        if (step.asks) return
        val next = when (place) {
            Place.BUTTONS -> return
            Place.SHELVES -> Step.ROWS
            Place.BAR -> Step.BAR
            // Back from the bar the walk is over, unless the shelves were passed by.
            Place.DOCK -> if (step == Step.BAR && browsed) ending() else Step.DOCK
        }
        if (next != step) go(next)
    }

    private fun ending() = if (connected) Step.READY else Step.CATALOG

    private fun go(next: Step, side: Int = next.compareTo(step).coerceIn(-1, 1)) {
        step = next
        if (next == Step.ROWS) browsed = true
        // The page introduces itself whole, with the bar that only comes later.
        if (next == Step.WELCOME) {
            home.held = false
            home.showBar()
        }
        val released = home.held && !next.asks
        home.held = next.asks
        when {
            !released -> Unit
            next == Step.BAR -> home.showBar()
            else -> home.reset()
        }
        // The page may have put the focus somewhere else than asked, and then that place is already on the card.
        if (step == next) show(side)
    }

    private fun finish() {
        memory(activity).edit().putBoolean(SEEN, true).apply()
        home.onPlace = null
        home.onFilled = null
        home.held = false
        home.reset()
        done()
        card.animate().translationX((card.width + tv.safe).toFloat()).setDuration(Motion.PANEL_OUT).setInterpolator(Motion.OUT)
            .withEndAction { (card.parent as? ViewGroup)?.removeView(card) }.start()
    }

    /** With a [side], what the card says comes in from there. */
    private fun show(side: Int = 0) {
        first = null
        card.removeAllViews()
        card.addView(tv.row().apply {
            addView(tv.heading(tv.string(step.title), 22), LinearLayout.LayoutParams(0, -2, 1f))
            addView(progress())
        })
        when (step) {
            Step.WELCOME -> R.string.tutorial_welcome_text
            Step.CATALOG -> repository.request
            else -> null
        }?.let { tv.add(card, paragraph(it, 14), Gap.BUTTON) }
        step.lines.forEachIndexed { index, line -> tv.add(card, line(line), if (index == 0) Gap.BLOCK else Gap.BUTTON) }
        val actions = tv.row()
        fun action(label: Int, subtle: Boolean = false, act: () -> Unit) = tv.button(label, subtle = subtle, action = act).also { tv.append(actions, it) }
        when (step) {
            Step.WELCOME -> {
                first = action(R.string.tutorial_start) { go(Step.DOCK) }
                action(R.string.tutorial_skip, subtle = true, act = ::finish)
            }
            Step.CATALOG -> {
                first = action(R.string.pairing_choose, act = connect).also { tv.icon(it, R.drawable.ic_key_round) }
                action(R.string.tutorial_later) { go(Step.READY) }
            }
            Step.READY -> first = action(R.string.tutorial_done, act = ::finish)
            else -> tv.add(card, key(when {
                step == Step.BAR -> Key.BACK
                step == Step.DOCK && shelves -> Key.DOWN
                else -> Key.UP
            }), Gap.BLOCK)
        }
        if (step.asks) tv.add(card, actions, Gap.BLOCK)
        if (step == Step.WELCOME) tv.add(card, tv.row().apply {
            fun choice(label: Int, value: String, symbol: Int, choose: () -> Unit) = tv.append(this, tv.button(value, action = choose).apply {
                contentDescription = "${tv.string(label)}, $value"
                tv.icon(this, symbol)
            })
            choice(R.string.locality_language, Locality.language.label, R.drawable.ic_languages) { activity.chooseLanguage() }
            choice(R.string.locality_country, Locality.countryName(), R.drawable.ic_globe) { activity.chooseCountry() }
        }, Gap.BUTTON)
        // Behind another page, the focus belongs to that page until this one is back.
        if (card.visibility == View.VISIBLE) first?.requestFocus()
        if (side != 0 && Motion.enabled) for (index in 0 until card.childCount) card.getChildAt(index).run {
            translationX = side * tv.px(28f)
            animate().translationX(0f).setDuration(Motion.PANEL_IN).setInterpolator(Motion.OUT).start()
        }
    }

    private fun progress(): View = tv.row().apply {
        val steps = Step.entries.filter { it != Step.CATALOG || !connected }
        contentDescription = tv.string(R.string.tutorial_step, steps.indexOf(step) + 1, steps.size)
        for (each in steps) addView(View(context).apply { background = tv.shape(if (each == step) tv.ink else 0x4DEBE1D8, 100) },
            LinearLayout.LayoutParams(tv.px(if (each == step) 20 else 6), tv.px(4)).apply { marginStart = tv.px(Gap.LINE) })
    }

    private fun paragraph(text: Int, size: Int) = tv.text(tv.string(text), size, color = tv.soft).apply { setLineSpacing(tv.px(Gap.LINE).toFloat(), 1f) }

    private fun symbol(resource: Int, color: Int) = tv.image(ImageView.ScaleType.FIT_CENTER).apply {
        setImageResource(resource)
        imageTintList = ColorStateList.valueOf(color)
    }

    private fun line(line: Line): View = tv.row().apply {
        addView(symbol(line.symbol, tv.soft), LinearLayout.LayoutParams(tv.px(18), tv.px(18)))
        addView(paragraph(line.text, 14), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = tv.px(Gap.BUTTON) })
    }

    /** What to press now is the strongest thing on the card, and its arrow leans the way it points. */
    private fun key(key: Key): View = tv.row().apply {
        background = tv.shape(0x1FEBE1D8, 12)
        tv.px(Gap.BUTTON).let { setPadding(it, it, it, it) }
        val arrow = symbol(key.symbol, tv.surface).apply {
            background = tv.shape(tv.amber, 10)
            tv.px(9).let { setPadding(it, it, it, it) }
        }
        addView(arrow, LinearLayout.LayoutParams(tv.px(36), tv.px(36)))
        addView(tv.column().apply {
            tv.add(this, tv.text(tv.string(key.title), 16, 650))
            tv.add(this, tv.text(tv.string(key.text), 13, color = tv.soft), Gap.LINE)
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = tv.px(Gap.BLOCK) })
        if (Motion.enabled) ObjectAnimator.ofFloat(arrow, if (key.x == 0) View.TRANSLATION_Y else View.TRANSLATION_X, 0f, (key.x + key.y) * tv.px(5f), 0f).apply {
            duration = 900
            startDelay = 700
            repeatCount = 5
            interpolator = Motion.EASE
        }.start()
    }

    companion object {
        /** Beside the words of the title, between the bar and the first row, so it covers neither the page nor its controls. */
        private const val WIDTH = 384
        private const val TOP = 76
        private const val SEEN = "seen"

        private fun memory(context: Context) = context.getSharedPreferences("cineos-tutorial", Context.MODE_PRIVATE)

        /** Nobody has gone through it or skipped it on this TV. */
        fun pending(context: Context): Boolean = !memory(context).getBoolean(SEEN, false)
    }
}

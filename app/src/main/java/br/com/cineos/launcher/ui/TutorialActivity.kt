package br.com.cineos.launcher.ui

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import br.com.cineos.launcher.Locality
import br.com.cineos.launcher.R
import br.com.cineos.launcher.catalog.TmdbRepository
import br.com.cineos.launcher.catalog.TmdbSetup
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * What someone needs on the first day, one step at a time. It opens by itself once, and from Configurações whenever it is wanted.
 * The step of the catalog also opens alone, from the examples that take its place.
 */
class TutorialActivity : CinemaActivity() {
    private class Hint(val symbol: Int, val title: Int, val text: Int)

    private enum class Step(val title: Int, val text: Int, vararg val hints: Hint) {
        WELCOME(R.string.tutorial_welcome, R.string.tutorial_welcome_text,
            Hint(R.drawable.ic_house, R.string.home, R.string.tutorial_home_text),
            Hint(R.drawable.ic_clapperboard, R.string.tutorial_titles, R.string.tutorial_titles_text),
            Hint(R.drawable.ic_bookmark, R.string.personal_library, R.string.tutorial_library_text),
            Hint(R.drawable.ic_route, R.string.cinema_marathons, R.string.tutorial_marathons_text)),
        REMOTE(R.string.tutorial_remote, R.string.tutorial_remote_text,
            Hint(R.drawable.ic_move, R.string.tutorial_arrows, R.string.tutorial_arrows_text),
            Hint(R.drawable.ic_circle_dot, R.string.tutorial_hold, R.string.tutorial_hold_text),
            Hint(R.drawable.ic_undo_2, R.string.tutorial_back, R.string.tutorial_back_text),
            Hint(R.drawable.ic_clock, R.string.tutorial_clock, R.string.tutorial_clock_text)),
        CATALOG(R.string.tutorial_catalog, R.string.tutorial_catalog_text,
            Hint(R.drawable.ic_circle_user, R.string.tutorial_account, R.string.tutorial_account_text),
            Hint(R.drawable.ic_key_round, R.string.tutorial_token, R.string.tutorial_token_text),
            Hint(R.drawable.ic_smartphone, R.string.tutorial_paste, R.string.tutorial_paste_text)),
        WATCH(R.string.tutorial_watch, R.string.tutorial_watch_text,
            Hint(R.drawable.ic_play, R.string.cinema_watch, R.string.tutorial_where_text),
            Hint(R.drawable.ic_check_check, R.string.finished_title, R.string.tutorial_finished_text),
            Hint(R.drawable.ic_star, R.string.personal_record, R.string.tutorial_record_text),
            Hint(R.drawable.ic_calendar_days, R.string.tonight, R.string.tutorial_tonight_text)),
        READY(R.string.tutorial_ready, R.string.tutorial_ready_text,
            Hint(R.drawable.ic_layout_grid, R.string.apps_tab_label, R.string.tutorial_apps_text),
            Hint(R.drawable.ic_settings, R.string.launcher_settings, R.string.tutorial_settings_text),
            Hint(R.drawable.ic_house, R.string.tutorial_home_button, R.string.tutorial_home_button_text)),
    }

    private val scope = MainScope()
    private val tv by lazy { Cinema(this) }
    private val repository by lazy { TmdbRepository.get(this) }
    private val setup by lazy { TmdbSetup(this, scope) }
    private val words by lazy { tv.column() }
    private val panel by lazy { tv.column() }
    private var step = Step.WELCOME
    private var connected = false
    private val alone by lazy { intent.getBooleanExtra(ALONE, false) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        step = savedInstanceState?.getString(STEP)?.let(Step::valueOf) ?: if (alone) Step.CATALOG else Step.WELCOME
        val scene = SceneView(this, tv.surface)
        panel.background = glassPanel(panel, tv.px(20).toFloat(), Pane.DENSE)
        tv.px(Gap.ROW).let { panel.setPadding(it, it, it, it) }
        setContentView(FrameLayout(this).apply {
            addView(scene, FrameLayout.LayoutParams(-1, -1))
            addView(words, FrameLayout.LayoutParams(tv.px(384), -2).apply {
                leftMargin = tv.safe
                topMargin = tv.px(TOP)
            })
            addView(panel, FrameLayout.LayoutParams(tv.px(432), -2, Gravity.END or Gravity.CENTER_VERTICAL).apply { rightMargin = tv.safe })
        })
        show()
        scope.launch {
            // The first time, no title has lent its light to the room yet.
            if (SceneView.lastGlass == null) scene.tint(repository.glass(light()))
            connected = repository.configured()
            if (connected && step == Step.CATALOG) show()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STEP, step.name)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (alone || step == Step.WELCOME) leave() else go(-1)
    }

    private fun go(by: Int) {
        step = Step.entries[step.ordinal + by]
        show(by)
    }

    private fun leave() {
        if (!alone) memory(this).edit().putBoolean(SEEN, true).apply()
        finish()
    }

    /** With a [direction], the step comes in from the side it was called from. */
    private fun show(direction: Int = 0) {
        val ready = step == Step.CATALOG && connected
        words.removeAllViews()
        if (!alone) tv.add(words, progress())
        tv.add(words, tv.heading(getString(if (ready) R.string.tutorial_connected else step.title), 34).apply { letterSpacing = -.02f }, if (alone) 0 else Gap.ROW)
        tv.add(words, tv.text(getString(if (ready) R.string.tutorial_connected_text else step.text), 16, color = tv.soft).apply {
            setLineSpacing(tv.px(Gap.LINE).toFloat(), 1f)
        }, Gap.BUTTON)
        val actions = tv.row()
        fun action(label: Int, subtle: Boolean = false, act: () -> Unit): Button = tv.button(label, subtle = subtle, action = act).also { tv.append(actions, it) }
        val first = when {
            step == Step.WELCOME -> action(R.string.tutorial_start) { go(1) }
            step == Step.READY || alone && ready -> action(R.string.tutorial_done) { leave() }
            step == Step.CATALOG && !connected -> action(R.string.pairing_choose) {
                setup.configure { scope.launch {
                    connected = repository.configured()
                    if (connected && !alone) go(1) else show()
                } }
            }.also {
                tv.icon(it, R.drawable.ic_key_round)
                action(R.string.tutorial_later) { if (alone) leave() else go(1) }
            }
            else -> action(R.string.tutorial_next) { go(1) }
        }
        if (step != Step.READY && !alone) action(R.string.tutorial_skip, subtle = true) { leave() }
        tv.add(words, actions, Gap.ROW)
        if (step == Step.WELCOME) tv.add(words, tv.row().apply {
            tv.append(this, tv.button(Locality.language.label) { chooseLanguage() }.apply {
                contentDescription = "${getString(R.string.locality_language)}, $text"
                tv.icon(this, R.drawable.ic_languages)
            })
            tv.append(this, tv.button(Locality.countryName()) { chooseCountry() }.apply {
                contentDescription = "${getString(R.string.locality_country)}, $text"
                tv.icon(this, R.drawable.ic_globe)
            })
        }, Gap.BUTTON)

        panel.removeAllViews()
        if (step == Step.CATALOG && !connected) tv.add(panel, tv.row().apply {
            addView(tv.image(ImageView.ScaleType.CENTER_INSIDE).apply { setImageResource(R.drawable.ic_smartphone) }, LinearLayout.LayoutParams(tv.px(72), tv.px(72)))
            addView(phrase(R.string.pairing_title, R.string.pairing_tutorial_hint), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = tv.px(Gap.CARD) })
        })
        for (hint in if (ready) MORE else step.hints) tv.add(panel, line(hint), if (panel.childCount == 0) 0 else Gap.CARD)
        words.accessibilityPaneTitle = getString(step.title)
        first.requestFocus()
        if (direction != 0 && Motion.enabled) for (view in listOf<View>(words, panel)) {
            view.translationX = direction * tv.px(28f)
            view.animate().translationX(0f).setDuration(Motion.PANEL_IN).setInterpolator(Motion.OUT).start()
        }
    }

    private fun progress(): View = tv.row().apply {
        contentDescription = getString(R.string.tutorial_step, step.ordinal + 1, Step.entries.size)
        for (each in Step.entries) addView(View(context).apply { background = tv.shape(if (each == step) tv.ink else 0x4DEBE1D8, 100) },
            LinearLayout.LayoutParams(tv.px(if (each == step) 24 else 8), tv.px(4)).apply { marginEnd = tv.px(Gap.LINE) })
    }

    private fun line(hint: Hint): View = tv.row().apply {
        addView(tv.image(ImageView.ScaleType.CENTER_INSIDE).apply {
            setImageResource(hint.symbol)
            imageTintList = ColorStateList.valueOf(tv.ink)
            background = tv.shape(0x1FEBE1D8, 12)
            tv.px(10).let { setPadding(it, it, it, it) }
        }, LinearLayout.LayoutParams(tv.px(40), tv.px(40)))
        addView(phrase(hint.title, hint.text), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = tv.px(Gap.BLOCK) })
    }

    private fun phrase(title: Int, text: Int): View = tv.column().apply {
        tv.add(this, tv.text(getString(title), 16, 600))
        tv.add(this, tv.text(getString(text), 13, color = tv.soft).apply { setLineSpacing(tv.px(2).toFloat(), 1f) }, Gap.LINE)
    }

    /** A lamp on one side and the evening on the other. */
    private fun light(): Bitmap = Bitmap.createBitmap(192, 108, Bitmap.Config.ARGB_8888).also { art ->
        val canvas = Canvas(art)
        canvas.drawColor(tv.surface)
        val paint = Paint()
        fun glow(x: Float, y: Float, reach: Float, color: Int) {
            paint.shader = RadialGradient(x, y, reach, color, color and 0xFFFFFF, Shader.TileMode.CLAMP)
            canvas.drawPaint(paint)
        }
        glow(24f, -10f, 130f, 0xB3C98A45.toInt())
        glow(186f, 112f, 120f, 0x992F5468.toInt())
    }

    companion object {
        /** What the catalog can still do, once it is on. */
        private val MORE = arrayOf(
            Hint(R.drawable.ic_circle_user, R.string.tmdb_account, R.string.tutorial_more_account),
            Hint(R.drawable.ic_link, R.string.links_title, R.string.tutorial_more_links),
        )
        /** Where the words start, the same in every step. */
        private const val TOP = 156
        private const val STEP = "step"
        private const val SEEN = "seen"
        private const val ALONE = "alone"

        private fun memory(context: Context) = context.getSharedPreferences("cineos-tutorial", Context.MODE_PRIVATE)

        /** Only what it takes to turn the catalog on. */
        internal fun catalog(context: Context): Intent = Intent(context, TutorialActivity::class.java).putExtra(ALONE, true)

        /** Nobody has gone through it or skipped it on this TV. */
        internal fun pending(context: Context): Boolean = !memory(context).getBoolean(SEEN, false)
    }
}

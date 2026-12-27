package br.com.cineos.launcher.catalog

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
import br.com.cineos.launcher.R
import br.com.cineos.launcher.ui.Cinema
import br.com.cineos.launcher.ui.CinemaActivity
import br.com.cineos.launcher.ui.Gap
import br.com.cineos.launcher.ui.Pane
import br.com.cineos.launcher.ui.SceneView
import br.com.cineos.launcher.ui.glassPanel
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** What it takes to turn the catalog on: the way to the token, and the phone or the remote to enter it. */
class TmdbGuideActivity : CinemaActivity() {
    private class Hint(val symbol: Int, val title: Int, val text: Int)

    private val scope = MainScope()
    private val tv by lazy { Cinema(this) }
    private val repository by lazy { TmdbRepository.get(this) }
    private val setup by lazy { TmdbSetup(this, scope) }
    private val words by lazy { tv.column() }
    private val panel by lazy { tv.column() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
        show(connected = false)
        scope.launch {
            // No title may have lent its light to the room yet.
            if (SceneView.lastGlass == null) scene.tint(repository.glass(light()))
            if (repository.configured()) show(connected = true)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun show(connected: Boolean) {
        val title = if (connected) R.string.guide_connected else R.string.guide_catalog
        words.removeAllViews()
        tv.add(words, tv.heading(getString(title), 34).apply { letterSpacing = -.02f })
        tv.add(words, tv.text(getString(if (connected) R.string.guide_connected_text else R.string.guide_catalog_text), 16, color = tv.soft).apply {
            setLineSpacing(tv.px(Gap.LINE).toFloat(), 1f)
        }, Gap.BUTTON)
        val actions = tv.row()
        fun action(label: Int, act: () -> Unit): Button = tv.button(label, action = act).also { tv.append(actions, it) }
        val first = if (connected) action(R.string.tutorial_done, ::finish)
            else action(R.string.pairing_choose) { setup.configure { scope.launch { show(repository.configured()) } } }.also {
                tv.icon(it, R.drawable.ic_key_round)
                action(R.string.tutorial_later, ::finish)
            }
        tv.add(words, actions, Gap.ROW)

        panel.removeAllViews()
        if (!connected) tv.add(panel, tv.row().apply {
            addView(tv.image(ImageView.ScaleType.FIT_CENTER).apply {
                setImageResource(R.drawable.ic_smartphone)
                imageTintList = ColorStateList.valueOf(tv.ink)
            }, LinearLayout.LayoutParams(tv.px(72), tv.px(72)))
            addView(phrase(R.string.pairing_title, R.string.pairing_tutorial_hint), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = tv.px(Gap.CARD) })
        })
        for (hint in if (connected) MORE else STEPS) tv.add(panel, line(hint), if (panel.childCount == 0) 0 else Gap.CARD)
        words.accessibilityPaneTitle = getString(title)
        first.requestFocus()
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
        private val STEPS = listOf(
            Hint(R.drawable.ic_circle_user, R.string.guide_account, R.string.guide_account_text),
            Hint(R.drawable.ic_key_round, R.string.guide_token, R.string.guide_token_text),
            Hint(R.drawable.ic_qr_code, R.string.guide_paste, R.string.guide_paste_text),
        )
        /** What the catalog can still do, once it is on. */
        private val MORE = listOf(
            Hint(R.drawable.ic_circle_user, R.string.tmdb_account, R.string.guide_more_account),
            Hint(R.drawable.ic_link, R.string.links_title, R.string.guide_more_links),
        )
        private const val TOP = 156

        fun open(context: Context) = Intent(context, TmdbGuideActivity::class.java)
    }
}

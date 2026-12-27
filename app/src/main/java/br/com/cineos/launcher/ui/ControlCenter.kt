package br.com.cineos.launcher.ui

import android.app.Dialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Rect
import android.graphics.drawable.StateListDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.StatFs
import android.provider.Settings
import android.text.TextUtils
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import br.com.cineos.launcher.Dates
import br.com.cineos.launcher.MainActivity
import br.com.cineos.launcher.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlin.math.roundToInt

internal class ControlCenter(private val activity: CinemaActivity, private val scope: CoroutineScope) {
    private val tv = Cinema(activity)
    private val dialog = Dialog(activity, R.style.Theme_CineOS_Dialog)
    private var actionAfterClose: (() -> Unit)? = null

    fun show(onDismiss: () -> Unit) {
        val originalFocus = activity.currentFocus
        val scrollPositions = generateSequence(originalFocus) { it.parent as? View }
            .filter { it is ScrollView || it is HorizontalScrollView }
            .map { ScrollPosition(it, it.scrollX, it.scrollY) }.toList()
        scrollPositions.forEach { (it.view as? CinemaScroll)?.stopFocusScroll() }

        val wifi = tile(R.string.control_wifi, R.drawable.ic_wifi, R.string.control_loading) {
            scope.launch { activity.openFireTv(settingsAction = Settings.ACTION_WIFI_SETTINGS) }
        }
        val storage = tile(R.string.control_storage, R.drawable.ic_hard_drive, R.string.control_loading) {
            scope.launch { activity.openFireTv(settingsAction = Settings.ACTION_INTERNAL_STORAGE_SETTINGS) }
        }
        val tiles = listOf(
            wifi, storage,
            tile(R.string.launcher_settings, R.drawable.ic_settings, R.string.app_name, activity::openCineOsSettings),
            tile(R.string.control_system, R.drawable.ic_monitor, R.string.fire_tv) {
                scope.launch { activity.openFireTv(settingsAction = Settings.ACTION_SETTINGS) }
            },
            tile(R.string.control_restart, R.drawable.ic_refresh_cw, R.string.app_name, ::confirmRestart),
            tile(R.string.amazon_home, R.drawable.ic_house) {
                scope.launch { activity.openFireTv(amazon = true) }
            },
        )
        for ((index, tile) in tiles.withIndex()) {
            val view = tile.view
            val column = index % 2
            view.nextFocusLeftId = tiles.getOrNull(index - column)?.view?.id ?: view.id
            view.nextFocusRightId = tiles.getOrNull(index + (1 - column))?.view?.id ?: view.id
            view.nextFocusUpId = tiles.getOrNull(index - 2)?.view?.id ?: view.id
            view.nextFocusDownId = tiles.getOrNull(index + 2)?.view?.id ?: view.id
        }

        val metrics = activity.resources.displayMetrics
        val chip = activity.window.decorView.findViewById<View>(R.id.cinema_control_center)
            ?.takeIf { it.isShown && it.getGlobalVisibleRect(Rect()) }
        val position = IntArray(2)
        chip?.getLocationOnScreen(position)
        val top = if (chip != null) position[1].coerceIn(tv.px(Gap.TEXT), tv.px(Gap.SECTION)) else tv.px(Gap.CARD)
        // The panel opens over the clock and ends where its glass ends.
        val right = tv.safe - tv.tuck
        val layout = createLayout(tiles, top)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(layout.panel)
        dialog.window?.apply {
            setTitle(activity.getString(R.string.control_center))
        }
        // Transparent instead of hidden, so the page keeps its focus while the panel is open.
        val group = chip?.parent as? View
        group?.alpha = 0f
        glassWindow(activity, dialog, layout.width, layout.height, gravity = Gravity.TOP or Gravity.END,
            offsetX = right, offsetY = top, dimAmount = .4f, radius = tv.px(22).toFloat(),
            animation = R.style.Animation_CineOS_ControlCenter)
        dialog.show()
        wifi.view.requestFocus()
        dialog.window?.decorView?.let { FocusTrace.watch(it, "Central") }

        val loading = scope.launch {
            val (network, freeSpace) = withContext(Dispatchers.IO) { deviceStatus() }
            if (dialog.isShowing) {
                wifi.detail.setText(network)
                storage.detail.text = freeSpace
            }
        }
        dialog.setOnDismissListener {
            loading.cancel()
            group?.alpha = 1f
            onDismiss()
            if (activity.isFinishing || activity.isDestroyed) return@setOnDismissListener
            restoreFocus(originalFocus)
            scrollPositions.forEach { it.restore() }
            actionAfterClose?.invoke()
        }
    }

    fun dismiss() {
        actionAfterClose = null
        dialog.dismiss()
    }

    private fun createLayout(tiles: List<Tile>, top: Int): PanelLayout {
        val metrics = activity.resources.displayMetrics
        val width = (metrics.widthPixels * .36f).roundToInt()
        val padding = tv.px(Gap.BLOCK)
        val gap = tv.px(Gap.TEXT)
        val panel = tv.column().apply { setPadding(padding, padding, padding, padding) }
        val header = tv.column().apply {
            setPadding(tv.px(Gap.LINE), 0, 0, 0)
            val clockStyle = tv.heading("", 44)
            tv.add(this, TextClock(activity).apply {
                format12Hour = Dates.clock
                format24Hour = Dates.DAY_CLOCK
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, clockStyle.textSize)
                setTextColor(tv.ink)
                typeface = clockStyle.typeface
                includeFontPadding = false
                fontFeatureSettings = "tnum"
                isFocusable = false
            })
            tv.add(this, tv.text(Dates.today(LocalDate.now()), 14, color = tv.soft).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }, Gap.LINE)
        }
        val grid = tv.column().apply {
            val inset = tv.px(Gap.LINE)
            setPadding(inset, inset, inset, inset)
            for ((index, pair) in tiles.chunked(2).withIndex()) {
                val row = tv.row()
                pair.forEachIndexed { column, tile ->
                    row.addView(tile.view, LinearLayout.LayoutParams(0, -1, 1f).apply {
                        if (column == 1) marginStart = gap
                    })
                }
                tv.add(this, row, if (index == 0) 0 else Gap.TEXT)
            }
        }
        val scroller = ScrollView(activity).apply {
            isFocusable = false
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            addView(grid, ViewGroup.LayoutParams(-1, -2))
        }
        val insideWidth = View.MeasureSpec.makeMeasureSpec(width - 2 * padding, View.MeasureSpec.EXACTLY)
        val naturalHeight = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        header.measure(insideWidth, naturalHeight)
        grid.measure(insideWidth, naturalHeight)
        val fixedHeight = 2 * padding + gap + header.measuredHeight
        val available = (metrics.heightPixels - top - tv.px(Gap.ROW) - fixedHeight).coerceAtLeast(1)
        val gridHeight = minOf(grid.measuredHeight, available)
        tv.add(panel, header)
        panel.addView(scroller, LinearLayout.LayoutParams(-1, gridHeight).apply { topMargin = gap })
        return PanelLayout(panel, width, fixedHeight + gridHeight)
    }

    private fun tile(label: Int, icon: Int, caption: Int? = null, action: () -> Unit): Tile {
        fun colors(rest: Int, focused: Int) = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()), intArrayOf(focused, rest))
        val detail = tv.text(caption?.let { tv.string(it) }.orEmpty(), 12).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(colors(tv.muted, 0xB317130E.toInt()))
            isDuplicateParentStateEnabled = true
            if (caption == null) visibility = View.GONE
        }
        val view = tv.column().apply {
            id = View.generateViewId()
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = tv.px(76)
            tv.px(Gap.BUTTON).let { setPadding(it, it, it, it) }
            isFocusable = true
            isClickable = true
            defaultFocusHighlightEnabled = false
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), tv.shape(tv.ink, 12))
                addState(intArrayOf(), tv.shape(0x17EBE1D8, 12))
            }
            addView(tv.image(ImageView.ScaleType.FIT_CENTER).apply {
                setImageResource(icon)
                imageTintList = colors(tv.ink, tv.surface)
                isDuplicateParentStateEnabled = true
            }, LinearLayout.LayoutParams(tv.px(22), tv.px(22)))
            tv.add(this, tv.text(tv.string(label), 14, 600).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(colors(tv.ink, tv.surface))
                isDuplicateParentStateEnabled = true
            }, Gap.TEXT)
            tv.add(this, detail, Gap.LINE)
            contentDescription = tv.string(label)
            setOnClickListener {
                actionAfterClose = action
                dialog.dismiss()
            }
        }
        return Tile(view, detail)
    }

    private fun deviceStatus(): Pair<Int, String> {
        val network = runCatching {
            val manager = activity.getSystemService(ConnectivityManager::class.java)
            val caps = manager?.getNetworkCapabilities(manager.activeNetwork)
            when {
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> R.string.control_wifi_connected
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> R.string.control_ethernet
                else -> R.string.control_wifi_disconnected
            }
        }.getOrDefault(R.string.control_unavailable)
        val storage = runCatching {
            Formatter.formatFileSize(activity, StatFs(activity.filesDir.path).availableBytes)
        }.getOrNull()?.let { activity.getString(R.string.control_storage_free, it) }
            ?: activity.getString(R.string.control_unavailable)
        return network to storage
    }

    private fun restoreFocus(previous: View?) {
        if (previous == null) return
        val decor = activity.window.decorView
        val target = previous.takeIf { it.isAttachedToWindow && it.isShown }
            ?: previous.tag?.let { decor.findViewWithTag<View>(it) }
            ?: decor.findViewById<View>(previous.id)
        if (target == null || !target.isShown || target.hasFocus()) return
        val reveal = target.revealOnFocusHint
        target.revealOnFocusHint = false
        try {
            target.requestFocus()
        } finally {
            target.revealOnFocusHint = reveal
        }
    }

    private fun confirmRestart() {
        glassDialog(activity).setTitle(R.string.control_restart_title)
            .setMessage(R.string.control_restart_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.control_restart) { _, _ ->
                activity.startActivity(Intent(activity, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            }.show()
    }

    private data class PanelLayout(val panel: LinearLayout, val width: Int, val height: Int)
    private data class Tile(val view: View, val detail: TextView)
    private data class ScrollPosition(val view: View, val x: Int, val y: Int) {
        fun restore() {
            if (view.isAttachedToWindow) {
                (view as? CinemaScroll)?.stopFocusScroll()
                view.scrollTo(x, y)
            }
        }
    }
}

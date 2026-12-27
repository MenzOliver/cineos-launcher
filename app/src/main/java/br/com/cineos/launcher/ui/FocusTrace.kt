package br.com.cineos.launcher.ui

import android.graphics.Rect
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import br.com.cineos.launcher.R

/**
 * Tells where the focus came to rest, for tests with the remote. It is silent unless it is asked for
 * with `adb shell setprop log.tag.CineOSFocus DEBUG`.
 */
internal object FocusTrace {
    private const val TAG = "CineOSFocus"

    fun watch(root: View, screen: String) {
        if (!Log.isLoggable(TAG, Log.DEBUG)) return
        val report = Runnable {
            val focus = root.findFocus()
            if (focus == null) Log.d(TAG, "$screen|SEM FOCO") else Log.d(TAG, "$screen|${name(focus)}|${place(focus)}")
        }
        root.viewTreeObserver.addOnGlobalFocusChangeListener { _, _ ->
            root.removeCallbacks(report)
            root.postDelayed(report, 480)
        }
        root.postDelayed(report, 480)
    }

    private fun name(view: View): String = view.contentDescription?.toString() ?: (view as? TextView)?.text?.toString()
        ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).map(group::getChildAt).firstNotNullOfOrNull { child -> name(child).takeIf(String::isNotBlank) } }
        ?: view.javaClass.simpleName

    /** The painted part of the item, which must be whole on the screen. */
    private fun place(view: View): String {
        val spot = IntArray(2)
        view.getLocationOnScreen(spot)
        val metrics = view.resources.displayMetrics
        val bleed = if (view is ArtCard) (12 * metrics.widthPixels / 960) else 0
        val box = Rect(spot[0] + bleed, spot[1] + bleed, spot[0] + view.width - bleed, spot[1] + view.height - bleed)
        val whole = box.left >= 0 && box.top >= 0 && box.right <= metrics.widthPixels && box.bottom <= metrics.heightPixels
        val deck = view.rootView.findViewById<Stage>(R.id.cinema_stage)?.takeIf { it.inDeck }
        return "${box.left},${box.top} ${box.width()}x${box.height()}|${if (whole) "inteiro" else "CORTADO"}${if (deck != null) "|fileira" else ""}"
    }
}

/** Visible in its own page, even while the window of the page is still coming to the front. */
internal val View.present: Boolean
    get() = generateSequence(this) { it.parent as? View }.takeWhile { it.id != android.R.id.content }.all { it.visibility == View.VISIBLE }

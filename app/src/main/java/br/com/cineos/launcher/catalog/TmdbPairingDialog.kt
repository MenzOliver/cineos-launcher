package br.com.cineos.launcher.catalog

import android.app.Activity
import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import br.com.cineos.launcher.Language
import br.com.cineos.launcher.Locality
import br.com.cineos.launcher.R
import br.com.cineos.launcher.ui.Cinema
import br.com.cineos.launcher.ui.Gap
import br.com.cineos.launcher.ui.glassDialog
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.net.Inet4Address
import java.net.InetAddress

/** Explicitly scoped to the current connected private IPv4 Wi-Fi/Ethernet network. */
private class PairingLan(private val cm: ConnectivityManager, private val network: Network, val address: Inet4Address, private val prefix: Int) {
    fun available(): Boolean = try {
        cm.activeNetwork == network && cm.getNetworkCapabilities(network)?.let {
            !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                (it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        } == true && cm.getLinkProperties(network)?.linkAddresses?.any { it.address == address && it.prefixLength == prefix } == true
    } catch (_: Exception) { false }

    fun includes(peer: InetAddress): Boolean {
        if (peer !is Inet4Address || !peer.isSiteLocalAddress) return false
        val mine = address.address
        val other = peer.address
        var left = prefix
        for (i in 0..3) {
            val count = left.coerceIn(0, 8)
            if (count == 0) return true
            val mask = (0xff shl (8 - count)) and 0xff
            if (((mine[i].toInt() xor other[i].toInt()) and mask) != 0) return false
            left -= count
        }
        return true
    }

    companion object {
        fun current(context: Context): PairingLan? {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
            val network = cm.activeNetwork ?: return null
            val capabilities = cm.getNetworkCapabilities(network) ?: return null
            if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
                !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return null
            val link = cm.getLinkProperties(network)?.linkAddresses?.firstOrNull {
                it.address is Inet4Address && it.address.isSiteLocalAddress && it.prefixLength in 8..30
            } ?: return null
            return PairingLan(cm, network, link.address as Inet4Address, link.prefixLength)
        }
    }
}

/** Lifetime follows this on-screen dialog, including Back, Home and a network change. */
internal class TmdbPairingDialog(private val activity: Activity, private val repository: TmdbRepository) {
    private val tv = Cinema(activity)
    private val main = Handler(Looper.getMainLooper())

    fun show(done: () -> Unit) {
        if (activity.isFinishing || activity.isDestroyed) return
        val lan = runCatching { PairingLan.current(activity) }.getOrNull()
        if (lan == null || !lan.available()) {
            unavailable()
            return
        }
        var dismissed = false
        var onSuccess: () -> Unit = {}
        val server = try {
            LocalPairingServer(
                lan.address, lan::includes, lan::available, Locality.language == Language.ENGLISH,
                validateAndSave = { token, commit -> repository.updateToken(token, commit) == null },
                completed = { main.post { onSuccess() } },
            )
        } catch (_: Exception) {
            unavailable()
            return
        }

        val art = try { qr(server.url) } catch (_: Exception) {
            server.close()
            unavailable()
            return
        }
        val image = ImageView(activity).apply {
            setImageBitmap(art)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = activity.getString(R.string.pairing_scan)
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        val countdown = tv.text("", 15, color = tv.soft).apply { gravity = Gravity.CENTER }
        val column = tv.column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(image, LinearLayout.LayoutParams(tv.px(240), tv.px(240)))
            tv.add(this, tv.text(activity.getString(R.string.pairing_scan), 16).apply { gravity = Gravity.CENTER }, Gap.ROW)
            tv.add(this, countdown, Gap.LINE)
            tv.add(this, tv.text(activity.getString(R.string.pairing_warning), 13, color = tv.soft), Gap.LINE)
        }
        val dialog = glassDialog(activity, tv.px(530)).setTitle(R.string.pairing_title).setView(column)
            .setNegativeButton(android.R.string.cancel, null).create()
        var tick: Runnable? = null
        val callbacks = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityPaused(a: Activity) { if (a === activity) dialog.dismiss() }
            override fun onActivityStopped(a: Activity) { if (a === activity) dialog.dismiss() }
            override fun onActivityDestroyed(a: Activity) { if (a === activity) dialog.dismiss() }
            override fun onActivityCreated(a: Activity, b: Bundle?) = Unit
            override fun onActivityStarted(a: Activity) = Unit
            override fun onActivityResumed(a: Activity) = Unit
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) = Unit
        }
        fun cleanup() {
            if (dismissed) return
            dismissed = true
            tick?.let(main::removeCallbacks)
            activity.application.unregisterActivityLifecycleCallbacks(callbacks)
            server.close()
            image.setImageDrawable(null)
        }
        dialog.setOnDismissListener { cleanup() }
        onSuccess = {
            if (!dismissed && dialog.isShowing && !activity.isFinishing && !activity.isDestroyed) {
                dialog.dismiss()
                Toast.makeText(activity, R.string.tmdb_connected, Toast.LENGTH_SHORT).show()
                done()
            }
        }
        tick = object : Runnable {
            override fun run() {
                if (dismissed) return
                val remaining = server.remainingMillis()
                if (remaining == 0L || !lan.available() || server.ended()) {
                    dialog.dismiss()
                    if (!activity.isFinishing && !activity.isDestroyed) Toast.makeText(activity, R.string.pairing_expired, Toast.LENGTH_LONG).show()
                    return
                }
                val seconds = ((remaining + 999) / 1000).toInt()
                countdown.text = activity.getString(R.string.pairing_countdown, seconds / 60, seconds % 60)
                main.postDelayed(this, 500)
            }
        }
        try {
            activity.application.registerActivityLifecycleCallbacks(callbacks)
            dialog.show()
            dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            server.start()
            tick?.run()
        } catch (_: Exception) {
            cleanup()
            if (dialog.isShowing) dialog.dismiss()
            unavailable()
        }
    }

    private fun unavailable() {
        if (!activity.isFinishing && !activity.isDestroyed)
            glassDialog(activity).setTitle(R.string.pairing_title).setMessage(R.string.pairing_unavailable)
                .setPositiveButton(R.string.streaming_close, null).show()
    }

    private fun qr(value: String): Bitmap {
        val matrix = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, 512, 512)
        val pixels = IntArray(matrix.width * matrix.height) { i ->
            if (matrix[i % matrix.width, i / matrix.width]) Color.BLACK else Color.WHITE
        }
        return Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
    }
}

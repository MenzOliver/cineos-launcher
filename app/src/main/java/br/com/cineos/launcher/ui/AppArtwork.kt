package br.com.cineos.launcher.ui

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.util.LruCache
import br.com.cineos.launcher.Locality
import br.com.cineos.launcher.R
import br.com.cineos.launcher.apps.AppEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal class AppArtwork private constructor(private val context: Context) {
    data class Image(val bitmap: Bitmap)

    private val packages = context.packageManager
    private val artworkDispatcher = Dispatchers.IO.limitedParallelism(2)
    private val artwork = object : LruCache<AppEntry, Image>(3 * 1024 * 1024) {
        override fun sizeOf(key: AppEntry, value: Image): Int = value.bitmap.allocationByteCount
    }

    internal suspend fun artworkFor(app: AppEntry): Image? = artwork.get(app) ?: withContext(artworkDispatcher) {
        artwork.get(app) ?: (loadOwnArtwork(app.packageName) ?: loadArtwork(app))?.let(::Image)
            ?.also { artwork.put(app, it) }
    }

    /** The CineOS draws its own card for these apps. */
    private fun loadOwnArtwork(packageName: String): Bitmap? = ownArtwork[packageName]?.let { art ->
        try {
            rasterize(checkNotNull(Locality.wrap(context).getDrawable(art)), 320, 180)
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun loadArtwork(app: AppEntry): Bitmap? = try {
        val banner = packages.getActivityBanner(app.component)
        if (banner != null) {
            rasterize(banner, 320, 180)
        } else {
            val activity = packages.getActivityInfo(app.component, 0)
            val icon = activity.iconResource.takeIf { it != 0 }?.let {
                packages.getDrawable(app.packageName, it, activity.applicationInfo)
            }
            rasterize(icon ?: packages.getApplicationIcon(app.packageName), 108, 108)
        }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    } catch (_: RuntimeException) {
        // Device or third-party assets can disappear or fail to inflate after an update.
        null
    }

    private fun rasterize(drawable: Drawable, maxWidth: Int, maxHeight: Int): Bitmap {
        val width = drawable.intrinsicWidth.takeIf { it > 0 } ?: maxWidth
        val height = drawable.intrinsicHeight.takeIf { it > 0 } ?: maxHeight
        val scale = minOf(1f, maxWidth.toFloat() / width, maxHeight.toFloat() / height)
        val bitmap = Bitmap.createBitmap(
            (width * scale).roundToInt().coerceAtLeast(1),
            (height * scale).roundToInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        val image = drawable.mutate()
        image.setBounds(0, 0, bitmap.width, bitmap.height)
        image.draw(Canvas(bitmap))
        return bitmap
    }

    companion object {
        private val ownArtwork = mapOf(
            "com.android.documentsui" to R.drawable.app_art_files,
            "com.amazon.venezia" to R.drawable.app_art_store,
            "com.amazon.cloud9" to R.drawable.app_art_browser,
        )

        @Volatile private var instance: AppArtwork? = null

        fun get(context: Context): AppArtwork = instance ?: synchronized(this) {
            instance ?: AppArtwork(context.applicationContext).also { instance = it }
        }

        fun trim(critical: Boolean) {
            instance?.artwork?.let { it.trimToSize(if (critical) 0 else it.maxSize() / 2) }
        }
    }
}

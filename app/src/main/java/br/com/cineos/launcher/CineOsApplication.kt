package br.com.cineos.launcher

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import br.com.cineos.launcher.catalog.TmdbRepository
import br.com.cineos.launcher.ui.AppArtwork

class CineOsApplication : Application() {
    override fun attachBaseContext(base: Context) {
        Locality.load(base)
        super.attachBaseContext(Locality.wrap(base))
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> trimArtwork(critical = true)
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> trimArtwork(critical = false)
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onLowMemory() {
        super.onLowMemory()
        trimArtwork(critical = true)
    }

    private fun trimArtwork(critical: Boolean) {
        AppArtwork.trim(critical)
        TmdbRepository.trim(critical)
    }
}

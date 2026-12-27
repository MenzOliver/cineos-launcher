package br.com.cineos.launcher.ui

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.util.Log
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import br.com.cineos.launcher.R
import br.com.cineos.launcher.apps.AppInventory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal suspend fun Activity.openFireTv(amazon: Boolean = false, settingsAction: String? = null) {
    val (target, fallback) = withContext(Dispatchers.IO) {
        try {
            val inventory = AppInventory.get(applicationContext)
            if (amazon) inventory.resolveAmazonHome() to null
            else if (settingsAction == android.provider.Settings.ACTION_SETTINGS) inventory.resolveMainSettings() to null
            else {
                val settings = inventory.resolveSettings()
                (settingsAction?.let(inventory::resolveDeviceSettings) ?: settings) to settings
            }
        } catch (error: RuntimeException) {
            Log.w("CineOS", "Fire TV settings unavailable", error)
            null to null
        }
    }
    if (isFinishing || isDestroyed) return
    if (target != null) {
        if (amazon && homeOnFireEnabled())
            Toast.makeText(this, R.string.amazon_home_redirect_hint, Toast.LENGTH_SHORT).show()
        if (launchFireTv(target) || (fallback != null && fallback !== target && launchFireTv(fallback))) return
    }
    if (amazon) glassDialog(this).setTitle(R.string.amazon_home)
        .setMessage(R.string.amazon_home_unavailable).setPositiveButton(android.R.string.ok, null).show()
    else Toast.makeText(this, R.string.settings_unavailable, Toast.LENGTH_SHORT).show()
}

private fun Activity.homeOnFireEnabled(): Boolean = getSystemService(AccessibilityManager::class.java)
    ?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
    ?.any { it.resolveInfo.serviceInfo.packageName == "io.github.toolicious.homeonfire" } == true

private fun Activity.launchFireTv(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (error: ActivityNotFoundException) {
    Log.w("CineOS", "No activity for Fire TV action", error)
    false
} catch (error: SecurityException) {
    Log.w("CineOS", "Fire TV rejected the action", error)
    false
}

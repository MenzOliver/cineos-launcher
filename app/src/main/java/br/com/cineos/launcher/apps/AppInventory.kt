package br.com.cineos.launcher.apps

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import br.com.cineos.launcher.Locality
import java.util.Locale

private const val AMAZON_STORE = "com.amazon.venezia"
private const val AMAZON_STORE_GRID = "com.amazon.venezia.grid.AppsGridLauncherActivity"
private const val AMAZON_STORE_HOME = "com.amazon.venezia.ade.ADEHomeActivity"
private const val AMAZON_STORE_ACTION = "com.amazon.venezia.ade.SHORTCUT_LAUNCH"

data class AppEntry(
    val component: ComponentName,
    val category: String,
    val label: String,
    val sourcePath: String,
) {
    val packageName: String get() = component.packageName

    fun launchIntent(): Intent {
        val intent = if (packageName == AMAZON_STORE && component.className == AMAZON_STORE_HOME)
            Intent(AMAZON_STORE_ACTION)
        else Intent(Intent.ACTION_MAIN).addCategory(category)
        return intent.setComponent(component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    }
}

class AppInventory private constructor(context: Context) {
    private val packages = context.packageManager
    private val ownPackage = context.packageName
    private val storeLabel = context.getString(br.com.cineos.launcher.R.string.amazon_appstore)

    private var listed: List<AppEntry>? = null
    private var listedLocale: Locale? = null
    private var packageSequence = 0

    /** Returns the last listing while Android reports no package change since it was taken. */
    @Synchronized
    fun currentApps(): List<AppEntry> {
        val changes = packages.getChangedPackages(packageSequence)
        val locale = Locale.getDefault()
        listed?.takeIf { changes == null && listedLocale == locale }?.let { return it }
        listed = null
        val apps = listApps()
        // The sequence was read before listing, so a change made meanwhile is found next time.
        if (changes != null) packageSequence = changes.sequenceNumber
        listedLocale = locale
        listed = apps
        return apps
    }

    @Synchronized
    fun invalidate() {
        listed = null
    }

    private fun listApps(): List<AppEntry> {
        val collator = Locality.collator()
        val installed = launcherEntries().distinctBy(AppEntry::packageName).toList()
        val hasPrimeTvEntry = installed.any { it.packageName == PRIME_TV_PACKAGE }
        return installed
            .filterNot { hasPrimeTvEntry && it.packageName == FIRE_TV_PLAYER_PACKAGE }
            .sortedWith(compareBy<AppEntry, String>(collator, AppEntry::label).thenBy(AppEntry::packageName))
    }

    fun resolveApp(packageName: String, previous: AppEntry): AppEntry? = launcherEntries(packageName)
        .firstOrNull { it.component != previous.component || it.category != previous.category }

    fun resolveAmazonHome(): Intent? = resolveAmazonActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))

    fun resolveSettings(): Intent = resolveDeviceSettings(Settings.ACTION_DEVICE_INFO_SETTINGS)
        ?: Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun resolveMainSettings(): Intent {
        val intent = Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val fireTv = Intent(intent).setPackage(AMAZON_HOME)
        val entry = packages.resolveActivity(fireTv, 0)?.activityInfo
        return if (entry != null && entry.exported) fireTv.setComponent(ComponentName(entry.packageName, entry.name)) else intent
    }

    fun resolveDeviceSettings(action: String): Intent? {
        val deviceSettings = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = packages.resolveActivity(deviceSettings, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
        // Fire OS exposes this section directly. Its generic SETTINGS action may transit through HOME.
        if (activity != null && activity.exported && activity.packageName != AMAZON_HOME) {
            return deviceSettings.setComponent(ComponentName(activity.packageName, activity.name))
        }
        return null
    }

    private fun resolveAmazonActivity(intent: Intent): Intent? {
        intent.setPackage(AMAZON_HOME)
        // Resolution takes user-level component overrides into account. ActivityInfo.enabled
        // still reflects the manifest default on Fire OS 7 for the currently active HOME.
        val activity = packages.resolveActivity(intent, 0)?.activityInfo ?: return null
        if (activity.packageName != AMAZON_HOME || !activity.exported) return null
        return intent.setComponent(ComponentName(activity.packageName, activity.name))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    }

    private fun launcherEntries(packageName: String? = null): Sequence<AppEntry> = sequence {
        for (category in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(category).setPackage(packageName)
            for (resolveInfo in packages.queryIntentActivities(intent, 0)) {
                val activity = resolveInfo.activityInfo ?: continue
                val name = activity.packageName
                if (name == ownPackage || name in SYSTEM_SURFACES || !activity.exported) continue
                if (name == AMAZON_STORE) {
                    if (activity.name == AMAZON_STORE_GRID) storeEntry(category)?.let { yield(it) }
                    continue
                }
                val label = resolveInfo.loadLabel(packages).toString().trim().ifBlank { name }
                yield(AppEntry(ComponentName(name, activity.name), category, label, activity.applicationInfo.sourceDir.orEmpty()))
            }
        }
    }

    private fun storeEntry(category: String): AppEntry? {
        val component = ComponentName(AMAZON_STORE, AMAZON_STORE_HOME)
        val activity = try {
            packages.getActivityInfo(component, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return null
        }
        if (!activity.exported || !activity.enabled) return null
        return AppEntry(component, category, storeLabel, activity.applicationInfo.sourceDir.orEmpty())
    }

    companion object {
        private const val AMAZON_HOME = "com.amazon.tv.launcher"
        private const val PRIME_TV_PACKAGE = "com.amazon.firebat"
        private const val FIRE_TV_PLAYER_PACKAGE = "com.amazon.avod"
        @Volatile private var instance: AppInventory? = null

        fun get(context: Context): AppInventory = instance ?: synchronized(this) {
            instance ?: AppInventory(context.applicationContext).also { instance = it }
        }

        private val SYSTEM_SURFACES = setOf(
            AMAZON_HOME,
            "com.amazon.ftv.profilepicker",
            "com.amazon.ftv.screensaver",
            "com.amazon.ssm",
            "com.android.traceur",
        )
    }
}

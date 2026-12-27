package br.com.cineos.launcher.apps

import android.content.ComponentName
import android.content.Context
import android.util.AtomicFile
import android.util.Log
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

class AppStore(context: Context) {
    private val settings = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    private val inventory = AtomicFile(File(context.cacheDir, "launchable-apps.json"))

    fun readFavorites(): Set<String> = settings.getStringSet("favorites", null)?.toSet().orEmpty()

    fun writeFavorites(packages: Set<String>) {
        settings.edit().putStringSet("favorites", packages.toSet()).apply()
    }

    fun readPreferences(): LauncherPreferences = try {
        val stored = JSONObject(settings.getString("organization", "{}").orEmpty())
        val categories = stored.optJSONArray("categories") ?: JSONArray()
        val assignments = stored.optJSONObject("assignments") ?: JSONObject()
        LauncherPreferences(
            order = stored.optJSONArray("order").strings().distinct(),
            hidden = stored.optJSONArray("hidden").strings().toSet(),
            categories = List(categories.length()) { index ->
                val item = categories.getJSONObject(index)
                AppCategory(item.getString("id"), item.getString("name"))
            },
            assignments = assignments.keys().asSequence().associateWith { assignments.getString(it) },
            backdrop = Backdrop.entries.firstOrNull { it.name == stored.optString("backdrop") }
                ?: Backdrop.CINEMA,
        )
    } catch (error: JSONException) {
        Log.w("CineOS", "Invalid launcher preferences", error)
        LauncherPreferences()
    }

    fun writePreferences(preferences: LauncherPreferences) {
        val categories = preferences.categories.map { JSONObject().put("id", it.id).put("name", it.name) }
        val stored = JSONObject()
            .put("order", JSONArray(preferences.order))
            .put("hidden", JSONArray(preferences.hidden))
            .put("categories", JSONArray(categories))
            .put("assignments", JSONObject(preferences.assignments))
            .put("backdrop", preferences.backdrop.name)
        settings.edit().putString("organization", stored.toString()).apply()
    }

    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList()
        else List(length()) { index -> getString(index) }

    fun readInventory(): List<AppEntry>? = try {
        val content = synchronized(inventoryLock) { inventory.readFully() }
        val entries = JSONArray(content.decodeToString())
        List(entries.length()) { index ->
            val entry = entries.getJSONObject(index)
            val component = ComponentName.unflattenFromString(entry.getString("component"))
                ?: throw JSONException("Invalid app component")
            AppEntry(component, entry.getString("category"), entry.getString("label"), entry.getString("sourcePath"))
        }
    } catch (_: FileNotFoundException) {
        null
    } catch (error: IOException) {
        Log.w("CineOS", "Could not read app inventory", error)
        null
    } catch (error: JSONException) {
        Log.w("CineOS", "Invalid app inventory", error)
        null
    }

    fun writeInventory(apps: List<AppEntry>) {
        val entries = JSONArray()
        for (app in apps) {
            entries.put(JSONObject()
                .put("component", app.component.flattenToString())
                .put("category", app.category)
                .put("label", app.label)
                .put("sourcePath", app.sourcePath))
        }
        val bytes = entries.toString().encodeToByteArray()
        try {
            synchronized(inventoryLock) {
                val stream = inventory.startWrite()
                try {
                    stream.write(bytes)
                    inventory.finishWrite(stream)
                } catch (error: IOException) {
                    inventory.failWrite(stream)
                    throw error
                }
            }
        } catch (error: IOException) {
            Log.w("CineOS", "Could not cache app inventory", error)
        }
    }

    private companion object {
        val inventoryLock = Any()
    }
}

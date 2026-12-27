package br.com.cineos.launcher.apps

enum class Backdrop { CINEMA, OCEAN, FOREST, PHOTO }

data class AppCategory(val id: String, val name: String)

data class LauncherPreferences(
    val order: List<String> = emptyList(),
    val hidden: Set<String> = emptySet(),
    val categories: List<AppCategory> = emptyList(),
    val assignments: Map<String, String> = emptyMap(),
    val backdrop: Backdrop = Backdrop.CINEMA,
) {
    fun ordered(apps: List<AppEntry>, positions: List<String> = order): List<AppEntry> {
        if (positions.isEmpty()) return apps
        val ranks = positions.withIndex().associate { (index, name) -> name to index }
        return apps.sortedBy { ranks[it.packageName] ?: Int.MAX_VALUE }
    }
}

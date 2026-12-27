package br.com.cineos.launcher.apps

internal fun restoreAppFocus(previous: List<String>, visible: List<String>, focused: String?): String? {
    if (focused != null && focused in visible) return focused
    val position = focused?.let(previous::indexOf) ?: -1
    if (position >= 0) {
        for (distance in 1 until previous.size) {
            val next = previous.getOrNull(position + distance)
            if (next != null && next in visible) return next
            val prior = previous.getOrNull(position - distance)
            if (prior != null && prior in visible) return prior
        }
        if (visible.isNotEmpty()) return visible[position.coerceAtMost(visible.lastIndex)]
    }
    return visible.firstOrNull()
}

package br.com.cineos.launcher.catalog

import android.app.Activity
import android.graphics.Typeface
import android.widget.LinearLayout
import android.widget.TextView
import br.com.cineos.launcher.R

internal fun Activity.column(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

internal fun Activity.label(size: Float, heading: Boolean = false): TextView = TextView(this).apply {
    textSize = size
    setTextColor(context.getColor(if (heading) R.color.cinema_on_surface else R.color.cinema_on_surface_variant))
    if (heading) {
        isAccessibilityHeading = true
        typeface = Typeface.create(resources.getFont(R.font.inter), 650, false)
    }
}

internal fun CatalogError.message(): Int = when (this) {
    CatalogError.NO_TOKEN -> R.string.tmdb_missing_token
    CatalogError.INVALID_TOKEN -> R.string.tmdb_invalid_token
    CatalogError.BUILT_IN_REFUSED -> R.string.tmdb_built_in_refused
    CatalogError.RATE_LIMIT -> R.string.tmdb_rate_limit
    CatalogError.CONNECTION -> R.string.tmdb_offline
    CatalogError.MISSING, CatalogError.SERVICE -> R.string.tmdb_service_error
    CatalogError.SECURE_STORAGE -> R.string.tmdb_storage_error
}

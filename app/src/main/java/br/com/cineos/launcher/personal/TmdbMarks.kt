package br.com.cineos.launcher.personal

import br.com.cineos.launcher.catalog.CatalogTitle
import br.com.cineos.launcher.catalog.MediaKey

internal enum class TmdbField(val bit: Int) { RATING(1), FAVORITE(2), WATCHLIST(4) }

internal data class TmdbMarks(val rating: Double? = null, val favorite: Boolean = false, val watchlist: Boolean = false) {
    fun value(field: TmdbField): Double? = when (field) {
        TmdbField.RATING -> rating
        TmdbField.FAVORITE -> if (favorite) 1.0 else 0.0
        TmdbField.WATCHLIST -> if (watchlist) 1.0 else 0.0
    }

    fun changes(other: TmdbMarks) = TmdbField.entries.filter { value(it) != other.value(it) }.sumOf { it.bit }

    fun merge(remote: TmdbMarks, pending: Int) = TmdbMarks(
        if (pending and TmdbField.RATING.bit != 0) rating else remote.rating,
        if (pending and TmdbField.FAVORITE.bit != 0) favorite else remote.favorite,
        if (pending and TmdbField.WATCHLIST.bit != 0) watchlist else remote.watchlist,
    )
}

/** TMDB only knows halves, so both sides are compared the way it would answer. */
internal fun PersonalRecord?.tmdbMarks() = TmdbMarks(this?.tmdbRating?.let(Rating::published), this?.favorite == true, this?.watchlisted == true)
internal data class TmdbRemoteEntry(val title: CatalogTitle, val marks: TmdbMarks)
internal data class TmdbPending(val key: MediaKey, val fields: Int, val marks: TmdbMarks)

package br.com.cineos.launcher.catalog

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

internal enum class MediaKind(val path: String) { MOVIE("movie"), SERIES("tv") }
internal data class MediaKey(val kind: MediaKind, val id: Int)
internal data class CatalogTitle(
    val key: MediaKey, val title: String, val year: String, val poster: String?, val backdrop: String? = null,
    val synopsis: String? = null,
    val releaseDate: LocalDate? = null,
    val score: Double? = null,
)
internal data class CatalogPage(val titles: List<CatalogTitle>, val totalPages: Int)
internal data class CatalogGenre(val id: Int, val name: String)
internal data class CastMember(val id: Int, val name: String, val character: String?, val photo: String?)
internal data class WatchProvider(val id: Int, val name: String, val logo: String?)
internal data class WatchProviders(val groups: Map<String, List<WatchProvider>>, val link: String?)
internal data class Season(val number: Int, val name: String?, val episodes: Int = 0)
internal data class Episode(val number: Int, val name: String?, val overview: String?, val minutes: Int?, val airDate: LocalDate? = null,
    val still: String? = null)
internal data class CollectionRef(val id: Int, val name: String, val backdrop: String? = null)

internal data class TitleDetails(
    val title: CatalogTitle,
    val overview: String?,
    val backdrop: String?,
    val genres: List<String>,
    val cast: List<CastMember>,
    val minutes: Int?,
    val seasons: List<Season>,
    val collection: CollectionRef?,
    val directors: List<String> = emptyList(),
    /** Brazilian age rating: L, 10, 12, 14, 16 or 18. */
    val ageRating: String? = null,
    /** The directors by name, to look for what else they made. */
    val directorIds: Map<String, Int> = emptyMap(),
    /** A series without anything left to be shown. */
    val ended: Boolean = false,
)

/** [MISSING] is what TMDB does not have, and [SERVICE] is what it could not answer now. */
internal enum class CatalogError { NO_TOKEN, INVALID_TOKEN, BUILT_IN_REFUSED, RATE_LIMIT, CONNECTION, MISSING, SERVICE, SECURE_STORAGE }
internal data class CatalogResult<T>(val value: T?, val error: CatalogError? = null)

internal fun JSONObject.text(key: String): String? = optString(key, "").trim().takeUnless { it.isEmpty() || it == "null" }

internal fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList()
    else (0 until length()).mapNotNull { optJSONObject(it) }

internal fun JSONObject.date(name: String): LocalDate? = text(name)?.let {
    try { LocalDate.parse(it) } catch (_: java.time.format.DateTimeParseException) { null }
}

internal fun JSONObject.toTitle(kind: MediaKind? = null, allowAdult: Boolean = false): CatalogTitle? {
    val type = kind ?: MediaKind.entries.firstOrNull { it.path == optString("media_type") } ?: return null
    val id = optInt("id")
    if (id <= 0 || (!allowAdult && optBoolean("adult"))) return null
    val movie = type == MediaKind.MOVIE
    val title = text(if (movie) "title" else "name") ?: text(if (movie) "original_title" else "original_name") ?: return null
    val dateField = if (movie) "release_date" else "first_air_date"
    return CatalogTitle(MediaKey(type, id), title, text(dateField)?.take(4).orEmpty(),
        text("poster_path"), text("backdrop_path"), text("overview"), date(dateField),
        optDouble("vote_average", 0.0).takeIf { it > 0 && optInt("vote_count") >= 20 })
}

package br.com.cineos.launcher.catalog

import android.content.Context
import br.com.cineos.launcher.Locality
import br.com.cineos.launcher.R
import br.com.cineos.launcher.catalog.MediaKind.MOVIE
import br.com.cineos.launcher.catalog.MediaKind.SERIES

/** Made up for the CineOS, and only there to be looked at: it has no page, and nothing about it is ever saved. */
internal val MediaKey.isExample get() = id < 0

/**
 * Invented films and series that show what the pages look like until someone enters a token of TMDB on this TV.
 * Their pictures come with the app, and they go by the same doors as the ones of the catalog.
 */
internal object Examples {
    /** No picture of TMDB has a hyphen in its name. */
    private const val PREFIX = "/example-"
    private const val HIDDEN = "hidden"

    private class Example(
        val art: Int, val kind: MediaKind, val name: Int, val synopsis: Int, val year: Int, /** Minutes of a film, seasons of a series. */ val length: Int,
        val score: Double, val age: String, vararg val genres: String,
    ) {
        val key get() = MediaKey(kind, -art)
    }

    /** Films and series take turns, and so do cold and warm colours. The first seven lead Início. */
    private val ALL = listOf(
        Example(103, MOVIE, R.string.example_orbit, R.string.example_orbit_text, 2026, 124, 8.4, "10", "Ficção científica", "Drama"),
        Example(201, SERIES, R.string.example_boreal, R.string.example_boreal_text, 2025, 2, 8.6, "14", "Mistério", "Drama"),
        Example(110, MOVIE, R.string.example_letters, R.string.example_letters_text, 2025, 104, 7.4, "L", "Romance", "Comédia"),
        Example(205, SERIES, R.string.example_moons, R.string.example_moons_text, 2025, 2, 8.5, "12", "Drama", "Mistério"),
        Example(108, MOVIE, R.string.example_garden, R.string.example_garden_text, 2026, 91, 8.2, "L", "Animação", "Aventura"),
        Example(203, SERIES, R.string.example_mapmakers, R.string.example_mapmakers_text, 2024, 2, 8.3, "10", "Drama", "Aventura"),
        Example(102, MOVIE, R.string.example_neon, R.string.example_neon_text, 2026, 131, 7.8, "16", "Ficção científica", "Thriller"),
        Example(206, SERIES, R.string.example_roots, R.string.example_roots_text, 2026, 1, 7.5, "10", "Drama"),
        Example(104, MOVIE, R.string.example_keeper, R.string.example_keeper_text, 2026, 109, 7.6, "12", "Drama", "Mistério"),
        Example(207, SERIES, R.string.example_frequency, R.string.example_frequency_text, 2026, 1, 7.8, "16", "Mistério"),
        Example(109, MOVIE, R.string.example_mountain, R.string.example_mountain_text, 2026, 115, 7.1, "12", "Ação", "Thriller"),
        Example(204, SERIES, R.string.example_harbor, R.string.example_harbor_text, 2026, 1, 7.9, "16", "Crime", "Mistério"),
        Example(101, MOVIE, R.string.example_tide, R.string.example_tide_text, 2026, 118, 8.1, "12", "Drama", "Mistério"),
        Example(202, SERIES, R.string.example_line, R.string.example_line_text, 2026, 1, 8.0, "14", "Drama", "Crime"),
    )

    /** With no [kind], both. */
    fun titles(context: Context, kind: MediaKind? = null): List<CatalogTitle> {
        val words = Locality.wrap(context)
        return ALL.filter { kind == null || it.kind == kind }.map { it.title(words) }
    }

    fun details(context: Context, key: MediaKey): TitleDetails? {
        val example = ALL.firstOrNull { it.key == key } ?: return null
        val title = example.title(Locality.wrap(context))
        val series = example.kind == SERIES
        return TitleDetails(
            title = title, overview = title.synopsis, backdrop = title.backdrop, genres = example.genres.toList(), cast = emptyList(),
            minutes = example.length.takeUnless { series },
            seasons = if (series) List(example.length) { Season(it + 1, null) } else emptyList(),
            collection = null, ageRating = example.age.takeIf { Locality.country == "BR" },
        )
    }

    fun lettering(key: MediaKey): String = picture("t${-key.id}", localized = true)

    /** The file of a picture that comes with the app, or null when the path belongs to TMDB. */
    fun asset(path: String): String? = if (path.startsWith(PREFIX)) "examples/" + path.removePrefix(PREFIX) else null

    private fun Example.title(words: Context) = CatalogTitle(key, words.getString(name), year.toString(), poster = picture("p$art", localized = true),
        backdrop = picture("b$art"), synopsis = words.getString(synopsis), score = score)

    /** The posters and the lettering carry the name of the title, so there is one for each language. */
    private fun picture(name: String, localized: Boolean = false) =
        PREFIX + name + (if (localized) "-" + Locality.locale.language else "") + ".webp"

    fun hidden(context: Context): Boolean = memory(context).getBoolean(HIDDEN, false)

    /** For whoever wants the CineOS without a catalog. */
    fun hide(context: Context, value: Boolean) = memory(context).edit().putBoolean(HIDDEN, value).apply()

    private fun memory(context: Context) = context.getSharedPreferences("cineos-examples", Context.MODE_PRIVATE)
}

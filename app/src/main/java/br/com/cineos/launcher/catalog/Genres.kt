package br.com.cineos.launcher.catalog

import br.com.cineos.launcher.Language
import br.com.cineos.launcher.Locality
import br.com.cineos.launcher.R

/**
 * The genres of TMDB, for films and for series. The number is the same in every language. What stays on this TV uses the
 * [portuguese] name, whatever the language of the screen, so changing it never splits one genre in two.
 */
private enum class Genre(val id: Int, val portuguese: String, val english: String, val symbol: Int, vararg val aliases: String) {
    ACTION(28, "Ação", "Action", R.drawable.ic_swords),
    ACTION_ADVENTURE(10759, "Ação e aventura", "Action & Adventure", R.drawable.ic_swords),
    ANIMATION(16, "Animação", "Animation", R.drawable.ic_palette),
    ADVENTURE(12, "Aventura", "Adventure", R.drawable.ic_compass),
    COMEDY(35, "Comédia", "Comedy", R.drawable.ic_laugh),
    CRIME(80, "Crime", "Crime", R.drawable.ic_fingerprint),
    DOCUMENTARY(99, "Documentário", "Documentary", R.drawable.ic_camera),
    DRAMA(18, "Drama", "Drama", R.drawable.ic_drama),
    TALK(10767, "Entrevistas", "Talk", R.drawable.ic_mic),
    FAMILY(10751, "Família", "Family", R.drawable.ic_users),
    FANTASY(14, "Fantasia", "Fantasy", R.drawable.ic_wand_sparkles),
    WESTERN(37, "Faroeste", "Western", R.drawable.ic_tent_tree),
    SCIENCE_FICTION(878, "Ficção científica", "Science Fiction", R.drawable.ic_rocket),
    SCIENCE_FICTION_FANTASY(10765, "Ficção científica e fantasia", "Sci-Fi & Fantasy", R.drawable.ic_rocket),
    TV_MOVIE(10770, "Filme para TV", "TV Movie", R.drawable.ic_tv, "Cinema TV"),
    WAR(10752, "Guerra", "War", R.drawable.ic_shield),
    WAR_POLITICS(10768, "Guerra e política", "War & Politics", R.drawable.ic_shield),
    HISTORY(36, "História", "History", R.drawable.ic_landmark),
    KIDS(10762, "Infantil", "Kids", R.drawable.ic_baby),
    MYSTERY(9648, "Mistério", "Mystery", R.drawable.ic_venetian_mask),
    MUSIC(10402, "Música", "Music", R.drawable.ic_music),
    NEWS(10763, "Notícias", "News", R.drawable.ic_newspaper),
    SOAP(10766, "Novela", "Soap", R.drawable.ic_flame),
    REALITY(10764, "Reality show", "Reality", R.drawable.ic_radio),
    ROMANCE(10749, "Romance", "Romance", R.drawable.ic_heart),
    THRILLER(53, "Thriller", "Thriller", R.drawable.ic_footprints, "Suspense"),
    HORROR(27, "Terror", "Horror", R.drawable.ic_ghost);

    companion object {
        val byId = entries.associateBy { it.id }
        val byName = buildMap<String, Genre> {
            for (genre in Genre.entries) for (name in listOf(genre.portuguese, genre.english, *genre.aliases)) put(name, genre)
        }
    }
}

/** The name that stays on this TV, from the one that TMDB sent in any of the languages. */
internal fun genreKey(name: String): String = Genre.byName[name]?.portuguese ?: name

/** The name on the screen. TMDB leaves part of the series genres in English even when it is asked for Portuguese. */
internal fun genreName(name: String): String =
    Genre.byName[name]?.let { if (Locality.language == Language.ENGLISH) it.english else it.portuguese } ?: name

/** The name that stays on this TV, from the number. */
internal fun genreOf(id: Int): String? = Genre.byId[id]?.portuguese

/** A drawing for each genre. */
internal fun genreSymbol(name: String): Int = Genre.byName[name]?.symbol ?: R.drawable.ic_film

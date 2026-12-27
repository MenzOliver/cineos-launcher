package br.com.cineos.launcher.catalog

import android.content.Context
import android.database.sqlite.SQLiteException
import br.com.cineos.launcher.R
import br.com.cineos.launcher.apps.OrderedPage
import br.com.cineos.launcher.apps.PagePart
import br.com.cineos.launcher.personal.PersonalSnapshot
import br.com.cineos.launcher.personal.PersonalStore
import br.com.cineos.launcher.personal.ViewingStatus
import br.com.cineos.launcher.ui.CardShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A row that is only requested when the viewer gets close to it. */
internal class CatalogRow(
    val heading: String, val shape: CardShape, val numbered: Boolean = false, val pages: Boolean = true,
    val fetch: suspend (Int) -> CatalogResult<CatalogPage>,
)

/** What each part of Filmes and Séries is made of. */
internal class CatalogRows(private val context: Context, private val mode: MediaKind) {
    private val repository = TmdbRepository.get(context)
    private var saved: PersonalSnapshot? = null

    /** The rows of one part. Genres are several, and a part without titles has none. */
    suspend fun of(part: PagePart): List<CatalogRow> = when (part) {
        PagePart.POPULAR -> listOf(popular(null))
        PagePart.TOP -> listOf(CatalogRow(context.getString(R.string.cinema_top_ten), CardShape.POSTER, numbered = true, pages = false) {
            CatalogResult(CatalogPage(repository.trending(mode).take(10), 1))
        })
        PagePart.RECENT -> listOf(recent(null))
        PagePart.LISTED -> records().filter { it.watchlisted }.map { it.title }.take(20).let { listed ->
            if (listed.isEmpty()) emptyList() else listOf(CatalogRow(context.getString(R.string.cinema_from_list), CardShape.POSTER, pages = false) {
                CatalogResult(CatalogPage(listed, 1))
            })
        }
        PagePart.BECAUSE -> listOfNotNull(records().firstOrNull { it.status == ViewingStatus.WATCHED || it.favorite }?.title?.let { seed ->
            CatalogRow(context.getString(R.string.cinema_because, seed.title), CardShape.WIDE, pages = false) {
                val related = repository.recommendations(seed.key)
                CatalogResult(related.value?.let { CatalogPage(it, 1) }, related.error)
            }
        })
        PagePart.GENRES -> repository.genres(mode).filter { it.id in GENRES }
            .sortedBy { GENRES.indexOf(it.id) }.take(8).mapIndexed { index, genre ->
                CatalogRow(genreName(genre.name), if (index % 2 == 0) CardShape.POSTER else CardShape.WIDE) { repository.page(mode, "", it, genre.id) }
            }
        else -> emptyList()
    }

    fun popular(genre: Int?) = CatalogRow(context.getString(if (mode == MediaKind.MOVIE) R.string.cinema_popular else R.string.cinema_popular_series),
        CardShape.WIDE) { repository.page(mode, "", it, genre) }

    fun recent(genre: Int?) = CatalogRow(context.getString(R.string.cinema_recent), CardShape.POSTER) {
        repository.page(mode, "", it, genre, recent = true)
    }

    fun acclaimed(genre: Int) = CatalogRow(context.getString(R.string.cinema_acclaimed), CardShape.WIDE) { repository.acclaimed(mode, genre, it) }

    private suspend fun records() = (saved ?: withContext(Dispatchers.IO) {
        try { PersonalStore.get(context).snapshot() } catch (_: SQLiteException) { PersonalSnapshot(emptyList(), emptyList()) }
    }.also { saved = it }).records.filter { it.key.kind == mode }.sortedByDescending { it.updatedAt }

    companion object {
        /** Action, comedy, science fiction, horror, drama, thriller, animation, romance, documentary, crime and mystery. */
        private val GENRES = listOf(28, 10759, 35, 878, 10765, 27, 18, 53, 16, 10749, 99, 80, 9648)

        fun page(mode: MediaKind) = if (mode == MediaKind.MOVIE) OrderedPage.MOVIES else OrderedPage.SERIES
    }
}

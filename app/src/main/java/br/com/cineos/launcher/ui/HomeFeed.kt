package br.com.cineos.launcher.ui

import android.content.Context
import br.com.cineos.launcher.R
import br.com.cineos.launcher.catalog.CatalogTitle
import br.com.cineos.launcher.catalog.HomePicks
import br.com.cineos.launcher.catalog.MediaKey
import br.com.cineos.launcher.catalog.MediaKind
import br.com.cineos.launcher.catalog.Pick
import br.com.cineos.launcher.catalog.RecommendationFeedback
import br.com.cineos.launcher.catalog.RecommendationInput
import br.com.cineos.launcher.catalog.TmdbRepository
import br.com.cineos.launcher.marathon.Marathon
import br.com.cineos.launcher.marathon.MarathonItem
import br.com.cineos.launcher.personal.EpisodeSpot
import br.com.cineos.launcher.personal.PersonalSnapshot
import br.com.cineos.launcher.personal.SeriesProgress
import br.com.cineos.launcher.personal.ViewingStatus
import br.com.cineos.launcher.streaming.StreamingService
import br.com.cineos.launcher.apps.PagePart
import java.time.LocalDate

internal enum class HomeShelf(val part: PagePart) {
    CONTINUE(PagePart.CONTINUE),
    MARATHONS(PagePart.MARATHONS),
    PICKS(PagePart.PICKS),
    TOP(PagePart.TOP),
    WATCHLIST(PagePart.WATCHLIST),
    WATCHED(PagePart.SEEN);

    val shape get() = part.shape
    val label get() = part.label
}

/** Why a title is on screen. It is only said when it is true. */
internal data class HomeReason(val label: Int, val subject: String? = null, val other: String? = null)

internal data class HomeCard(
    val title: CatalogTitle, val progress: Int? = null, val rating: Double? = null, val hidden: Boolean = false,
    val next: EpisodeSpot? = null,
)
internal data class HomeHighlight(
    val title: CatalogTitle, val next: MarathonItem? = null, val hidden: Boolean = false, val reason: HomeReason? = null,
) {
    val key get() = title.key
}

internal class HomeFeed(
    private val snapshot: PersonalSnapshot, marathons: List<Marathon>, private val next: Map<MediaKey, EpisodeSpot> = emptyMap(),
) {
    private val records = snapshot.records.sortedByDescending { it.updatedAt }
    private val byKey = records.associateBy { it.key }
    private val active = records.filter { it.status == ViewingStatus.WATCHING || it.status == ViewingStatus.PAUSED }
    private val watchlist = records.filter { it.watchlisted }
    private val watched = (snapshot.sessions.sortedByDescending { it.date }.filter { it.episode == null }.mapNotNull { byKey[it.key] } +
        records.filter { it.status == ViewingStatus.WATCHED })
        .distinctBy { it.key }
    private val watchedKeys = watched.mapTo(hashSetOf()) { it.key }
    private val marathonNext = marathons.mapNotNull { saga ->
        saga.next?.let { HomeHighlight(it.title, it, reason = HomeReason(R.string.cinema_reason_marathon, saga.name)) }
    }
    /** Titles that some marathon protects. They stay hidden wherever they appear. */
    val hiddenKeys: Set<MediaKey> = marathons.flatMap { saga -> saga.items.filter(saga::hides) }.mapTo(hashSetOf()) { it.title.key }
    val marathons = marathons.filter { it.items.isNotEmpty() }
    private val everyMarathon = marathons

    fun card(title: CatalogTitle, progress: Int? = null, rating: Double? = null, next: EpisodeSpot? = null) =
        HomeCard(title, progress, rating, title.key in hiddenKeys, next)

    /** The same page with the next episodes that the catalog knows now, or this one when nothing changed. */
    suspend fun advanced(progress: SeriesProgress): HomeFeed {
        val shown = active.take(12)
        val fresh = shown.mapNotNull { record -> progress.following(record)?.let { record.key to it } }.toMap()
        return if (fresh == next.filterKeys { key -> shown.any { it.key == key } }) this else HomeFeed(snapshot, everyMarathon, fresh)
    }

    val localShelves = mapOf(
        HomeShelf.CONTINUE to active.take(12).map { card(it.title, progress = it.progress, next = next[it.key]) },
        HomeShelf.WATCHLIST to watchlist.take(20).map { card(it.title) },
        HomeShelf.WATCHED to watched.take(20).map { card(it.title, rating = it.tmdbRating) },
    )

    /**
     * The titles that lead the first page: suggestions made for the viewer, with a preference for what is recent, shown without
     * a caption. The other sources only fill the places left while there are not enough of them, and they say where they came from.
     */
    fun highlights(discovery: Discovery): List<HomeHighlight> = (
        (discovery.leads + discovery.picks).map { HomeHighlight(it.title) } + marathonNext +
            watchlist.map { HomeHighlight(it.title, reason = HomeReason(R.string.cinema_reason_list)) } +
            discovery.trending.map { HomeHighlight(it, reason = HomeReason(R.string.cinema_reason_trending)) }
        ).ifEmpty { discovery.examples.map { HomeHighlight(it) } }.distinctBy { it.key }.take(HIGHLIGHTS).map { it.copy(hidden = it.key in hiddenKeys) }

    /** What is popular, with the suggestions that were already kept on this TV. */
    suspend fun discover(repository: TmdbRepository, leads: List<Pick>, picks: List<Pick>): Discovery {
        val ranking = repository.trending()
        val trending = ranking.filter { it.key !in watchedKeys }
        val popular = if (picks.isEmpty() && trending.isEmpty()) {
            repository.page(MediaKind.MOVIE, "", 1).value?.titles.orEmpty()
                .filter { it.key !in watchedKeys }.distinctBy { it.key }
        } else emptyList()
        return Discovery(leads, picks, trending.take(12), popular.take(12), ranking.take(10))
    }

    fun taste(feedback: List<RecommendationFeedback>, today: LocalDate) = RecommendationInput(snapshot, everyMarathon, feedback, today)

    fun keptPicks(store: HomePicks, taste: RecommendationInput, except: List<Pick> = emptyList()) =
        store.kept(taste, snapshot, except.mapTo(hashSetOf()) { it.title.key })

    suspend fun picks(store: HomePicks, taste: RecommendationInput, services: List<StreamingService>, today: LocalDate, except: List<Pick> = emptyList()) =
        store.current(taste, snapshot, services, today, except.mapTo(hashSetOf()) { it.title.key })

    /** Films and series take turns, so one kind never pushes the other out of the first screen. */
    suspend fun popular(service: StreamingService, repository: TmdbRepository): List<CatalogTitle> {
        val films = repository.onService(MediaKind.MOVIE, service.plan).value?.titles.orEmpty()
        val series = repository.onService(MediaKind.SERIES, service.plan).value?.titles.orEmpty()
        return (0 until maxOf(films.size, series.size)).flatMap { listOfNotNull(films.getOrNull(it), series.getOrNull(it)) }
            .filter { it.key !in watchedKeys && it.backdrop != null }.take(20)
    }

    data class Discovery(
        val leads: List<Pick> = emptyList(),
        val picks: List<Pick> = emptyList(),
        val trending: List<CatalogTitle> = emptyList(),
        val popular: List<CatalogTitle> = emptyList(),
        val ranking: List<CatalogTitle> = emptyList(),
        /** What takes the place of all the others while there is no catalog. */
        val examples: List<CatalogTitle> = emptyList(),
    )

    private companion object {
        val HIGHLIGHTS = HomePicks.Lane.HIGHLIGHTS.size
    }
}

/** The service with its article, ready for sentences such as "Em alta na Netflix". English has a single one. */
internal fun StreamingService.within(context: Context): String = context.getString(when (this) {
    StreamingService.DISNEY, StreamingService.PRIME, StreamingService.YOUTUBE, StreamingService.STREMIO -> R.string.service_within_masculine
    StreamingService.NETFLIX, StreamingService.HBO, StreamingService.APPLE -> R.string.service_within_feminine
}, label)

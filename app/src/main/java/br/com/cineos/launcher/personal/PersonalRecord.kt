package br.com.cineos.launcher.personal

import br.com.cineos.launcher.R
import br.com.cineos.launcher.catalog.CatalogTitle
import br.com.cineos.launcher.catalog.MediaKey
import java.time.LocalDate

internal enum class ViewingStatus(val label: Int) {
    WANT(R.string.personal_want),
    WATCHING(R.string.personal_watching),
    WATCHED(R.string.personal_watched),
    ABANDONED(R.string.personal_abandoned),
    PAUSED(R.string.personal_paused),
}

internal data class PersonalRecord(
    val title: CatalogTitle,
    val status: ViewingStatus? = null,
    val halfStars: Int? = null,
    val favorite: Boolean = false,
    val progress: Int? = null,
    val note: String = "",
    val updatedAt: Long = 0,
    val watchlisted: Boolean = status == ViewingStatus.WANT,
    /** The rating of the viewer, from 0.5 to 10 in tenths. [halfStars] is the same one as a whole number, for older readers. */
    val tmdbRating: Double? = halfStars?.toDouble(),
) {
    val key: MediaKey get() = title.key
    val hasNotesOrMarks: Boolean get() = status != null || halfStars != null || tmdbRating != null || favorite || watchlisted || progress != null || note.isNotEmpty()
}

internal data class EpisodeViewing(val season: Int, val episode: Int, val name: String?)
internal data class ViewingSession(val id: String, val key: MediaKey, val date: LocalDate, val episode: EpisodeViewing? = null)
internal data class PersonalSnapshot(val records: List<PersonalRecord>, val sessions: List<ViewingSession>)
internal data class PersonalBackup(
    val personal: PersonalSnapshot,
    val marathons: List<br.com.cineos.launcher.marathon.Marathon>,
)
internal data class PersonalSummary(val record: PersonalRecord?, val sessions: Int, val lastWatched: LocalDate?)
internal data class ImportCount(val records: Int, val sessions: Int, val marathons: Int = 0)

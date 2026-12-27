package br.com.cineos.launcher.personal

import android.content.Context
import android.database.sqlite.SQLiteException
import br.com.cineos.launcher.catalog.CatalogError
import br.com.cineos.launcher.catalog.MediaKey
import br.com.cineos.launcher.catalog.RecommendationProfileStore
import br.com.cineos.launcher.catalog.TmdbRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate
import kotlin.coroutines.coroutineContext

/**
 * The library, the marathons and the refusals keep the name, the year and the pictures of each title, to open without the
 * network. TMDB lets nobody keep them for more than six months, so a few are asked for again every day, always in the same
 * order, and all of them have had their turn within [ROUND] days of use.
 */
internal class TitleCopies(context: Context) {
    private val repository = TmdbRepository.get(context)
    private val store = PersonalStore.get(context)
    private val refusals = RecommendationProfileStore(context)
    private val memory = context.getSharedPreferences("cineos-title-copies", Context.MODE_PRIVATE)

    suspend fun renew(today: LocalDate) = withContext(Dispatchers.IO) {
        val day = today.toEpochDay()
        if (memory.getLong(DAY, 0) == day) return@withContext
        try {
            val library = store.backup()
            val keys = library.personal.records.map { it.key } + library.marathons.flatMap { saga -> saga.items.map { it.title.key } } +
                refusals.feedback().map { it.title.key }
            for (key in turn(keys, memory.getString(LAST, null))) {
                val answer = repository.details(key, localizedOnly = true)
                coroutineContext.ensureActive()
                // What TMDB no longer has does not hold back the others. Without an answer, they all wait for another visit.
                if (answer.error != null && answer.error != CatalogError.SERVICE) return@withContext
                if (answer.error == null) answer.value?.title?.let {
                    store.renew(it)
                    refusals.renew(it)
                }
                memory.edit().putString(LAST, key.name()).apply()
            }
            memory.edit().putLong(DAY, day).apply()
        } catch (_: IOException) {
            // The library itself could not be read. Its own page says so.
        } catch (_: SQLiteException) {
        }
    }

    companion object {
        private const val DAY = "day"
        private const val LAST = "last"
        private const val ROUND = 90
        private const val LEAST = 4

        private fun MediaKey.name() = "${kind.path}/$id"

        /** The ones that come after the [last] of the day before, and from the start again when there are no more. */
        fun turn(keys: Collection<MediaKey>, last: String?): List<MediaKey> {
            val all = keys.distinct().filter { it.id > 0 }.sortedBy { it.name() }
            val count = maxOf(LEAST, (all.size + ROUND - 1) / ROUND)
            val start = if (last == null) 0 else all.count { it.name() <= last }
            return (all.drop(start) + all.take(start)).take(count)
        }
    }
}

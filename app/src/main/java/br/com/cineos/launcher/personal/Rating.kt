package br.com.cineos.launcher.personal

import android.content.Context
import br.com.cineos.launcher.Locality
import br.com.cineos.launcher.R
import java.text.NumberFormat
import kotlin.math.roundToInt

/** Ratings go from 0.5 to 10, one tenth at a time. */
internal object Rating {
    /** In tenths, which is how the picker counts. */
    const val MIN = 5
    const val MAX = 100
    /** Where the picker starts for a title that has no rating yet. */
    const val START = 70

    fun tenths(value: Double) = (value * 10).roundToInt().coerceIn(MIN, MAX)
    fun of(tenths: Int) = tenths.coerceIn(MIN, MAX) / 10.0

    /** TMDB only takes halves, so a 7.7 goes there as 7.5. The exact number stays in the CineOS. */
    fun published(value: Double) = (value * 2).roundToInt().coerceIn(1, 20) / 2.0

    /** The whole number that older backups read. */
    fun whole(value: Double) = value.roundToInt().coerceIn(1, 10)
}

internal fun PersonalRecord.rated(value: Double?) = copy(halfStars = value?.let(Rating::whole), tmdbRating = value)

/** Only the number, such as 7,7 or 7.7. */
internal fun ratingText(value: Double): String = NumberFormat.getNumberInstance(Locality.locale)
    .apply { maximumFractionDigits = 1 }.format(value)

/** The number and its scale, such as 7,7 de 10. */
internal fun Context.ratingLabel(value: Double): String = getString(R.string.personal_rating_value, ratingText(value))

internal fun Context.ratingBadge(value: Double): String = getString(R.string.cinema_star_badge, ratingText(value))

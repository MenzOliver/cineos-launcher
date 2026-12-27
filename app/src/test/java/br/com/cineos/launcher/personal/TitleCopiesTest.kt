package br.com.cineos.launcher.personal

import br.com.cineos.launcher.catalog.MediaKey
import br.com.cineos.launcher.catalog.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TitleCopiesTest {
    private fun library(size: Int) = List(size) { MediaKey(if (it % 3 == 0) MediaKind.SERIES else MediaKind.MOVIE, it + 1) }

    /** How many days of use it takes for the whole library to have its turn. */
    private fun days(keys: List<MediaKey>): Int {
        val waiting = keys.toMutableSet()
        var last: String? = null
        for (day in 1..400) {
            val turn = TitleCopies.turn(keys.shuffled(), last)
            waiting -= turn.toSet()
            if (waiting.isEmpty()) return day
            last = turn.last().let { "${it.kind.path}/${it.id}" }
        }
        error("Some titles never have their turn: $waiting")
    }

    @Test
    fun everyTitleHasItsTurnWithinThreeMonthsOfUse() {
        for (size in listOf(1, 3, 90, 361, 2_500)) assertTrue("$size", days(library(size)) <= 91)
    }

    @Test
    fun aFewEachDayAndNoneTwice() {
        assertEquals(4, TitleCopies.turn(library(200), null).size)
        assertEquals(28, TitleCopies.turn(library(2_500), "movie/999").distinct().size)
        assertEquals(2, TitleCopies.turn(library(2) + library(2), "tv/9").size)
    }

    @Test
    fun anEmptyLibraryAndTheExamplesHaveNothingToAsk() {
        assertTrue(TitleCopies.turn(emptyList(), null).isEmpty())
        assertTrue(TitleCopies.turn(listOf(MediaKey(MediaKind.MOVIE, -101)), "movie/3").isEmpty())
    }
}

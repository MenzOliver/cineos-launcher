package br.com.cineos.launcher.catalog

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestPaceTest {
    private val start = 5_000_000L

    /** A page that asks without stopping, as the worst mistake would. */
    private fun storm(limit: RequestLimit, from: Long, length: Long): List<Long> {
        val sent = mutableListOf<Long>()
        var now = from
        while (now < from + length) {
            val wait = limit.ask(now)
            if (wait == 0L) sent += now else now += wait
        }
        return sent
    }

    @Test
    fun aStormStaysUnderTheLimit() {
        val sent = storm(RequestLimit(atOnce = 120, perMinute = 60), start, 3_600_000)
        assertEquals(120, sent.count { it == start })
        assertTrue(sent.size <= 120 + 60 * 60)
        for (first in sent.indices) assertTrue(sent.drop(first).count { it < sent[first] + 60_000 } <= 180)
        // After the first ones, they go one by one.
        assertEquals(60, sent.count { it in start + 600_000 until start + 660_000 })
    }

    @Test
    fun aRestGivesTheRoomBack() {
        val limit = RequestLimit(atOnce = 120, perMinute = 60)
        storm(limit, start, 1)
        assertEquals(1_000, limit.ask(start))
        assertEquals(30, storm(limit, start + 30_000, 1).size)
        assertEquals(120, storm(limit, start + 3_600_000, 1).size)
    }

    @Test
    fun openingTheAppAgainIsNoWayAround() {
        val before = RequestLimit(atOnce = 120, perMinute = 60)
        storm(before, start, 1)
        // The clock of the process starts again.
        val after = RequestLimit(atOnce = 120, perMinute = 60).apply { resume(100, before.debt(start + 10_000)) }
        assertEquals(10, storm(after, 100, 1).size)
        // A TV whose clock was wrong is not punished for it.
        val strange = RequestLimit(atOnce = 120, perMinute = 60).apply { resume(100, 9_000_000_000) }
        assertEquals(120, storm(strange, 100, 1).size)
    }

    @Test
    fun whoeverGivesUpTakesNoTurn() = runBlocking {
        var now = start
        val limit = RequestLimit(atOnce = 2, perMinute = 60)
        repeat(2) { limit.pass { now } }
        List(50) { launch { limit.pass { now } } }.forEach { it.cancelAndJoin() }
        assertEquals(2_000, limit.debt(now))
        now += 2_000
        List(2) { async { limit.pass { now } } }.awaitAll()
        assertEquals(1_000, limit.ask(now))
    }

    private fun RequestPause.lasts(now: Long, why: CatalogError, asked: Long = 0): Long {
        begin(now, why, asked)
        assertEquals(why, reason(now))
        return left(now)
    }

    @Test
    fun eachRefusalWaitsTwiceAsLong() {
        val pause = RequestPause { 0.0 }
        var now = start
        val lengths = List(7) {
            pause.lasts(now, CatalogError.RATE_LIMIT).also { length ->
                assertEquals(CatalogError.RATE_LIMIT, pause.reason(now + length - 1))
                now += length
                assertNull(pause.reason(now))
            }
        }
        assertEquals(listOf(30, 60, 120, 240, 480, 900, 900).map { it * 1_000L }, lengths)
        // One answer among several refusals does not start it all over again. Ten quiet minutes do.
        pause.worked(now)
        now += pause.lasts(now, CatalogError.RATE_LIMIT).also { assertEquals(900_000, it) }
        pause.worked(now + 600_000)
        assertEquals(30_000, pause.lasts(now + 600_001, CatalogError.RATE_LIMIT))
    }

    @Test
    fun anotherFailureInBetweenDoesNotStartItAllOverAgain() {
        val pause = RequestPause { 0.0 }
        var now = start
        for (length in listOf(30_000L, 60_000L, 120_000L)) {
            assertEquals(length, pause.lasts(now, CatalogError.RATE_LIMIT))
            now += length
            now += pause.lasts(now, CatalogError.CONNECTION)
            pause.worked(now)
        }
        // The errors of the server do start again after an answer.
        now += pause.lasts(now, CatalogError.SERVICE)
        assertEquals(16_000, pause.lasts(now, CatalogError.SERVICE))
        pause.worked(now + 16_000)
        assertEquals(8_000, pause.lasts(now + 16_000, CatalogError.SERVICE))
    }

    @Test
    fun refusalsThatComeTogetherCountOnce() {
        val pause = RequestPause { 0.0 }
        repeat(3) { pause.begin(start + it, CatalogError.RATE_LIMIT) }
        // An answer that was already on its way changes nothing.
        pause.worked(start + 10)
        assertEquals(CatalogError.RATE_LIMIT, pause.reason(start + 10))
        assertEquals(60_000, pause.lasts(start + 40_000, CatalogError.RATE_LIMIT))
    }

    @Test
    fun whatTmdbAsksForIsTheLeast() {
        assertEquals(120_000, RequestPause { 0.0 }.lasts(start, CatalogError.RATE_LIMIT, asked = 120_000))
        assertEquals(30_000, RequestPause { 0.0 }.lasts(start, CatalogError.RATE_LIMIT, asked = 1_000))
        // The TVs spread out, and none of them comes back early.
        assertEquals(180_000, RequestPause { 1.0 }.lasts(start, CatalogError.RATE_LIMIT, asked = 120_000))
    }

    @Test
    fun theNetworkOfTheHouseDoesNotGrowThePause() {
        val pause = RequestPause { 0.0 }
        var now = start
        repeat(5) { now += pause.lasts(now, CatalogError.CONNECTION) }
        assertEquals(start + 40_000, now)
        assertEquals(30_000, pause.lasts(now, CatalogError.RATE_LIMIT))
        // A shorter pause does not take the place of the one that TMDB asked for.
        pause.begin(now, CatalogError.CONNECTION)
        assertEquals(CatalogError.RATE_LIMIT, pause.reason(now + 29_999))
        assertEquals(60_000, pause.lasts(now + 30_000, CatalogError.RATE_LIMIT))
    }
}

package br.com.cineos.launcher.catalog

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * How many requests one TV may make: [atOnce] after a rest, and then [perMinute]. Whoever comes later waits for a turn
 * instead of failing. The same key serves every TV, so no mistake in a page may turn into a flood of requests.
 */
internal class RequestLimit(private val atOnce: Int, perMinute: Int) {
    private val step = 60_000L / perMinute
    /** When everything that was used is available again. */
    private var due = 0L
    private val line = Mutex()

    /** Whoever leaves the page while waiting takes no turn. */
    suspend fun pass(clock: () -> Long) = line.withLock {
        var wait = ask(clock())
        while (wait > 0) {
            delay(wait)
            wait = ask(clock())
        }
    }

    /** Zero for a request that may go now, and then it counts. Otherwise, how long until there is room for it. */
    @Synchronized
    fun ask(now: Long): Long {
        val next = maxOf(due, now) + step
        val early = next - now - atOnce * step
        if (early > 0) return early
        due = next
        return 0
    }

    /** How long until everything is available again. */
    @Synchronized
    fun debt(now: Long): Long = (due - now).coerceAtLeast(0)

    /** Goes on from the [debt] of the last run, so that opening the CineOS again and again is no way around the limit. */
    @Synchronized
    fun resume(now: Long, debt: Long) {
        if (debt in 1..atOnce * step) due = now + debt
    }
}

/**
 * Stops the requests after TMDB refuses one, for twice as long each time, until one of them works. After a 429, one that
 * works is not enough: the next pause is only short again after [CALM] without another one.
 */
internal class RequestPause(private val chance: () -> Double = Math::random) {
    private var until = 0L
    private var reason: CatalogError? = null
    /** How many times in a row each reason has stopped the requests. */
    private val failures = mutableMapOf<CatalogError, Int>()
    /** Until then, a success does not mean that TMDB has room again. */
    private var calm = 0L

    /** Why nothing may be asked now. Null when it may. */
    @Synchronized
    fun reason(now: Long): CatalogError? = reason.takeIf { now < until }

    @Synchronized
    fun left(now: Long): Long = (until - now).coerceAtLeast(0)

    /**
     * [asked] is how long TMDB itself wants. Requests that fail together count as one. The TVs do not all come back at the
     * same moment, because each one waits up to half as much again.
     */
    @Synchronized
    fun begin(now: Long, why: CatalogError, asked: Long = 0) {
        val (first, most) = LENGTHS[why] ?: return
        val count = (failures[why] ?: 0) + if (now < until && why == reason) 0 else 1
        val length = maxOf((first shl (count - 1).coerceIn(0, 10)).coerceAtMost(most), asked)
        val end = now + (length * (1 + chance() / 2)).toLong()
        if (end <= until) return
        until = end
        reason = why
        failures[why] = count
        if (why == CatalogError.RATE_LIMIT) calm = end + CALM
    }

    /** An answer to something asked before the pause does not end it. */
    @Synchronized
    fun worked(now: Long) {
        if (now >= until) clear(now)
    }

    /** Lets the requests go again. */
    @Synchronized
    fun clear(now: Long) {
        until = 0
        reason = null
        failures.keys.removeAll { it != CatalogError.RATE_LIMIT || now >= calm }
    }

    companion object {
        private const val SECOND = 1_000L
        private const val MINUTE = 60 * SECOND
        /** The longest wait that TMDB can ask for. */
        const val LONGEST = 60 * MINUTE
        private const val CALM = 10 * MINUTE

        /** The first pause and the longest one. */
        private val LENGTHS = mapOf(
            CatalogError.RATE_LIMIT to (30 * SECOND to 15 * MINUTE),
            CatalogError.SERVICE to (8 * SECOND to 5 * MINUTE),
            // The network of the house. TMDB does not even hear about these, and the Wi-Fi may be back at any moment.
            CatalogError.CONNECTION to (8 * SECOND to 8 * SECOND),
            CatalogError.INVALID_TOKEN to (MINUTE to 60 * MINUTE),
            CatalogError.BUILT_IN_REFUSED to (MINUTE to 60 * MINUTE),
        )
    }
}

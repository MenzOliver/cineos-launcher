package br.com.cineos.launcher.apps

import android.content.Context
import br.com.cineos.launcher.R
import br.com.cineos.launcher.ui.CardShape

/** One row of a page, or one tab of Biblioteca. [key] is what is saved, so it must not change. */
internal enum class PagePart(val key: String, val label: Int, val shape: CardShape, val numbered: Boolean = false) {
    CONTINUE("continue", R.string.cinema_continue, CardShape.WIDE),
    MARATHONS("marathons", R.string.cinema_my_marathons, CardShape.WIDE),
    /** The place that used to be of one single title keeps its name, so the order saved by the viewer still counts. */
    PICKS("because", R.string.cinema_recommended, CardShape.WIDE),
    BECAUSE("because", R.string.order_because, CardShape.WIDE),
    TOP("top", R.string.cinema_top_ten, CardShape.POSTER, numbered = true),
    WATCHLIST("watchlist", R.string.personal_want, CardShape.POSTER),
    SERVICES("services", R.string.order_services, CardShape.WIDE),
    SEEN("seen", R.string.cinema_seen_lately, CardShape.POSTER),

    POPULAR("popular", R.string.order_popular, CardShape.WIDE),
    RECENT("recent", R.string.cinema_recent, CardShape.POSTER),
    LISTED("listed", R.string.cinema_from_list, CardShape.POSTER),
    GENRES("genres", R.string.order_genres, CardShape.POSTER),

    WANT("want", R.string.personal_want, CardShape.SHELF),
    ACTIVE("active", R.string.personal_active, CardShape.WIDE),
    WATCHED("watched", R.string.cinema_seen_tab, CardShape.SHELF),
    FAVORITES("favorites", R.string.favorites, CardShape.SHELF),
    DIARY("diary", R.string.library_diary, CardShape.STILL),
    ALL("all", R.string.personal_all, CardShape.SHELF),
}

/** The pages whose parts the viewer can put in another order, each with the order it comes with. */
internal enum class OrderedPage(val label: Int, val parts: List<PagePart>) {
    HOME(R.string.home, listOf(PagePart.CONTINUE, PagePart.MARATHONS, PagePart.PICKS, PagePart.TOP, PagePart.WATCHLIST,
        PagePart.SERVICES, PagePart.SEEN)),
    MOVIES(R.string.catalog_movies, listOf(PagePart.POPULAR, PagePart.TOP, PagePart.RECENT, PagePart.LISTED, PagePart.BECAUSE, PagePart.GENRES)),
    SERIES(R.string.catalog_series, MOVIES.parts),
    LIBRARY(R.string.personal_library, listOf(PagePart.WANT, PagePart.ACTIVE, PagePart.WATCHED, PagePart.FAVORITES, PagePart.DIARY, PagePart.ALL)),
}

/** The order chosen for each page. Parts added by a later version go to the place they come with. */
internal class PageOrder(context: Context) {
    private val settings = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    fun read(page: OrderedPage): List<PagePart> = arrange(page.parts, settings.getString(key(page), null)?.split(',').orEmpty())

    fun write(page: OrderedPage, parts: List<PagePart>) = settings.edit().run {
        if (parts == page.parts) remove(key(page)) else putString(key(page), parts.joinToString(",") { it.key })
        apply()
    }

    private fun key(page: OrderedPage) = "order-${page.name.lowercase(java.util.Locale.ROOT)}"

    companion object {
        fun arrange(parts: List<PagePart>, saved: List<String>): List<PagePart> {
            val order = saved.mapNotNull { key -> parts.firstOrNull { it.key == key } }.distinct().toMutableList()
            if (order.isEmpty()) return parts
            parts.forEachIndexed { index, part -> if (part !in order) order.add(index.coerceAtMost(order.size), part) }
            return order
        }
    }
}

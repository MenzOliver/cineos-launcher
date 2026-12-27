package br.com.cineos.launcher.marathon

import android.content.Context
import br.com.cineos.launcher.catalog.CatalogTitle
import br.com.cineos.launcher.catalog.MediaKey
import br.com.cineos.launcher.catalog.MediaKind
import br.com.cineos.launcher.catalog.objects
import br.com.cineos.launcher.catalog.text
import br.com.cineos.launcher.personal.PersonalStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.LocalDate
import java.util.UUID

internal data class MarathonItem(
    val title: CatalogTitle,
    val season: Int? = null,
    val episode: Int? = null,
    val episodeName: String? = null,
    val done: Boolean = false,
    val date: LocalDate? = if (episode == null) title.releaseDate else null,
    val halfStars: Int? = null,
    val chronology: Int? = null,
) {
    val key: String get() = "${title.key.kind.path}/${title.key.id}/$season/$episode"
}

internal enum class MarathonOrder(val label: Int) {
    MANUAL(br.com.cineos.launcher.R.string.cinema_marathon_manual),
    RELEASE(br.com.cineos.launcher.R.string.cinema_marathon_by_date),
    CHRONOLOGICAL(br.com.cineos.launcher.R.string.marathon_chronological),
}

internal data class Marathon(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String,
    val items: List<MarathonItem> = emptyList(),
    val order: MarathonOrder = MarathonOrder.MANUAL,
    val spoilerFree: Boolean = false,
) {
    val orders: List<MarathonOrder> get() = MarathonOrder.entries.filter {
        it != MarathonOrder.CHRONOLOGICAL || (items.isNotEmpty() && items.all { item -> item.chronology != null })
    }
    val orderedItems: List<MarathonItem> get() = when (order) {
        MarathonOrder.MANUAL -> items
        MarathonOrder.RELEASE -> items.sortedWith(compareBy(nullsLast<LocalDate>()) {
            it.date ?: it.title.year.toIntOrNull()?.takeIf { year -> it.episode == null && year in 1..9999 }
                ?.let { year -> LocalDate.of(year, 1, 1) }
        })
        MarathonOrder.CHRONOLOGICAL -> items.sortedWith(compareBy(nullsLast<Int>()) { it.chronology })
    }
    fun withItems(updated: List<MarathonItem>): Marathon {
        val result = copy(items = updated)
        return if (order in result.orders) result else result.copy(order = MarathonOrder.MANUAL)
    }
    fun withOrder(updated: MarathonOrder) =
        copy(order = updated, items = if (updated == MarathonOrder.MANUAL) orderedItems else items)
    fun completePrevious(key: String): Marathon {
        if (items.none { it.key == key }) return this
        val previous = orderedItems.takeWhile { it.key != key }.mapTo(hashSetOf()) { it.key }
        return copy(items = items.map { if (it.key in previous) it.copy(done = true) else it })
    }
    val completed: Int get() = items.count { it.done }
    val progress: Int get() = if (items.isEmpty()) 0 else completed * 100 / items.size
    val next: MarathonItem? get() = orderedItems.firstOrNull { !it.done }
    fun hides(item: MarathonItem) = spoilerFree && !item.done
    val cover: CatalogTitle? get() {
        val visible = items.filterNot(::hides)
        // A series backdrop can also reveal a pending episode from that same series.
        val protected = items.filter(::hides).mapTo(hashSetOf()) { it.title.key }
        val art = visible.filterNot { it.title.key in protected }
        return art.firstOrNull { it.title.backdrop != null }?.title ?: art.firstOrNull()?.title
    }
}

internal class MarathonStore(context: Context) {
    private val store = PersonalStore.get(context)

    fun all(): List<Marathon> = store.marathons()

    fun create(name: String, description: String): Marathon = create(Marathon(name = name, description = description))

    fun create(created: Marathon): Marathon {
        store.editMarathons { it + created }
        return created
    }

    fun update(id: String, transform: (Marathon) -> Marathon) = store.editMarathons { items ->
        if (items.none { it.id == id }) throw IOException("Marathon is unavailable")
        items.map { if (it.id == id) transform(it) else it }
    }

    fun remove(id: String) = store.editMarathons { items -> items.filterNot { it.id == id } }

    fun completeAndLog(id: String, key: String, date: LocalDate) = store.completeMarathonItem(id, key, date)
}

internal object MarathonJson {
    fun encode(collections: List<Marathon>): JSONArray {
        val json = JSONArray()
        collections.forEach { entry ->
            val titles = JSONArray()
            entry.items.forEach { item ->
                titles.put(JSONObject().put("kind", item.title.key.kind.name).put("id", item.title.key.id)
                    .put("title", item.title.title).put("year", item.title.year).put("poster", item.title.poster)
                    .put("backdrop", item.title.backdrop).put("season", item.season).put("episode", item.episode)
                    .put("episodeName", item.episodeName).put("done", item.done).put("date", item.date?.toString())
                    .put("halfStars", item.halfStars).put("chronology", item.chronology))
            }
            json.put(JSONObject().put("id", entry.id).put("name", entry.name)
                .put("description", entry.description).put("items", titles)
                .put("order", entry.order.name).put("spoilerFree", entry.spoilerFree))
        }
        return json
    }

    fun decode(collections: JSONArray): List<Marathon> = List(collections.length()) { index ->
        val entry = collections.getJSONObject(index)
        val titles = entry.getJSONArray("items")
        val items = List(titles.length()) { position ->
            val item = titles.getJSONObject(position)
            val key = MediaKey(MediaKind.valueOf(item.getString("kind")), item.getInt("id"))
            require(key.id > 0 && item.getString("title").isNotBlank())
            val title = CatalogTitle(key,
                item.getString("title"), item.getString("year"), item.text("poster"), item.text("backdrop"))
            val season = item.optionalNumber("season", 0)
            val episode = item.optionalNumber("episode", 1)
            require((season == null) == (episode == null) && (episode == null || key.kind == MediaKind.SERIES))
            MarathonItem(title, season, episode, item.text("episodeName"), item.getBoolean("done"),
                item.text("date")?.let(LocalDate::parse),
                item.optionalNumber("halfStars", 1)?.also { require(it <= 10) },
                item.optionalNumber("chronology", 0))
        }
        require(items.distinctBy(MarathonItem::key).size == items.size)
        val id = UUID.fromString(entry.getString("id")).toString()
        val name = entry.getString("name")
        val description = entry.getString("description")
        require(name.isNotBlank() && name.length <= 70 && description.length <= 350)
        Marathon(id, name, description, items, MarathonOrder.valueOf(entry.optString("order", "MANUAL")),
            entry.optBoolean("spoilerFree"))
    }.also { require(it.distinctBy(Marathon::id).size == it.size) }

    private fun JSONObject.optionalNumber(name: String, minimum: Int): Int? =
        if (isNull(name)) null else getInt(name).also { require(it >= minimum) }
}

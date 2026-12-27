package br.com.cineos.launcher.catalog

import org.json.JSONObject
import java.time.LocalDate
import kotlin.math.ln

/** One title in the career of someone, with the character when there is one. */
internal data class Credit(val title: CatalogTitle, val role: String?, val weight: Double)

internal data class Person(
    val id: Int, val name: String, val biography: String?, val photo: String?,
    val birthday: LocalDate?, val deathday: LocalDate?, val birthplace: String?,
    /** Known above all for directing. */
    val directs: Boolean,
    val acted: List<Credit>, val directed: List<Credit>,
) {
    val known: List<Credit> get() = (if (directs) directed + acted else acted + directed)
        .distinctBy { it.title.key }.sortedByDescending { it.weight }.take(16)
}

/** Interviews, news and awards shows list everybody who has ever been there. They are not part of a filmography. */
private val APPEARANCES = setOf(10763, 10764, 10767)
private val ONESELF = Regex("^(self|himself|herself|themselves|themself|ele mesmo|ela mesma)\\b", RegexOption.IGNORE_CASE)

internal fun JSONObject.toPerson(id: Int, english: JSONObject?): Person? {
    val name = text("name") ?: return null
    val credits = optJSONObject("combined_credits")
    fun credit(item: JSONObject, role: String?, share: Double): Credit? {
        val title = item.toTitle() ?: return null
        return Credit(title, role, ln(1.0 + item.optInt("vote_count")) * share)
    }
    val acted = credits?.optJSONArray("cast").objects().mapNotNull { item ->
        val role = item.text("character")
        val genres = item.optJSONArray("genre_ids")?.let { ids -> List(ids.length()) { ids.optInt(it) } }.orEmpty()
        if (genres.any { it in APPEARANCES } || role != null && ONESELF.containsMatchIn(role)) return@mapNotNull null
        // A guest in one episode of a famous series is not what someone is known for.
        val lead = if (item.optInt("order", 0) <= 4) 1.0 else .7
        credit(item, role, if (item.optString("media_type") == "tv" && item.optInt("episode_count", 1) < 4) lead * .4 else lead)
    }
    val directed = credits?.optJSONArray("crew").objects().filter { it.text("job") == "Director" }.mapNotNull { credit(it, null, 1.0) }
    fun List<Credit>.ordered() = groupBy { it.title.key }.values.map { same -> same.maxBy { it.weight } }
        .sortedByDescending { it.title.releaseDate ?: LocalDate.MIN }
    return Person(id, name, text("biography") ?: english?.text("biography"), text("profile_path"), date("birthday"), date("deathday"),
        text("place_of_birth"), text("known_for_department") == "Directing", acted.ordered(), directed.ordered())
}

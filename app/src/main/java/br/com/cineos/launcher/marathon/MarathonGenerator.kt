package br.com.cineos.launcher.marathon

import br.com.cineos.launcher.Language
import br.com.cineos.launcher.Locality
import br.com.cineos.launcher.catalog.CatalogTitle
import br.com.cineos.launcher.catalog.MediaKey
import br.com.cineos.launcher.catalog.MediaKind
import br.com.cineos.launcher.personal.PersonalSnapshot
import br.com.cineos.launcher.personal.ViewingStatus
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.time.LocalDate

internal object MarathonGenerator {
    data class Preset(val name: String, val chronological: Boolean, val titles: List<CatalogTitle>) {
        fun draft() = Marathon(
            name = name,
            description = "",
            items = titles.mapIndexed { index, title ->
                MarathonItem(title, chronology = index.takeIf { chronological })
            },
            order = if (chronological) MarathonOrder.CHRONOLOGICAL else MarathonOrder.RELEASE,
            spoilerFree = true,
        )
    }

    /** Named in the language of the CineOS. */
    val presets: List<Preset> get() = listOf(
        Preset("Star Wars", true, listOf(
            movie(1893, "1999", "Star Wars: Episódio I — A Ameaça Fantasma", "Star Wars: Episode I — The Phantom Menace"),
            movie(1894, "2002", "Star Wars: Episódio II — Ataque dos Clones", "Star Wars: Episode II — Attack of the Clones"),
            series(4194, "2008", "Star Wars: The Clone Wars"),
            movie(1895, "2005", "Star Wars: Episódio III — A Vingança dos Sith", "Star Wars: Episode III — Revenge of the Sith"),
            movie(348350, "2018", "Han Solo: Uma História Star Wars", "Solo: A Star Wars Story"),
            series(83867, "2022", "Andor"),
            movie(330459, "2016", "Rogue One: Uma História Star Wars", "Rogue One: A Star Wars Story"),
            movie(11, "1977", "Star Wars: Episódio IV — Uma Nova Esperança", "Star Wars: Episode IV — A New Hope"),
            movie(1891, "1980", "Star Wars: Episódio V — O Império Contra-Ataca", "Star Wars: Episode V — The Empire Strikes Back"),
            movie(1892, "1983", "Star Wars: Episódio VI — O Retorno de Jedi", "Star Wars: Episode VI — Return of the Jedi"),
            movie(140607, "2015", "Star Wars: O Despertar da Força", "Star Wars: The Force Awakens"),
            movie(181808, "2017", "Star Wars: Os Últimos Jedi", "Star Wars: The Last Jedi"),
            movie(181812, "2019", "Star Wars: A Ascensão Skywalker", "Star Wars: The Rise of Skywalker"),
        )),
        Preset(say("Terra-média", "Middle-earth"), false, listOf(
            movie(120, "2001", "O Senhor dos Anéis: A Sociedade do Anel", "The Lord of the Rings: The Fellowship of the Ring"),
            movie(121, "2002", "O Senhor dos Anéis: As Duas Torres", "The Lord of the Rings: The Two Towers"),
            movie(122, "2003", "O Senhor dos Anéis: O Retorno do Rei", "The Lord of the Rings: The Return of the King"),
            movie(49051, "2012", "O Hobbit: Uma Jornada Inesperada", "The Hobbit: An Unexpected Journey"),
            movie(57158, "2013", "O Hobbit: A Desolação de Smaug", "The Hobbit: The Desolation of Smaug"),
            movie(122917, "2014", "O Hobbit: A Batalha dos Cinco Exércitos", "The Hobbit: The Battle of the Five Armies"),
            series(84773, "2022", "O Senhor dos Anéis: Os Anéis de Poder", "The Lord of the Rings: The Rings of Power"),
        )),
    )

    private fun say(portuguese: String, english: String) = if (Locality.language == Language.ENGLISH) english else portuguese

    private fun movie(id: Int, year: String, portuguese: String, english: String) =
        CatalogTitle(MediaKey(MediaKind.MOVIE, id), say(portuguese, english), year, null)

    private fun series(id: Int, year: String, portuguese: String, english: String = portuguese) =
        CatalogTitle(MediaKey(MediaKind.SERIES, id), say(portuguese, english), year, null)

    fun matchHistory(draft: Marathon, history: PersonalSnapshot): Marathon {
        val records = history.records.associateBy { it.key }
        val sessions = history.sessions.groupBy { it.key }
        return draft.copy(items = draft.items.map { item ->
            val record = records[item.title.key]
            val viewed = sessions[item.title.key].orEmpty().any { session ->
                session.episode?.season == item.season && session.episode?.episode == item.episode
            }
            val wholeTitle = item.episode == null
            item.copy(
                title = item.title.copy(
                    poster = item.title.poster ?: record?.title?.poster,
                    backdrop = item.title.backdrop ?: record?.title?.backdrop,
                ),
                done = viewed || (wholeTitle && record?.status == ViewingStatus.WATCHED),
                halfStars = record?.halfStars?.takeIf { wholeTitle },
            )
        })
    }

    fun read(input: InputStream): Marathon {
        val bytes = ByteArray(256 * 1024 + 1)
        var read = 0
        while (read < bytes.size) {
            val count = input.read(bytes, read, bytes.size - read)
            if (count == -1) break
            if (count == 0) throw IOException("Empty read")
            read += count
        }
        require(read < bytes.size)
        val root = JSONObject(String(bytes, 0, read, Charsets.UTF_8).removePrefix("\uFEFF"))
        require(root.getString("format") == "cineos-marathon" && root.requiredInt("version", 1) == 1)
        val name = root.getString("name").trim()
        val description = root.optString("description").trim()
        require(name.isNotEmpty() && name.length <= 70 && description.length <= 350)
        val order = when (root.optString("order", "manual")) {
            "manual" -> MarathonOrder.MANUAL
            "release" -> MarathonOrder.RELEASE
            else -> throw IllegalArgumentException("Unknown marathon order")
        }
        val items = root.getJSONArray("items")
        require(items.length() in 1..60)
        val entries = List(items.length()) { index ->
            val item = items.getJSONObject(index)
            val kind = MediaKind.entries.firstOrNull { it.path == item.getString("kind") }
                ?: throw IllegalArgumentException("Unknown media kind")
            val key = MediaKey(kind, item.requiredInt("tmdbId", 1))
            val title = item.getString("title").trim()
            val date = item.optString("date").takeIf { it.isNotEmpty() }?.let(LocalDate::parse)
            val year = item.optString("year", date?.year?.toString().orEmpty())
            val season = if (item.isNull("season")) null else item.requiredInt("season", 0)
            val episode = if (item.isNull("episode")) null else item.requiredInt("episode", 1)
            require(title.isNotEmpty() && title.length <= 250)
            require(year.isEmpty() || (year.length == 4 && year.toIntOrNull() in 1..9999))
            require((season == null) == (episode == null) && (episode == null || kind == MediaKind.SERIES))
            MarathonItem(CatalogTitle(key, title, year, null), season, episode, date = date)
        }
        require(entries.distinctBy(MarathonItem::key).size == entries.size)
        return Marathon(name = name, description = description, items = entries, order = order, spoilerFree = true)
    }

    private fun JSONObject.requiredInt(name: String, minimum: Int): Int =
        get(name).toString().toInt().also { require(it >= minimum) }
}

package br.com.cineos.launcher.streaming

import android.content.Context
import android.net.Uri
import android.util.JsonReader
import android.util.JsonToken
import br.com.cineos.launcher.Locality
import br.com.cineos.launcher.catalog.CatalogCache
import br.com.cineos.launcher.catalog.MediaKey
import br.com.cineos.launcher.catalog.SecureTokenStore
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URL
import java.time.YearMonth
import javax.net.ssl.HttpsURLConnection

/**
 * The address of a title inside each service, asked to Streaming Availability with the key of the viewer. The free plan
 * has 1,000 requests a month, so answers are kept for weeks and the count stops before the limit.
 */
internal class StreamingLinks private constructor(context: Context) {
    private val key = SecureTokenStore(context, "cineos-streaming-key", "key", "cineos_streaming_key")
    private val usage = context.getSharedPreferences("cineos-streaming-usage", Context.MODE_PRIVATE)
    private val answers = CatalogCache(File(context.filesDir, "streaming-links"), 4L * 1024 * 1024, 1024 * 1024)
    private val gate = Mutex()
    @Volatile private var blockedUntil = 0L
    /** The last title, so the choice of a service reuses what was brought when the options opened. */
    @Volatile private var latest: Pair<String, JSONObject>? = null

    enum class Check { OK, REFUSED, UNAVAILABLE }

    val configured: Boolean get() = usage.getBoolean(READY, false)
    val used: Int get() = if (usage.getString(MONTH, null) == YearMonth.now().toString()) usage.getInt(COUNT, 0) else 0

    /** Tries the key before keeping it. The Godfather is only a title that everybody has. */
    suspend fun connect(value: String): Check = withContext(Dispatchers.IO) {
        gate.withLock {
            try {
                request("movie/238", value, "us") { }
                if (!key.write(value)) return@withLock Check.UNAVAILABLE
                blockedUntil = 0
                usage.edit().putBoolean(READY, true).apply()
                Check.OK
            } catch (error: Refused) {
                if (error.status == 401 || error.status == 403) Check.REFUSED else Check.UNAVAILABLE
            } catch (_: IOException) {
                Check.UNAVAILABLE
            }
        }
    }

    fun disconnect() {
        key.write(null)
        usage.edit().putBoolean(READY, false).apply()
    }

    /** Brings the links of a title ahead of the choice of a service. */
    suspend fun prepare(title: MediaKey) {
        if (configured) links(title)
    }

    /** The page of the episode when it is known, or else the one of the series. */
    suspend fun find(target: StreamingTarget, service: StreamingService): Uri? {
        val id = service.linkId ?: return null
        val all = links(target.title.key) ?: return null
        val episode = if (target.season == null || target.episode == null) null else all.text("$id/${target.season}/${target.episode}")
        return (episode ?: all.text(id))?.let(service::officialLink)
    }

    private fun JSONObject.text(name: String) = if (isNull(name)) null else getString(name)

    private suspend fun links(title: MediaKey): JSONObject? = withContext(Dispatchers.IO) {
        val path = "${title.kind.path}/${title.id}"
        // Each country has its own links.
        val country = Locality.country.lowercase(Locale.ROOT)
        val place = "$country/$path"
        fun kept() = answers.read(place)?.let { entry ->
            try { entry.age to JSONObject(entry.bytes.decodeToString()) } catch (_: JSONException) { null }
        }
        latest?.takeIf { it.first == place }?.let { return@withContext it.second }
        kept()?.takeIf { (age) -> age < FRESH }?.let { return@withContext it.second }
        gate.withLock {
            latest?.takeIf { it.first == place }?.let { return@withLock it.second }
            val stale = kept()
            if (stale != null && stale.first < FRESH) return@withLock stale.second
            val value = if (configured && used < LIMIT && System.currentTimeMillis() >= blockedUntil) key.read() else null
            if (value == null) return@withLock stale?.second
            try {
                val found = JSONObject()
                request(path, value, country) { reader -> readShow(reader, country, found) }
                answers.write(place, found.toString().encodeToByteArray())
                latest = place to found
                found
            } catch (error: Refused) {
                // A title that the service does not know is an answer too.
                if (error.status == 404) JSONObject().also { answers.write(place, it.toString().encodeToByteArray()) }
                else {
                    blockedUntil = System.currentTimeMillis() + if (error.status == 429) 6 * HOUR else HOUR / 6
                    stale?.second
                }
            } catch (_: IOException) {
                blockedUntil = System.currentTimeMillis() + HOUR / 60
                stale?.second
            } catch (_: IllegalStateException) {
                stale?.second
            }
        }
    }

    private fun request(path: String, value: String, country: String, read: (JsonReader) -> Unit) {
        val month = YearMonth.now().toString()
        usage.edit().putInt(COUNT, used + 1).putString(MONTH, month).apply()
        val connection = URL("$BASE/shows/$path?country=$country&series_granularity=episode").openConnection() as HttpsURLConnection
        try {
            connection.connectTimeout = 3_000
            connection.readTimeout = 5_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("X-API-Key", value)
            connection.setRequestProperty("Accept", "application/json")
            if (connection.responseCode != 200) throw Refused(connection.responseCode)
            connection.inputStream.bufferedReader().use { read(JsonReader(it)) }
        } finally {
            connection.disconnect()
        }
    }

    /** Long series bring megabytes of subtitles and qualities. Only the links are read. */
    private fun readShow(reader: JsonReader, country: String, found: JSONObject) = reader.eachField { name ->
        when (name) {
            "streamingOptions" -> readOptions(reader, "", country, found)
            "seasons" -> {
                var position = 0
                reader.eachItem {
                    position++
                    readSeason(reader, position, country, found)
                }
            }
            else -> reader.skipValue()
        }
    }

    /** Seasons come without a number. Their title carries it, and their place is the second guess. */
    private fun readSeason(reader: JsonReader, position: Int, country: String, found: JSONObject) {
        var number = position
        reader.eachField { name ->
            when (name) {
                "title" -> if (reader.peek() == JsonToken.STRING) SEASON.find(reader.nextString())?.let { number = it.groupValues[1].toInt() } else reader.skipValue()
                "episodes" -> {
                    var episode = 0
                    reader.eachItem {
                        episode++
                        val place = "/$number/$episode"
                        reader.eachField { field -> if (field == "streamingOptions") readOptions(reader, place, country, found) else reader.skipValue() }
                    }
                }
                else -> reader.skipValue()
            }
        }
    }

    private fun readOptions(reader: JsonReader, place: String, country: String, found: JSONObject) = reader.eachField { where ->
        if (where != country) return@eachField reader.skipValue()
        reader.eachItem {
            var service: String? = null
            var type: String? = null
            var link: String? = null
            reader.eachField { name ->
                when (name) {
                    "service" -> reader.eachField { field -> if (field == "id") service = reader.nextString() else reader.skipValue() }
                    "type" -> type = reader.nextString()
                    "link" -> link = reader.nextString()
                    else -> reader.skipValue()
                }
            }
            val slot = service + place
            // The one of the subscription comes first. A shop only counts when there is nothing else.
            if (service in KNOWN && link != null && type != "addon" && (found.isNull(slot) || type == "subscription")) found.put(slot, link)
        }
    }

    private inline fun JsonReader.eachField(use: (String) -> Unit) {
        if (peek() != JsonToken.BEGIN_OBJECT) return skipValue()
        beginObject()
        while (hasNext()) use(nextName())
        endObject()
    }

    private inline fun JsonReader.eachItem(use: () -> Unit) {
        if (peek() != JsonToken.BEGIN_ARRAY) return skipValue()
        beginArray()
        while (hasNext()) use()
        endArray()
    }

    private class Refused(val status: Int) : IOException()

    companion object {
        private const val BASE = "https://api.movieofthenight.com/v4"
        private const val READY = "ready"
        private const val MONTH = "month"
        private const val COUNT = "count"
        private const val HOUR = 60 * 60_000L
        private const val FRESH = 21 * 24 * HOUR
        /** A little under the 1,000 of the free plan. */
        const val LIMIT = 950
        private val KNOWN = StreamingService.entries.mapNotNull { it.linkId }.toSet()
        private val SEASON = Regex("(\\d+)\\s*$")
        @Volatile private var instance: StreamingLinks? = null

        fun get(context: Context): StreamingLinks = instance ?: synchronized(this) {
            instance ?: StreamingLinks(context.applicationContext).also { instance = it }
        }
    }
}

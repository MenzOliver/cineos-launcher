package br.com.cineos.launcher.catalog

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.net.Uri
import android.os.Process
import android.os.SystemClock
import android.util.LruCache
import br.com.cineos.launcher.BuildConfig
import br.com.cineos.launcher.Language
import br.com.cineos.launcher.Locality
import br.com.cineos.launcher.R
import br.com.cineos.launcher.ui.SceneArt
import br.com.cineos.launcher.ui.SceneLab
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URL
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection
import kotlin.math.roundToInt
import kotlin.coroutines.coroutineContext

internal class TmdbRepository private constructor(private val context: Context) {
    private val tokenStore by lazy { TmdbTokenStore(context) }
    // What the pages keep for themselves, such as the suggestions, starts from an answer that may already have two months.
    private val metadata = CatalogCache(File(context.cacheDir, "tmdb_metadata"), 16L * MIB, MIB, maxAge = 2 * MONTH, packed = true)
    private val images = CatalogCache(File(context.cacheDir, "tmdb_images"), 96L * MIB, 2 * MIB)
    private val memory by lazy { context.getSharedPreferences("cineos-tmdb-requests", Context.MODE_PRIVATE) }
    /** Never more than 180 requests in the same minute, and 60 a minute when it goes on. TMDB stops around 40 a second. */
    private val limit by lazy {
        RequestLimit(atOnce = 120, perMinute = 60).also { it.resume(now(), memory.getLong(SPENT, 0) - System.currentTimeMillis()) }
    }
    private val pause by lazy {
        RequestPause().also {
            val left = memory.getLong(PAUSED, 0) - System.currentTimeMillis()
            if (left in 1..2 * RequestPause.LONGEST) it.begin(now(), CatalogError.RATE_LIMIT, left)
        }
    }
    /** The pictures come from another server, and without any token. */
    private val imageLimit = RequestLimit(atOnce = 300, perMinute = 300)
    private val imagePause = RequestPause()
    private val requestLock = Mutex()
    private val accountLock = Mutex()
    private val configLock = Mutex()
    // Decoding gives way to the threads that draw, so pictures arriving never hold back the movement.
    private val artworkIO = Executors.newFixedThreadPool(2) { work ->
        Thread({
            Process.setThreadPriority(4)
            work.run()
        }, "cineos-art")
    }.asCoroutineDispatcher()
    private val bitmaps = BitmapCache(8 * MIB)
    // One 1280 x 720 still takes 3.5 MiB. Two let the viewer go back and forth without a new decode.
    private val scenes = object : LruCache<String, SceneArt>(8 * MIB) {
        override fun sizeOf(key: String, value: SceneArt): Int = value.bytes
    }
    private val shots = LruCache<MediaKey, List<String>>(16)
    private val surface = context.getColor(R.color.cinema_surface)
    private val ink = context.getColor(R.color.cinema_on_surface)
    private val network = Semaphore(3)
    /** Only the official APK brings one. A test may put another in its place. */
    @Volatile var builtIn: TmdbKey? = TmdbKey.builtIn(TmdbKey.join(BuildConfig.CATALOG_PARTS, BuildConfig.CATALOG_MASKS))
    /** Since the last answer to [builtIn]. The CineOS then goes back to asking for the token of the viewer. */
    @Volatile private var refused = false
    /** The catalog works by itself, without anyone entering a token. */
    val ready: Boolean get() = builtIn != null && !refused
    /** Why someone has to enter a token, when it is not [ready]. */
    val request: Int get() = if (builtIn == null) R.string.guide_catalog_text else R.string.tmdb_built_in_refused
    private var ownToken: String? = null
    private var tokenLoaded = false
    @Volatile private var imageConfig: JSONObject? = null

    suspend fun updateToken(value: String?, commitGuard: ((() -> Boolean) -> Boolean)? = null): CatalogError? = withContext(Dispatchers.IO) {
        requestLock.withLock {
            if (value != null) {
                if (!isTokenFormatValid(value)) return@withLock CatalogError.INVALID_TOKEN
                if (pause.reason(now()) == CatalogError.RATE_LIMIT) return@withLock CatalogError.RATE_LIMIT
                pass()
                try {
                    val url = apiUrl("configuration", mapOf("language" to Locality.language.tag))
                    val bytes = download(url, MIB, value)
                    if (parseJson(bytes) == null) return@withLock CatalogError.SERVICE
                    metadata.write(url, bytes)
                } catch (error: RequestFailure) {
                    if (error.pauses) stop(error.reason, error.asked)
                    return@withLock error.reason
                } catch (_: IOException) {
                    stop(CatalogError.CONNECTION)
                    return@withLock CatalogError.CONNECTION
                }
            }
            coroutineContext.ensureActive()
            val persist = {
                if (!tokenStore.write(value)) false else {
                    ownToken = value
                    tokenLoaded = true
                    // Another token is no reason to break the silence that TMDB asked for.
                    if (pause.reason(now()) != CatalogError.RATE_LIMIT) pause.clear(now())
                    imageConfig = null
                    // Whoever takes the token away later starts again from the examples.
                    if (value != null) Examples.hide(context, false)
                    true
                }
            }
            if (!(commitGuard?.invoke(persist) ?: persist())) CatalogError.SECURE_STORAGE else null
        }
    }

    /** There is a token to ask with. Only a request can tell whether TMDB still takes the one of the viewer. */
    suspend fun configured(): Boolean = withContext(Dispatchers.IO) { requestLock.withLock { loadKey()?.own == true || ready } }

    /** Someone entered a token on this TV, and it is the one in use. */
    val hasOwnToken: Boolean get() = tokenStore.kept

    /** What fills the pages while there is no token to ask with. Empty from then on, or when the viewer does not want them. */
    suspend fun examples(kind: MediaKind? = null): List<CatalogTitle> =
        if (configured() || Examples.hidden(context)) emptyList() else Examples.titles(context, kind)

    suspend fun page(kind: MediaKind?, query: String, page: Int, genre: Int? = null, recent: Boolean = false): CatalogResult<CatalogPage> {
        val path = if (query.isBlank()) "discover/${requireNotNull(kind).path}" else "search/multi"
        val params = mutableMapOf("page" to page.toString(), "include_adult" to "false")
        if (query.isBlank()) {
            params["sort_by"] = "popularity.desc"
            if (kind == MediaKind.MOVIE) params["region"] = Locality.country
            if (genre != null) params["with_genres"] = genre.toString()
            if (recent) {
                val today = java.time.LocalDate.now()
                val field = if (kind == MediaKind.MOVIE) "primary_release_date" else "first_air_date"
                params["$field.gte"] = today.minusMonths(3).toString()
                params["$field.lte"] = today.toString()
                if (kind == MediaKind.MOVIE) params["with_release_type"] = "2|3|4"
            }
        } else params["query"] = query
        return json(path, params).map { body ->
            CatalogPage(body.optJSONArray("results").objects().mapNotNull { it.toTitle(kind) }.distinctBy { it.key },
                body.optInt("total_pages", 1).coerceIn(1, 500))
        }
    }

    suspend fun details(key: MediaKey, localizedOnly: Boolean = false): CatalogResult<TitleDetails> {
        if (key.isExample) return CatalogResult(Examples.details(context, key))
        val path = "${key.kind.path}/${key.id}"
        val localized = json(path, detailParams(key.kind), settled = ::settled)
        val primary = localized.value ?: return CatalogResult(null, localized.error)
        val english = if (!localizedOnly && primary.text("overview") == null) inEnglish(path, WEEK) else null
        val title = primary.toTitle(key.kind) ?: english?.toTitle(key.kind) ?: return CatalogResult(null, CatalogError.SERVICE)
        val collection = primary.optJSONObject("belongs_to_collection")?.let {
            val name = it.text("name") ?: return@let null
            it.optInt("id").takeIf { id -> id > 0 }?.let { id -> CollectionRef(id, name) }
        }
        return CatalogResult(TitleDetails(
            title = title,
            overview = primary.text("overview") ?: english?.text("overview"),
            backdrop = primary.text("backdrop_path") ?: english?.text("backdrop_path"),
            genres = primary.optJSONArray("genres").objects().mapNotNull { it.text("name") },
            cast = primary.optJSONObject("credits")?.optJSONArray("cast").objects().mapNotNull {
                it.text("name")?.let { name -> CastMember(it.optInt("id"), name, it.text("character"), it.text("profile_path")) }
            }.take(12),
            minutes = (if (key.kind == MediaKind.MOVIE) primary.optInt("runtime")
                // Most series no longer say how long an episode is, but the last one shown does.
                else primary.optJSONArray("episode_run_time")?.optInt(0)?.takeIf { it > 0 }
                    ?: primary.optJSONObject("last_episode_to_air")?.optInt("runtime") ?: 0).takeIf { it > 0 },
            seasons = primary.optJSONArray("seasons").objects().mapNotNull {
                val number = it.optInt("season_number", -1)
                if (number < 0) null else Season(number, it.text("name"), it.optInt("episode_count"))
            },
            collection = collection,
            directors = primary.optJSONObject("credits")?.optJSONArray("crew").objects()
                .filter { it.text("job") == "Director" }.mapNotNull { it.text("name") }.distinct().take(8),
            ageRating = ageRating(key.kind, primary),
            directorIds = primary.optJSONObject("credits")?.optJSONArray("crew").objects().filter { it.text("job") == "Director" && it.optInt("id") > 0 }
                .mapNotNull { item -> item.text("name")?.let { it to item.optInt("id") } }.toMap(),
            ended = primary.text("status") in ENDINGS,
        ), localized.error)
    }

    private fun detailParams(kind: MediaKind) = mapOf(
        "append_to_response" to if (kind == MediaKind.MOVIE) "credits,release_dates" else "credits,content_ratings")

    private fun ageRating(kind: MediaKind, body: JSONObject): String? {
        val local = body.optJSONObject(if (kind == MediaKind.MOVIE) "release_dates" else "content_ratings")
            ?.optJSONArray("results").objects().firstOrNull { it.text("iso_3166_1") == Locality.country } ?: return null
        val label = if (kind == MediaKind.SERIES) local.text("rating")
            else local.optJSONArray("release_dates").objects().firstNotNullOfOrNull { it.text("certification") }
        if (Locality.country != "BR") return label?.trim()?.takeIf { it.length in 1..7 }
        // Self-rated titles carry an A before the number, such as A14.
        return label?.uppercase()?.removePrefix("A")?.trim()?.takeIf { it in AGE_RATINGS }
    }

    suspend fun episodes(key: MediaKey, season: Int): CatalogResult<List<Episode>> {
        val path = "tv/${key.id}/season/$season"
        val result = json(path, settled = ::settledSeason)
        val localized = result.value ?: return CatalogResult(null, result.error)
        val episodes = localized.optJSONArray("episodes").objects()
        val fallback = if (episodes.any { it.text("name") == null || it.text("overview") == null }) {
            inEnglish(path, settled = ::settledSeason)?.optJSONArray("episodes").objects().associateBy { it.optInt("episode_number") }
        } else emptyMap()
        return CatalogResult(episodes.mapNotNull {
            val number = it.optInt("episode_number")
            if (number <= 0) return@mapNotNull null
            val english = fallback[number]
            Episode(number, it.text("name") ?: english?.text("name"), it.text("overview") ?: english?.text("overview"),
                it.optInt("runtime").takeIf { minutes -> minutes > 0 }, it.date("air_date") ?: english?.date("air_date"),
                it.text("still_path"))
        }, result.error)
    }

    suspend fun collection(id: Int): CatalogResult<List<CatalogTitle>> = json("collection/$id", maxAge = WEEK).map { body ->
        body.optJSONArray("parts").objects().mapNotNull { it.toTitle(MediaKind.MOVIE) }
    }

    suspend fun searchCollections(query: String): CatalogResult<List<CollectionRef>> =
        json("search/collection", mapOf("query" to query, "page" to "1"), WEEK).map { body ->
            body.optJSONArray("results").objects().mapNotNull { item ->
                val id = item.optInt("id")
                item.text("name")?.takeIf { id > 0 }?.let { CollectionRef(id, it, item.text("backdrop_path")) }
            }.take(15)
        }

    suspend fun recommendationPool(filters: Map<String, String>): List<CatalogTitle> =
        json("discover/movie", filters + mapOf("region" to Locality.country, "include_adult" to "false",
            "sort_by" to "popularity.desc"), WEEK).value?.optJSONArray("results").objects()
            .mapNotNull { it.toTitle(MediaKind.MOVIE) }

    suspend fun recommendations(key: MediaKey): CatalogResult<List<CatalogTitle>> =
        json("${key.kind.path}/${key.id}/recommendations", mapOf("page" to "1"), WEEK).map { body ->
            body.optJSONArray("results").objects().mapNotNull { it.toTitle(key.kind) }.distinctBy { it.key }
        }

    /** What came out in the last year and a half in one genre, the most watched first. */
    suspend fun lately(kind: MediaKind, genre: Int, today: java.time.LocalDate): List<CatalogTitle> {
        val field = if (kind == MediaKind.MOVIE) "primary_release_date" else "first_air_date"
        return json("discover/${kind.path}", mapOf("include_adult" to "false", "sort_by" to "popularity.desc", "with_genres" to genre.toString(),
            "vote_count.gte" to "50", "$field.gte" to today.minusMonths(18).withDayOfMonth(1).toString(), "$field.lte" to today.toString()), DAY)
            .value?.optJSONArray("results").objects().mapNotNull { it.toTitle(kind) }
    }

    /** Someone of the cast or the crew, with everything they took part in. */
    suspend fun person(id: Int): CatalogResult<Person> {
        val localized = json("person/$id", mapOf("append_to_response" to "combined_credits"), WEEK)
        val body = localized.value ?: return CatalogResult(null, localized.error)
        val english = if (body.text("biography") == null) inEnglish("person/$id", WEEK) else null
        val person = body.toPerson(id, english)
        return CatalogResult(person, if (person == null) CatalogError.SERVICE else localized.error)
    }

    /** Titles of these services that last between [least] and [most] minutes. Short times are for episodes. */
    suspend fun fitting(providers: Set<Int>, least: Int, most: Int): List<CatalogTitle> {
        suspend fun of(kind: MediaKind) = json("discover/${kind.path}", mapOf("include_adult" to "false", "sort_by" to "popularity.desc",
            "watch_region" to Locality.country, "with_watch_monetization_types" to "flatrate|free|ads", "with_watch_providers" to providers.sorted().joinToString("|"),
            "with_runtime.gte" to least.toString(), "with_runtime.lte" to most.toString(), "vote_count.gte" to "50"), WEEK)
            .value?.optJSONArray("results").objects().mapNotNull { it.toTitle(kind) }
        return if (most > 60) of(MediaKind.MOVIE) else of(MediaKind.SERIES)
    }

    suspend fun trending(): List<CatalogTitle> =
        json("trending/all/week").value?.optJSONArray("results").objects()
            .mapNotNull { it.toTitle() }.distinctBy { it.key }

    suspend fun trending(kind: MediaKind): List<CatalogTitle> =
        json("trending/${kind.path}/week").value?.optJSONArray("results").objects()
            .mapNotNull { it.toTitle(kind) }.distinctBy { it.key }

    suspend fun acclaimed(kind: MediaKind, genre: Int, page: Int): CatalogResult<CatalogPage> =
        json("discover/${kind.path}", mapOf("page" to page.toString(), "include_adult" to "false", "sort_by" to "vote_average.desc",
            "vote_count.gte" to "1500", "with_genres" to genre.toString()), WEEK).map { body ->
            CatalogPage(body.optJSONArray("results").objects().mapNotNull { it.toTitle(kind) }.distinctBy { it.key },
                body.optInt("total_pages", 1).coerceIn(1, 500))
        }

    /** Popular titles included in the subscription of a streaming service in the country of the viewer. */
    suspend fun onService(kind: MediaKind, providers: Set<Int>, page: Int = 1): CatalogResult<CatalogPage> =
        json("discover/${kind.path}", mapOf("page" to page.toString(), "include_adult" to "false", "sort_by" to "popularity.desc",
            "watch_region" to Locality.country, "with_watch_monetization_types" to "flatrate|free|ads",
            "with_watch_providers" to providers.sorted().joinToString("|")), DAY).map { body ->
            CatalogPage(body.optJSONArray("results").objects().mapNotNull { it.toTitle(kind) }.distinctBy { it.key },
                body.optInt("total_pages", 1).coerceIn(1, 500))
        }

    /** The lettering of the title, in the language of the CineOS when there is one. */
    suspend fun titleLogo(key: MediaKey): Bitmap? {
        if (key.isExample) return artwork(Examples.lettering(key), ArtSize.TITLE)
        val own = Locality.locale.language
        val images = json("${key.kind.path}/${key.id}/images", mapOf("include_image_language" to listOf(own, "en").distinct().joinToString(",")), MONTH).value
        val path = images?.optJSONArray("logos").objects().filter { it.text("file_path")?.endsWith(".svg") == false }
            .sortedWith(compareBy({ it.text("iso_639_1") != own }, { -it.optDouble("vote_average", 0.0) }))
            .firstOrNull { it.optDouble("aspect_ratio", 0.0) > 1.0 }?.text("file_path")
        return artwork(path, ArtSize.TITLE)?.let { withContext(artworkIO) { readable(it) } }
    }

    /** Lettering drawn for light posters is repainted in cream, or left out when its colours are part of it. */
    private fun readable(logo: Bitmap): Bitmap? {
        var light = 0L
        var tint = 0L
        var count = 0
        for (y in 0 until logo.height step 4) for (x in 0 until logo.width step 4) {
            val color = logo.getPixel(x, y)
            if (Color.alpha(color) < 128) continue
            val (r, g, b) = Triple(Color.red(color), Color.green(color), Color.blue(color))
            light += (r * 77 + g * 151 + b * 28) shr 8
            tint += maxOf(r, g, b) - minOf(r, g, b)
            count++
        }
        if (count == 0) return null
        if (light / count >= 62) return logo
        if (tint / count > 40) return null
        return Bitmap.createBitmap(logo.width, logo.height, Bitmap.Config.ARGB_8888).also {
            Canvas(it).drawBitmap(logo, 0f, 0f, Paint().apply { colorFilter = PorterDuffColorFilter(ink, PorterDuff.Mode.SRC_IN) })
        }
    }

    suspend fun genres(kind: MediaKind): List<CatalogGenre> =
        json("genre/${kind.path}/list", maxAge = MONTH).value?.optJSONArray("genres").objects()
            .mapNotNull { item -> item.text("name")?.let { CatalogGenre(item.optInt("id"), it) } }
            .filter { it.id > 0 }

    suspend fun providers(key: MediaKey): WatchProviders? {
        val region = json("${key.kind.path}/${key.id}/watch/providers", maxAge = DAY)
            .value?.optJSONObject("results")?.optJSONObject(Locality.country) ?: return null
        val groups = listOf("flatrate", "free", "ads", "rent", "buy").associateWith { type ->
            region.optJSONArray(type).objects().mapNotNull { provider ->
                val id = provider.optInt("provider_id")
                val name = provider.text("provider_name")
                if (id > 0 && name != null) WatchProvider(id, name, provider.text("logo_path")) else null
            }.distinctBy(WatchProvider::id)
        }.filterValues { it.isNotEmpty() }
        return WatchProviders(groups, region.text("link"))
    }

    suspend fun imdbId(key: MediaKey): String? =
        json("${key.kind.path}/${key.id}/external_ids", maxAge = MONTH).value?.text("imdb_id")

    suspend fun cachedBackdrop(key: MediaKey): String? = withContext(Dispatchers.IO) {
        metadata.read(apiUrl("${key.kind.path}/${key.id}", detailParams(key.kind) + ("language" to Locality.language.tag)))
            ?.let { parseJson(it.bytes)?.text("backdrop_path") }
    }

    /** The still and the glass made from it, ready to be drawn behind a page. */
    suspend fun scene(path: String?): SceneArt? {
        if (path == null || !IMAGE_PATH.matches(path)) return null
        scenes.get(path)?.let { return it }
        return withContext(artworkIO) {
            scenes.get(path) ?: load(path, ArtSize.HERO, editable = true)?.let { still ->
                val glass = SceneLab.glass(still, surface)
                coroutineContext.ensureActive()
                SceneArt(SceneLab.picture(still), glass).also { scenes.put(path, it) }
            }
        }
    }

    /**
     * The main still and up to two other moments of the same title, without lettering. TMDB often has one photo
     * in several crops and colours, so each candidate is compared from afar with the ones already chosen.
     */
    suspend fun shots(key: MediaKey, main: String): List<String> {
        if (key.isExample) return listOf(main)
        shots.get(key)?.takeIf { it.first() == main }?.let { return it }
        val body = json("${key.kind.path}/${key.id}/images", mapOf("include_image_language" to "null"), MONTH).value ?: return listOf(main)
        val candidates = body.optJSONArray("backdrops").objects().filter {
            it.text("iso_639_1") == null && it.optInt("width") >= ArtSize.HERO.width && it.optDouble("aspect_ratio", 0.0) in 1.7..1.86
        }.sortedByDescending { it.optDouble("vote_average", 0.0) }.mapNotNull { it.text("file_path") }
            .filter { it != main && IMAGE_PATH.matches(it) }.distinct().take(SHOT_CANDIDATES)
        return withContext(artworkIO) {
            var complete = true
            suspend fun imprint(path: String) = load(path, ArtSize.ROW, optional = true).also { if (it == null) complete = false }?.let(SceneLab::imprint)
            val chosen = mutableListOf(main)
            val seen = listOfNotNull(imprint(main)).toMutableList()
            for (path in candidates) {
                if (chosen.size == SHOTS || !complete) break
                val imprint = imprint(path) ?: continue
                if (seen.any { SceneLab.likeness(it, imprint) > SAME_PHOTO }) continue
                chosen += path
                seen += imprint
            }
            chosen.toList().also { if (complete) shots.put(key, it) }
        }
    }

    /** Leaves the stills of a title on disk, so that they do not depend on the network when their turn comes. */
    suspend fun fetchShots(key: MediaKey, main: String) {
        if (key.isExample) return
        suspend fun fetch(path: String) = withContext(artworkIO) {
            if (!images.has("${ArtSize.HERO.name}$path")) load(path, ArtSize.HERO, optional = true)?.recycle()
        }
        // The first one is what the title cannot do without.
        fetch(main)
        for (path in shots(key, main)) fetch(path)
    }

    suspend fun glass(art: Bitmap): Bitmap = withContext(artworkIO) { SceneLab.glass(art, surface) }
    suspend fun glow(logo: Bitmap): Bitmap = withContext(artworkIO) { SceneLab.glow(logo, surface) }

    suspend fun artwork(path: String?, size: ArtSize): Bitmap? {
        if (path == null || !IMAGE_PATH.matches(path)) return null
        val key = "${size.name}$path"
        bitmaps.get(key)?.let { return it }
        return withContext(artworkIO) {
            bitmaps.get(key) ?: load(path, size)?.also { bitmaps.put(key, it) }
        }
    }

    /** A failure of something [optional] does not make the pictures of the page wait. */
    private suspend fun load(path: String, size: ArtSize, editable: Boolean = false, optional: Boolean = false): Bitmap? {
        Examples.asset(path)?.let { return decode(it, size, editable) }
        val key = "${size.name}$path"
        val local = images.read(key)?.bytes
        val bitmap = local?.let { decode(it, size, editable) } ?: run {
            if (imagePause.reason(now()) != null) return null
            val url = imageUrl(path, size)
            imageLimit.pass(::now)
            if (imagePause.reason(now()) != null) return null
            val bytes = try {
                download(url, 2 * MIB).also { imagePause.worked(now()) }
            } catch (error: RequestFailure) {
                if (error.pauses) imagePause.begin(now(), error.reason, error.asked)
                return null
            } catch (_: IOException) {
                if (!optional) imagePause.begin(now(), CatalogError.CONNECTION)
                return null
            }
            coroutineContext.ensureActive()
            decode(bytes, size, editable)?.also { images.write(key, bytes) }
        }
        coroutineContext.ensureActive()
        return bitmap
    }

    private suspend fun imageUrl(path: String, size: ArtSize): String {
        val config = configLock.withLock {
            imageConfig ?: json("configuration", maxAge = MONTH).value?.optJSONObject("images")
                ?.also { imageConfig = it } ?: JSONObject()
        }
        val base = config.text("secure_base_url")?.takeIf { it == CDN_BASE } ?: CDN_BASE
        val sizes = config.optJSONArray(size.configKey)
        val widths = (0 until (sizes?.length() ?: 0)).mapNotNull { index ->
            sizes?.optString(index)?.takeIf { it.startsWith('w') }?.drop(1)?.toIntOrNull()
        }.filter { it in 1..size.width * 2 }
        val width = widths.filter { it >= size.width }.minOrNull() ?: widths.maxOrNull() ?: size.width
        return "${base}w$width$path"
    }

    private fun decode(bytes: ByteArray, size: ArtSize, editable: Boolean = false): Bitmap? =
        decode(ImageDecoder.createSource(ByteBuffer.wrap(bytes)), size, editable)

    private fun decode(asset: String, size: ArtSize, editable: Boolean): Bitmap? =
        decode(ImageDecoder.createSource(context.assets, asset), size, editable)

    private fun decode(source: ImageDecoder.Source, size: ArtSize, editable: Boolean): Bitmap? = try {
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val full = info.size
            val scale = minOf(1.0, size.width.toDouble() / full.width, size.height.toDouble() / full.height)
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE)
            decoder.setMutableRequired(editable)
            decoder.setTargetSize((full.width * scale).roundToInt().coerceAtLeast(1),
                (full.height * scale).roundToInt().coerceAtLeast(1))
        }
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    /** What the language of the CineOS leaves blank. Null when that language is already English. */
    private suspend fun inEnglish(path: String, maxAge: Long = DAY, settled: ((JSONObject) -> Boolean)? = null): JSONObject? =
        if (Locality.language == Language.ENGLISH) null else json(path, maxAge = maxAge, language = Language.ENGLISH.tag, settled = settled).value

    /** A film that has been out for a while and a series that is over hardly change any more. */
    private fun settled(body: JSONObject): Boolean =
        body.text("status") in ENDINGS || body.date("release_date")?.isBefore(java.time.LocalDate.now().minusDays(NEWS)) == true

    /** The same for a season whose episodes have all been shown. */
    private fun settledSeason(body: JSONObject): Boolean = body.optJSONArray("episodes").objects().let { episodes ->
        val recent = java.time.LocalDate.now().minusDays(NEWS)
        episodes.isNotEmpty() && episodes.all { it.date("air_date")?.isBefore(recent) == true }
    }

    /** What is already [settled] is good for a month, whatever its [maxAge]. */
    private suspend fun json(
        path: String,
        params: Map<String, String> = emptyMap(),
        maxAge: Long = DAY,
        language: String = Locality.language.tag,
        settled: ((JSONObject) -> Boolean)? = null,
    ): CatalogResult<JSONObject> = withContext(Dispatchers.IO) {
        val url = apiUrl(path, params + ("language" to language))
        freshJson(url, maxAge, settled)?.let { return@withContext CatalogResult(it) }
        network.withPermit {
            // Another request may have stored this answer while this one was waiting.
            freshJson(url, maxAge, settled)?.let { return@withPermit CatalogResult(it) }
            val stale = metadata.read(url)?.let { parseJson(it.bytes) }
            pause.reason(now())?.let { return@withPermit CatalogResult(stale, it) }
            if (requestLock.withLock { loadKey() } == null) return@withPermit CatalogResult(stale, CatalogError.NO_TOKEN)
            pass()
            // The wait may have been long enough for another request to be refused, or for the token to change.
            pause.reason(now())?.let { return@withPermit CatalogResult(stale, it) }
            val credential = requestLock.withLock { loadKey() } ?: return@withPermit CatalogResult(stale, CatalogError.NO_TOKEN)
            try {
                val bytes = download(url, MIB, credential.token)
                pause.worked(now())
                val response = parseJson(bytes) ?: return@withPermit CatalogResult(stale, CatalogError.SERVICE)
                metadata.write(url, bytes)
                if (!credential.own) refused = false
                CatalogResult(response)
            } catch (error: RequestFailure) {
                val reason = if (error.reason == CatalogError.INVALID_TOKEN) credential.refusal else error.reason
                if (reason == CatalogError.BUILT_IN_REFUSED) refused = true
                // A token that was refused will be refused on every page, so TMDB does not hear about it from each one, unless
                // someone has put another one in its place in the meantime.
                if (error.pauses || error.reason == CatalogError.INVALID_TOKEN && requestLock.withLock { loadKey() }?.token == credential.token)
                    stop(reason, error.asked)
                CatalogResult(stale, reason)
            } catch (_: IOException) {
                stop(CatalogError.CONNECTION)
                CatalogResult(stale, CatalogError.CONNECTION)
            }
        }
    }

    private fun freshJson(url: String, maxAge: Long, settled: ((JSONObject) -> Boolean)?): JSONObject? {
        val entry = metadata.read(url)?.takeIf { it.age < maxAge || settled != null && it.age < MONTH } ?: return null
        return parseJson(entry.bytes)?.takeIf { entry.age < maxAge || settled?.invoke(it) == true }
    }

    private fun now() = SystemClock.elapsedRealtime()

    /** Waits for the turn of one request. Every request that carries a token goes through here. */
    private suspend fun pass() {
        limit.pass(::now)
        memory.edit().putLong(SPENT, System.currentTimeMillis() + limit.debt(now())).apply()
    }

    private fun stop(reason: CatalogError, asked: Long = 0) {
        pause.begin(now(), reason, asked)
        // The CineOS may be closed in the meantime, and TMDB still wants the same silence.
        if (reason == CatalogError.RATE_LIMIT) memory.edit().putLong(PAUSED, System.currentTimeMillis() + pause.left(now())).apply()
    }

    /** Call with [requestLock] held. */
    private fun loadKey(): TmdbKey? {
        if (!tokenLoaded) {
            ownToken = tokenStore.read()
            tokenLoaded = true
        }
        return TmdbKey.choose(ownToken, builtIn)
    }

    suspend fun accountRequest(
        path: String,
        params: Map<String, String> = emptyMap(),
        method: String = "GET",
        body: JSONObject? = null,
    ): JSONObject = withContext(Dispatchers.IO) {
        // Account traffic keeps its order without holding back the catalog.
        accountLock.withLock {
            if (requestLock.withLock { loadKey() } == null) throw TmdbAccountError(missingAppToken = true)
            if (pause.reason(now()) != null) throw TmdbAccountError()
            pass()
            if (pause.reason(now()) != null) throw TmdbAccountError()
            val credential = (requestLock.withLock { loadKey() } ?: throw TmdbAccountError(missingAppToken = true)).token
            try {
                val bytes = download(apiUrl(path, params), MIB, credential, method, body, privateRequest = true)
                if (bytes.isEmpty()) JSONObject() else parseJson(bytes) ?: throw TmdbAccountError()
            } catch (error: RequestFailure) {
                if (error.pauses) stop(error.reason, error.asked)
                throw TmdbAccountError(error.http)
            }
        }
    }

    private fun parseJson(bytes: ByteArray): JSONObject? = try {
        JSONObject(bytes.decodeToString())
    } catch (_: JSONException) {
        null
    }

    private fun apiUrl(path: String, params: Map<String, String> = emptyMap()): String =
        Uri.parse("https://api.themoviedb.org/3/$path").buildUpon().apply {
            for ((key, value) in params) appendQueryParameter(key, value)
        }.build().toString()

    private fun download(
        url: String, maxBytes: Int, credential: String? = null,
        method: String = "GET", body: JSONObject? = null, privateRequest: Boolean = false,
    ): ByteArray {
        val connection = URL(url).openConnection() as HttpsURLConnection
        try {
            connection.connectTimeout = 4500
            connection.readTimeout = 5000
            connection.instanceFollowRedirects = false
            connection.requestMethod = method
            if (privateRequest) {
                connection.useCaches = false
                connection.setRequestProperty("Cache-Control", "no-store, no-cache")
            }
            if (credential != null) {
                connection.setRequestProperty("Authorization", "Bearer $credential")
                connection.setRequestProperty("Accept", "application/json")
            }
            if (body != null) {
                val encoded = body.toString().encodeToByteArray()
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setFixedLengthStreamingMode(encoded.size)
                connection.outputStream.use { it.write(encoded) }
            }
            when (val status = connection.responseCode) {
                in 200..299 -> Unit
                401, 403 -> throw RequestFailure(CatalogError.INVALID_TOKEN, status)
                429 -> {
                    val asked = connection.getHeaderField("Retry-After")?.toLongOrNull()?.coerceIn(0, RequestPause.LONGEST / 1_000) ?: 0
                    throw RequestFailure(CatalogError.RATE_LIMIT, status, pauses = true, asked = asked * 1_000)
                }
                404 -> throw RequestFailure(CatalogError.MISSING, status)
                in 500..599 -> throw RequestFailure(CatalogError.SERVICE, status, pauses = true)
                else -> throw RequestFailure(CatalogError.SERVICE, status)
            }
            if (connection.contentLength > maxBytes) throw RequestFailure(CatalogError.SERVICE)
            return connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count == -1) break
                    if (count > maxBytes - output.size()) throw RequestFailure(CatalogError.SERVICE)
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun <T> CatalogResult<JSONObject>.map(transform: (JSONObject) -> T): CatalogResult<T> =
        CatalogResult(value?.let(transform), error)

    private class BitmapCache(maxBytes: Int) : LruCache<String, Bitmap>(maxBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    // POSTER matches the 272 px Home card at 1920 px. The w342 file on disk is still the source.
    enum class ArtSize(val configKey: String, val width: Int, val height: Int) {
        TILE("poster_sizes", 185, 278), POSTER("poster_sizes", 272, 408), BACKDROP("backdrop_sizes", 780, 440),
        // STILL covers the 400 px card and its zoom. The w780 file on disk is the source.
        ROW("backdrop_sizes", 300, 169), STILL("backdrop_sizes", 420, 236), LARGE("backdrop_sizes", 660, 371),
        HERO("backdrop_sizes", 1280, 720), LOGO("logo_sizes", 92, 92), TITLE("logo_sizes", 500, 190),
        EPISODE("still_sizes", 420, 236), FACE("profile_sizes", 185, 278),
    }

    /** [pauses] when the next request would only make it worse. */
    private class RequestFailure(val reason: CatalogError, val http: Int = 0, val pauses: Boolean = false, val asked: Long = 0) : IOException()

    companion object {
        private const val MIB = 1024 * 1024
        private const val HOUR = 60 * 60 * 1_000L
        private const val DAY = 24 * HOUR
        private const val WEEK = 7 * DAY
        private const val MONTH = 30 * DAY
        private const val SPENT = "spent"
        private const val PAUSED = "paused"
        private const val NEWS = 90L
        private const val SHOTS = 3
        private const val SHOT_CANDIDATES = 10
        private const val SAME_PHOTO = .55f
        private const val CDN_BASE = "https://image.tmdb.org/t/p/"
        private val IMAGE_PATH = Regex("/[A-Za-z0-9_-]+\\.(jpg|jpeg|png|webp)")
        private val ENDINGS = setOf("Ended", "Canceled")
        private val AGE_RATINGS = setOf("L", "10", "12", "14", "16", "18")
        private val TOKEN_FORMAT = Regex("[A-Za-z0-9._-]{1,4096}")
        @Volatile private var repository: TmdbRepository? = null

        fun isTokenFormatValid(value: String): Boolean = TOKEN_FORMAT.matches(value)

        fun get(context: Context): TmdbRepository = repository ?: synchronized(this) {
            repository ?: TmdbRepository(context.applicationContext).also { repository = it }
        }

        fun trim(critical: Boolean) {
            repository?.run {
                scenes.evictAll()
                bitmaps.trimToSize(if (critical) 0 else bitmaps.maxSize() / 2)
            }
        }
    }
}

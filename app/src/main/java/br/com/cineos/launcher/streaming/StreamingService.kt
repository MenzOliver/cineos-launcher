package br.com.cineos.launcher.streaming

import android.net.Uri
import br.com.cineos.launcher.R
import br.com.cineos.launcher.apps.AppEntry
import br.com.cineos.launcher.catalog.CatalogTitle
import br.com.cineos.launcher.catalog.MediaKind
import br.com.cineos.launcher.catalog.WatchProvider
import br.com.cineos.launcher.catalog.WatchProviders
import java.net.URI
import java.text.Normalizer
import java.util.Locale

internal data class StreamingTarget(
    val title: CatalogTitle, val season: Int? = null, val episode: Int? = null,
    /** The viewer asked for the series, and the CineOS found the episode. */
    val found: Boolean = false,
) {
    /** The link of the series, which also serves an episode that has none of its own. */
    val seriesKey get() = "${title.key.kind.path}/${title.key.id}/-/-"
    val preferenceKey get() = "${title.key.kind.path}/${title.key.id}/${season ?: "-"}/${episode ?: "-"}"
}

internal enum class StreamingService(
    val label: String,
    val ids: Set<Int>,
    private val names: Set<String>,
    private val packages: List<String>,
) {
    DISNEY("Disney+", setOf(337), setOf("disney plus"), listOf("com.disney.disneyplus")),
    NETFLIX("Netflix", setOf(8), setOf("netflix", "netflix standard with ads"), listOf("com.netflix.ninja", "com.netflix.mediaclient")),
    PRIME("Prime Video", setOf(9, 119), setOf("amazon prime video", "amazon video", "prime video",
        "amazon prime video with ads"), listOf("com.amazon.firebat", "com.amazon.avod", "com.amazon.avod.thirdpartyclient")),
    HBO("HBO Max", setOf(384, 1899), setOf("hbo max", "max"), listOf("com.wbd.stream", "com.hbo.hbonow", "com.hbo.hbomax")),
    APPLE("Apple TV", setOf(2, 350), setOf("apple tv", "apple tv plus"),
        listOf("com.apple.atve.amazon.appletv", "com.apple.atve.androidtv.appletv", "com.apple.tv")),
    YOUTUBE("YouTube", setOf(188, 192), setOf("youtube", "youtube premium"),
        listOf("com.amazon.firetv.youtube", "com.google.android.youtube.tv", "com.google.android.youtube")),
    STREMIO("Stremio", emptySet(), setOf("stremio"), listOf("com.stremio.one"));

    /**
     * The name of the service in Streaming Availability. Prime Video and HBO Max refused direct links on the Fire TV
     * on December 5, 2026, so nothing is asked for them.
     */
    val linkId: String? get() = when (this) {
        DISNEY -> "disney"
        NETFLIX -> "netflix"
        APPLE -> "apple"
        else -> null
    }

    /** What the subscription includes. The other Apple number is the store, where everything is for rent. */
    val plan: Set<Int> get() = if (this == APPLE) setOf(350) else ids

    /** Services whose subscription catalog TMDB can list. */
    val catalogued: Boolean get() = this != YOUTUBE && this != STREMIO

    fun installed(apps: List<AppEntry>): AppEntry? =
        packages.firstNotNullOfOrNull { pkg -> apps.firstOrNull { it.packageName == pkg } }

    fun officialLink(input: String): Uri? {
        if (input.length > 2048 || this == STREMIO) return null
        val url = runCatching { URI(input.trim()) }.getOrNull() ?: return null
        if (url.scheme != "https" || url.userInfo != null || url.port != -1) return null
        val host = url.host?.lowercase(Locale.ROOT) ?: return null
        val path = url.rawPath ?: return null
        if (path.any { it == '%' } || url.normalize().rawPath != path) return null
        if (this == YOUTUBE) {
            val id = when {
                host == "youtu.be" -> path.removePrefix("/")
                host in youtubeHosts && path == "/watch" -> Uri.parse(url.toString()).getQueryParameter("v")
                host in youtubeHosts && path.startsWith("/shorts/") -> path.removePrefix("/shorts/")
                else -> null
            }
            return id?.takeIf(youtubeId::matches)?.let { Uri.parse("https://www.youtube.com/watch?v=$it") }
        }
        val valid = when (this) {
            DISNEY -> host in setOf("www.disneyplus.com", "disneyplus.com") && disneyPath.matches(path)
            NETFLIX -> host in setOf("www.netflix.com", "netflix.com") && netflixPath.matches(path)
            PRIME -> host in setOf("www.primevideo.com", "primevideo.com") && primePath.matches(path)
            HBO -> host in setOf("www.hbomax.com", "hbomax.com", "play.hbomax.com", "www.max.com", "max.com", "play.max.com") &&
                hboPath.matches(path)
            APPLE -> host == "tv.apple.com" && applePath.matches(path)
            YOUTUBE, STREMIO -> false
        }
        return if (valid) Uri.parse("https://$host$path") else null
    }

    companion object {
        private val netflixPath = Regex("/(?:[a-zA-Z-]+/)?(?:title|watch)/[0-9]+/?")
        private val disneyPath = Regex("/(?:[a-zA-Z-]+/)?(?:browse/entity-[a-zA-Z0-9-]+|play/[a-zA-Z0-9-]+|(?:movies|series)/[^/]+/[a-zA-Z0-9-]+)/?")
        private val primePath = Regex("/(?:-/[a-zA-Z_-]+/)?(?:detail|gp/video/detail)/(?:[^/]+/)?[a-zA-Z0-9]{8,}/?")
        private val hboPath = Regex("/(?:[a-zA-Z-]+/){0,2}(?:(?:movies|shows)/[^/]+/[a-zA-Z0-9-]+|video/watch/[a-zA-Z0-9-]+)/?")
        private val applePath = Regex("/(?:[a-zA-Z-]+/)?(?:movie|show|episode)/[^/]+/umc\\.cmc\\.[a-zA-Z0-9]+/?")
        private val youtubeHosts = setOf("youtube.com", "www.youtube.com", "m.youtube.com")
        private val youtubeId = Regex("[A-Za-z0-9_-]{11}")
        private val imdbPattern = Regex("tt[0-9]+")

        fun of(app: AppEntry): StreamingService? = entries.firstOrNull { app.packageName in it.packages }

        fun from(provider: WatchProvider): StreamingService? =
            entries.firstOrNull { provider.id in it.ids || provider.name.streamingName() in it.names }

        fun stremioLink(target: StreamingTarget, imdb: String?): Uri? {
            if (imdb == null || !imdbPattern.matches(imdb)) return null
            return when {
                target.title.key.kind == MediaKind.MOVIE -> Uri.parse("stremio:///detail/movie/$imdb/$imdb")
                target.season != null && target.episode != null ->
                    Uri.parse("stremio:///detail/series/$imdb/$imdb:${target.season}:${target.episode}")
                else -> Uri.parse("stremio:///detail/series/$imdb")
            }
        }
    }
}

internal fun String.streamingName(): String = Normalizer.normalize(lowercase(Locale.ROOT), Normalizer.Form.NFD)
    .replace(Regex("\\p{M}+"), "").replace("+", " plus").replace(Regex("[^a-z0-9]+"), " ").trim()

internal data class StreamingOffer(
    val name: String, val logo: String?, val service: StreamingService?, val badge: Int? = null,
)

internal fun WatchProviders.offerSections(): List<Pair<Int, List<StreamingOffer>>> =
    listOf(
        R.string.cinema_provider_subscription to listOf("flatrate"),
        R.string.cinema_provider_rent to listOf("rent"),
        R.string.cinema_provider_buy to listOf("buy"),
        R.string.cinema_provider_free to listOf("free", "ads"),
    ).mapNotNull { (label, types) ->
        val candidates = types.flatMap { type ->
            groups[type].orEmpty().map { provider ->
                val service = StreamingService.from(provider)
                val name = provider.name.streamingName()
                val ads = type == "ads" || (service != null &&
                    (name.endsWith(" with ads") || name.endsWith(" com anuncios")))
                Candidate(provider, service, ads)
            }
        }
        val offers = candidates.groupBy { it.service?.name ?: it.provider.name.streamingName() }
            .values.map { versions ->
                val preferred = versions.firstOrNull { !it.ads } ?: versions.first()
                val badge = when {
                    versions.all { it.ads } -> R.string.cinema_provider_ads
                    versions.any { it.ads } -> R.string.streaming_ads_included
                    else -> null
                }
                StreamingOffer(preferred.service?.label ?: preferred.provider.name,
                    preferred.provider.logo ?: versions.firstNotNullOfOrNull { it.provider.logo }, preferred.service, badge)
            }
        if (offers.isEmpty()) null else label to offers
    }

private data class Candidate(val provider: WatchProvider, val service: StreamingService?, val ads: Boolean)

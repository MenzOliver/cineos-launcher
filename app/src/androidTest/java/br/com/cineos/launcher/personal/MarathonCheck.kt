package br.com.cineos.launcher.personal

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Instrumentation
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inspector.WindowInspector
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import br.com.cineos.launcher.Dates
import br.com.cineos.launcher.Language
import br.com.cineos.launcher.Locality
import br.com.cineos.launcher.MainActivity
import br.com.cineos.launcher.R
import br.com.cineos.launcher.apps.AppEntry
import br.com.cineos.launcher.apps.restoreAppFocus
import br.com.cineos.launcher.apps.OrderedPage
import br.com.cineos.launcher.apps.PageOrder
import br.com.cineos.launcher.catalog.CatalogCache
import br.com.cineos.launcher.catalog.CatalogError
import br.com.cineos.launcher.catalog.CatalogTitle
import br.com.cineos.launcher.catalog.Examples
import br.com.cineos.launcher.catalog.MediaKey
import br.com.cineos.launcher.catalog.MediaKind
import br.com.cineos.launcher.catalog.RecommendationFeedback
import br.com.cineos.launcher.catalog.RecommendationInput
import br.com.cineos.launcher.catalog.RecommendationProfile
import br.com.cineos.launcher.catalog.RecommendationTraits
import br.com.cineos.launcher.catalog.RecommendationsActivity
import br.com.cineos.launcher.catalog.SearchActivity
import br.com.cineos.launcher.catalog.TmdbGuideActivity
import br.com.cineos.launcher.catalog.TmdbKey
import br.com.cineos.launcher.catalog.TmdbRepository
import br.com.cineos.launcher.catalog.WatchProvider
import br.com.cineos.launcher.catalog.WatchProviders
import br.com.cineos.launcher.catalog.genreKey
import br.com.cineos.launcher.catalog.genreName
import br.com.cineos.launcher.catalog.isExample
import br.com.cineos.launcher.catalog.watchedTitles
import br.com.cineos.launcher.marathon.Marathon
import br.com.cineos.launcher.marathon.MarathonGenerator
import br.com.cineos.launcher.marathon.MarathonItem
import br.com.cineos.launcher.marathon.MarathonJson
import br.com.cineos.launcher.marathon.MarathonOrder
import br.com.cineos.launcher.streaming.NowWatching
import br.com.cineos.launcher.streaming.Playing
import br.com.cineos.launcher.streaming.StreamingService
import br.com.cineos.launcher.streaming.StreamingTarget
import br.com.cineos.launcher.streaming.askIfFinished
import br.com.cineos.launcher.streaming.offerSections
import br.com.cineos.launcher.ui.HomeFeed
import br.com.cineos.launcher.ui.SheetRow
import br.com.cineos.launcher.ui.Sheet
import br.com.cineos.launcher.ui.SheetPage
import br.com.cineos.launcher.ui.Shelf
import br.com.cineos.launcher.ui.Tour
import br.com.cineos.launcher.ui.sheet
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.Socket
import java.net.URI
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler
import java.security.cert.Certificate
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/** Uses a private fixture directory and a unique preferences file. */
class MarathonCheck : Instrumentation() {
    private var suite: String? = null

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        suite = arguments?.getString("suite")
        start()
    }

    override fun onStart() {
        try {
            val result = when (suite) {
                "package-nine" -> {
                    verifyPackageNine()
                    verifyMarathons()
                    "Importação, maratonas, migração, backup, perfil adaptativo e fila TMDB passaram.\n"
                }
                "streaming-window" -> {
                    verifyStreamingWindow()
                    "Painel Assistir dentro da tela, com lista rolável e foco inicial visível.\n"
                }
                "finished-window" -> {
                    verifyFinishedWindow()
                    "Pergunta Terminou? na tela, com foco, e fechada sem gravar resposta.\n"
                }
                "tour-window" -> {
                    verifyTour()
                    "Tutorial sobre o Início, do começo ao fim, com as teclas do controle.\n"
                }
                "pairing-window" -> {
                    verifyPairing()
                    "Cadastro do TMDB por QR Code, do tutorial ao fim dele, sem celular nem token de verdade.\n"
                }
                "built-in-window" -> {
                    verifyBuiltIn()
                    "Catálogo na primeira abertura com o token do CineOS, e o token da pessoa no lugar dele, sem token de verdade.\n"
                }
                "streaming-ux" -> {
                    verifyOfferSections()
                    verifyStreamingRoutes()
                    "Agrupamento e rotas de streaming passaram.\n"
                }
                else -> {
                    verifyOfferSections()
                    verifyStreamingRoutes()
                    verifyMarathons()
                    verifyStatistics()
                    verifyAppFocus()
                    verifyPageOrder()
                    verifyLocality()
                    verifyExamples()
                    "Migração, backup v1/v2, maratonas, streaming, cache, foco, idiomas e exemplos passaram.\n"
                }
            }
            finish(Activity.RESULT_OK, Bundle().apply { putString("stream", result) })
        } catch (error: Throwable) {
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("stream", error.stackTraceToString()) })
        }
    }

    private fun verifyPackageNine() {
        val json = """{
            "format":"cineos-marathon", "version":1, "name":"Importada", "order":"release", "items":[
                {"kind":"movie","tmdbId":2,"title":"Filme","year":"2003","done":true,"halfStars":10},
                {"kind":"tv","tmdbId":3,"title":"Série","year":"1999"},
                {"kind":"tv","tmdbId":3,"title":"Série","season":2,"episode":1,"date":"2001-02-03"},
                {"kind":"movie","tmdbId":1,"title":"Outro filme","date":"1995-01-01"}
            ]
        }""".trimIndent()
        val draft = json.byteInputStream().use(MarathonGenerator::read)
        val movie = draft.items[0]
        val series = draft.items[1]
        val episode = draft.items[2]
        val another = draft.items[3]
        val history = PersonalSnapshot(
            listOf(PersonalRecord(series.title, halfStars = 7), PersonalRecord(another.title, ViewingStatus.WATCHED)),
            listOf(ViewingSession("one", series.title.key, LocalDate.of(2020, 1, 2), EpisodeViewing(2, 1, null))),
        )
        val matched = MarathonGenerator.matchHistory(draft, history)
        check(history.watchedTitles() == setOf(another.title.key))
        check(matched.orderedItems.map { it.key } == listOf(another, series, episode, movie).map { it.key })
        check(matched.items.map { it.done } == listOf(false, false, true, true))
        check(matched.items.map { it.halfStars } == listOf(null, 7, null, null))
        check(matched.next?.key == series.key && HomeFeed(history, listOf(matched)).card(movie.title).hidden)
        check(matched.completePrevious(movie.key).next?.key == movie.key)
        check(matched.withOrder(MarathonOrder.MANUAL).items == matched.orderedItems)
        val template = MarathonGenerator.presets.first().draft()
        check(template.order == MarathonOrder.CHRONOLOGICAL && template.orderedItems == template.items)
        check(template.withItems(template.items + another).order == MarathonOrder.MANUAL)
        val decoded = MarathonJson.decode(MarathonJson.encode(listOf(matched, template)))
        check(decoded.first().items.map { it.halfStars } == matched.items.map { it.halfStars })
        check(decoded.last() == template)
        check(runCatching {
            json.replace("\"episode\":1,", "").byteInputStream().use(MarathonGenerator::read)
        }.isFailure)
        val today = LocalDate.of(2026, 12, 5)
        val cold = RecommendationInput(PersonalSnapshot(emptyList(), emptyList()), emptyList(), emptyList(), today)
        val learned = RecommendationInput(history, listOf(matched), emptyList(), today)
        val dismissed = RecommendationInput(history, listOf(matched),
            listOf(RecommendationFeedback(movie.title, false, today.toEpochDay())), today)
        check(cold.confidence == 0.0 && learned.confidence > cold.confidence && dismissed.confidence > learned.confidence)
        check(movie.title.key in dismissed.dismissed && movie.title.key !in learned.dismissed && learned.revision != dismissed.revision)
        val traits = mapOf(movie.title.key to RecommendationTraits(listOf("Ficção"), emptyList(), emptyList(), 2000))
        check(RecommendationProfile(traits, dismissed).genres.getValue("Ficção") < 0)
    }

    private fun verifyStreamingWindow() {
        val activity = openLauncher()
        val laidOut = CountDownLatch(1)
        var opened: Sheet? = null
        fun <T> onMain(task: () -> T): T = FutureTask(task).also(::runOnMainSync).get()
        try {
            onMain {
                val rows = List(24) { SheetRow("Provedor ${it + 1}", opens = it == 1) }
                val sheet = activity.sheet(SheetPage("Título longo da série ".repeat(8), "Ofertas", footnote = "Fonte") { rows })
                opened = sheet
                val decor = checkNotNull(sheet.window).decorView
                decor.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
                    if (right > left && bottom > top) laidOut.countDown()
                }
                if (decor.height > 0) laidOut.countDown()
            }
            check(laidOut.await(5, TimeUnit.SECONDS)) { "A janela não foi desenhada." }
            waitForIdleSync()
            onMain {
                val sheet = checkNotNull(opened)
                val decor = checkNotNull(sheet.window).decorView
                val metrics = activity.resources.displayMetrics
                check(decor.height <= metrics.heightPixels && decor.width <= metrics.widthPixels / 2)
                check(sheet.list.canScrollVertically(1))
                check((sheet.list.parent as ViewGroup).clipChildren) { "A lista passaria por cima do cabeçalho." }
                val focus = checkNotNull(sheet.list.findFocus()) { "O painel abriu sem foco." }
                val bounds = Rect()
                check(focus.getGlobalVisibleRect(bounds) && bounds.height() == focus.height)
            }
            // Back undoes one page and gives the focus back to the line that opened it.
            onMain {
                val sheet = checkNotNull(opened)
                val first = sheet.page
                check(sheet.list.find("Provedor 2")?.requestFocus() == true)
                check(activity.sheet(SheetPage("Opções") { listOf(SheetRow("Abrir")) }) === sheet && sheet.page !== first)
                sheet.back()
                check(Sheet.of(activity) === sheet && sheet.page === first && sheet.list.findFocus()?.tag == "Provedor 2")
                sheet.back()
                check(!sheet.isShowing && Sheet.of(activity) == null)
            }
        } finally {
            runOnMainSync {
                opened?.dismiss()
                activity.finish()
            }
        }
    }

    /**
     * Something that watches the Home button may reopen the launcher as soon as the test stops it. Then no activity
     * is created for the test, so it waits for the one that comes to the front instead of a new one.
     */
    private fun openLauncher(tour: Boolean = false): Activity {
        val front = ArrayBlockingQueue<Activity>(1)
        val watcher = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) { if (activity is MainActivity) front.offer(activity) }
            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        }
        val application = targetContext.applicationContext as Application
        // The tutorial opens over the launcher the first time, and the other checks are about what is under it.
        application.getSharedPreferences("cineos-tutorial", Context.MODE_PRIVATE).edit().putBoolean("seen", !tour).commit()
        application.registerActivityLifecycleCallbacks(watcher)
        try {
            application.startActivity(Intent(application, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return checkNotNull(front.poll(20, TimeUnit.SECONDS)) { "O CineOS não veio para a frente." }.also { waitForIdleSync() }
        } finally {
            application.unregisterActivityLifecycleCallbacks(watcher)
        }
    }

    /** Both languages, whatever the one of the TV, and the choice of the viewer is given back at the end. */
    private fun verifyLocality() {
        val before = Locality.chosenLanguage
        val country = Locality.chosenCountry
        val day = LocalDate.of(2026, 12, 27)
        fun word(id: Int) = Locality.wrap(targetContext).getString(id)
        try {
            Locality.choose(Language.PORTUGUESE)
            check(word(R.string.home) == "Início" && ratingText(7.7) == "7,7" && Dates.full(day) == "27/12/2026")
            check(Dates.today(day) == "Domingo, 27 de dezembro" && Dates.shortMonth(day.month) == "dez" && Locality.countryName("BR") == "Brasil")
            check(genreName("Science Fiction") == "Ficção científica" && genreName("Ficção científica") == "Ficção científica")
            Locality.choose(Language.ENGLISH)
            check(word(R.string.home) == "Home" && ratingText(7.7) == "7.7" && Dates.full(day) == "Dec 27, 2026")
            check(Dates.today(day) == "Sunday, December 27" && Dates.shortMonth(day.month) == "Dec" && Locality.countryName("BR") == "Brazil")
            check(genreName("Ficção científica") == "Science Fiction" && genreName("Kids") == "Kids" && genreName("Outro") == "Outro")
            check(MarathonGenerator.presets.map { it.name } == listOf("Star Wars", "Middle-earth"))
            // What stays on the TV has one name in both languages.
            check(genreKey("Horror") == "Terror" && genreKey("Terror") == "Terror" && genreKey("Suspense") == genreKey("Thriller"))
            Locality.chooseCountry("PT")
            check(Locality.country == "PT" && Locality.countryName() == "Portugal")
        } finally {
            Locality.choose(before)
            Locality.chooseCountry(country)
        }
    }

    /** Each invented title has its words and its three pictures in both languages, and leaves as soon as there is anything real to show. */
    private fun verifyExamples() {
        val before = Locality.chosenLanguage
        val repository = TmdbRepository.get(targetContext)
        try {
            val names = Language.entries.map { language ->
                Locality.choose(language)
                val titles = Examples.titles(targetContext)
                check(titles.size == 14 && titles.distinctBy { it.key }.size == 14 && titles.all { it.key.isExample })
                check(MediaKind.entries.all { Examples.titles(targetContext, it).size == 7 })
                for (title in titles) runBlocking {
                    val details = checkNotNull(repository.details(title.key).value) { title }
                    check(details.title == title && !details.overview.isNullOrBlank() && details.genres.isNotEmpty())
                    check(repository.artwork(title.poster, TmdbRepository.ArtSize.POSTER)?.width == 272) { "Capa de ${title.title}" }
                    check(repository.artwork(title.backdrop, TmdbRepository.ArtSize.STILL) != null) { "Cena de ${title.title}" }
                    check(repository.titleLogo(title.key) != null) { "Letreiro de ${title.title}" }
                }
                titles.map { it.title }
            }
            check(names[0].zip(names[1]).none { (portuguese, english) -> portuguese == english })
        } finally {
            Locality.choose(before)
        }
        val examples = Examples.titles(targetContext)
        val feed = HomeFeed(PersonalSnapshot(emptyList(), emptyList()), emptyList())
        check(feed.highlights(HomeFeed.Discovery(examples = examples)).map { it.title } == examples.take(7))
        val real = title(MediaKind.MOVIE, 7, "Filme", "2026-01-01")
        check(feed.highlights(HomeFeed.Discovery(trending = listOf(real), examples = examples)).map { it.title } == listOf(real))
    }

    private fun verifyPageOrder() {
        val parts = OrderedPage.HOME.parts
        check(PageOrder.arrange(parts, emptyList()) == parts)
        val moved = listOf(parts[2]) + (parts - parts[2])
        check(PageOrder.arrange(parts, moved.map { it.key }) == moved)
        // Unknown and repeated keys are ignored, and a part that was not saved goes to its usual place.
        val saved = (moved - parts[4]).map { it.key } + listOf("desconhecida", parts[2].key)
        check(PageOrder.arrange(parts, saved).let { it.toSet() == parts.toSet() && it.size == parts.size && it.indexOf(parts[4]) == 4 })
        check(OrderedPage.entries.all { page -> page.parts.distinctBy { it.key }.size == page.parts.size })
    }

    private fun verifyOfferSections() {
        val netflix = WatchProvider(8, "Netflix", "/netflix.jpg")
        val ads = WatchProvider(1796, "Netflix Standard with Ads", null)
        val prime = WatchProvider(9, "Amazon Prime Video", null)
        val sections = WatchProviders(mapOf(
            "buy" to listOf(prime),
            "ads" to listOf(WatchProvider(192, "YouTube", null)),
            "rent" to listOf(prime),
            "flatrate" to listOf(ads, netflix),
        ), null).offerSections()
        check(sections.map { it.first } == listOf(R.string.cinema_provider_subscription, R.string.cinema_provider_rent,
            R.string.cinema_provider_buy, R.string.cinema_provider_free))
        val subscription = sections.first().second.single()
        check(subscription.name == "Netflix" && subscription.logo == netflix.logo)
        check(subscription.badge == R.string.streaming_ads_included)
        check(sections.last().second.single().badge == R.string.cinema_provider_ads)
        val onlyAds = WatchProviders(mapOf("flatrate" to listOf(ads)), null).offerSections().single().second.single()
        check(onlyAds.name == "Netflix" && onlyAds.badge == R.string.cinema_provider_ads)
    }

    private fun verifyAppFocus() {
        val previous = listOf("a", "b", "c", "d")
        check(restoreAppFocus(previous, listOf("d", "b", "a"), "b") == "b")
        check(restoreAppFocus(previous, listOf("a", "c", "d"), "b") == "c")
        check(restoreAppFocus(previous, listOf("a", "b", "c"), "d") == "c")
        check(restoreAppFocus(previous, listOf("e", "f"), "d") == "f")
        check(restoreAppFocus(previous, emptyList(), "b") == null)
    }

    private fun verifyStreamingRoutes() {
        val netflix = StreamingService.NETFLIX
        val serviceLinks = mapOf(
            netflix to "https://www.netflix.com/br/title/12345678",
            StreamingService.DISNEY to "https://www.disneyplus.com/pt-br/browse/entity-1234-abcd",
            StreamingService.PRIME to "https://www.primevideo.com/-/pt/detail/Filme/0ABC012345",
            StreamingService.HBO to "https://www.hbomax.com/br/pt/movies/filme/1234-abcd",
            StreamingService.APPLE to "https://tv.apple.com/br/episode/episodio/umc.cmc.abc123",
            StreamingService.YOUTUBE to "https://youtu.be/ABC0123_456",
        )
        serviceLinks.forEach { (service, link) -> check(service.officialLink(link) != null) { service.name } }
        check(netflix.officialLink("https://www.netflix.com/redirect?url=https://example.com") == null)
        check(netflix.officialLink("https://www.netflix.com@example.com/title/123") == null)
        check(netflix.officialLink("http://www.netflix.com/title/123") == null)
        check(StreamingService.from(WatchProvider(15, "Hulu", null)) == null)
        check(StreamingService.from(WatchProvider(10000, "Disney+", null)) == StreamingService.DISNEY)
        fun app(pkg: String) = AppEntry(ComponentName(pkg, "$pkg.Main"), Intent.CATEGORY_LEANBACK_LAUNCHER, pkg, "")
        val netflixTv = app("com.netflix.ninja")
        check(netflix.installed(listOf(app("com.netflix.mediaclient"), netflixTv)) == netflixTv)
        check(netflix.installed(listOf(app("com.example.netflix"))) == null)
        val series = title(MediaKind.SERIES, 42, "Série", null)
        val episode = StreamingTarget(series, 2, 3)
        check(StreamingService.stremioLink(episode, "tt1234567").toString() ==
            "stremio:///detail/series/tt1234567/tt1234567:2:3")
        check(StreamingService.stremioLink(StreamingTarget(series), "tt1234567").toString() ==
            "stremio:///detail/series/tt1234567")
        check(StreamingService.stremioLink(episode, "tv42") == null)
        check(episode.preferenceKey != StreamingTarget(series).preferenceKey)
    }

    private fun verifyMarathons() {
        check(context.packageName == targetContext.packageName + ".test")
        val target = targetContext
        val testId = "marathon-check-${UUID.randomUUID()}"
        val directory = File(target.cacheDir, testId).apply { check(mkdir()) }
        val data = object : ContextWrapper(target) {
            override fun getDatabasePath(name: String) = File(directory, name)

            override fun openOrCreateDatabase(
                name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?
            ): SQLiteDatabase = openOrCreateDatabase(name, mode, factory, null)

            override fun openOrCreateDatabase(
                name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?, errorHandler: DatabaseErrorHandler?
            ): SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name).path, factory, errorHandler)

            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                target.getSharedPreferences("$testId-$name", mode)

            override fun deleteDatabase(name: String) = SQLiteDatabase.deleteDatabase(getDatabasePath(name))
        }
        val preferencesName = "cineos-marathons"
        val preferences = data.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
        val databaseName = "cineos-personal.db"
        val backupFile = File(directory, "backup.json")
        val oldBackupFile = File(directory, "backup-v1.json")
        val cacheDirectory = File(directory, "cache")
        val legacySession = "14700fe2-958f-44de-80eb-08f2c07205f9"
        fun withStore(checks: (PersonalStore) -> Unit) {
            val store = PersonalStore::class.java.getDeclaredConstructor(Context::class.java)
                .apply { isAccessible = true }.newInstance(data)
            try {
                checks(store)
            } finally {
                store.close()
            }
        }

        try {
            val cache = CatalogCache(cacheDirectory, 8L, 6)
            cache.write("first", byteArrayOf(1, 2, 3, 4))
            check(cache.read("first")?.bytes?.size == 4)
            check(cacheDirectory.listFiles()?.single()?.setLastModified(1) == true)
            cache.write("second", byteArrayOf(5, 6, 7, 8, 9))
            check(cache.read("first") == null && cache.read("second")?.bytes?.first() == 5.toByte())
            cache.write("oversize", ByteArray(7))
            check(cache.read("oversize") == null)
            fun age(days: Int) = check(cacheDirectory.listFiles()?.single()?.setLastModified(System.currentTimeMillis() - days * 86_400_000L) == true)
            age(179)
            check(cache.has("second") && cache.read("second") != null)
            age(180)
            check(!cache.has("second") && cache.read("second") == null && cacheDirectory.listFiles()?.size == 0) { "O cache passou de seis meses." }
            cache.write("old", byteArrayOf(1))
            age(181)
            check(CatalogCache(cacheDirectory, 8L, 6).read("another") == null && cacheDirectory.listFiles()?.size == 0)
            // What the last version left is still good, and the new answers take much less room.
            val answer = """{"title":"Filme","overview":"${"a mesma frase ".repeat(400)}"}""".toByteArray()
            CatalogCache(cacheDirectory, 100_000L, 50_000).write("plain", answer)
            val packed = CatalogCache(cacheDirectory, 100_000L, 50_000, packed = true)
            packed.write("packed", answer)
            check(packed.read("plain")?.bytes.contentEquals(answer) && packed.read("packed")?.bytes.contentEquals(answer))
            check(cacheDirectory.listFiles().orEmpty().minOf { it.length() } < answer.size / 5) { "A resposta não foi compactada." }
            cacheDirectory.listFiles()?.forEach { it.delete() }
            // Many small ones, to see that the count kept in memory follows what is on the disk.
            val small = CatalogCache(cacheDirectory, 100L, 10)
            repeat(60) { small.write("${it % 40}", ByteArray(5 + it % 5)) }
            check(cacheDirectory.listFiles().orEmpty().sumOf { it.length() } in 60..100) { "O cache passou do tamanho." }
            cacheDirectory.listFiles()?.forEach { it.delete() }

            val early = MarathonItem(title(MediaKind.MOVIE, 1, "Filme antigo", "2000-01-02"))
            val movie = MarathonItem(title(MediaKind.MOVIE, 2, "Filme recente", "2011-01-02"))
            val series = MarathonItem(title(MediaKind.SERIES, 3, "Série", "2005-11-01"))
            val episode = MarathonItem(series.title, 2, 3, "Episódio", date = LocalDate.parse("2008-11-01"))
            val unknown = MarathonItem(title(MediaKind.MOVIE, 4, "Sem data", null))
            val saga = Marathon(name = "Ordem personalizada", description = "", items = listOf(movie, episode, unknown, early, series))
            val legacy = MarathonJson.encode(listOf(saga))
            legacy.getJSONObject(0).apply { remove("order"); remove("spoilerFree") }
            check(preferences.edit().putString("collections", legacy.toString()).commit()) {
                "Não foi possível gravar as preferências de teste"
            }
            data.openOrCreateDatabase(databaseName, Context.MODE_PRIVATE, null).use { db ->
                db.execSQL("CREATE TABLE personal_records (kind TEXT NOT NULL, tmdb_id INTEGER NOT NULL, name TEXT NOT NULL, " +
                    "year TEXT NOT NULL, poster TEXT, status TEXT, half_stars INTEGER, favorite INTEGER NOT NULL," +
                    " progress INTEGER, note TEXT NOT NULL, modified INTEGER NOT NULL, PRIMARY KEY (kind, tmdb_id))")
                db.execSQL("CREATE TABLE viewing_sessions (session_id TEXT PRIMARY KEY, kind TEXT NOT NULL," +
                    " tmdb_id INTEGER NOT NULL, watched_on TEXT NOT NULL)")
                db.execSQL("INSERT INTO personal_records VALUES ('movie',1,'Filme antigo','2000',NULL,'WANT',NULL,0,NULL,'',1)")
                db.execSQL("INSERT INTO viewing_sessions VALUES (?, 'movie', 1, '2020-01-02')", arrayOf(legacySession))
                db.version = 1
            }

            val date = LocalDate.parse("2026-12-05")
            withStore { db ->
                val migrated = db.marathons().single()
                check(migrated.id == saga.id && migrated.orderedItems.map { it.key } == saga.items.map { it.key })
                check(db.snapshot().records.single().status == ViewingStatus.WANT)
                check(db.snapshot().sessions.single().let { it.id == legacySession && it.episode == null })
                db.editMarathons { all -> all.map { it.copy(order = MarathonOrder.RELEASE, spoilerFree = true) } }
                val ordered = db.marathons().single()
                check(ordered.orderedItems.map { it.key } == listOf(early, series, episode, movie, unknown).map { it.key })
                check(ordered.next?.key == early.key && ordered.cover == null)
                val feed = HomeFeed(db.snapshot(), listOf(ordered))
                check(feed.highlights(HomeFeed.Discovery(trending = listOf(movie.title))).all { it.hidden })
                check(feed.card(series.title).hidden)
                db.completeMarathonItem(saga.id, episode.key, date)
                db.completeMarathonItem(saga.id, episode.key, date)
                check(db.snapshot().sessions.filter { it.id != legacySession }.single().episode == EpisodeViewing(2, 3, "Episódio"))
                check(db.snapshot().records.first { it.key == series.title.key }.status == null)
                db.completeMarathonItem(saga.id, early.key, date)
                check(db.summary(early.title.key).record?.status == ViewingStatus.WATCHED)
                check(db.marathons().single().next?.key == series.key)
                db.editMarathons { all -> all.map { entry ->
                    entry.copy(order = MarathonOrder.MANUAL, items = entry.items.reversed())
                } }
            }

            withStore { db ->
                val persisted = db.marathons().single()
                check(persisted.spoilerFree && persisted.completed == 2 && persisted.order == MarathonOrder.MANUAL)
                check(persisted.orderedItems.map { it.key } == saga.items.asReversed().map { it.key })
                val resolver = target.contentResolver
                val uri = Uri.fromFile(backupFile)
                PersonalFiles.writeBackup(resolver, uri, db.backup())
                val backup = PersonalFiles.readBackup(resolver, uri)
                check(backup.marathons.single() == persisted)
                check(backup.personal.sessions.any { it.episode == EpisodeViewing(2, 3, "Episódio") })
                val oldJson = JSONObject(backupFile.readText()).apply {
                    put("version", 1).put("sessions", JSONArray().put(JSONObject()
                        .put("session_id", legacySession).put("kind", "movie").put("tmdb_id", 1)
                        .put("watched_on", "2020-01-02")))
                    remove("marathons")
                }
                oldBackupFile.writeText(oldJson.toString())
                val oldBackup = PersonalFiles.readBackup(resolver, Uri.fromFile(oldBackupFile))
                check(oldBackup.marathons.isEmpty() && oldBackup.personal.sessions.single().id == legacySession)
                check(db.merge(backup) == ImportCount(0, 0, 0))
                db.editMarathons { emptyList() }
                check(db.merge(backup).marathons == 1)
                check(db.marathons().single() == persisted)
                verifyFinish(db)
                verifyWatching(db, data)
                db.merge(oldBackup)
                check(db.marathons().single() == persisted)
            }
            check(data.deleteDatabase(databaseName))
            check(preferences.edit().remove("collections").commit())
            withStore { db ->
                val resolver = target.contentResolver
                val old = PersonalFiles.readBackup(resolver, Uri.fromFile(oldBackupFile))
                val latest = PersonalFiles.readBackup(resolver, Uri.fromFile(backupFile))
                check(db.merge(old).sessions == 1)
                check(db.merge(latest) == ImportCount(0, 2, 1))
                check(db.backup().marathons == latest.marathons)
                check(db.snapshot().sessions.toSet() == latest.personal.sessions.toSet())
                oldBackupFile.writeText("{\"format\":\"invalid\"}")
                check(runCatching { PersonalFiles.readBackup(resolver, Uri.fromFile(oldBackupFile)) }
                    .exceptionOrNull() is PersonalFiles.InvalidBackup)
                db.bindTmdb(42)
                db.edit(series.title) { it.copy(note = "Local", progress = 25) }
                val imported = TmdbRemoteEntry(series.title, TmdbMarks(7.5, favorite = true, watchlist = true))
                check(db.applyTmdb(42, mapOf(series.title.key to imported)))
                check(db.summary(series.title.key).record?.let {
                    it.tmdbRating == 7.5 && it.watchlisted && it.note == "Local" && it.progress == 25
                } == true)
                check(db.snapshot().sessions.any { it.episode == EpisodeViewing(2, 3, "Episódio") })
                db.edit(series.title) { it.copy(halfStars = 9, tmdbRating = 9.0, favorite = false) }
                db.applyTmdb(42, mapOf(series.title.key to imported.copy(marks = TmdbMarks(6.0))))
                val pending = db.pendingTmdb(42, 40).first { it.key == series.title.key }
                check(pending.fields == TmdbField.RATING.bit or TmdbField.FAVORITE.bit)
                check(pending.marks.rating == 9.0 && !pending.marks.favorite && !pending.marks.watchlist)
                verifyExactRatings(db)
                db.acknowledgeTmdb(42, series.title.key, TmdbField.RATING, 8.0)
                check(db.pendingTmdb(42, 40).first { it.key == series.title.key }.fields and TmdbField.RATING.bit != 0)
                check(PersonalFiles.parseBackup(PersonalFiles.encodeBackup(db.backup())).personal.records.any {
                    it.key == series.title.key && it.tmdbRating == 9.0 && it.note == "Local"
                })
                verifyRenewal(db, series.title)
            }
            withStore { db ->
                check(db.pendingTmdb(42, 40).any { it.key == series.title.key })
                check(db.pendingTmdb(41, 40).isEmpty())
            }
        } finally {
            data.deleteDatabase(databaseName)
            for (name in listOf(preferencesName, "cineos-now-watching", "cineos-series-progress")) target.deleteSharedPreferences("$testId-$name")
            backupFile.delete()
            oldBackupFile.delete()
            cacheDirectory.listFiles()?.forEach(File::delete)
            cacheDirectory.delete()
            directory.delete()
        }
    }

    /** TMDB only keeps halves, and what it answers must not take the exact rating away. */
    private fun verifyExactRatings(db: PersonalStore) {
        val film = title(MediaKind.MOVIE, 501, "Nota quebrada", "2024-03-01")
        fun remote(value: Double?) = db.pendingTmdb(42, 40).associate { it.key to TmdbRemoteEntry(film, it.marks) } +
            (film.key to TmdbRemoteEntry(film, TmdbMarks(value)))
        fun rating() = db.summary(film.key).record?.tmdbRating
        db.edit(film) { it.rated(7.7) }
        val sent = db.pendingTmdb(42, 40).first { it.key == film.key }
        check(sent.fields == TmdbField.RATING.bit && sent.marks.rating == 7.5)
        db.acknowledgeTmdb(42, film.key, TmdbField.RATING, 7.5)
        check(db.pendingTmdb(42, 40).none { it.key == film.key })
        db.applyTmdb(42, remote(7.5))
        check(rating() == 7.7)
        // Another half is a new rating, made outside the CineOS.
        db.applyTmdb(42, remote(9.0))
        check(rating() == 9.0 && db.summary(film.key).record?.halfStars == 9)
        db.edit(film) { it.rated(9.2) }
        check(db.pendingTmdb(42, 40).none { it.key == film.key } && rating() == 9.2 && db.ratings()[film.key] == 9.2)
        val copy = PersonalFiles.parseBackup(PersonalFiles.encodeBackup(db.backup())).personal.records.first { it.key == film.key }
        check(copy.tmdbRating == 9.2 && copy.halfStars == 9)
        check(Rating.of(Rating.MAX) == 10.0 && Rating.tenths(7.7) == 77 && ratingText(9.0) == "9")
        db.edit(film) { it.rated(null) }
        db.acknowledgeTmdb(42, film.key, TmdbField.RATING, null)
    }

    /** The name and the pictures follow TMDB. What the viewer wrote, chose or watched stays as it was. */
    private fun verifyRenewal(db: PersonalStore, known: CatalogTitle) {
        val before = db.backup()
        val renewed = known.copy(title = "Nome novo", year = "2006", poster = "/novo.jpg", backdrop = "/cena.jpg")
        db.renew(renewed)
        val after = db.backup()
        check(after.personal.sessions == before.personal.sessions)
        for (record in before.personal.records) check(after.personal.records.single { it.key == record.key } ==
            if (record.key == known.key) record.copy(title = record.title.copy(title = "Nome novo", year = "2006", poster = "/novo.jpg")) else record)
        check(before.marathons.any { saga -> saga.items.any { it.title.key == known.key } })
        check(after.marathons == before.marathons.map { saga ->
            saga.copy(items = saga.items.map { if (it.title.key == known.key) it.copy(title = renewed.copy(releaseDate = it.title.releaseDate)) else it })
        })
        db.renew(title(MediaKind.MOVIE, 999, "Fora da biblioteca", null))
        check(db.backup() == after)
    }

    private fun verifyStatistics() {
        val film = title(MediaKind.MOVIE, 1, "Filme", "2020-01-01")
        val other = title(MediaKind.MOVIE, 2, "Sem data", "2021-01-01")
        val series = title(MediaKind.SERIES, 3, "Série", "2022-01-01")
        fun session(id: String, title: CatalogTitle, day: String, episode: Int? = null) =
            ViewingSession(id, title.key, LocalDate.parse(day), episode?.let { EpisodeViewing(1, it, null) })
        val history = PersonalSnapshot(
            listOf(PersonalRecord(film, ViewingStatus.WATCHED).rated(8.4), PersonalRecord(other, ViewingStatus.WATCHED), PersonalRecord(series, progress = 50)),
            listOf(session("a", film, "2026-03-01"), session("b", film, "2026-03-09"), session("c", series, "2026-04-02", 1), session("d", film, "2025-01-01")),
        )
        val facts = mapOf(film.key to TitleFacts(120, null, listOf("Drama"), listOf("Alguém"), emptyList()),
            other.key to TitleFacts(90, null, listOf("Drama"), listOf("Alguém"), emptyList()), series.key to TitleFacts(30, 10, listOf("Comédia"), emptyList(), emptyList()))
        val year = Statistics(history, facts, 2026)
        check(year.filmCount == 2 && year.episodeCount == 1 && year.minutes == 270 && year.busiest == java.time.Month.MARCH)
        check(year.genres.map { it.name to it.count } == listOf(genreName("Comédia") to 1, "Drama" to 1) && year.best.single().tmdbRating == 8.4)
        val all = Statistics(history, facts, null)
        // Half of ten episodes, and one film without a date.
        check(all.filmCount == 4 && all.episodeCount == 5 && all.minutes == 3 * 120 + 90 + 5 * 30 && all.directors.single().count == 2)
        check(Statistics.years(history) == listOf(2026, 2025) && Statistics(history, facts, 2024).isEmpty)
    }

    /** Assistir marks the title, and only real time outside the CineOS brings the question. */
    private fun verifyWatching(db: PersonalStore, data: Context) {
        var clock = 1_800_000_000_000L
        fun watching() = NowWatching(data, { db }, { clock })
        fun status(title: CatalogTitle) = db.summary(title.key).record?.status
        val film = title(MediaKind.MOVIE, 701, "Aberto pelo Assistir", "2024-01-01")
        val first = watching()
        runBlocking { first.started(StreamingTarget(film)).join() }
        check(status(film) == ViewingStatus.WATCHING && first.question() == null)
        // One minute away and then a long time inside the CineOS is not an evening.
        first.left()
        clock += 60_000
        first.returned()
        clock += 10 * 60_000
        check(first.question() == null)
        first.left()
        clock += 100 * 60_000
        // The process may not survive the film.
        val back = watching()
        back.returned()
        val question = checkNotNull(back.question()) { "A pergunta não voltou." }
        check(question.target.title.key == film.key && question.target.episode == null && question.before == Playing.Before(null, false))
        back.asked()
        check(back.question() == null)
        back.undo(question)
        back.answered(question)
        check(db.summary(film.key).record == null)
        clock += 100 * 60_000
        check(back.question() == null && watching().question() == null)
        // Seeing something again leaves it as seen, and what was wanted returns to the list.
        db.edit(film) { it.copy(status = ViewingStatus.WATCHED) }
        runBlocking { back.started(StreamingTarget(film)).join() }
        check(status(film) == ViewingStatus.WATCHED)
        db.edit(film) { it.copy(status = ViewingStatus.WANT, watchlisted = true) }
        runBlocking { watching().started(StreamingTarget(film, found = true)).join() }
        check(status(film) == ViewingStatus.WATCHING && db.summary(film.key).record?.watchlisted == false)
        db.edit(film) { it.copy(status = null, watchlisted = false) }
        check(db.summary(film.key).record == null)
    }

    /** Only shown. No answer is given, so the library of this TV stays as it is. */
    private fun verifyFinishedWindow() {
        val activity = openLauncher()
        val series = title(MediaKind.SERIES, 1399, "Game of Thrones", "2011-04-17")
        val scope = MainScope()
        try {
            runOnMainSync {
                activity.askIfFinished(scope, Playing(StreamingTarget(series, 2, 5), System.currentTimeMillis(), Playing.Before(null, false))) {}
            }
            waitForIdleSync()
            Thread.sleep(8_000)
            runOnMainSync {
                val sheet = checkNotNull(Sheet.of(activity))
                check(sheet.list.findFocus()?.tag == activity.getString(R.string.finished_yes))
                sheet.back()
                check(Sheet.of(activity) == null)
            }
        } finally {
            scope.cancel()
        }
    }

    /** What is written on the windows of the app, and the keys that change it. */
    private inner class Screen(private val activity: Activity) {
        fun views(): Sequence<View> = windows().asSequence().flatMap(::shown)

        private fun shown(view: View): Sequence<View> = when {
            view.visibility != View.VISIBLE -> emptySequence()
            view is ViewGroup -> sequenceOf(view) + (0 until view.childCount).asSequence().flatMap { shown(view.getChildAt(it)) }
            else -> sequenceOf(view)
        }

        // A dialog has a window of its own, and only the newer versions of Android list them.
        @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
        private fun windows(): List<View> = if (Build.VERSION.SDK_INT >= 29) WindowInspector.getGlobalWindowViews() else {
            val all = Class.forName("android.view.WindowManagerGlobal")
            val global = all.getMethod("getInstance").invoke(null)
            val view = all.getMethod("getRootView", String::class.java)
            (all.getMethod("getViewRootNames").invoke(global) as Array<*>).mapNotNull { view.invoke(global, it) as? View }
        }

        fun says(id: Int): Boolean {
            var found = false
            runOnMainSync { found = views().any { (it as? TextView)?.text?.toString() == activity.getString(id) } }
            return found
        }

        fun expect(id: Int) {
            val limit = SystemClock.uptimeMillis() + 15_000
            while (!says(id)) {
                check(SystemClock.uptimeMillis() < limit) { "A tela não chegou a: ${activity.getString(id)}" }
                Thread.sleep(200)
            }
            waitForIdleSync()
        }

        /** For what is not one key away from the focus. */
        fun tap(id: Int) {
            waitForIdleSync()
            runOnMainSync {
                val label = views().first { (it as? TextView)?.text?.toString() == activity.getString(id) }
                generateSequence(label) { it.parent as? View }.first { it.hasOnClickListeners() }.performClick()
            }
            waitForIdleSync()
        }

        fun press(vararg keys: Int) = keys.forEach {
            sendKeyDownUpSync(it)
            Thread.sleep(400)
        }
    }

    /** Each key does what it always does on the page, and the card follows it to the end. */
    private fun verifyTour() {
        val activity = openLauncher(tour = true)
        val screen = Screen(activity)
        try {
            screen.expect(R.string.tutorial_welcome_text)
            screen.press(KeyEvent.KEYCODE_DPAD_CENTER)
            screen.expect(R.string.tutorial_dock_ok)
            // The shelves arrive after the apps, and only then there is somewhere to go down to.
            screen.expect(R.string.tutorial_down)
            screen.press(KeyEvent.KEYCODE_BACK)
            screen.expect(R.string.tutorial_welcome_text)
            screen.press(KeyEvent.KEYCODE_DPAD_CENTER)
            screen.expect(R.string.tutorial_down)
            // Whoever goes up first is called back to the shelves.
            screen.press(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_UP)
            screen.expect(R.string.tutorial_bar_clock)
            screen.press(KeyEvent.KEYCODE_BACK)
            screen.expect(R.string.tutorial_dock_ok)
            screen.press(KeyEvent.KEYCODE_DPAD_DOWN)
            screen.expect(R.string.tutorial_rows_ok)
            screen.press(KeyEvent.KEYCODE_DPAD_UP)
            screen.expect(R.string.tutorial_bar_clock)
            screen.press(KeyEvent.KEYCODE_BACK)
            screen.expect(R.string.guide_catalog_text)
            screen.press(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER)
            screen.expect(R.string.tutorial_ready_watch)
            check(Tour.pending(activity))
            screen.press(KeyEvent.KEYCODE_DPAD_CENTER)
            Thread.sleep(1_000)
            check(!screen.says(R.string.tutorial_ready_watch) && !Tour.pending(activity)) { "O tutorial não terminou." }
            runOnMainSync { check(activity.currentFocus != null) { "O Início ficou sem foco." } }
        } finally {
            runOnMainSync { activity.finish() }
        }
    }

    /** The phone is a socket on the address of the TV, and TMDB is an answer kept here. Neither one sees a real token. */
    private fun verifyPairing() {
        val repository = TmdbRepository.get(targetContext)
        check(!runBlocking { repository.configured() }) { "Só em um aparelho sem token, porque o teste apaga o que cadastra." }
        val token = "ficticio".repeat(8)
        URL.setURLStreamHandlerFactory { protocol ->
            if (protocol != "https") null else object : URLStreamHandler() {
                override fun openConnection(address: URL): URLConnection = Tmdb(address, setOf(token))
            }
        }
        val activity = openLauncher(tour = true)
        val screen = Screen(activity)
        fun open(): URI {
            screen.expect(R.string.guide_catalog_text)
            screen.press(KeyEvent.KEYCODE_DPAD_CENTER)
            screen.expect(R.string.pairing_options)
            screen.press(KeyEvent.KEYCODE_DPAD_CENTER)
            screen.expect(R.string.pairing_scan)
            lateinit var code: Bitmap
            runOnMainSync {
                val image = screen.views().filterIsInstance<ImageView>().first { it.contentDescription == activity.getString(R.string.pairing_scan) }
                code = (image.drawable as BitmapDrawable).bitmap
            }
            val pixels = IntArray(code.width * code.height)
            code.getPixels(pixels, 0, code.width, 0, 0, code.width, code.height)
            return URI(QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(code.width, code.height, pixels)))).text)
        }
        fun phone(page: URI, form: String? = null): String = Socket(page.host, page.port).use { socket ->
            socket.soTimeout = 40_000
            val request = buildString {
                append("${if (form == null) "GET" else "POST"} ${page.rawPath} HTTP/1.1\r\nHost: ${page.authority}\r\n")
                if (form != null) append("Origin: http://${page.authority}\r\nContent-Type: application/x-www-form-urlencoded\r\nContent-Length: ${form.length}\r\n")
                append("\r\n${form.orEmpty()}")
            }
            socket.getOutputStream().write(request.toByteArray())
            socket.getInputStream().bufferedReader().readText()
        }
        fun over(page: URI) {
            Thread.sleep(1_000)
            check(!screen.says(R.string.pairing_scan) && runCatching { phone(page) }.isFailure) { "O código continuou valendo." }
        }
        try {
            screen.expect(R.string.tutorial_welcome_text)
            screen.press(KeyEvent.KEYCODE_DPAD_CENTER)
            screen.expect(R.string.tutorial_down)
            screen.press(KeyEvent.KEYCODE_DPAD_DOWN)
            screen.expect(R.string.tutorial_rows_ok)
            screen.press(KeyEvent.KEYCODE_DPAD_UP)
            screen.expect(R.string.tutorial_bar_clock)
            screen.press(KeyEvent.KEYCODE_BACK)

            val cancelled = open()
            check(phone(cancelled).startsWith("HTTP/1.1 200"))
            screen.press(KeyEvent.KEYCODE_BACK)
            over(cancelled)

            val left = open()
            runOnMainSync { activity.startActivity(TmdbGuideActivity.open(activity)) }
            screen.expect(R.string.pairing_tutorial_hint)
            over(left)
            screen.press(KeyEvent.KEYCODE_BACK)
            Thread.sleep(1_000)

            val page = open()
            check(setOf(cancelled.path, left.path, page.path).size == 3) { "O código se repetiu." }
            check(phone(page, "token=${"errado".repeat(12)}").startsWith("HTTP/1.1 422"))
            check(screen.says(R.string.pairing_scan) && !runBlocking { repository.configured() }) { "O token errado mudou alguma coisa." }
            val answer = phone(page, "token=$token")
            check(answer.startsWith("HTTP/1.1 200") && token !in answer) { "O token certo não foi aceito." }
            // Nobody touches the remote from here to the last step.
            screen.expect(R.string.tutorial_ready_watch)
            over(page)
            check(runBlocking { repository.configured() })
            check(targetContext.dataDir.walk().filter { it.isFile && it.canRead() }.none { token in it.readText(Charsets.ISO_8859_1) }) { "O token ficou legível no aparelho." }
            runOnMainSync { check(activity.currentFocus != null) { "O último passo ficou sem foco." } }
        } finally {
            runBlocking { repository.updateToken(null) }
            runOnMainSync { activity.finish() }
        }
    }

    /** As the official APK, with a made-up token in it: nothing to set up, and the token of the viewer comes first when there is one. */
    private fun verifyBuiltIn() {
        val repository = TmdbRepository.get(targetContext)
        check(repository.builtIn == null && !runBlocking { repository.configured() }) { "Só em um aparelho sem token, porque o teste apaga o que cadastra." }
        val builtIn = "embutido".repeat(8)
        val own = "ficticio".repeat(8)
        val accepted = ConcurrentHashMap.newKeySet<String>().apply { add(builtIn); add(own) }
        val asked = ConcurrentHashMap.newKeySet<String>()
        val memory = targetContext.getSharedPreferences("cineos-tmdb-requests", Context.MODE_PRIVATE)
        val requests = AtomicInteger()
        val busy = AtomicBoolean()
        URL.setURLStreamHandlerFactory { protocol ->
            if (protocol != "https") null else object : URLStreamHandler() {
                override fun openConnection(address: URL): URLConnection = Tmdb(address, accepted, titles = true, busy = busy) {
                    asked += it
                    requests.incrementAndGet()
                }
            }
        }
        // Each search is new, so the answer never comes from the cache.
        fun search() = runBlocking { repository.page(null, "busca ${UUID.randomUUID()}", 1) }
        repository.builtIn = TmdbKey.builtIn(builtIn)
        val activity = openLauncher(tour = true)
        val screen = Screen(activity)
        try {
            screen.expect(R.string.tutorial_welcome_text)
            screen.press(KeyEvent.KEYCODE_DPAD_CENTER)
            screen.expect(R.string.tutorial_down)
            screen.press(KeyEvent.KEYCODE_DPAD_DOWN)
            screen.expect(R.string.tutorial_rows_ok)
            screen.press(KeyEvent.KEYCODE_DPAD_UP)
            screen.expect(R.string.tutorial_bar_clock)
            screen.press(KeyEvent.KEYCODE_BACK)
            // The walk ends here, without a word about tokens.
            screen.expect(R.string.tutorial_ready_watch)
            screen.press(KeyEvent.KEYCODE_DPAD_CENTER)
            Thread.sleep(1_000)
            check(!Tour.pending(activity)) { "O tutorial não terminou." }
            check(runBlocking { repository.examples() }.isEmpty()) { "Os exemplos continuaram com o catálogo ligado." }
            check(search().value?.titles?.single()?.title == "Filme do catálogo" && asked.toSet() == setOf(builtIn))

            runOnMainSync { (activity as MainActivity).openCineOsSettings() }
            screen.expect(R.string.settings_catalog)
            repeat(3) { screen.press(KeyEvent.KEYCODE_DPAD_DOWN) }
            screen.expect(R.string.tmdb_own_detail)
            check(!screen.says(R.string.tmdb_own_undo) && !screen.says(R.string.tmdb_configure))
            screen.tap(R.string.tmdb_own)
            screen.expect(R.string.pairing_manual)
            screen.tap(R.string.pairing_manual)
            screen.expect(R.string.tmdb_token_help)
            check(!screen.says(R.string.tmdb_remove)) { "Não há token da pessoa para remover." }
            runOnMainSync { screen.views().filterIsInstance<EditText>().single().setText(own) }
            screen.tap(R.string.tmdb_connect)
            screen.expect(R.string.tmdb_own_active)
            screen.expect(R.string.tmdb_own_undo)
            asked.clear()
            check(repository.hasOwnToken && search().error == null && asked.toSet() == setOf(own)) { "O token da pessoa não teve precedência." }

            accepted -= own
            check(search().error == CatalogError.INVALID_TOKEN) { "A recusa do token da pessoa ficou sem aviso." }
            screen.tap(R.string.tmdb_own_undo)
            screen.expect(R.string.tmdb_own_detail)
            asked.clear()
            check(!repository.hasOwnToken && search().error == null && asked.toSet() == setOf(builtIn)) { "O catálogo não voltou ao token do CineOS." }
            runOnMainSync { check(activity.currentFocus != null) { "As Configurações ficaram sem foco." } }

            accepted.clear()
            check(search().error == CatalogError.BUILT_IN_REFUSED)
            asked.clear()
            check(search().error == CatalogError.BUILT_IN_REFUSED && asked.isEmpty()) { "O CineOS insistiu com um token recusado." }
            // From here on it is as if there were no token in the APK, except that the page says why.
            check(!repository.ready && !runBlocking { repository.configured() } && runBlocking { repository.examples() }.size == 14)
            runOnMainSync { activity.startActivity(TmdbGuideActivity.open(activity)) }
            screen.expect(R.string.tmdb_built_in_refused)
            screen.expect(R.string.pairing_tutorial_hint)
            screen.press(KeyEvent.KEYCODE_BACK)
            // The token of the viewer is the way out, and it does not wait for the pause above.
            accepted += own
            check(runBlocking { repository.updateToken(own) } == null && search().error == null)
            accepted += builtIn
            check(runBlocking { repository.updateToken(null) } == null && search().error == null && repository.ready) { "O token do CineOS não voltou a valer." }

            verifyPatience(activity, screen, requests)

            // The same question twice is one request, and a page that lost its mind stops at the limit.
            requests.set(0)
            repeat(20) { check(runBlocking { repository.page(null, "sempre a mesma", 1) }.error == null) }
            check(requests.get() == 1) { "A resposta guardada não foi usada: ${requests.get()} consultas." }
            requests.set(0)
            val began = SystemClock.elapsedRealtime()
            runBlocking { withTimeoutOrNull(12_000) { List(1_000) { async { repository.page(null, "tempestade ${UUID.randomUUID()}", 1) } }.awaitAll() } }
            val most = 121 + (SystemClock.elapsedRealtime() - began) / 1_000
            check(requests.get() in 10..most) { "Foram ${requests.get()} consultas, com o limite em $most." }

            // When TMDB asks for silence, it gets silence, however many pages ask.
            busy.set(true)
            check(search().error == CatalogError.RATE_LIMIT) { "O aviso do TMDB passou em branco." }
            requests.set(0)
            repeat(30) { check(search().error == CatalogError.RATE_LIMIT) }
            check(requests.get() == 0) { "O CineOS insistiu depois do 429: ${requests.get()} consultas." }
            check(runBlocking { repository.updateToken(own) } == CatalogError.RATE_LIMIT && requests.get() == 0)
            check(memory.getLong("paused", 0) > System.currentTimeMillis()) { "A pausa se perde quando o CineOS fecha." }
        } finally {
            runBlocking { repository.updateToken(null) }
            // The next suite starts without the pause and without the storm.
            memory.edit().clear().commit()
            repository.builtIn = null
            runOnMainSync { activity.finish() }
        }
    }

    /** A word is one request, however many letters it has, and the suggestions only ask for the rows that someone gets to. */
    private fun verifyPatience(activity: Activity, screen: Screen, requests: AtomicInteger) {
        fun <T : Any> wait(what: String, find: () -> T?): T {
            val limit = SystemClock.uptimeMillis() + 15_000
            while (true) {
                var found: T? = null
                runOnMainSync { found = find() }
                found?.let { return it }
                check(SystemClock.uptimeMillis() < limit) { what }
                Thread.sleep(20)
            }
        }
        runOnMainSync { activity.startActivity(SearchActivity.open(activity)) }
        val field = wait("A busca não abriu.") { screen.views().filterIsInstance<EditText>().firstOrNull() }
        Thread.sleep(2_500)
        requests.set(0)
        for (letters in 2..6) {
            runOnMainSync { field.setText("matrix".take(letters)) }
            Thread.sleep(200)
        }
        Thread.sleep(2_500)
        check(requests.get() == 1) { "Uma palavra virou ${requests.get()} consultas." }
        requests.set(0)
        runOnMainSync {
            field.setText("matrix 2")
            field.onEditorAction(EditorInfo.IME_ACTION_SEARCH)
        }
        val sent = SystemClock.uptimeMillis()
        wait("A tecla de busca não procurou.") { requests.get().takeIf { it == 1 } }
        check(SystemClock.uptimeMillis() - sent < 800) { "A tecla de busca esperou a pausa da digitação." }

        runOnMainSync { activity.startActivity(Intent(activity, RecommendationsActivity::class.java)) }
        fun rows() = screen.views().count { it is Shelf && it.context is RecommendationsActivity && it.items.isNotEmpty() }
        wait("As sugestões não chegaram.") { rows().takeIf { it >= 2 } }
        Thread.sleep(2_000)
        runOnMainSync { check(rows() == 2) { "As sugestões carregaram ${rows()} fileiras antes de alguém descer." } }
        screen.press(KeyEvent.KEYCODE_DPAD_DOWN)
        wait("A fileira seguinte não chegou.") { rows().takeIf { it >= 3 } }
    }

    /** Takes some tokens and refuses the others. With [titles], it has one film and one series, and they answer everything. */
    private class Tmdb(address: URL, private val accepted: Set<String>, private val titles: Boolean = false,
                       private val busy: AtomicBoolean = AtomicBoolean(), private val asked: (String) -> Unit = {}) : HttpsURLConnection(address) {
        private var credential: String? = null
        private val known get() = url.host == "api.themoviedb.org" && (titles || url.path == "/3/configuration")
        override fun setRequestProperty(key: String, value: String?) { if (key == "Authorization") credential = value?.removePrefix("Bearer ") }
        override fun getResponseCode(): Int {
            val token = credential ?: return 404
            asked(token)
            return if (busy.get()) 429 else if (token !in accepted) 401 else if (known) 200 else 404
        }
        override fun getContentLength() = -1
        override fun getHeaderField(name: String?): String? = null
        override fun getInputStream() = (if (titles) """{"images":{},"genres":[],"total_pages":1,"results":[
            {"id":11,"media_type":"movie","title":"Filme do catálogo","name":"Série do catálogo","release_date":"2026-01-02","first_air_date":"2026-01-02"}]}"""
            else """{"images":{}}""").byteInputStream()
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getCipherSuite() = ""
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate> = emptyArray()
    }

    private fun verifyFinish(db: PersonalStore) {
        val series = title(MediaKind.SERIES, 601, "Em maratona", "2023-01-01")
        val saga = Marathon(name = "Duas", description = "", items = listOf(MarathonItem(series, 1, 1), MarathonItem(series, 1, 2)))
        db.editMarathons { it + saga }
        db.finish(series, EpisodeViewing(1, 1, "Um"), LocalDate.parse("2026-12-20"))
        check(db.marathons().first { it.id == saga.id }.next?.episode == 2)
        check(db.snapshot().sessions.single { it.key == series.key }.episode == EpisodeViewing(1, 1, "Um"))
        db.editMarathons { all -> all.filterNot { it.id == saga.id } }
        db.removeSession(db.snapshot().sessions.single { it.key == series.key })
        check(db.summary(series.key).record == null)
    }

    private fun title(kind: MediaKind, id: Int, name: String, date: String?) =
        CatalogTitle(MediaKey(kind, id), name, date?.take(4).orEmpty(), null, releaseDate = date?.let(LocalDate::parse))
}

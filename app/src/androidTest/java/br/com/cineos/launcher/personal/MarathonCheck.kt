package br.com.cineos.launcher.personal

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
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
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
import br.com.cineos.launcher.catalog.CatalogTitle
import br.com.cineos.launcher.catalog.Examples
import br.com.cineos.launcher.catalog.MediaKey
import br.com.cineos.launcher.catalog.MediaKind
import br.com.cineos.launcher.catalog.RecommendationFeedback
import br.com.cineos.launcher.catalog.RecommendationInput
import br.com.cineos.launcher.catalog.RecommendationProfile
import br.com.cineos.launcher.catalog.RecommendationTraits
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
import br.com.cineos.launcher.ui.Tour
import br.com.cineos.launcher.ui.sheet
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.ArrayBlockingQueue
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking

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

    /** Each key does what it always does on the page, and the card follows it to the end. */
    private fun verifyTour() {
        val activity = openLauncher(tour = true)
        fun texts(view: View): Sequence<CharSequence> = when {
            view.visibility != View.VISIBLE -> emptySequence()
            view is ViewGroup -> (0 until view.childCount).asSequence().flatMap { texts(view.getChildAt(it)) }
            else -> listOfNotNull((view as? TextView)?.text).asSequence()
        }
        fun says(id: Int): Boolean {
            var found = false
            runOnMainSync { found = texts(activity.window.decorView).any { it.toString() == activity.getString(id) } }
            return found
        }
        fun expect(id: Int) {
            val limit = SystemClock.uptimeMillis() + 15_000
            while (!says(id)) {
                check(SystemClock.uptimeMillis() < limit) { "O tutorial não chegou a: ${activity.getString(id)}" }
                Thread.sleep(200)
            }
            waitForIdleSync()
        }
        fun press(vararg keys: Int) = keys.forEach {
            sendKeyDownUpSync(it)
            Thread.sleep(400)
        }
        try {
            expect(R.string.tutorial_welcome_text)
            press(KeyEvent.KEYCODE_DPAD_CENTER)
            expect(R.string.tutorial_dock_ok)
            // The shelves arrive after the apps, and only then there is somewhere to go down to.
            expect(R.string.tutorial_down)
            press(KeyEvent.KEYCODE_BACK)
            expect(R.string.tutorial_welcome_text)
            press(KeyEvent.KEYCODE_DPAD_CENTER)
            expect(R.string.tutorial_down)
            // Whoever goes up first is called back to the shelves.
            press(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_UP)
            expect(R.string.tutorial_bar_clock)
            press(KeyEvent.KEYCODE_BACK)
            expect(R.string.tutorial_dock_ok)
            press(KeyEvent.KEYCODE_DPAD_DOWN)
            expect(R.string.tutorial_rows_ok)
            press(KeyEvent.KEYCODE_DPAD_UP)
            expect(R.string.tutorial_bar_clock)
            press(KeyEvent.KEYCODE_BACK)
            expect(R.string.guide_catalog_text)
            press(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER)
            expect(R.string.tutorial_ready_watch)
            check(Tour.pending(activity))
            press(KeyEvent.KEYCODE_DPAD_CENTER)
            Thread.sleep(1_000)
            check(!says(R.string.tutorial_ready_watch) && !Tour.pending(activity)) { "O tutorial não terminou." }
            runOnMainSync { check(activity.currentFocus != null) { "O Início ficou sem foco." } }
        } finally {
            runOnMainSync { activity.finish() }
        }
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

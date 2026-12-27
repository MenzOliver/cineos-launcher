package br.com.cineos.launcher

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.sqlite.SQLiteException
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.Toast
import br.com.cineos.launcher.apps.AppEntry
import br.com.cineos.launcher.apps.AppInventory
import br.com.cineos.launcher.apps.AppStore
import br.com.cineos.launcher.apps.Backdrop
import br.com.cineos.launcher.apps.BackdropStore
import br.com.cineos.launcher.apps.LauncherPreferences
import br.com.cineos.launcher.catalog.Examples
import br.com.cineos.launcher.catalog.HomePicks
import br.com.cineos.launcher.catalog.Pick
import br.com.cineos.launcher.catalog.RecommendationInput
import br.com.cineos.launcher.catalog.RecommendationProfileStore
import br.com.cineos.launcher.catalog.TmdbSetup
import br.com.cineos.launcher.catalog.TitleActivity
import br.com.cineos.launcher.catalog.TmdbAccountActivity
import br.com.cineos.launcher.catalog.TmdbRepository
import br.com.cineos.launcher.marathon.MarathonActivity
import br.com.cineos.launcher.marathon.MarathonStore
import br.com.cineos.launcher.personal.PersonalEditor
import br.com.cineos.launcher.personal.PersonalActivity
import br.com.cineos.launcher.personal.PersonalSnapshot
import br.com.cineos.launcher.personal.PersonalStore
import br.com.cineos.launcher.personal.SeriesProgress
import br.com.cineos.launcher.personal.TitleCopies
import br.com.cineos.launcher.streaming.StreamingService
import br.com.cineos.launcher.streaming.StreamingSetup
import br.com.cineos.launcher.ui.AppArtwork
import br.com.cineos.launcher.ui.AppsPage
import br.com.cineos.launcher.ui.Cinema
import br.com.cineos.launcher.ui.CinemaActivity
import br.com.cineos.launcher.ui.CinemaTab
import br.com.cineos.launcher.ui.CinematicHome
import br.com.cineos.launcher.ui.HomeFeed
import br.com.cineos.launcher.ui.LauncherMenus
import br.com.cineos.launcher.ui.SceneView
import br.com.cineos.launcher.ui.SettingsPage
import br.com.cineos.launcher.ui.SheetRow
import br.com.cineos.launcher.ui.Tour
import br.com.cineos.launcher.ui.chooseCountry
import br.com.cineos.launcher.ui.languageRows
import br.com.cineos.launcher.ui.openFireTv
import br.com.cineos.launcher.ui.Sheet
import br.com.cineos.launcher.ui.SheetArt
import br.com.cineos.launcher.ui.SheetPage
import br.com.cineos.launcher.ui.sheet
import br.com.cineos.launcher.ui.OrderPanel
import br.com.cineos.launcher.ui.RoundedArt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate
import android.graphics.drawable.Drawable

class MainActivity : CinemaActivity() {
    private val scope = MainScope()
    private val refreshRequests = Channel<Unit>(Channel.CONFLATED)
    private val firstInventoryFrame = CompletableDeferred<Unit>()
    private val preferencesReady = CompletableDeferred<Unit>()
    private val startedAt = SystemClock.elapsedRealtime()
    private val tv by lazy { Cinema(this) }
    private val tmdb by lazy { TmdbRepository.get(this) }
    private val inventory by lazy { AppInventory.get(this) }
    private val store by lazy { AppStore(applicationContext) }
    private val backdrops by lazy { BackdropStore(applicationContext) }
    private val artwork by lazy { AppArtwork.get(this) }
    private val menus by lazy { LauncherMenus(this, { preferences }, { savePreferences(it) }) }

    private lateinit var root: FrameLayout
    private lateinit var home: CinematicHome
    // Built on the first visit, so opening the launcher only pays for Home.
    private val appsHolder = lazy { createAppsPage() }
    private val appsPage by appsHolder
    private val settingsHolder = lazy { SettingsPage(tv).also { root.addView(it, FrameLayout.LayoutParams(-1, -1)) } }
    private val settingsPage by settingsHolder
    private val setup by lazy { TmdbSetup(this, scope) }
    private val links by lazy { StreamingSetup(this, scope) }
    private var apps: List<AppEntry>? = null
    private var favorites = emptySet<String>()
    private var preferences = LauncherPreferences()
    private var filterCategoryId: String? = null
    private var move: Move? = null
    private var backdropJob: Job? = null
    private var hasPhoto = false
    private var importingPhoto = false
    private var inventoryFailed = false
    private var readyReported = false
    private var artworkReported = false
    private var resolvingLaunch = false
    private var page = Page.HOME
    private val showingHome get() = page == Page.HOME
    private var beforeSettings = Page.HOME
    private var homeFocus: String? = null
    private var homeJob: Job? = null
    private var tour: Tour? = null
    private var discovery = HomeFeed.Discovery()

    private val packageChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            refreshRequests.trySend(Unit)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val localState = scope.async(Dispatchers.IO) {
            LocalState(store.readFavorites(), store.readInventory(), store.readPreferences(), backdrops.hasPhoto())
        }
        SceneView.recall(this)
        root = FrameLayout(this)
        home = CinematicHome(
            tv, scope,
            appArtwork = { app -> artwork.artworkFor(app)?.also { reportArtwork() } },
            navigate = ::navigate,
            openControls = ::showControlCenter,
            openTitle = { title, record ->
                if (record) PersonalEditor(this, scope, { title }) { refreshHome() }.open()
                else startActivity(TitleActivity.open(this, title))
            },
            openNext = { startActivity(TitleActivity.openMarathonItem(this, it)) },
            openApp = ::openApp,
            manageApp = ::manageDockApp,
            openMarathon = { startActivity(MarathonActivity.open(this, it)) },
            changed = ::refreshHome,
        )
        home.scene.onTint = { if (page == Page.SETTINGS) settingsPage.light(it) }
        root.addView(home, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        page = savedInstanceState?.getString("page")?.let(Page::valueOf) ?: Page.HOME
        homeFocus = savedInstanceState?.getString("homeFocus")
        filterCategoryId = savedInstanceState?.getString("filterCategory")
        if (page == Page.APPS) appsPage.focusedApp = savedInstanceState?.getString("appFocus")
        if (page == Page.SETTINGS) settingsPage.section = savedInstanceState?.getString("section")
        updateVisibility()
        if (showingHome) home.restoreWhenReady(homeFocus)
        render()
        if (savedInstanceState == null) handleRoute(intent)
        val walk = savedInstanceState?.getString("tour")
        if (walk != null || savedInstanceState == null && showingHome && Tour.pending(this)) startTour(walk)

        scope.launch {
            val snapshot = localState.await()
            favorites = snapshot.favorites
            apps = snapshot.apps
            preferences = snapshot.preferences
            hasPhoto = snapshot.hasPhoto
            validateCategoryFilter()
            preferencesReady.complete(Unit)
            render()
            if (page == Page.SETTINGS) settingsPage.focusCurrent()
            // The saved inventory is already on its way to the screen. Check for changes after it is drawn.
            if (apps != null) firstInventoryFrame.await()
            for (ignored in refreshRequests) {
                val previous = apps
                val refreshed = withContext(Dispatchers.IO) {
                    readPackageManager { inventory.currentApps() }
                }
                val changed = refreshed != null && refreshed != previous
                val failureChanged = inventoryFailed != (refreshed == null)
                inventoryFailed = refreshed == null
                if (refreshed != null) apps = refreshed
                if (changed || failureChanged) render()
                if (changed) withContext(Dispatchers.IO) { store.writeInventory(refreshed) }
            }
        }
        scope.launch {
            firstInventoryFrame.await()
            applyBackdrop()
        }
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(packageChanges, filter, RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(packageChanges, filter)
        }
    }

    override fun onResume() {
        super.onResume()
        home.resumeHighlights()
        tour?.refresh()
        refreshRequests.trySend(Unit)
        if (showingHome) refreshHome()
    }

    internal override fun onLibraryChanged() {
        if (showingHome) refreshHome()
    }

    override fun onPause() {
        home.pauseHighlights()
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleRoute(intent)
    }

    override fun onStop() {
        homeJob?.cancel()
        home.rest()
        if (appsHolder.isInitialized()) appsPage.settleBar()
        CoroutineScope(Dispatchers.IO).launch { SceneView.remember(applicationContext) }
        unregisterReceiver(packageChanges)
        super.onStop()
    }

    override fun onDestroy() {
        scope.cancel()
        refreshRequests.close()
        super.onDestroy()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        when (page) {
            // Leaving keeps Home built, so the next opening only brings it back.
            Page.HOME -> tour?.back() ?: if (!home.showTop() && !moveTaskToBack(true)) super.onBackPressed() else Unit
            Page.SETTINGS -> if (!settingsPage.back()) leaveSettings()
            Page.APPS -> when {
                move != null -> finishMove(false)
                appsPage.back(appsPage.navigation) -> Unit
                filterCategoryId != null -> selectFilter(null)
                else -> showHome()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("page", page.name)
        outState.putString("homeFocus", if (showingHome) home.focusedKey() else homeFocus)
        if (page == Page.APPS) outState.putString("appFocus", appsPage.focusedApp)
        if (page == Page.SETTINGS) outState.putString("section", settingsPage.section)
        outState.putString("filterCategory", filterCategoryId)
        outState.putString("tour", tour?.place)
    }

    private fun handleRoute(intent: Intent) {
        when (intent.getStringExtra(ROUTE)) {
            CinemaTab.APPS.name -> showApps(focusTab = true, side = CinemaTab.side(intent))
            CinemaTab.HOME.name -> showHome(fromTab = true, onBar = !CinemaTab.pressed(intent), side = CinemaTab.side(intent))
            SETTINGS -> openCineOsSettings()
            else -> if (!showingHome) showHome() else home.reset()
        }
    }

    private fun navigate(tab: CinemaTab, pressed: Boolean) {
        when (tab) {
            CinemaTab.HOME -> if (showingHome) home.reset() else showHome(fromTab = true, onBar = !pressed, side = -1)
            CinemaTab.APPS -> if (page == Page.APPS) appsPage.enterPage() else showApps(focusTab = true, side = 1)
            else -> tab.open(this, if (showingHome) CinemaTab.HOME else CinemaTab.APPS, pressed)
        }
    }

    internal override fun openCineOsSettings() {
        scope.launch {
            preferencesReady.await()
            if (page != Page.SETTINGS) beforeSettings = page
            if (showingHome) homeFocus = home.focusedKey()
            homeJob?.cancel()
            page = Page.SETTINGS
            updateVisibility()
            showSettings()
            settingsPage.focusCurrent()
        }
    }

    private fun leaveSettings() {
        if (beforeSettings == Page.APPS) showApps() else showHome()
    }

    private fun updateVisibility() {
        home.visibility = if (showingHome) View.VISIBLE else View.GONE
        if (page == Page.APPS || appsHolder.isInitialized()) {
            appsPage.visibility = if (page == Page.APPS) View.VISIBLE else View.GONE
            appsPage.awake = page == Page.APPS
        }
        if (page == Page.SETTINGS || settingsHolder.isInitialized())
            settingsPage.visibility = if (page == Page.SETTINGS) View.VISIBLE else View.GONE
        home.setHighlightsVisible(showingHome)
        tour?.appear(showingHome)
    }

    /** The tutorial goes over the Início, which stays alive below it. */
    private fun startTour(from: String? = null) {
        val current = tour
        if (current != null) return current.restart()
        tour = Tour(this, tv, home, root, scope, from, ::connectCatalog) { tour = null }.also { it.appear(showingHome) }
    }

    private fun showApps(focusTab: Boolean = false, side: Int = 0) {
        if (showingHome) homeFocus = home.focusedKey()
        page = Page.APPS
        homeJob?.cancel()
        updateVisibility()
        renderApps(focusCard = !focusTab)
        if (focusTab) appsPage.focus(appsPage.navigation)
        appsPage.slideIn(side)
    }

    private fun manageDockApp(app: AppEntry) = showAppOptions(app)

    /** With [onBar], the viewer is still sliding along the tabs, so the focus stays there. */
    private fun showHome(fromTab: Boolean = false, onBar: Boolean = false, side: Int = 0) {
        page = Page.HOME
        move = null
        home.arrange()
        updateVisibility()
        if (fromTab) {
            if (onBar) home.showBar() else home.reset()
            home.snap()
            home.slideIn(side)
        } else home.restoreWhenReady(homeFocus)
        refreshHome()
    }

    /** However the token arrives, the Início and the tutorial go on from it at once. */
    private fun connectCatalog() = setup.configure(::catalogChanged)

    private fun catalogChanged() {
        refreshHome()
        tour?.refresh()
        if (page != Page.SETTINGS) return
        showSettings()
        settingsPage.focusCurrent()
    }

    private fun refreshHome() {
        if (!showingHome) return
        homeJob?.cancel()
        homeJob = scope.launch {
            firstInventoryFrame.await()
            val today = LocalDate.now()
            val progress = SeriesProgress(this@MainActivity)
            val leading = HomePicks.get(this@MainActivity, HomePicks.Lane.HIGHLIGHTS)
            val suggestions = HomePicks.get(this@MainActivity, HomePicks.Lane.ROW)
            var leads = emptyList<Pick>()
            var kept = emptyList<Pick>()
            lateinit var taste: RecommendationInput
            val examples = async { tmdb.examples() }
            var feed = withContext(Dispatchers.IO) {
                val local = try {
                    PersonalStore.get(this@MainActivity).snapshot()
                } catch (error: SQLiteException) {
                    Log.w(TAG, "Personal shelf data unavailable", error)
                    PersonalSnapshot(emptyList(), emptyList())
                }
                val sagas = try {
                    MarathonStore(this@MainActivity).all()
                } catch (error: IOException) {
                    Log.w(TAG, "Marathon data unavailable", error)
                    emptyList()
                } catch (error: SQLiteException) {
                    Log.w(TAG, "Marathon database unavailable", error)
                    emptyList()
                }
                val next = local.records.mapNotNull { record -> progress.knownFollowing(record)?.let { record.key to it } }.toMap()
                HomeFeed(local, sagas, next).also {
                    taste = it.taste(RecommendationProfileStore(applicationContext).feedback(), today)
                    leads = it.keptPicks(leading, taste)
                    kept = it.keptPicks(suggestions, taste, leads)
                }
            }
            // First what this TV already knows, then what is popular, and at last what takes several answers from the catalog.
            discovery = discovery.copy(leads = leads, picks = kept, examples = examples.await())
            home.showFeed(feed, discovery)
            // TMDB may have refused the token of the APK just now, and then there is room for the examples.
            discovery = feed.discover(tmdb, leads, kept).copy(examples = tmdb.examples())
            home.showFeed(feed, discovery)
            home.showServices(feed)
            withContext(Dispatchers.Default) { feed.advanced(progress) }.let { advanced ->
                if (advanced === feed) return@let
                feed = advanced
                home.showFeed(feed, discovery)
            }
            val services = apps.orEmpty().mapNotNull(StreamingService::of).filter { it.catalogued }.distinct()
            val lead = feed.picks(leading, taste, services, today)
            if (lead != leads) {
                discovery = discovery.copy(leads = lead)
                home.showFeed(feed, discovery)
            }
            // A title in the highlights does not repeat in the row.
            val picks = feed.picks(suggestions, taste, services, today, lead)
            if (picks != kept) {
                discovery = discovery.copy(picks = picks)
                home.showFeed(feed, discovery)
            }
            // Nobody waits for this, so it comes after everything that is on the screen.
            TitleCopies(applicationContext).renew(today)
        }
    }

    private fun createAppsPage() = AppsPage(tv, scope, ::navigate, ::showControlCenter, object : AppsPage.Actions {
        override suspend fun artwork(app: AppEntry) = artwork.artworkFor(app)?.also { reportArtwork() }
        override fun open(app: AppEntry) = openApp(app)
        override fun options(app: AppEntry) = showAppOptions(app)
        override fun filter(category: String?) = selectFilter(category)
        override fun hidden() = openHidden()
        override fun amazonHome() = launchSystem(amazon = true)
        override fun newCategory() = menus.editCategory()
        override fun retry() { refreshRequests.trySend(Unit) }
        override fun shift(by: Int) = shiftMove(by)
        override fun drop() = finishMove(true)
    }).also { root.addView(it, FrameLayout.LayoutParams(-1, -1)) }

    private fun visibleApps(): List<AppEntry> =
        preferences.ordered(apps.orEmpty(), move?.order ?: preferences.order).filter { entry ->
            entry.packageName !in preferences.hidden &&
                (filterCategoryId == null || preferences.assignments[entry.packageName] == filterCategoryId)
        }

    private fun groupFor(app: AppEntry): List<AppEntry> =
        visibleApps().filter { (it.packageName in favorites) == (app.packageName in favorites) }

    private fun render() {
        if (apps != null || inventoryFailed) {
            val available = preferences.ordered(apps.orEmpty()).filterNot { it.packageName in preferences.hidden }
            val pinned = available.filter { it.packageName in favorites }
            home.setApps(pinned.ifEmpty { available.take(6) })
            reportReady()
        }
        if (page == Page.APPS) renderApps(focusCard = false)
        if (page == Page.SETTINGS) showSettings()
    }

    private fun renderApps(focusCard: Boolean) {
        val visible = visibleApps()
        move?.let { draft -> if (visible.none { it.packageName == draft.app.packageName }) move = null }
        val (pinned, installed) = visible.partition { it.packageName in favorites }
        appsPage.render(AppsPage.State(pinned, installed, preferences.categories, filterCategoryId, move?.app,
            notice = when {
                inventoryFailed -> R.string.inventory_error
                apps == null -> R.string.loading_apps
                filterCategoryId != null -> R.string.empty_category_description
                else -> R.string.empty_apps
            }, failed = inventoryFailed), focusCard)
    }

    private fun shiftMove(by: Int): Boolean {
        val draft = move ?: return false
        val group = groupFor(draft.app)
        val position = group.indexOfFirst { it.packageName == draft.app.packageName }
        val next = group.getOrNull(position + by)
        if (position < 0 || next == null) return false
        val order = draft.order.toMutableList()
        order.remove(draft.app.packageName)
        val target = order.indexOf(next.packageName)
        if (target < 0) return false
        order.add(target + if (by > 0) 1 else 0, draft.app.packageName)
        move = draft.copy(order = order)
        renderApps(focusCard = true)
        return true
    }

    private fun showAppOptions(app: AppEntry) {
        sheet(SheetPage(app.label, art = SheetArt(SheetArt.Shape.WIDE) { artwork.artworkFor(app)?.bitmap }) {
            val favorite = app.packageName in favorites
            val category = preferences.categories.firstOrNull { it.id == preferences.assignments[app.packageName] }
            listOfNotNull(
                SheetRow(getString(if (favorite) R.string.remove_favorite else R.string.add_favorite), tag = "favorite", stays = true,
                    symbol = if (favorite) R.drawable.ic_heart_fill else R.drawable.ic_heart) {
                    favorites = if (favorite) favorites - app.packageName else favorites + app.packageName
                    store.writeFavorites(favorites)
                    render()
                    Sheet.of(this)?.refresh()
                },
                SheetRow(getString(R.string.move_app), symbol = R.drawable.ic_move) { startMove(app) }.takeIf { groupFor(app).size > 1 },
                SheetRow(getString(R.string.category), symbol = R.drawable.ic_folder, value = category?.name ?: getString(R.string.no_category),
                    opens = true) { menus.assignCategory(app) },
                SheetRow(getString(R.string.hide_app), symbol = R.drawable.ic_eye_off, apart = true) {
                    savePreferences(preferences.copy(hidden = preferences.hidden + app.packageName))
                    toast(getString(R.string.app_hidden, app.label))
                },
            )
        })
    }

    private fun openHidden() = menus.hiddenApps(apps.orEmpty())

    private fun selectFilter(category: String?) {
        filterCategoryId = category
        move = null
        appsPage.focusedApp = null
        renderApps(focusCard = false)
    }

    private fun validateCategoryFilter() {
        if (preferences.categories.none { it.id == filterCategoryId }) filterCategoryId = null
    }

    private fun savePreferences(updated: LauncherPreferences, photo: Bitmap? = null) {
        val previous = preferences.backdrop
        preferences = updated
        store.writePreferences(updated)
        if (photo != null) backgroundArt.remove(Backdrop.PHOTO)
        validateCategoryFilter()
        if (previous != updated.backdrop || photo != null) applyBackdrop(photo)
        render()
    }

    private fun startMove(app: AppEntry) {
        if (groupFor(app).size < 2) return
        val order = (preferences.order + apps.orEmpty().map(AppEntry::packageName)).distinct()
        filterCategoryId = null
        move = Move(app, order)
        if (page != Page.APPS) showApps() else renderApps(focusCard = true)
    }

    private fun finishMove(save: Boolean) {
        val draft = move ?: return
        move = null
        appsPage.focusedApp = draft.app.packageName
        if (save) savePreferences(preferences.copy(order = draft.order)) else renderApps(focusCard = true)
    }

    private fun applyBackdrop(photo: Bitmap? = null) {
        backdropJob?.cancel()
        home.setWallpaper(preferences.backdrop, photo)
        if (preferences.backdrop == Backdrop.PHOTO && photo == null) {
            backdropJob = scope.launch {
                val saved = withContext(Dispatchers.IO) { backdrops.read() }
                if (saved != null) home.setWallpaper(Backdrop.PHOTO, saved)
                else {
                    hasPhoto = false
                    savePreferences(preferences.copy(backdrop = Backdrop.CINEMA))
                    toast(getString(R.string.photo_unavailable))
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun pickPhoto() {
        if (importingPhoto) return
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
        try {
            startActivityForResult(intent, PICK_PHOTO)
        } catch (_: ActivityNotFoundException) {
            toast(getString(R.string.photo_picker_unavailable))
        } catch (_: SecurityException) {
            toast(getString(R.string.photo_picker_unavailable))
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PICK_PHOTO || resultCode != RESULT_OK || importingPhoto) return
        val uri = data?.data ?: return
        importingPhoto = true
        scope.launch {
            preferencesReady.await()
            val selected = preferences.backdrop
            val photo = withContext(Dispatchers.IO) { backdrops.savePhoto(uri) }
            importingPhoto = false
            if (photo == null) {
                toast(getString(R.string.photo_unavailable))
            } else {
                hasPhoto = true
                if (preferences.backdrop == selected) savePreferences(preferences.copy(backdrop = Backdrop.PHOTO), photo)
            }
        }
    }

    /** Each section says what it is for, and each line shows its current value. */
    private fun showSettings() {
        fun line(label: Int, symbol: Int, detail: CharSequence? = null, value: CharSequence? = null, opens: Boolean = true, action: () -> Unit) =
            SheetRow(getString(label), detail, symbol = symbol, value = value, opens = opens, tag = label, action = action)
        fun section(key: String, title: Int, symbol: Int, summary: CharSequence, text: Int, extra: (() -> View)? = null, rows: () -> List<SheetRow>) =
            SettingsPage.Section(key, getString(title), summary, getString(text), symbol, extra, rows = rows)
        val hidden = apps.orEmpty().count { it.packageName in preferences.hidden }
        // With a token in the APK, entering another one is something extra, after everything else about the catalog.
        val builtIn = tmdb.ready
        val backgrounds = listOfNotNull(
            R.string.background_cinema to Backdrop.CINEMA, R.string.background_ocean to Backdrop.OCEAN,
            R.string.background_forest to Backdrop.FOREST, (R.string.background_photo to Backdrop.PHOTO).takeIf { hasPhoto },
        )
        settingsPage.show(listOf(
            section("background", R.string.background, R.drawable.ic_image, getString(backgrounds.firstOrNull { it.second == preferences.backdrop }?.first
                ?: R.string.background_cinema), R.string.settings_background_text) {
                showBackgrounds(backgrounds.map { it.second })
                backgrounds.map { (label, value) ->
                    SheetRow(getString(label), if (value == Backdrop.CINEMA) getString(R.string.settings_background_cinema) else null,
                        icon = backgroundArt[value], illustrated = true, wide = true, checked = preferences.backdrop == value, tag = value) {
                        savePreferences(preferences.copy(backdrop = value))
                    }
                } + SheetRow(getString(R.string.import_photo), symbol = R.drawable.ic_image_plus, opens = true, apart = true, action = ::pickPhoto)
            },
            SettingsPage.Section("order", getString(R.string.settings_order), getString(R.string.settings_order_summary), "",
                R.drawable.ic_arrow_up_down, panel = { OrderPanel(tv) }) { emptyList() },
            section("apps", R.string.apps_tab_label, R.drawable.ic_layout_grid, resources.getQuantityString(R.plurals.settings_categories, preferences.categories.size,
                preferences.categories.size), R.string.settings_apps_text) {
                listOf(
                    line(R.string.categories, R.drawable.ic_folder, preferences.categories.joinToString(", ") { it.name }.ifEmpty { null }) { menus.manageCategories() },
                    line(R.string.hidden_apps, R.drawable.ic_eye_off, if (hidden == 0) getString(R.string.no_hidden_apps)
                        else resources.getQuantityString(R.plurals.settings_hidden, hidden, hidden), action = ::openHidden),
                )
            },
            section("tmdb", R.string.settings_catalog, R.drawable.ic_clapperboard, getString(R.string.settings_catalog_summary), R.string.settings_catalog_text) {
                listOfNotNull(
                    line(R.string.tmdb_account, R.drawable.ic_circle_user, getString(R.string.settings_account_detail)) { startActivity(Intent(this, TmdbAccountActivity::class.java)) },
                    if (builtIn) null else line(R.string.tmdb_configure, R.drawable.ic_key_round, getString(R.string.settings_token_detail), action = ::connectCatalog),
                    if (!builtIn && Examples.hidden(this)) line(R.string.example_show, R.drawable.ic_eye, getString(R.string.example_show_text)) {
                        Examples.hide(this, false)
                        showSettings()
                        settingsPage.focusCurrent()
                    } else null,
                    line(R.string.links_title, R.drawable.ic_link, links.summary) { links.configure { showSettings() } },
                    if (builtIn) line(R.string.tmdb_own, R.drawable.ic_key_round,
                        getString(if (tmdb.hasOwnToken) R.string.tmdb_own_active else R.string.tmdb_own_detail), action = ::connectCatalog) else null,
                    if (builtIn && tmdb.hasOwnToken) line(R.string.tmdb_own_undo, R.drawable.ic_undo_2, getString(R.string.tmdb_own_undo_detail), opens = false) {
                        setup.remove(::catalogChanged)
                    } else null,
                )
            },
            section("locality", R.string.locality, R.drawable.ic_languages, getString(R.string.locality_summary, Locality.language.label, Locality.countryName()),
                R.string.locality_text) {
                languageRows(::showSettings) + SheetRow(getString(R.string.locality_country), getString(R.string.locality_country_detail), symbol = R.drawable.ic_globe,
                    value = Locality.countryName(), opens = true, apart = true, tag = "country") { chooseCountry(::showSettings) }
            },
            section("files", R.string.settings_files, R.drawable.ic_archive, getString(R.string.settings_files_summary), R.string.settings_files_text) {
                listOf(line(R.string.settings_files_open, R.drawable.ic_archive_restore) { startActivity(PersonalActivity.openFiles(this)) })
            },
            section("system", R.string.fire_tv, R.drawable.ic_tv, getString(R.string.settings_system_summary), R.string.settings_system_text) {
                listOf(
                    line(R.string.fire_tv_settings, R.drawable.ic_settings) { launchSystem(amazon = false) },
                    line(R.string.amazon_home, R.drawable.ic_house, getString(R.string.settings_amazon_detail)) { launchSystem(amazon = true) },
                )
            },
            section("tutorial", R.string.tutorial, R.drawable.ic_graduation_cap, getString(R.string.tutorial_summary), R.string.tutorial_about) {
                listOf(line(R.string.tutorial_open, R.drawable.ic_play) {
                    showHome(fromTab = true)
                    startTour()
                })
            },
            section("about", R.string.settings_about, R.drawable.ic_info, packageManager.getPackageInfo(packageName, 0).versionName.orEmpty(),
                R.string.settings_about_text, extra = setup::credits) { emptyList() },
        ))
    }

    private val backgroundArt = mutableMapOf<Backdrop, Drawable>()
    private var backgroundJob: Job? = null

    /** Each background is shown as it is, in small. */
    private fun showBackgrounds(shown: List<Backdrop>) {
        if (backgroundJob?.isActive == true || shown.all { it in backgroundArt }) return
        backgroundJob = scope.launch {
            for (value in shown) {
                if (value in backgroundArt) continue
                val art = when (value) {
                    Backdrop.CINEMA -> home.still()
                    Backdrop.PHOTO -> withContext(Dispatchers.IO) { backdrops.read() }
                    Backdrop.OCEAN -> home.drawn(R.drawable.backdrop_ocean)
                    Backdrop.FOREST -> home.drawn(R.drawable.backdrop_forest)
                } ?: continue
                val small = withContext(Dispatchers.Default) { thumbnail(art) }
                backgroundArt[value] = RoundedArt(small, tv.px(5f), crop = true)
                settingsPage.picture(value, backgroundArt.getValue(value))
            }
        }
    }

    private fun thumbnail(art: Bitmap): Bitmap {
        val source = if (art.config == Bitmap.Config.HARDWARE) art.copy(Bitmap.Config.ARGB_8888, false) else art
        val width = tv.px(128)
        return Bitmap.createScaledBitmap(source, width, width * source.height / source.width, true)
    }

    private fun launchSystem(amazon: Boolean) {
        scope.launch { openFireTv(amazon) }
    }

    private fun openApp(app: AppEntry) {
        if (resolvingLaunch || tryLaunch(app.launchIntent())) return
        resolvingLaunch = true
        scope.launch {
            val fresh = withContext(Dispatchers.IO) {
                readPackageManager { inventory.resolveApp(app.packageName, app) }
            }
            if (fresh == null || !tryLaunch(fresh.launchIntent())) toast(getString(R.string.app_unavailable, app.label))
            resolvingLaunch = false
            inventory.invalidate()
            refreshRequests.trySend(Unit)
        }
    }

    private fun tryLaunch(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (error: ActivityNotFoundException) {
        Log.w(TAG, "Launch activity disappeared", error)
        false
    } catch (error: SecurityException) {
        Log.w(TAG, "Fire TV rejected the activity launch", error)
        false
    }

    private fun <T> readPackageManager(read: () -> T): T? = try {
        read()
    } catch (error: RuntimeException) {
        Log.w(TAG, "Package Manager unavailable", error)
        null
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private fun reportReady() {
        if (readyReported) return
        readyReported = true
        val content = root
        content.viewTreeObserver.addOnDrawListener(object : ViewTreeObserver.OnDrawListener {
            private var scheduled = false

            override fun onDraw() {
                if (scheduled) return
                scheduled = true
                content.post {
                    content.viewTreeObserver.removeOnDrawListener(this)
                    Log.i(TAG, "First inventory frame in ${SystemClock.elapsedRealtime() - startedAt} ms")
                    reportFullyDrawn()
                    firstInventoryFrame.complete(Unit)
                }
            }
        })
    }

    private fun reportArtwork() {
        if (artworkReported) return
        artworkReported = true
        Log.i(TAG, "First app artwork bound in ${SystemClock.elapsedRealtime() - startedAt} ms")
    }

    private enum class Page { HOME, APPS, SETTINGS }
    private data class Move(val app: AppEntry, val order: List<String>)
    private data class LocalState(
        val favorites: Set<String>, val apps: List<AppEntry>?,
        val preferences: LauncherPreferences, val hasPhoto: Boolean,
    )

    companion object {
        private const val TAG = "CineOS"
        private const val PICK_PHOTO = 1
        private const val ROUTE = "cineos-route"
        private const val SETTINGS = "settings"

        internal fun route(context: Context, tab: CinemaTab): Intent = Intent(context, MainActivity::class.java)
            .putExtra(ROUTE, tab.name)

        internal fun settingsRoute(context: Context): Intent = Intent(context, MainActivity::class.java)
            .putExtra(ROUTE, SETTINGS).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
    }
}

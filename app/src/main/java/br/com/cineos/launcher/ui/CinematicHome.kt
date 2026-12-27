package br.com.cineos.launcher.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import br.com.cineos.launcher.R
import br.com.cineos.launcher.apps.AppEntry
import br.com.cineos.launcher.apps.Backdrop
import br.com.cineos.launcher.apps.restoreAppFocus
import br.com.cineos.launcher.apps.OrderedPage
import br.com.cineos.launcher.apps.PageOrder
import br.com.cineos.launcher.apps.PagePart
import br.com.cineos.launcher.catalog.CatalogTitle
import br.com.cineos.launcher.catalog.TitleActions
import br.com.cineos.launcher.catalog.TmdbRepository
import br.com.cineos.launcher.catalog.TmdbRepository.ArtSize
import br.com.cineos.launcher.catalog.TmdbSetup
import br.com.cineos.launcher.catalog.isExample
import br.com.cineos.launcher.marathon.Marathon
import br.com.cineos.launcher.marathon.MarathonItem
import br.com.cineos.launcher.marathon.confirmSpoilerReveal
import br.com.cineos.launcher.personal.ratingBadge
import br.com.cineos.launcher.streaming.StreamingPicker
import br.com.cineos.launcher.streaming.StreamingService
import br.com.cineos.launcher.streaming.StreamingTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Half launcher, half catalog, one at a time. With the focus on the dock there is only the picture,
 * the suggestions for the viewer and the apps. Passing by the apps does not change them. Going up from the buttons brings the navigation bar
 * over that same page, and nothing else moves. Going down puts the dock away and brings the bar and the shelves,
 * where the focused card takes over the same space.
 */
@SuppressLint("ViewConstructor")
internal class CinematicHome(
    tv: Cinema,
    private val scope: CoroutineScope,
    private val appArtwork: suspend (AppEntry) -> AppArtwork.Image?,
    navigate: (CinemaTab, Boolean) -> Unit,
    openControls: () -> Unit,
    private val openTitle: (CatalogTitle, Boolean) -> Unit,
    private val openNext: (MarathonItem) -> Unit,
    private val openApp: (AppEntry) -> Unit,
    private val manageApp: (AppEntry) -> Unit,
    private val openMarathon: (String) -> Unit,
    private val changed: () -> Unit,
) : Stage(tv) {
    private val repository by lazy { TmdbRepository.get(context) }
    private val streaming by lazy { StreamingPicker(context as Activity, scope) }
    private val setup by lazy { TmdbSetup(context as Activity, scope) }
    private val board = Billboard(tv, lines = 2)
    private val spotlight = Spotlight(tv, scene, board, scope)
    private val actions = tv.row()
    private val dots = Dots(tv)
    private val dockPane = FrameLayout(context)
    private lateinit var dock: Shelf
    private val order = PageOrder(context)
    private var arranged = emptyList<View>()
    private val shelves = HomeShelf.entries.associateWith { shelf ->
        Shelf(tv, scope, shelf.shape, tv.string(shelf.label), numbered = shelf == HomeShelf.TOP)
    }
    private val services = linkedMapOf<StreamingService, Shelf>()
    private val navigation: ControlRow
    private val actionRow: ControlRow
    /** What can be done with a title, and what an example offers in their place. */
    private val titleActions: List<View>
    private val exampleActions: List<View>

    private var apps: List<AppEntry>? = null
    private var feed: HomeFeed? = null
    private var highlights = emptyList<HomeHighlight>()
    private var selected: HomeHighlight? = null
    private var pendingFocus: String? = null
    private var touched = false
    private var onBar = false
    private var resumed = false
    private var visible = true
    private var wallpaper = Backdrop.CINEMA
    /** The bar never moves the page: it shows up over the half that was in use. */
    private var browsing = false
    private val shelvesUp get() = browsing || (!dock.ready() && (touched || apps != null))
    private var travel = 0f
    /** Called when the focus reaches another part of the page. */
    var onPlace: ((Place) -> Unit)? = null
    /** Called when the shelves have what there is to show for now. */
    var onFilled: (() -> Unit)? = null
    val hasShelves get() = firstShelf() != null
    /** While this holds, what is over the page has the remote, and nothing here takes the focus. */
    var held: Boolean
        get() = descendantFocusability == FOCUS_BLOCK_DESCENDANTS
        set(value) { descendantFocusability = if (value) FOCUS_BLOCK_DESCENDANTS else FOCUS_BEFORE_DESCENDANTS }
    private val reveal = Glide(.30f) { placeBar() }
    private var turning: Job? = null
    private var touring: Job? = null
    private val advance = Runnable {
        val from = selected ?: return@Runnable
        val next = neighbour(1) ?: return@Runnable
        // What comes now matters more than what comes after it.
        touring?.cancel()
        turning = scope.launch {
            // Everything is brought first, so the change never stops halfway to wait for the network.
            val ready = if (next.hidden) null else withTimeoutOrNull(PREPARE_TIME) { spotlight.prepare(next.title) }
            if (selected == from && idle && next in highlights) select(next, ready)
        }
    }

    /** The stills of one title can go round for hours without anything else happening, so the rest needs its own clock. */
    private val doze = object : Runnable {
        override fun run() {
            if (resting) schedule() else postDelayed(this, attended + ATTENTION + 1 - SystemClock.uptimeMillis())
        }
    }

    init {
        veil = true
        // At rest the shelves wait right below the screen.
        rest = tv.px(540)
        line = tv.px(Hero.LINE)
        barRaises = { shelvesUp }
        overlay(board, LayoutParams(tv.px(Billboard.WIDTH), tv.px(BOARD_BOTTOM - Hero.TOP)).apply {
            leftMargin = tv.safe
            topMargin = tv.px(Hero.TOP + BOARD_DROP)
        })
        board.visibility = INVISIBLE

        titleActions = listOf(
            tv.heroAction(R.string.cinema_watch, R.drawable.ic_play) { withSelected(::watch) },
            tv.heroAction(R.string.cinema_detail, R.drawable.ic_info) { withSelected(::openDetails) },
            tv.heroAction(R.string.cinema_hero_record, R.drawable.ic_clipboard_list,
                accessibilityLabel = R.string.personal_record) { withSelected { openTitle(it.title, true) } },
        )
        exampleActions = listOf(
            tv.heroAction(R.string.example_connect, R.drawable.ic_key_round) { setup.guide() },
            tv.heroAction(R.string.example_hide, R.drawable.ic_eye_off) { setup.hideExamples(changed) },
        )
        for (group in listOf(titleActions, exampleActions)) group.forEachIndexed { index, button ->
            if (index == 0) actions.addView(button) else tv.append(actions, button)
        }
        exampleActions.forEach { it.visibility = GONE }
        actions.visibility = INVISIBLE
        overlay(actions, LayoutParams(-2, -2).apply {
            leftMargin = tv.safe
            topMargin = tv.px(BOARD_BOTTOM + BOARD_DROP + Gap.BLOCK)
        })
        overlay(dots, LayoutParams(-2, tv.px(36), Gravity.END).apply {
            rightMargin = tv.safe
            topMargin = tv.px(BOARD_BOTTOM + BOARD_DROP + Gap.BLOCK)
        })

        dockPane.background = glassPanel(dockPane, tv.px(17).toFloat())
        dockPane.clipToOutline = true
        dockPane.visibility = INVISIBLE
        overlay(dockPane, LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL).apply { topMargin = tv.px(DOCK_TOP) })

        for ((_, shelf) in shelves) add(shelf)
        arrange()
        navigation = navigation(CinemaTab.HOME, navigate, openControls)
        actionRow = ControlRow(actions, preferred = null) { (0 until actions.childCount).map(actions::getChildAt) }
        buildDock(emptyList())

        onEdge = { zone, step ->
            (zone === actionRow && highlights.size > 1).also { if (it) cycle(step) }
        }
        // With the shelves up, the bar is right above them. From there, up again is the dock.
        route = { zone, step ->
            when {
                zone === navigation && shelvesUp -> if (step > 0) firstShelf() else if (dock.ready()) dock else actionRow
                zone === firstShelf() && step < 0 -> navigation
                else -> null
            }
        }
        onZone = { zone ->
            if (zone !== navigation) browsing = zone !== dock && zone !== actionRow
            reveal.glide(if (zone === navigation) REVEALED else 0f)
            // On the bar, the picture of the card that was in focus stays.
            if (zone === dock || zone === actionRow) display()
            schedule()
            onPlace?.invoke(when {
                zone === navigation -> Place.BAR
                zone === actionRow -> Place.BUTTONS
                zone === dock -> Place.DOCK
                else -> Place.SHELVES
            })
        }
        onTravel = { progress ->
            val away = (1f - progress * 2.2f).coerceIn(0f, 1f)
            listOf(actions, dots, dockPane).forEach { it.veil(away) }
            val rise = tv.px(Hero.BOTTOM + Hero.DROP - BOARD_BOTTOM - BOARD_DROP) * progress
            listOf(board, actions, dots, dockPane).forEach { it.translationY = rise }
            travel = progress
            placeBar()
        }
    }

    private fun placeBar() {
        val shown = (reveal.value / REVEALED).coerceIn(0f, 1f)
        navigation.area.veil(maxOf(shown, travel * 2.2f - 1.2f).coerceIn(0f, 1f))
        navigation.area.translationY = -tv.px(16) * (1f - maxOf(shown, travel))
    }

    override fun snap() {
        super.snap()
        reveal.jump(reveal.target)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            touched = true
            val back = resting
            attended = SystemClock.uptimeMillis()
            if (back) schedule()
            // From here on the viewer decides where the focus is.
            pendingFocus = null
        }
        return super.dispatchKeyEvent(event)
    }

    // region Dock

    private fun buildDock(entries: List<AppEntry>) {
        val shown = entries.size.coerceIn(1, 8)
        val inset = tv.px(Gap.BLOCK)
        val viewport = shown * tv.px(CardShape.DOCK.width) + (shown - 1) * tv.px(DOCK_GAP) + 2 * inset
        dock = Shelf(tv, scope, CardShape.DOCK, inset = inset, viewport = viewport, gap = tv.px(DOCK_GAP))
        dock.live = true
        dockPane.removeAllViews()
        dockPane.addView(dock, FrameLayout.LayoutParams(viewport, -2).apply {
            topMargin = tv.px(Gap.BLOCK)
            bottomMargin = tv.px(Gap.BLOCK)
        })
        dockPane.visibility = if (entries.isEmpty()) INVISIBLE else VISIBLE
        header = listOf(navigation, actionRow, dock)
    }

    fun setApps(entries: List<AppEntry>) {
        if (apps == entries) return
        val previous = apps.orEmpty()
        val key = focusedKey()
        val hadFocus = dock.hasFocus()
        val current = (dock.selected()?.source as? AppEntry)?.packageName
        apps = entries
        if (entries.size.coerceIn(1, 8) != previous.size.coerceIn(1, 8) || previous.isEmpty()) buildDock(entries)
        val target = restoreAppFocus(previous.map(AppEntry::packageName), entries.map(AppEntry::packageName),
            key?.takeIf { it.startsWith(APP) }?.removePrefix(APP) ?: current)
        dock.submit(entries.map(::appCard), select = target?.let { APP + it })
        settle()
        if (present && (hadFocus || findFocus() == null || (!touched && !onBar))) {
            if (key == null || !restore(key)) focus(dock)
        }
    }

    private fun appCard(app: AppEntry) = CardModel(
        key = APP + app.packageName, title = app.label, source = app, fit = true, description = app.label,
        art = { appArtwork(app)?.bitmap }, options = { manageApp(app) }, open = { openApp(app) },
    )

    // endregion
    // region Highlights

    private fun showHighlights(items: List<HomeHighlight>) {
        if (highlights == items) return
        val previous = selected
        highlights = items
        dots.count(items.size)
        select(items.firstOrNull { it.key == previous?.key && it.reason == previous.reason } ?: items.firstOrNull())
    }

    /** With [ready], the change came by itself, and it is slow and quiet. */
    private fun select(highlight: HomeHighlight?, ready: Spotlight.Ready? = null) {
        selected = highlight
        val shown = highlight != null
        val example = highlight?.key?.isExample == true
        val other = example != (exampleActions.first().visibility == VISIBLE)
        val held = actions.hasFocus() && (other || !shown)
        titleActions.forEach { it.visibility = if (example) GONE else VISIBLE }
        exampleActions.forEach { it.visibility = if (example) VISIBLE else GONE }
        actions.visibility = if (shown) VISIBLE else INVISIBLE
        // The button that was pressed has gone away with the examples.
        if (held && !(shown && focus(actionRow))) focusDefault()
        board.visibility = if (shown) VISIBLE else INVISIBLE
        dots.mark(highlights.indexOfFirst { it.key == highlight?.key })
        if (resting) scene.moving = false
        if (!inDeck) display(ready)
        schedule()
    }

    /** Without a title on display, only the light of the last one stays behind the apps. */
    private fun display(ready: Spotlight.Ready? = null) {
        selected?.let { return present(it, ready) }
        spotlight.forget()
        scene.show(spotlight.fixed)
    }

    private fun present(highlight: HomeHighlight, ready: Spotlight.Ready? = null) {
        if (highlight.hidden) {
            spotlight.say(tv.string(R.string.cinema_spoiler_pending), tv.string(R.string.cinema_spoiler_reveal_message))
            return
        }
        val episode = highlight.next?.takeIf { it.season != null && it.episode != null }
            ?.let { tv.string(R.string.cinema_episode_compact, it.season ?: 0, it.episode ?: 0) }
        if (ready != null) spotlight.drift(highlight.title, ready, highlight.reason?.text(), episode)
        else spotlight.show(highlight.title, highlight.reason?.text(), episode, wait = false)
    }

    private fun HomeReason.text() = context.getString(label, *listOfNotNull(subject, other).toTypedArray())

    private fun cycle(step: Int) {
        neighbour(step)?.let { select(it) }
    }

    private fun neighbour(step: Int): HomeHighlight? {
        if (highlights.size <= 1) return null
        val position = highlights.indexOfFirst { it.key == selected?.key }.coerceAtLeast(0)
        return highlights[(position + step + highlights.size) % highlights.size]
    }

    private fun schedule() {
        removeCallbacks(advance)
        removeCallbacks(doze)
        // The picture stops while a title is being read, and goes on by itself for as long as the page is in front.
        turning?.cancel()
        touring?.cancel()
        val next = idle && highlights.size > 1
        if (next) postDelayed(advance, HIGHLIGHT_TIME)
        val shown = selected?.takeIf { onStage && !resting && !it.hidden && wallpaper == Backdrop.CINEMA && Motion.enabled }
        scene.moving = shown != null
        if (shown == null) return
        postDelayed(doze, attended + ATTENTION + 1 - SystemClock.uptimeMillis())
        touring = scope.launch {
            spotlight.tour(shown.title, HIGHLIGHT_TIME, loop = !next)
            neighbour(1)?.takeUnless { it.hidden }?.let { spotlight.warm(it.title) }
        }
    }

    /** With nobody at the remote for a while, the stills stop moving and the TV works less. The highlights still go by. */
    private val resting get() = SystemClock.uptimeMillis() - attended > ATTENTION
    private var attended = SystemClock.uptimeMillis()

    /** The highlight has the whole screen to itself. On the bar over the shelves, the picture is still the one of the card. */
    private val onStage get() = resumed && visible && isAttachedToWindow && hasWindowFocus() && !inDeck && !browsing
    private val idle get() = onStage && !(actions.hasFocus() || navigation.area.hasFocus())

    fun resumeHighlights() {
        resumed = true
        attended = SystemClock.uptimeMillis()
        awake = visible
        // The art was released with the launcher out of sight, so the item in focus asks for it again.
        val row = (zoneInFocus() as? Shelf)?.takeIf { inDeck }
        if (row != null) row.focusAt(row.index) else selected?.let(::present)
        schedule()
    }

    fun pauseHighlights() {
        resumed = false
        schedule()
    }

    /** Called when the launcher leaves the screen, so an app can use this memory. */
    fun rest() {
        awake = false
        spotlight.forget()
        scene.release()
    }

    fun setHighlightsVisible(show: Boolean) {
        visible = show
        if (show) attended = SystemClock.uptimeMillis()
        awake = show && resumed
        if (!show) {
            spotlight.forget()
            scene.release()
        }
        schedule()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        // The keys used in a panel or on another page never came through here.
        if (hasWindowFocus) attended = SystemClock.uptimeMillis()
        schedule()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(advance)
        removeCallbacks(doze)
        touring?.cancel()
        super.onDetachedFromWindow()
    }

    private fun withSelected(action: (HomeHighlight) -> Unit) {
        val item = selected ?: return
        confirmSpoilerReveal(context as Activity, item.hidden) { action(item) }
    }

    private fun watch(item: HomeHighlight) = streaming.open(StreamingTarget(item.title, item.next?.season, item.next?.episode))
    private fun openDetails(item: HomeHighlight) {
        val next = item.next
        if (next?.episode != null) openNext(next) else openTitle(item.title, false)
    }

    // endregion
    // region Shelves

    suspend fun showFeed(source: HomeFeed, discovery: HomeFeed.Discovery) {
        feed = source
        showHighlights(source.highlights(discovery))
        fill(HomeShelf.CONTINUE, source.localShelves.getValue(HomeShelf.CONTINUE))
        fillMarathons(source)
        val examples = discovery.examples
        // The ones that lead the page do not repeat right below it.
        fill(HomeShelf.PICKS, discovery.picks.map { source.card(it.title) }.ifEmpty { (examples - highlights.map { it.title }.toSet()).map { source.card(it) } })
        fill(HomeShelf.TOP, discovery.ranking.ifEmpty { examples.take(10) }.map { source.card(it) })
        fill(HomeShelf.WATCHLIST, source.localShelves.getValue(HomeShelf.WATCHLIST))
        fill(HomeShelf.WATCHED, source.localShelves.getValue(HomeShelf.WATCHED))
        pendingFocus?.let(::restore)
        onFilled?.invoke()
    }

    /** One shelf per service that is installed on this TV, in the order of the dock. */
    suspend fun showServices(source: HomeFeed) {
        val wanted = apps.orEmpty().mapNotNull(StreamingService::of).filter { it.catalogued }.distinct().take(3)
        for (service in services.keys - wanted.toSet()) services.remove(service)?.let(::remove)
        arrange()
        for (service in wanted) {
            val titles = source.popular(service, repository)
            if (titles.isEmpty()) continue
            val reason = HomeReason(R.string.cinema_reason_service, service.within(context))
            val shelf = services.getOrPut(service) {
                Shelf(tv, scope, CardShape.WIDE, reason.text()).also {
                    bind(it)
                    add(it)
                }
            }
            // Still empty, so it goes to its place before it can hold the focus.
            arrange()
            shelf.submit(titles.map { card(service.name, CardShape.WIDE, source.card(it)) })
            awaitFrame()
        }
        pendingFocus?.let(::restore)
    }

    /** Puts the shelves in the order chosen in Settings. The ones of the services go together. */
    fun arrange() {
        val next = order.read(OrderedPage.HOME).flatMap { part ->
            if (part == PagePart.SERVICES) services.values.toList()
            else listOfNotNull(HomeShelf.entries.firstOrNull { it.part == part }?.let(shelves::getValue))
        }
        if (next == arranged) return
        arranged = next
        sort(next)
    }

    private suspend fun fill(shelf: HomeShelf, cards: List<HomeCard>) {
        val view = shelves.getValue(shelf)
        bind(view)
        val models = cards.mapIndexed { index, item ->
            card(shelf.name, shelf.shape, item, numeral = if (shelf == HomeShelf.TOP) "${index + 1}" else null)
        }
        // Two cards may look the same and lead to different episodes, so what is behind them counts too.
        if (models.size == view.items.size && models.zip(view.items).all { (a, b) -> a.sameFace(b) && a.source == b.source }) return
        leaveIfEmpty(view, models)
        view.submit(models)
        // One shelf per frame keeps the remote responsive while the page fills in.
        awaitFrame()
    }

    private suspend fun fillMarathons(source: HomeFeed) {
        val view = shelves.getValue(HomeShelf.MARATHONS)
        bind(view)
        val models = source.marathons.map { saga ->
            val face = listOfNotNull(saga.next?.title, saga.cover).firstOrNull { it.key !in source.hiddenKeys }
            CardModel(
                key = "saga:${saga.id}", title = saga.name, progress = saga.progress, source = saga, artKey = face?.key,
                description = "${saga.name}, " + tv.string(R.string.cinema_marathon_count, saga.completed, saga.items.size),
                art = { still(face) }, open = { openMarathon(saga.id) },
            )
        }
        if (models.size == view.items.size && models.zip(view.items).all { (a, b) -> a.sameFace(b) && a.source == b.source }) return
        leaveIfEmpty(view, models)
        view.submit(models)
        awaitFrame()
    }

    private fun leaveIfEmpty(view: Shelf, models: List<CardModel>) {
        if (models.isEmpty() && view.hasFocus()) focus(dock)
    }

    private fun bind(shelf: Shelf) {
        if (shelf.onSelect != null) return
        shelf.onSelect = { model, card ->
            when (val source = model.source) {
                is HomeCard -> if (source.hidden)
                    spotlight.say(tv.string(R.string.cinema_spoiler_pending), tv.string(R.string.cinema_spoiler_reveal_message))
                else spotlight.show(source.title, source.next?.takeIf { it.waiting }?.let { tv.string(R.string.series_next, it.label(context)) },
                    source.next?.takeUnless { it.waiting }?.label(context), thumbnail = { card.bitmap })
                is Marathon -> spotlightMarathon(source)
            }
        }
    }

    private fun spotlightMarathon(saga: Marathon) {
        val next = saga.next
        val count = tv.string(R.string.cinema_marathon_count, saga.completed, saga.items.size)
        if (next == null || next.title.key in feed?.hiddenKeys.orEmpty()) spotlight.say(saga.name,
            if (next == null) tv.string(R.string.cinema_marathon_finished) else tv.string(R.string.cinema_spoiler_reveal_message), count)
        else spotlight.show(next.title, tv.string(R.string.cinema_reason_marathon, saga.name),
            next.episode?.let { tv.string(R.string.cinema_episode_compact, next.season ?: 0, it) })
    }

    private fun card(prefix: String, shape: CardShape, item: HomeCard, numeral: String? = null): CardModel {
        val title = item.title
        val activity = context as Activity
        // A series in progress leads straight to its next episode.
        val open = if (title.key.isExample) ({ setup.explainExample(changed) }) else ({ confirmSpoilerReveal(activity, item.hidden) {
            item.next?.takeUnless { it.waiting }?.let { openNext(MarathonItem(title, it.season, it.episode)) } ?: openTitle(title, false)
        } })
        return CardModel(
            key = "$prefix:${title.key.kind.path}:${title.key.id}",
            title = if (item.hidden) tv.string(R.string.cinema_spoiler_pending) else title.title,
            progress = item.progress.takeUnless { item.hidden },
            badge = (item.next?.label(context) ?: item.rating?.let(context::ratingBadge))?.takeUnless { item.hidden },
            numeral = numeral, source = item,
            art = {
                when {
                    item.hidden -> null
                    shape == CardShape.POSTER -> repository.artwork(title.poster, ArtSize.POSTER)
                    else -> still(title)
                }
            },
            options = if (item.hidden || title.key.isExample) null else ({ TitleActions(activity, scope, changed).open(title) }),
            open = open,
        )
    }

    private suspend fun still(title: CatalogTitle?): Bitmap? {
        if (title == null) return null
        val path = title.backdrop ?: repository.cachedBackdrop(title.key) ?: repository.details(title.key).value?.backdrop
        return repository.artwork(path, ArtSize.STILL) ?: repository.artwork(title.poster, ArtSize.POSTER)
    }

    // endregion
    // region Focus

    fun focusedKey(): String? = (findFocus() as? ArtCard)?.model?.key ?: pendingFocus

    private fun restore(key: String?): Boolean {
        if (key == null) return false
        val shelf = (listOf(dock) + shelves.values + services.values).firstOrNull { shelf -> shelf.items.any { it.key == key } } ?: return false
        if (!shelf.present || !shelf.select(key)) return false
        pendingFocus = null
        arrived(shelf)
        return true
    }

    /** Remembers the card until its shelf has been loaded. */
    fun restoreWhenReady(key: String?) {
        pendingFocus = key
        if (!restore(key)) focusDefault()
    }

    override fun focusDefault() {
        if (!focus(dock)) focus(navigation)
    }

    /** The Home button and the Início tab always lead here, whatever was on screen. */
    fun reset() {
        pendingFocus = null
        onBar = false
        focusDefault()
    }

    /** The bar over the picture and the apps, for whoever arrives by the tabs. */
    fun showBar() {
        pendingFocus = null
        browsing = false
        // Whoever comes by the tabs is using the remote, so the apps do not take the focus when they load.
        onBar = true
        focus(navigation)
    }

    fun showTop(): Boolean = back(if (dock.ready()) dock else navigation)

    // endregion

    fun setWallpaper(value: Backdrop, bitmap: Bitmap? = null) {
        if (value == wallpaper && bitmap == null) return
        wallpaper = value
        spotlight.fixed = null
        if (value == Backdrop.CINEMA) {
            spotlight.forget()
            selected?.let { if (!inDeck) present(it) }
            schedule()
            return
        }
        schedule()
        scope.launch {
            val source = when (value) {
                Backdrop.PHOTO -> bitmap
                Backdrop.OCEAN -> drawn(R.drawable.backdrop_ocean)
                Backdrop.FOREST -> drawn(R.drawable.backdrop_forest)
                Backdrop.CINEMA -> null
            } ?: return@launch
            val glass = repository.glass(source)
            val picture = withContext(Dispatchers.Default) {
                source.copy(Bitmap.Config.ARGB_8888, true)?.let { SceneLab.picture(it, fullBleed = true) }
            }
            if (wallpaper != value) return@launch
            spotlight.fixed = SceneArt(picture, glass, fullBleed = true)
            scene.show(spotlight.fixed)
        }
    }

    /** The picture of the title on display, for the choice of backgrounds. */
    suspend fun still(): Bitmap? = still(selected?.title)

    fun drawn(resource: Int): Bitmap? = context.getDrawable(resource)?.let { drawable ->
        Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888).also {
            drawable.setBounds(0, 0, it.width, it.height)
            drawable.draw(android.graphics.Canvas(it))
        }
    }

    enum class Place { BAR, BUTTONS, DOCK, SHELVES }

    private companion object {
        const val APP = "app:"
        const val BOARD_BOTTOM = 270
        /** How much lower the title sits while the dock is on screen: halfway between the bar and the apps. */
        const val BOARD_DROP = 40
        const val DOCK_TOP = 432
        /** How long each highlight stays. */
        const val HIGHLIGHT_TIME = 15_000L
        const val PREPARE_TIME = 6_000L
        const val ATTENTION = 10 * 60_000L
        const val DOCK_GAP = Gap.BUTTON
        /** Full scale of the bar, in the unit [Glide] settles by. */
        const val REVEALED = 200f
    }
}

/** Position in the set of highlights. */
@SuppressLint("ViewConstructor")
private class Dots(private val tv: Cinema) : LinearLayout(tv.context) {
    init {
        gravity = Gravity.CENTER_VERTICAL
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    fun count(size: Int) {
        val wanted = if (size > 1) size else 0
        while (childCount > wanted) removeViewAt(childCount - 1)
        while (childCount < wanted) addView(View(context), LayoutParams(tv.px(6), tv.px(3)).apply { marginStart = tv.px(6) })
    }

    fun mark(index: Int) {
        for (position in 0 until childCount) {
            val active = position == index
            val dot = getChildAt(position)
            dot.background = tv.shape(if (active) tv.ink else 0x59EBE1D8, 3)
            dot.layoutParams.width = tv.px(if (active) 22 else 6)
        }
        requestLayout()
    }
}

package br.com.cineos.launcher.catalog

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.TextUtils
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import br.com.cineos.launcher.R
import br.com.cineos.launcher.catalog.TmdbRepository.ArtSize
import br.com.cineos.launcher.marathon.MarathonItem
import br.com.cineos.launcher.marathon.addToMarathon
import br.com.cineos.launcher.personal.PersonalEditor
import br.com.cineos.launcher.personal.PersonalSummary
import br.com.cineos.launcher.personal.display
import br.com.cineos.launcher.personal.sessionLabel
import br.com.cineos.launcher.personal.ratingLabel
import br.com.cineos.launcher.personal.EpisodeMark
import br.com.cineos.launcher.personal.EpisodeSpot
import br.com.cineos.launcher.personal.PersonalRecord
import br.com.cineos.launcher.personal.SeriesProgress
import br.com.cineos.launcher.personal.ViewingStatus
import br.com.cineos.launcher.personal.aired
import br.com.cineos.launcher.personal.progressLabel
import br.com.cineos.launcher.streaming.StreamingPicker
import br.com.cineos.launcher.streaming.StreamingTarget
import br.com.cineos.launcher.streaming.offerSections
import br.com.cineos.launcher.ui.Billboard
import br.com.cineos.launcher.ui.CardModel
import br.com.cineos.launcher.ui.CardShape
import br.com.cineos.launcher.ui.Cinema
import br.com.cineos.launcher.ui.CinemaActivity
import br.com.cineos.launcher.ui.ControlRow
import br.com.cineos.launcher.ui.Gap
import br.com.cineos.launcher.ui.RoundedArt
import br.com.cineos.launcher.ui.SheetArt
import br.com.cineos.launcher.ui.SheetPage
import br.com.cineos.launcher.ui.SheetRow
import br.com.cineos.launcher.ui.Shelf
import br.com.cineos.launcher.ui.Stage
import br.com.cineos.launcher.ui.veil
import br.com.cineos.launcher.ui.duration
import br.com.cineos.launcher.ui.facts
import br.com.cineos.launcher.ui.glassDialog
import br.com.cineos.launcher.ui.posterOf
import br.com.cineos.launcher.ui.sheet
import br.com.cineos.launcher.ui.TabStrip
import br.com.cineos.launcher.ui.CardMark
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** One title. The top belongs to the film, and seasons and episodes live in the page, not in a list on top of it. */
class TitleActivity : CinemaActivity() {
    private val scope = MainScope()
    private val tv by lazy { Cinema(this) }
    private val repository by lazy { TmdbRepository.get(this) }
    private val watchPicker by lazy { StreamingPicker(this, scope) }
    private val menu by lazy { TitleActions(this, scope) }
    private lateinit var key: MediaKey
    private lateinit var snapshot: CatalogTitle
    private lateinit var editor: PersonalEditor
    private lateinit var stage: Stage
    private lateinit var board: Billboard
    private lateinit var actionZone: ControlRow
    private lateinit var watch: Button
    private lateinit var save: Button
    private lateinit var more: Button
    private lateinit var retry: Button
    private lateinit var mine: TextView
    private lateinit var offers: LinearLayout
    private val seasonsBar by lazy { tv.row() }
    private val seasonTabs by lazy { TabStrip(tv, SEASON_REST) { key, pressed -> if (pressed || key != season) openSeason(key as Int, focus = pressed) } }
    private var episodes: Shelf? = null
    private var season = 0
    /** The season whose episodes are on screen, which is not the chosen one while it loads. */
    private var listed = 0
    private var shown = emptyList<Episode>()
    /** How far the viewer is in this series. */
    private var mark: EpisodeMark? = null
    private var request: Job? = null
    private var episodeRequest: Job? = null
    private var artJob: Job? = null
    private var details: TitleDetails? = null
    private var providers: WatchProviders? = null
    private var cameFrom: Pair<Int, Int>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val kind = MediaKind.entries.firstOrNull { it.name == intent.getStringExtra("kind") }
        val id = intent.getIntExtra("id", 0)
        if (kind == null || id <= 0) {
            finish()
            return
        }
        key = MediaKey(kind, id)
        snapshot = CatalogTitle(key, intent.getStringExtra("title") ?: getString(R.string.catalog),
            intent.getStringExtra("year").orEmpty(), intent.getStringExtra("poster"),
            intent.getStringExtra("backdrop"), intent.getStringExtra("synopsis"),
            intent.getStringExtra("releaseDate")?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() })
        editor = PersonalEditor(this, scope, { snapshot }, onAddToMarathon = {
            addToMarathon(this, scope, listOf(MarathonItem(snapshot)))
        }, showSummary = ::showMine)
        val episode = intent.getIntExtra("episode", 0)
        if (key.kind == MediaKind.SERIES && episode > 0) cameFrom = intent.getIntExtra("season", 0) to episode
        createStage()
        render()
        load()
        if (savedInstanceState == null) {
            if (intent.getBooleanExtra("openPersonalRecord", false)) editor.open()
            cameFrom?.let { (season, number) -> openEpisode(season, number) }
        }
    }

    override fun onStart() {
        super.onStart()
        if (!::stage.isInitialized) return
        stage.awake = true
        loadArt()
    }

    override fun onStop() {
        if (::stage.isInitialized) {
            stage.awake = false
            artJob?.cancel()
            stage.scene.release()
        }
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (::editor.isInitialized) editor.refresh()
    }

    internal override fun onLibraryChanged() {
        if (::editor.isInitialized) editor.refresh()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (!stage.back(actionZone)) super.onBackPressed()
    }

    private fun createStage() {
        stage = Stage(tv).apply {
            rest = tv.px(REST)
            line = tv.px(40)
        }
        val head = FrameLayout(this).apply { clipChildren = false }
        board = Billboard(tv, lines = 3)
        head.addView(board, FrameLayout.LayoutParams(tv.px(Billboard.WIDTH), tv.px(BOARD_BOTTOM - 40)).apply {
            leftMargin = tv.safe
            topMargin = tv.px(40)
        })
        val actions = tv.row()
        watch = tv.heroAction(R.string.cinema_watch, R.drawable.ic_play) { watchPicker.open(StreamingTarget(snapshot), providers) }
        actions.addView(watch)
        save = tv.heroAction(R.string.cinema_save, R.drawable.ic_plus, accessibilityLabel = R.string.tmdb_watchlist_add) {
            editor.toggleWatchlist()
        }
        tv.append(actions, save)
        tv.append(actions, tv.heroAction(R.string.cinema_hero_record, R.drawable.ic_clipboard_list,
            accessibilityLabel = R.string.personal_record) { editor.open() })
        more = tv.button(R.string.cinema_synopsis) {
            glassDialog(this).setTitle(snapshot.title).setMessage(board.synopsis.text)
                .setPositiveButton(R.string.streaming_close, null).show()
        }.apply { visibility = View.GONE }
        tv.append(actions, more)
        retry = tv.button(R.string.retry) { load() }.apply { visibility = View.GONE }
        tv.append(actions, retry)
        head.addView(actions, FrameLayout.LayoutParams(-2, -2).apply {
            leftMargin = tv.safe
            topMargin = tv.px(BOARD_BOTTOM + Gap.BLOCK)
        })
        mine = tv.text("", 14, 500, tv.soft).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        offers = tv.row()
        val facts = tv.row()
        facts.addView(offers)
        facts.addView(mine)
        head.addView(facts, FrameLayout.LayoutParams(-2, tv.px(30)).apply {
            leftMargin = tv.safe
            topMargin = tv.px(BOARD_BOTTOM + 68)
        })
        stage.overlay(head, FrameLayout.LayoutParams(-1, -1))
        board.synopsis.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            val layout = (view as TextView).layout
            val cut = layout != null && layout.lineCount > 0 && layout.getEllipsisCount(layout.lineCount - 1) > 0
            view.post { if (!more.isFocused) more.visibility = if (cut) View.VISIBLE else View.GONE }
        }
        actionZone = ControlRow(actions) { (0 until actions.childCount).map(actions::getChildAt) }
        stage.header = listOf(actionZone)
        stage.onTravel = { progress ->
            head.veil((1f - progress * 1.7f).coerceIn(0f, 1f))
            head.translationY = -tv.px(70) * progress
            stage.scene.depth = progress
        }
        setContentView(stage)
        stage.focus(actionZone)
    }

    private fun render() {
        val data = details
        board.title(snapshot.title)
        board.facts(tv.facts(snapshot, data))
        board.synopsis(data?.overview ?: snapshot.synopsis)
        val people = data?.directors.orEmpty().take(2)
        board.reason(if (people.isEmpty()) null else tv.string(R.string.cinema_directed_by, people.joinToString(", ")))
    }

    private fun load() {
        request?.cancel()
        retry.visibility = View.GONE
        loadArt()
        request = scope.launch {
            launch { repository.titleLogo(key)?.let(board::lettering) }
            launch {
                providers = repository.providers(key)
                showOffers(providers)
            }
            val response = repository.details(key)
            val data = response.value
            if (data == null) {
                board.reason(getString(response.error?.message() ?: R.string.tmdb_service_error))
                retry.visibility = View.VISIBLE
                return@launch
            }
            details = data
            snapshot = data.title
            render()
            loadArt()
            if (data.seasons.isNotEmpty()) showSeasons(data.seasons)
            if (data.collection != null) launch { showCollection(data.collection) }
            showCast(data.cast)
            showRelated(repository.recommendations(key).value.orEmpty())
        }
    }

    private fun loadArt() {
        artJob?.cancel()
        artJob = scope.launch {
            val path = snapshot.backdrop ?: details?.backdrop ?: repository.cachedBackdrop(key)
            val art = repository.scene(path)
            if (art != null) stage.scene.show(art)
            else repository.artwork(snapshot.poster, ArtSize.POSTER)?.let { stage.scene.tint(repository.glass(it)) }
        }
    }

    private fun showMine(value: PersonalSummary?) {
        if (value == null) {
            mine.setText(R.string.personal_read_error)
            return
        }
        val record = value.record
        val seen = SeriesProgress(this).read(record)
        if (seen != mark) {
            mark = seen
            episodes?.takeIf { it.items.isNotEmpty() }?.let { shelf -> shelf.submit(shown.map { episodeCard(it, listed) }) }
        }
        showNext(record)
        val saved = record?.watchlisted == true
        tv.icon(save, if (saved) R.drawable.ic_check else R.drawable.ic_plus)
        save.contentDescription = getString(if (saved) R.string.tmdb_watchlist_remove else R.string.tmdb_watchlist_add)
        summary = value
        sayMine()
    }

    private fun sayMine() {
        val value = summary ?: return
        val record = value.record
        mine.text = listOfNotNull(
            record?.tmdbRating?.let { getString(R.string.personal_your_rating, ratingLabel(it)) },
            record?.status?.takeIf { value.sessions == 0 }?.let { getString(it.label) },
            getString(R.string.personal_favorite).takeIf { record?.favorite == true },
            progressLabel(record).takeIf { record?.progress in 1..99 },
            soon?.takeIf { record?.status == ViewingStatus.WATCHING || record?.progress != null }?.let { getString(R.string.series_next, it.label(this)) },
            value.lastWatched?.let { getString(R.string.personal_viewed_on, it.display()) },
            sessionLabel(value.sessions).takeIf { value.sessions > 1 },
        ).joinToString("    ")
    }

    private var nextJob: Job? = null
    /** The next episode when it has not been shown yet. */
    private var soon: EpisodeSpot? = null
    private var summary: PersonalSummary? = null

    /** The button of a series says which episode it opens. */
    private fun showNext(record: PersonalRecord?) {
        if (key.kind != MediaKind.SERIES) return
        val series = SeriesProgress(this)
        fun say(found: EpisodeSpot?) {
            soon = found?.takeIf { it.waiting }
            val next = found?.takeUnless { it.waiting }
            val label = next?.let { getString(R.string.cinema_watch_episode, it.label(this)) } ?: getString(R.string.cinema_watch)
            if (watch.text.toString() != label) watch.text = label
        }
        val current = record ?: PersonalRecord(snapshot)
        say(series.knownFollowing(current))
        nextJob?.cancel()
        nextJob = scope.launch {
            val before = soon
            say(series.following(current))
            if (soon != before) sayMine()
        }
    }

    /** The logos of the services that include the title, instead of a paragraph about availability. */
    private suspend fun showOffers(data: WatchProviders?) {
        val included = data?.offerSections().orEmpty().firstOrNull()
        offers.removeAllViews()
        if (included == null) return
        val (section, providers) = included
        offers.addView(tv.text(getString(if (section == R.string.cinema_provider_subscription) R.string.cinema_available_in else section), 14, 500, tv.soft))
        stage.settle()
        for (offer in providers.take(5)) {
            val logo = repository.artwork(offer.logo, ArtSize.LOGO) ?: continue
            tv.append(offers, tv.image(ImageView.ScaleType.FIT_CENTER).apply {
                setImageDrawable(RoundedArt(logo, tv.px(6f)))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                contentDescription = offer.name
                layoutParams = LinearLayout.LayoutParams(tv.px(26), tv.px(26))
            }, Gap.TEXT)
        }
        offers.addView(View(this), LinearLayout.LayoutParams(tv.px(Gap.ROW), 1))
        stage.settle()
    }

    // region Seasons and episodes

    private fun showSeasons(available: List<Season>) {
        val ordered = available.filter { it.number > 0 } + available.filter { it.number == 0 }
        if (episodes == null) {
            val single = ordered.size == 1
            val shelf = Shelf(tv, scope, CardShape.STILL, if (single) getString(R.string.cinema_episodes) else null)
            episodes = shelf
            if (single) stage.add(shelf, top = 0, at = 0)
            else {
                val block = FrameLayout(this).apply { clipChildren = false }
                // The number of the first season sits on the left edge of the page.
                block.addView(seasonsBar, FrameLayout.LayoutParams(-2, -2).apply { leftMargin = tv.safe - tv.tuck })
                seasonsBar.addView(seasonTabs)
                if (ordered.size > MAX_SEASONS) tv.append(seasonsBar, tv.button(R.string.cinema_all_seasons, subtle = true) { chooseSeason(ordered) }, Gap.TEXT)
                stage.add(block, ControlRow(seasonsBar, preferred = { seasonTabs.find(season).takeIf { !seasonsBar.hasFocus() } }) {
                    seasonTabs.items + (1 until seasonsBar.childCount).map(seasonsBar::getChildAt)
                }, top = 0, at = 0)
                stage.add(shelf, top = Gap.CARD, at = 1, anchor = block)
                seasonTabs.submit(ordered.take(MAX_SEASONS).map { TabStrip.Tab(it.number,
                    if (it.number == 0) getString(R.string.cinema_specials) else getString(R.string.catalog_season_number, it.number)) }, season)
            }
        }
        openSeason(cameFrom?.first ?: season.takeIf { it > 0 } ?: mark?.season ?: ordered.first().number, focus = false)
    }

    /** Long series keep the first seasons in the page and the complete list one press away. */
    private fun chooseSeason(available: List<Season>) {
        sheet(SheetPage(getString(R.string.catalog_seasons), snapshot.title, posterOf(snapshot, repository)) {
            available.map { item ->
                SheetRow(if (item.number == 0) getString(R.string.cinema_specials) else getString(R.string.catalog_season_number, item.number),
                    value = if (item.episodes > 0) resources.getQuantityString(R.plurals.cinema_episode_count, item.episodes, item.episodes) else null,
                    checked = item.number == season) { openSeason(item.number, focus = true) }
            }
        })
    }

    private fun openSeason(number: Int, focus: Boolean) {
        markSeason(number)
        val shelf = episodes ?: return
        episodeRequest?.cancel()
        episodeRequest = scope.launch {
            val result = repository.episodes(key, number)
            val list = result.value.orEmpty()
            if (season != number) return@launch
            if (list.isEmpty() && (focus || shelf.items.isNotEmpty())) {
                // The episodes that were on screen stay, and the tab can be tried again.
                if (shelf.items.isNotEmpty()) markSeason(listed)
                Toast.makeText(this@TitleActivity, result.error?.message() ?: R.string.catalog_empty, Toast.LENGTH_LONG).show()
                return@launch
            }
            if (list.isEmpty() && result.error != null) retry.visibility = View.VISIBLE
            val target = cameFrom?.takeIf { it.first == number }?.second
            listed = number
            shown = list
            // The page opens on the next episode to watch.
            val next = mark?.takeIf { it.season == number }?.let { seen -> list.firstOrNull { it.number > seen.episode } ?: list.lastOrNull() }?.number
            shelf.submit(list.map { episodeCard(it, number) }, select = "episode/$number/${target ?: next ?: 1}")
            if (focus && list.isNotEmpty()) stage.focus(shelf)
        }
    }

    private fun episodeCard(episode: Episode, season: Int): CardModel {
        val name = episode.name ?: getString(R.string.catalog_episode_number, episode.number)
        return CardModel(
            key = "episode/$season/${episode.number}", title = getString(R.string.catalog_episode_label, episode.number, name),
            detail = listOfNotNull(episode.minutes?.let(tv::duration), episode.airDate?.display()).joinToString("   "),
            mark = if (mark?.covers(season, episode.number) == true) CardMark.DONE else null,
            source = episode, art = { repository.artwork(episode.still, ArtSize.EPISODE) ?: repository.artwork(snapshot.backdrop, ArtSize.STILL) },
            options = { addToMarathon(this, scope, listOf(MarathonItem(snapshot, season, episode.number, episode.name, date = episode.airDate))) },
        ) { showEpisode(episode, season) }
    }

    private fun markSeason(number: Int) {
        season = number
        seasonTabs.select(number)
    }

    private fun openEpisode(season: Int, number: Int) {
        scope.launch {
            val response = repository.episodes(key, season)
            val episode = response.value?.firstOrNull { it.number == number } ?: Episode(number, null, null, null)
            showEpisode(episode, season)
        }
    }

    private fun showEpisode(episode: Episode, season: Int) {
        val name = episode.name ?: getString(R.string.catalog_episode_number, episode.number)
        val intro = listOfNotNull(getString(R.string.cinema_episode_compact, season, episode.number),
            episode.minutes?.let(tv::duration), episode.airDate?.display()).joinToString("   ") + "\n\n" + (episode.overview ?: getString(R.string.catalog_no_overview))
        val still = SheetArt(SheetArt.Shape.BANNER) {
            repository.artwork(episode.still, ArtSize.EPISODE) ?: repository.artwork(snapshot.backdrop, ArtSize.STILL)
        }.takeIf { episode.still != null || snapshot.backdrop != null }
        sheet(SheetPage(name, intro, still, textLines = 8) {
            listOfNotNull(
                SheetRow(getString(R.string.cinema_watch), symbol = R.drawable.ic_play, opens = true) {
                    watchPicker.open(StreamingTarget(snapshot, season, episode.number), providers)
                },
                // Pointing at the episode is the natural way to say how far one is. Specials have no place in the order.
                SheetRow(getString(R.string.series_stop_here), symbol = R.drawable.ic_circle_check,
                    checked = mark?.season == season && mark?.episode == episode.number) { editor.stopAt(season, episode.number) }
                    .takeIf { season > 0 && episode.aired() },
                SheetRow(getString(R.string.cinema_marathon_add_to), symbol = R.drawable.ic_route, opens = true) {
                    addToMarathon(this, scope, listOf(MarathonItem(snapshot, season, episode.number, episode.name, date = episode.airDate)))
                },
                episode.overview?.takeIf { it.length > SHEET_SYNOPSIS }?.let { overview ->
                    SheetRow(getString(R.string.cinema_synopsis), symbol = R.drawable.ic_book_open_text, opens = true) {
                        glassDialog(this).setTitle(name).setMessage(overview).setPositiveButton(R.string.streaming_close, null).show()
                    }
                },
            )
        })
    }

    // endregion

    private suspend fun showCollection(collection: CollectionRef) {
        val parts = repository.collection(collection.id).value.orEmpty().sortedBy { it.releaseDate ?: java.time.LocalDate.MAX }
        if (parts.size > 1) shelf(collection.name, CardShape.POSTER, parts.map(::card), select = card(snapshot).key)
    }

    private fun showRelated(titles: List<CatalogTitle>) =
        shelf(getString(R.string.cinema_related), CardShape.WIDE, titles.filter { it.key != key && it.backdrop != null }.take(16).map { title ->
            card(title, wide = true)
        })

    private fun showCast(cast: List<CastMember>) = shelf(getString(R.string.cinema_cast), CardShape.PERSON, cast.mapIndexed { index, person ->
        CardModel("person/$index", person.name, person.character.orEmpty(), art = { repository.artwork(person.photo, ArtSize.FACE) }) {
            startActivity(PersonActivity.open(this, person))
        }
    })

    private val shelves = mutableMapOf<String, Shelf>()

    private fun shelf(heading: String, shape: CardShape, cards: List<CardModel>, select: String? = null) {
        val row = shelves.getOrPut(heading) { Shelf(tv, scope, shape, heading).also { stage.add(it, top = if (stage.deck.childCount == 0) 0 else 24) } }
        row.submit(cards, select)
    }

    private fun card(title: CatalogTitle, wide: Boolean = false) = CardModel(
        "${title.key.kind.path}/${title.key.id}", title.title, source = title, dimmed = false,
        art = {
            if (wide) repository.artwork(title.backdrop, ArtSize.STILL) else repository.artwork(title.poster, ArtSize.POSTER)
        }, options = { menu.open(title) },
    ) { if (title.key != key) startActivity(open(this, title)) else stage.focus(actionZone) }

    companion object {
        private const val BOARD_BOTTOM = 296
        private const val REST = 416
        private const val MAX_SEASONS = 6
        private const val SEASON_REST = 260L
        /** Longer texts do not fit in the sheet of an episode. */
        private const val SHEET_SYNOPSIS = 260

        internal fun open(context: Context, title: CatalogTitle, showRecord: Boolean = false): Intent = Intent(context, TitleActivity::class.java)
            .putExtra("kind", title.key.kind.name).putExtra("id", title.key.id)
            .putExtra("title", title.title).putExtra("poster", title.poster).putExtra("year", title.year)
            .putExtra("openPersonalRecord", showRecord).putExtra("backdrop", title.backdrop).putExtra("synopsis", title.synopsis)
            .putExtra("releaseDate", title.releaseDate?.toString())

        internal fun openMarathonItem(context: Context, item: MarathonItem): Intent = open(context, item.title)
            .putExtra("season", item.season ?: 0).putExtra("episode", item.episode ?: 0)
    }
}

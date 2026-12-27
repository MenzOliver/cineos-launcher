package br.com.cineos.launcher.catalog

import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteException
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import br.com.cineos.launcher.R
import br.com.cineos.launcher.catalog.TmdbRepository.ArtSize
import br.com.cineos.launcher.personal.PersonalRecord
import br.com.cineos.launcher.personal.PersonalStore
import br.com.cineos.launcher.personal.display
import br.com.cineos.launcher.personal.ratingBadge
import br.com.cineos.launcher.ui.Billboard
import br.com.cineos.launcher.ui.CardMark
import br.com.cineos.launcher.ui.CardModel
import br.com.cineos.launcher.ui.CardShape
import br.com.cineos.launcher.ui.Cinema
import br.com.cineos.launcher.ui.CinemaActivity
import br.com.cineos.launcher.ui.ControlRow
import br.com.cineos.launcher.ui.Hero
import br.com.cineos.launcher.ui.RoundedArt
import br.com.cineos.launcher.ui.Shelf
import br.com.cineos.launcher.ui.Spotlight
import br.com.cineos.launcher.ui.Stage
import br.com.cineos.launcher.ui.glassDialog
import br.com.cineos.launcher.ui.veil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Everything someone acted in or directed. What the viewer has already seen comes marked. */
class PersonActivity : CinemaActivity() {
    private val scope = MainScope()
    private val tv by lazy { Cinema(this) }
    private val repository by lazy { TmdbRepository.get(this) }
    private val menu by lazy { TitleActions(this, scope) { refreshLibrary() } }
    private lateinit var stage: Stage
    private lateinit var spotlight: Spotlight
    private lateinit var controls: ControlRow
    private lateinit var biography: Button
    private lateinit var retry: Button
    private val shelves = linkedMapOf<Int, Shelf>()
    private var person: Person? = null
    private var name = ""
    private var id = 0
    private var library = emptyMap<MediaKey, PersonalRecord>()
    private var seen = emptySet<MediaKey>()
    private var work: Job? = null
    /** Why there is nothing to show, until the next try. */
    private var failure: Int? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        id = intent.getIntExtra(ID, 0)
        name = intent.getStringExtra(NAME).orEmpty()
        if (id <= 0) {
            finish()
            return
        }
        createStage()
        load()
    }

    private fun createStage() {
        stage = Stage(tv).apply {
            veil = true
            rest = tv.px(Hero.REST)
            line = tv.px(Hero.LINE)
        }
        val board = Billboard(tv, lines = 2)
        spotlight = Spotlight(tv, stage.scene, board, scope)
        stage.overlay(board, FrameLayout.LayoutParams(tv.px(Billboard.WIDTH), tv.px(Hero.BOTTOM - Hero.TOP)).apply {
            leftMargin = tv.safe
            topMargin = tv.px(Hero.TOP)
        })
        val portrait = tv.image()
        stage.overlay(portrait, FrameLayout.LayoutParams(tv.px(PORTRAIT), tv.px(PORTRAIT * 3 / 2), android.view.Gravity.END).apply {
            rightMargin = tv.safe
            topMargin = tv.px(Hero.TOP)
        })
        val actions = tv.row()
        biography = tv.heroAction(R.string.person_biography, R.drawable.ic_book_open_text) {
            glassDialog(this).setTitle(name).setMessage(person?.biography.orEmpty()).setPositiveButton(R.string.streaming_close, null).show()
        }.apply { visibility = View.GONE }
        retry = tv.button(R.string.retry) { load() }.apply { visibility = View.GONE }
        actions.addView(biography)
        tv.append(actions, retry)
        stage.overlay(actions, FrameLayout.LayoutParams(-2, -2).apply {
            leftMargin = tv.safe
            topMargin = tv.px(Hero.ACTIONS)
        })
        controls = ControlRow(actions) { listOf(biography, retry) }
        stage.header = listOf(controls)
        stage.onTravel = { progress ->
            val away = (1f - progress * 1.6f).coerceIn(0f, 1f)
            actions.veil(away)
            portrait.alpha = away
            board.translationY = tv.px(Hero.DROP) * progress
        }
        stage.onZone = { zone -> if (zone !is Shelf) introduce() }
        setContentView(stage)
        introduce()
        scope.launch {
            repository.artwork(intent.getStringExtra(PHOTO), ArtSize.FACE)?.let {
                portrait.setImageDrawable(RoundedArt(it, tv.px(10f), crop = true))
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (!::stage.isInitialized) return
        stage.awake = true
        val shelf = stage.zoneInFocus() as? Shelf
        if (shelf != null) shelf.focusAt(shelf.index) else introduce()
    }

    override fun onResume() {
        super.onResume()
        if (::stage.isInitialized) refreshLibrary()
    }

    override fun onStop() {
        if (::stage.isInitialized) {
            stage.awake = false
            spotlight.forget()
            stage.scene.release()
        }
        super.onStop()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    internal override fun onLibraryChanged() = refreshLibrary()

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (!stage.back(controls)) super.onBackPressed()
    }

    private fun introduce() {
        val data = person
        val facts = data?.let {
            listOfNotNull(
                it.birthday?.let { day -> getString(if (it.deathday == null) R.string.person_born else R.string.person_lived, day.display(), it.deathday?.display()) },
                it.birthplace,
            ).joinToString("    ")
        }
        spotlight.say(data?.name ?: name, data?.biography ?: getString(if (data == null) failure ?: R.string.catalog_loading else R.string.person_no_biography),
            facts, data?.known?.firstOrNull { it.title.backdrop != null }?.title)
    }

    private fun load() {
        work?.cancel()
        retry.visibility = View.GONE
        failure = null
        introduce()
        work = scope.launch {
            val answer = repository.person(id)
            val data = answer.value
            if (data == null) {
                failure = answer.error?.message() ?: R.string.tmdb_service_error
                retry.visibility = View.VISIBLE
                stage.focus(controls)
                introduce()
                return@launch
            }
            person = data
            biography.visibility = if (data.biography == null) View.GONE else View.VISIBLE
            if (!stage.inDeck) introduce()
            readLibrary()
            show(data)
            if (stage.findFocus() == null) stage.focusDefault()
        }
    }

    private fun refreshLibrary() {
        val data = person ?: return
        scope.launch {
            val before = library to seen
            readLibrary()
            if (before != library to seen) show(data)
        }
    }

    private suspend fun readLibrary() {
        val snapshot = withContext(Dispatchers.IO) {
            try { PersonalStore.get(this@PersonActivity).snapshot() } catch (_: SQLiteException) { null }
        } ?: return
        library = snapshot.records.associateBy { it.key }
        seen = snapshot.watchedTitles()
    }

    private fun show(data: Person) {
        fun row(label: Int, shape: CardShape, credits: List<Credit>) {
            val shelf = shelves.getOrPut(label) {
                Shelf(tv, scope, shape, getString(label)).also { created ->
                    created.onSelect = { model, card ->
                        val credit = model.source as Credit
                        spotlight.show(credit.title, role = credit.role) { card.bitmap }
                    }
                    stage.add(created)
                }
            }
            shelf.submit(credits.map { card(label, shape, it) })
        }
        // Whoever is known for directing comes with the films they made first.
        val made = { row(R.string.person_directed, CardShape.POSTER, data.directed) }
        row(R.string.person_known, CardShape.WIDE, data.known)
        if (data.directs) made()
        row(R.string.catalog_movies, CardShape.POSTER, data.acted.filter { it.title.key.kind == MediaKind.MOVIE })
        row(R.string.catalog_series, CardShape.POSTER, data.acted.filter { it.title.key.kind == MediaKind.SERIES })
        if (!data.directs) made()
    }

    private fun card(row: Int, shape: CardShape, credit: Credit): CardModel {
        val title = credit.title
        return CardModel(
            "$row/${title.key.kind.path}/${title.key.id}", title.title,
            detail = listOfNotNull(title.year.ifBlank { getString(R.string.person_soon) }, credit.role).joinToString("   "),
            badge = library[title.key]?.tmdbRating?.let(::ratingBadge), mark = if (title.key in seen) CardMark.DONE else null, source = credit,
            art = {
                if (shape == CardShape.WIDE) repository.artwork(title.backdrop, ArtSize.STILL) ?: repository.artwork(title.poster, ArtSize.POSTER)
                else repository.artwork(title.poster, ArtSize.POSTER)
            },
            options = { menu.open(title) },
        ) { startActivity(TitleActivity.open(this, title)) }
    }

    companion object {
        private const val PORTRAIT = 134
        private const val ID = "person"
        private const val NAME = "name"
        private const val PHOTO = "photo"

        internal fun open(context: Context, person: CastMember): Intent = Intent(context, PersonActivity::class.java)
            .putExtra(ID, person.id).putExtra(NAME, person.name).putExtra(PHOTO, person.photo)
    }
}

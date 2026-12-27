package br.com.cineos.launcher.streaming

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteException
import android.graphics.drawable.Drawable
import android.net.Uri
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import br.com.cineos.launcher.Locality
import br.com.cineos.launcher.R
import br.com.cineos.launcher.apps.AppEntry
import br.com.cineos.launcher.apps.AppInventory
import br.com.cineos.launcher.catalog.CatalogTitle
import br.com.cineos.launcher.catalog.MediaKind
import br.com.cineos.launcher.catalog.TmdbRepository
import br.com.cineos.launcher.catalog.WatchProviders
import br.com.cineos.launcher.personal.EpisodeSpot
import br.com.cineos.launcher.personal.PersonalRecord
import br.com.cineos.launcher.personal.PersonalStore
import br.com.cineos.launcher.personal.SeriesProgress
import br.com.cineos.launcher.ui.Cinema
import br.com.cineos.launcher.ui.RoundedArt
import br.com.cineos.launcher.ui.Sheet
import br.com.cineos.launcher.ui.SheetArt
import br.com.cineos.launcher.ui.SheetList
import br.com.cineos.launcher.ui.SheetPage
import br.com.cineos.launcher.ui.SheetRow
import br.com.cineos.launcher.ui.glassDialog
import br.com.cineos.launcher.ui.posterOf
import br.com.cineos.launcher.ui.sheet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class StreamingPicker(private val activity: Activity, private val scope: CoroutineScope) {
    private val repository = TmdbRepository.get(activity)
    private val preferences = activity.getSharedPreferences("cineos-streaming-links", Context.MODE_PRIVATE)
    private val links = StreamingLinks.get(activity)
    private val tv = Cinema(activity)

    private var opening: Job? = null

    /** For a series without an episode, what opens is the next one to watch. */
    fun open(asked: StreamingTarget, known: WatchProviders? = null) {
        if (opening?.isActive == true) return
        opening = scope.launch {
            val request = coroutineContext.job
            var target = asked
            var waiting: SheetPage? = null
            // Local answers open the options directly. The notice is for real waits.
            val notice = launch {
                delay(LOADING_NOTICE_DELAY)
                waiting = SheetPage(target.heading(), activity.getString(R.string.catalog_loading), art(target), onLeave = { request.cancel() }) { emptyList() }
                    .also { activity.sheet(it) }
            }
            val inventory = async(Dispatchers.IO) { AppInventory.get(activity).currentApps() }
            val next = async { if (asked.title.key.kind == MediaKind.SERIES && asked.episode == null) nextEpisode(asked.title) else null }
            val offers = known ?: repository.providers(target.title.key)
            val apps = inventory.await()
            next.await()?.let { target = asked.copy(season = it.season, episode = it.episode, found = true) }
            // By the time a service is chosen, its link is usually here.
            if (StreamingService.entries.any { it.linkId != null && it.installed(apps) != null }) scope.launch { links.prepare(asked.title.key) }
            notice.cancel()
            val page = options(target, offers, apps)
            val sheet = Sheet.of(activity)
            if (waiting != null && sheet?.page === waiting) sheet?.replace(page) else activity.sheet(page)
        }
    }

    private suspend fun nextEpisode(title: CatalogTitle): EpisodeSpot? {
        val record = withContext(Dispatchers.IO) {
            try { PersonalStore.get(activity).summary(title.key).record } catch (_: SQLiteException) { null }
        }
        return SeriesProgress(activity).upNext(record ?: PersonalRecord(title))
    }

    private fun StreamingTarget.heading() = if (episode == null) title.title
        else activity.getString(R.string.streaming_episode, title.title, season ?: 0, episode)

    private fun art(target: StreamingTarget) = posterOf(target.title, repository)

    private fun options(target: StreamingTarget, offers: WatchProviders?, apps: List<AppEntry>): SheetPage {
        val offered = offers?.offerSections().orEmpty()
        val rent = offered.firstOrNull { it.first == R.string.cinema_provider_rent }?.second
        val buy = offered.firstOrNull { it.first == R.string.cinema_provider_buy }?.second
        // Most stores rent and sell the same title, and listing them twice only makes the sheet longer.
        val sections = if (rent == null || rent.toSet() != buy?.toSet()) offered else offered.mapNotNull { (label, providers) ->
            when (label) {
                R.string.cinema_provider_rent -> R.string.streaming_rent_or_buy to providers
                R.string.cinema_provider_buy -> null
                else -> label to providers
            }
        }
        val confirmed = sections.flatMap { (label, providers) ->
            listOf(Row.Heading(label)) + providers.map { offer ->
                val app = if (offer.service != null) offer.service.installed(apps) else
                    apps.firstOrNull { it.label.streamingName() == offer.name.streamingName() }
                Row.Option(offer, app)
            }.sortedBy { it.app == null }
        }
        val listed = sections.flatMap { it.second }.mapNotNull(StreamingOffer::service).toSet()
        val other = StreamingService.entries.filterNot { it in listed }.mapNotNull { service ->
            service.installed(apps)?.let { Row.Option(StreamingOffer(service.label, null, service), it) }
        }
        val rows = when {
            other.isEmpty() -> confirmed
            confirmed.isEmpty() -> other
            else -> confirmed + Row.OtherApps(other)
        }
        return page(target, target.heading(), rows, art(target), hasOffers = confirmed.isNotEmpty(), note = when {
            rows.isEmpty() -> R.string.streaming_empty
            confirmed.isEmpty() -> R.string.streaming_unconfirmed
            target.episode != null -> R.string.streaming_series_availability
            else -> R.string.streaming_where
        })
    }

    private fun page(target: StreamingTarget, heading: String, rows: List<Row>, art: SheetArt?, note: Int?, hasOffers: Boolean = false): SheetPage = SheetPage(
        heading, note?.let { activity.getString(it, Locality.countryName()) }, art, footnote = if (hasOffers) activity.getString(R.string.streaming_credit) else null,
        work = { list -> showLogos(rows, list) },
    ) {
        rows.mapIndexed { position, row ->
            when (row) {
                is Row.Heading -> SheetRow(activity.getString(row.label), heading = true)
                is Row.Option -> SheetRow(row.offer.name, icon = icons[row.offer], illustrated = true, tag = position,
                    detail = if (row.app == null) activity.getString(R.string.streaming_not_installed) else row.offer.badge?.let(activity::getString),
                    faded = row.app == null, stays = row.app == null, options = row.app?.let { app -> { showProviderOptions(target, row.offer, app) } }) {
                    if (row.app != null) play(target, row.offer.service, row.app)
                    else glassDialog(activity).setTitle(row.offer.name).setMessage(R.string.streaming_no_app)
                        .setPositiveButton(R.string.streaming_close, null).show()
                }
                is Row.OtherApps -> SheetRow(activity.getString(R.string.streaming_other_apps), symbol = R.drawable.ic_layout_grid,
                    apart = true, opens = true) {
                    activity.sheet(page(target, activity.getString(R.string.streaming_other_apps), row.options, art = null, note = null))
                }
            }
        }
    }

    /** Logos that have already been read are there from the first frame when the page comes back. */
    private val icons = mutableMapOf<StreamingOffer, Drawable>()

    private suspend fun showLogos(rows: List<Row>, list: SheetList) {
        for ((position, option) in rows.withIndex()) {
            if (option !is Row.Option) continue
            icons[option.offer]?.let { ready ->
                list.icon(position, ready)
                continue
            }
            val logo = repository.artwork(option.offer.logo, TmdbRepository.ArtSize.LOGO)
            val icon = if (logo != null) RoundedArt(logo, tv.px(7f)) else option.app?.let { app ->
                withContext(Dispatchers.IO) {
                    try {
                        activity.packageManager.getApplicationIcon(app.packageName)
                    } catch (_: PackageManager.NameNotFoundException) { null }
                }
            } ?: continue
            icons[option.offer] = icon
            list.icon(position, icon)
        }
    }

    private fun showProviderOptions(target: StreamingTarget, offer: StreamingOffer, app: AppEntry) {
        val service = offer.service
        activity.sheet(SheetPage(offer.name, target.heading()) {
            val own = service?.let { linkKey(target, it) }
            val stored = own?.let { preferences.getString(it, null) }
            listOfNotNull(
                SheetRow(activity.getString(R.string.streaming_open_title), symbol = R.drawable.ic_play) { play(target, service, app) }
                    .takeIf { service == StreamingService.STREMIO || stored != null || service?.linkId != null && links.configured },
                SheetRow(activity.getString(R.string.streaming_open_app), symbol = R.drawable.ic_external_link) { openInApp(target, app) },
                if (service == null || service == StreamingService.STREMIO) null
                else SheetRow(activity.getString(if (stored == null) R.string.streaming_add_link else R.string.streaming_edit_link),
                    symbol = R.drawable.ic_link, opens = true, tag = "link") { editLink(target, offer.name, service, stored) },
            )
        })
    }

    private fun play(target: StreamingTarget, service: StreamingService?, app: AppEntry) {
        if (service == StreamingService.STREMIO) return openInStremio(target, app)
        // A link that the viewer saved is worth more than one that was found.
        val saved = service?.let { listOf(target.preferenceKey, target.seriesKey).firstNotNullOfOrNull { key -> preferences.getString("${it.name}/$key", null) }
            ?.let(it::officialLink) }
        if (saved != null || service?.linkId == null || !links.configured) return openInApp(target, app, saved)
        if (opening?.isActive == true) return
        opening = scope.launch {
            val request = coroutineContext.job
            val waiting = glassDialog(activity).setTitle(R.string.streaming_open_title).setMessage(R.string.catalog_loading)
                .setNegativeButton(android.R.string.cancel) { dialog, _ -> dialog.cancel() }.create()
            waiting.setOnCancelListener { request.cancel() }
            val notice = launch {
                delay(LOADING_NOTICE_DELAY)
                waiting.show()
            }
            // Nobody waits long for a shortcut. Without it, the app opens as before, and the answer is kept for the next time.
            val search = scope.async { links.find(target, service) }
            val found = try {
                withTimeoutOrNull(LINK_WAIT) { search.await() }
            } finally {
                notice.cancel()
                waiting.dismiss()
            }
            openInApp(target, app, found, quiet = true)
        }
    }

    private fun openInStremio(target: StreamingTarget, app: AppEntry) {
        val loading = glassDialog(activity).setTitle(R.string.streaming_open_title).setMessage(R.string.catalog_loading)
            .setNegativeButton(android.R.string.cancel) { dialog, _ -> dialog.cancel() }.create()
        val request = scope.launch {
            val link = StreamingService.stremioLink(target, repository.imdbId(target.title.key))
            loading.dismiss()
            openInApp(target, app, link, warnFallback = true)
        }
        loading.setOnCancelListener { request.cancel() }
        loading.show()
    }

    /** With [quiet], the viewer did not ask for a direct link, so there is nothing to explain when there is none. */
    private fun openInApp(target: StreamingTarget, app: AppEntry, link: Uri? = null, warnFallback: Boolean = false, quiet: Boolean = false) {
        if (link != null && activity.tryStreamingIntent(Intent(Intent.ACTION_VIEW, link)
                .addCategory(Intent.CATEGORY_BROWSABLE).setPackage(app.packageName))) {
            NowWatching.get(activity).started(target)
            return
        }
        val opened = activity.tryStreamingIntent(app.launchIntent())
        if (opened) NowWatching.get(activity).started(target)
        val message = when {
            !opened -> R.string.streaming_launch_error
            warnFallback || link != null && !quiet -> R.string.streaming_app_fallback
            else -> return
        }
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
    }

    private fun editLink(target: StreamingTarget, name: String, service: StreamingService, current: String?) {
        val input = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            hint = activity.getString(R.string.streaming_link_hint)
            setSingleLine()
            setText(current.orEmpty())
        }
        val key = linkKey(target, service)
        val builder = glassDialog(activity).setTitle(name).setMessage(R.string.streaming_link_help)
            .setView(input).setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.streaming_save_link, null)
        if (current != null) builder.setNeutralButton(R.string.streaming_remove_link) { _, _ ->
            preferences.edit().remove(key).apply()
        }
        val dialog = builder.show()
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val link = service.officialLink(input.text.toString())
            if (link == null) input.error = activity.getString(R.string.streaming_invalid_link)
            else {
                preferences.edit().putString(key, link.toString()).apply()
                dialog.dismiss()
            }
        }
    }

    /** A link pasted from the page of a series belongs to the whole series. */
    private fun linkKey(target: StreamingTarget, service: StreamingService) = "${service.name}/${if (target.found) target.seriesKey else target.preferenceKey}"

    private companion object {
        const val LOADING_NOTICE_DELAY = 250L
        const val LINK_WAIT = 3_500L
    }

    private sealed interface Row {
        data class Heading(val label: Int) : Row
        data class Option(val offer: StreamingOffer, val app: AppEntry?) : Row
        data class OtherApps(val options: List<Option>) : Row
    }
}

private fun Activity.tryStreamingIntent(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

package br.com.cineos.launcher.catalog

import android.app.Activity
import br.com.cineos.launcher.R
import br.com.cineos.launcher.marathon.MarathonItem
import br.com.cineos.launcher.marathon.addToMarathon
import br.com.cineos.launcher.personal.PersonalEditor
import br.com.cineos.launcher.streaming.StreamingPicker
import br.com.cineos.launcher.streaming.StreamingTarget
import br.com.cineos.launcher.ui.SheetPage
import br.com.cineos.launcher.ui.SheetRow
import br.com.cineos.launcher.ui.posterOf
import br.com.cineos.launcher.ui.sheet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The same short menu for every title in the launcher, opened by holding OK on its card. */
internal class TitleActions(private val activity: Activity, private val scope: CoroutineScope, private val changed: () -> Unit = {}) {
    private var opening = false

    fun open(title: CatalogTitle, extra: List<SheetRow> = emptyList()) {
        if (opening) return
        opening = true
        val join = { addToMarathon(activity, scope, listOf(MarathonItem(title)), changed) }
        val editor = PersonalEditor(activity, scope, { title }, onAddToMarathon = join) { changed() }
        val picker = StreamingPicker(activity, scope)
        scope.launch {
            try {
                editor.load()
            } finally {
                opening = false
            }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            fun text(label: Int) = activity.getString(label)
            activity.sheet(SheetPage(title.title, title.year, art = posterOf(title, TmdbRepository.get(activity))) {
                listOf(
                    SheetRow(text(R.string.cinema_watch), symbol = R.drawable.ic_play, opens = true) {
                        picker.open(StreamingTarget(title))
                    },
                    SheetRow(text(R.string.cinema_detail), symbol = R.drawable.ic_info) { activity.startActivity(TitleActivity.open(activity, title)) },
                    editor.watchlistLine(apart = true),
                    SheetRow(text(R.string.personal_record), symbol = R.drawable.ic_clipboard_list, opens = true) { editor.open() },
                    SheetRow(text(R.string.cinema_marathon_add_to), symbol = R.drawable.ic_route, opens = true, action = join),
                ) + extra
            })
        }
    }
}

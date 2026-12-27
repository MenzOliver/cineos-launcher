package br.com.cineos.launcher.ui

import android.app.Activity
import android.app.AlertDialog
import android.text.InputFilter
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import br.com.cineos.launcher.R
import br.com.cineos.launcher.apps.AppCategory
import br.com.cineos.launcher.apps.AppEntry
import br.com.cineos.launcher.apps.LauncherPreferences
import java.util.UUID

class LauncherMenus(
    private val activity: Activity,
    private val preferences: () -> LauncherPreferences,
    private val save: (LauncherPreferences) -> Unit,
) {
    fun assignCategory(app: AppEntry) {
        val page = SheetPage(activity.getString(R.string.category), app.label) {
            val state = preferences()
            val current = state.assignments[app.packageName]
            fun choose(category: String?) {
                save(preferences().run { copy(assignments = if (category == null) assignments - app.packageName else assignments + (app.packageName to category)) })
                Sheet.of(activity)?.back()
            }
            state.categories.map { category ->
                SheetRow(category.name, symbol = R.drawable.ic_folder, checked = category.id == current, stays = true, tag = category.id) { choose(category.id) }
            } + listOf(
                SheetRow(activity.getString(R.string.no_category), symbol = R.drawable.ic_circle_dashed, checked = current == null, stays = true,
                    apart = true) { choose(null) },
                SheetRow(activity.getString(R.string.new_category), symbol = R.drawable.ic_folder_plus, opens = true) { editCategory(assignTo = app.packageName) },
            )
        }
        activity.sheet(page)
    }

    fun manageCategories() {
        activity.sheet(SheetPage(activity.getString(R.string.categories), activity.getString(R.string.categories_hint)) {
            val state = preferences()
            state.categories.map { category ->
                val size = state.assignments.values.count { it == category.id }
                SheetRow(category.name, symbol = R.drawable.ic_folder, opens = true, tag = category.id,
                    value = activity.resources.getQuantityString(R.plurals.settings_apps, size, size)) { manage(category) }
            } + SheetRow(activity.getString(R.string.new_category), symbol = R.drawable.ic_folder_plus, apart = true, opens = true) { editCategory() }
        })
    }

    private fun manage(category: AppCategory) {
        activity.sheet(SheetPage(category.name) {
            listOf(
                SheetRow(activity.getString(R.string.rename_category), symbol = R.drawable.ic_pencil, opens = true) { editCategory(category) },
                SheetRow(activity.getString(R.string.delete_category), symbol = R.drawable.ic_trash_2, opens = true) { confirmDelete(category) },
            )
        })
    }

    fun editCategory(category: AppCategory? = null, assignTo: String? = null) {
        val input = EditText(activity).apply {
            hint = activity.getString(R.string.category_name)
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE
            filters = arrayOf(InputFilter.LengthFilter(28))
            setText(category?.name)
            setSelection(length())
        }
        val title = if (category == null) R.string.new_category else R.string.rename_category
        val dialog = glassDialog(activity).setTitle(title).setView(input)
            .setPositiveButton(R.string.save, null).setNegativeButton(android.R.string.cancel, null).create()
        fun submit() {
            val state = preferences()
            val name = input.text.toString().trim()
            if (name.isBlank() || state.categories.any { it.id != category?.id && it.name.equals(name, ignoreCase = true) }) {
                input.error = activity.getString(if (name.isBlank()) R.string.category_name_required else R.string.category_name_taken)
                return
            }
            val edited = AppCategory(category?.id ?: UUID.randomUUID().toString(), name)
            val categories = if (category == null) state.categories + edited
                else state.categories.map { if (it.id == edited.id) edited else it }
            val assignments = if (assignTo == null) state.assignments else state.assignments + (assignTo to edited.id)
            save(state.copy(categories = categories, assignments = assignments))
            // The page about this category still has its old name, so the sheet returns to the list.
            if (category != null) Sheet.of(activity)?.back()
            dialog.dismiss()
        }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { submit() }
        }
        input.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_DONE) return@setOnEditorActionListener false
            submit()
            true
        }
        input.requestFocus()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialog.show()
    }

    private fun confirmDelete(category: AppCategory) {
        glassDialog(activity).setTitle(R.string.delete_category)
            .setMessage(activity.getString(R.string.delete_category_message, category.name))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.delete_category) { _, _ ->
                val state = preferences()
                save(state.copy(
                    categories = state.categories.filterNot { it.id == category.id },
                    assignments = state.assignments.filterValues { it != category.id },
                ))
                Sheet.of(activity)?.back()
            }.show()
    }

    fun hiddenApps(apps: List<AppEntry>) {
        activity.sheet(SheetPage(activity.getString(R.string.hidden_apps), activity.getString(R.string.hidden_apps_hint)) {
            val hidden = apps.filter { it.packageName in preferences().hidden }
            if (hidden.isEmpty()) listOf(SheetRow(activity.getString(R.string.no_hidden_apps), symbol = R.drawable.ic_eye))
            else hidden.map { app ->
                SheetRow(app.label, symbol = R.drawable.ic_eye_off, value = activity.getString(R.string.restore_app), stays = true, tag = app.packageName) {
                    save(preferences().run { copy(hidden = this.hidden - app.packageName) })
                    Sheet.of(activity)?.refresh()
                }
            }
        })
    }
}

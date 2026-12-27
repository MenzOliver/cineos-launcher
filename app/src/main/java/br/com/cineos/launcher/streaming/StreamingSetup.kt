package br.com.cineos.launcher.streaming

import android.app.Activity
import android.content.DialogInterface
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.Toast
import br.com.cineos.launcher.R
import br.com.cineos.launcher.ui.glassDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The key that lets Assistir open the page of the title inside the app. */
internal class StreamingSetup(private val activity: Activity, private val scope: CoroutineScope) {
    private val links = StreamingLinks.get(activity)
    private var working = false

    val summary: String get() = if (links.configured) activity.getString(R.string.links_used, links.used, StreamingLinks.LIMIT)
        else activity.getString(R.string.links_detail)

    fun configure(done: () -> Unit) {
        if (working) return
        val input = EditText(activity).apply {
            setHint(R.string.links_hint)
            isSingleLine = true
            filters = arrayOf(InputFilter.LengthFilter(256))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            isSaveEnabled = false
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        val builder = glassDialog(activity).setTitle(R.string.links_title).setMessage(R.string.links_help).setView(input)
            .setPositiveButton(R.string.links_connect, null).setNegativeButton(android.R.string.cancel, null)
        if (links.configured) builder.setNeutralButton(R.string.links_remove) { _, _ ->
            links.disconnect()
            Toast.makeText(activity, R.string.links_removed, Toast.LENGTH_SHORT).show()
            done()
        }
        val dialog = builder.create()
        fun accept() {
            val key = input.text.toString().trim()
            if (!KEY.matches(key)) {
                input.error = activity.getString(R.string.links_format)
                return
            }
            input.text.clear()
            dialog.dismiss()
            connect(key, done)
        }
        input.setOnEditorActionListener { _, action, _ -> (action == EditorInfo.IME_ACTION_DONE).also { if (it) accept() } }
        input.requestFocus()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.show()
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener { accept() }
    }

    private fun connect(key: String, done: () -> Unit) {
        working = true
        Toast.makeText(activity, R.string.links_checking, Toast.LENGTH_SHORT).show()
        scope.launch {
            val result = links.connect(key)
            working = false
            when (result) {
                StreamingLinks.Check.OK -> {
                    Toast.makeText(activity, R.string.links_connected, Toast.LENGTH_SHORT).show()
                    done()
                }
                else -> glassDialog(activity).setTitle(R.string.links_title)
                    .setMessage(if (result == StreamingLinks.Check.REFUSED) R.string.links_refused else R.string.links_unavailable)
                    .setPositiveButton(R.string.streaming_close, null).show()
            }
        }
    }

    private companion object {
        val KEY = Regex("[A-Za-z0-9._-]{8,256}")
    }
}

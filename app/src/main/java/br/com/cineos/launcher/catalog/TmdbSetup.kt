package br.com.cineos.launcher.catalog

import android.app.Activity
import android.content.DialogInterface
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import br.com.cineos.launcher.R
import br.com.cineos.launcher.ui.Cinema
import br.com.cineos.launcher.ui.Gap
import br.com.cineos.launcher.ui.glassDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The access token of the catalog and the credit that TMDB asks for. */
internal class TmdbSetup(private val activity: Activity, private val scope: CoroutineScope) {
    private val tv = Cinema(activity)
    private val repository = TmdbRepository.get(activity)
    private var working = false

    fun configure(done: () -> Unit) {
        if (working) return
        glassDialog(activity, tv.px(520)).setTitle(R.string.pairing_choose).setMessage(R.string.pairing_options)
            .setPositiveButton(R.string.pairing_phone) { _, _ -> TmdbPairingDialog(activity, repository).show(done) }
            .setNeutralButton(R.string.pairing_manual) { _, _ -> manual(done) }
            .setNegativeButton(android.R.string.cancel, null).show()
            // Both ways only open the next step, so the easier one is ready under OK.
            .getButton(DialogInterface.BUTTON_POSITIVE).requestFocus()
    }

    private fun manual(done: () -> Unit) {
        if (working) return
        val input = EditText(activity).apply {
            setHint(R.string.tmdb_token_hint)
            isSingleLine = true
            filters = arrayOf(InputFilter.LengthFilter(4096))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            isSaveEnabled = false
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        val dialog = glassDialog(activity).setTitle(R.string.tmdb_configure).setMessage(R.string.tmdb_token_help).setView(input)
            .setPositiveButton(R.string.tmdb_connect, null)
            .setNeutralButton(R.string.tmdb_remove) { _, _ -> save(null, done) }
            .setNegativeButton(android.R.string.cancel, null).create()
        fun accept() {
            val token = input.text.toString().trim().removePrefix("Bearer ").trim()
            if (!TmdbRepository.isTokenFormatValid(token)) {
                input.error = activity.getString(R.string.tmdb_token_format)
                return
            }
            input.text.clear()
            dialog.dismiss()
            save(token, done)
        }
        input.setOnEditorActionListener { _, action, _ ->
            (action == EditorInfo.IME_ACTION_DONE).also { if (it) accept() }
        }
        input.requestFocus()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.show()
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener { accept() }
    }

    /** The way to the real catalog, with what a first visit to TMDB asks for. */
    fun guide() = activity.startActivity(TmdbGuideActivity.open(activity))

    /** What an example answers, since there is no title behind it. */
    fun explainExample(hidden: () -> Unit) {
        glassDialog(activity, tv.px(480)).setTitle(R.string.example_title).setMessage(R.string.example_text)
            .setPositiveButton(R.string.example_connect) { _, _ -> guide() }
            .setNeutralButton(R.string.example_hide) { _, _ -> hideExamples(hidden) }
            .setNegativeButton(R.string.streaming_close, null).show()
    }

    fun hideExamples(done: () -> Unit) {
        Examples.hide(activity, true)
        Toast.makeText(activity, R.string.example_hidden, Toast.LENGTH_LONG).show()
        done()
    }

    private fun save(token: String?, done: () -> Unit) {
        working = true
        val notice = Toast.makeText(activity, R.string.tmdb_connecting, Toast.LENGTH_SHORT)
        if (token != null) notice.show()
        scope.launch {
            val error = repository.updateToken(token)
            notice.cancel()
            working = false
            if (error != null) glassDialog(activity).setTitle(R.string.tmdb_configure).setMessage(error.message())
                .setPositiveButton(R.string.streaming_close, null).show()
            else {
                Toast.makeText(activity, if (token == null) R.string.tmdb_removed else R.string.tmdb_connected, Toast.LENGTH_SHORT).show()
                done()
            }
        }
    }

    fun credits(): View = tv.column().apply {
        addView(ImageView(activity).apply {
            setImageResource(R.drawable.tmdb_logo)
            contentDescription = activity.getString(R.string.tmdb_name)
            scaleType = ImageView.ScaleType.FIT_START
        }, LinearLayout.LayoutParams(tv.px(160), tv.px(28)))
        tv.add(this, tv.text(tv.string(R.string.tmdb_attribution), 15, color = tv.soft), Gap.BLOCK)
    }
}

package br.com.cineos.launcher.catalog

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.Toast
import br.com.cineos.launcher.R
import br.com.cineos.launcher.ui.Cinema
import br.com.cineos.launcher.ui.CinemaActivity
import br.com.cineos.launcher.ui.Gap
import br.com.cineos.launcher.ui.PlainPage
import br.com.cineos.launcher.ui.glassDialog
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.IOException

class TmdbAccountActivity : CinemaActivity() {
    private val scope = MainScope()
    private val sync by lazy { TmdbSync.get(this) }
    private val tv by lazy { Cinema(this) }
    private lateinit var body: LinearLayout
    private var status = TmdbSync.Status()
    private var requestToken: String? = null
    private var grantedSession: String? = null
    private var returningFromBrowser = false
    private var busy = false
    private var message: Int? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = PlainPage(tv)
        body = page.body
        setContentView(page)
        scope.launch {
            sync.status.collect {
                status = it
                render()
            }
        }
        sync.request()
    }

    override fun onResume() {
        super.onResume()
        if (returningFromBrowser) {
            returningFromBrowser = false
            finishAuthorization()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun render() {
        val focus = currentFocus?.tag
        body.removeAllViews()
        tv.add(body, tv.heading(getString(R.string.tmdb_account), 30))
        val name = status.name
        val hint = when {
            message != null -> getString(checkNotNull(message))
            busy || status.syncing -> getString(R.string.tmdb_account_syncing)
            requestToken != null -> getString(R.string.tmdb_account_approve)
            status.authorization -> getString(R.string.tmdb_account_expired)
            status.error -> getString(R.string.tmdb_account_retrying)
            name != null -> getString(R.string.tmdb_account_connected, name)
            else -> getString(R.string.tmdb_account_explain)
        }
        tv.add(body, tv.text(hint, 17, color = tv.soft).apply { setLineSpacing(tv.px(Gap.LINE).toFloat(), 1f) }, Gap.BLOCK)
        val actions = tv.row()
        when {
            busy -> Unit
            requestToken != null -> {
                tv.append(actions, tv.button(R.string.tmdb_account_finish, selected = true, action = ::finishAuthorization).apply { tag = "main" })
                tv.append(actions, tv.button(android.R.string.cancel) {
                    requestToken = null
                    grantedSession = null
                    message = null
                    render()
                }.apply { tag = "unlink" })
            }
            name == null || status.authorization -> {
                tv.append(actions, tv.button(R.string.tmdb_account_link, selected = true, action = ::startAuthorization).apply { tag = "main" })
                if (name != null) tv.append(actions, tv.button(R.string.tmdb_account_unlink, action = ::confirmUnlink).apply { tag = "unlink" })
            }
            else -> tv.append(actions, tv.button(R.string.tmdb_account_unlink, action = ::confirmUnlink).apply { tag = "unlink" })
        }
        val back = tv.button(R.string.catalog_back, subtle = true) { finish() }.apply { tag = "back" }
        tv.append(actions, back)
        tv.add(body, actions, Gap.ROW)
        (focus?.let { actions.findViewWithTag<android.view.View>(it) }
            ?: actions.findViewWithTag<android.view.View>("main") ?: actions.getChildAt(0)).requestFocus()
    }

    private fun startAuthorization() = accountWork {
        val token = sync.requestToken()
        val address = Uri.Builder().scheme("https").authority("www.themoviedb.org")
            .appendPath("authenticate").appendPath(token).build()
        val browse = Intent(Intent.ACTION_VIEW, address).addCategory(Intent.CATEGORY_BROWSABLE)
        requestToken = token
        grantedSession = null
        returningFromBrowser = true
        try {
            try {
                startActivity(Intent(browse).setPackage("com.amazon.cloud9"))
            } catch (_: ActivityNotFoundException) {
                startActivity(browse)
            }
        } catch (_: ActivityNotFoundException) {
            returningFromBrowser = false
            requestToken = null
            message = R.string.tmdb_account_browser_error
        }
    }

    private fun finishAuthorization() {
        val token = requestToken ?: return
        accountWork {
            val approved = grantedSession ?: sync.exchange(token).also { grantedSession = it }
            sync.link(approved)
            requestToken = null
            grantedSession = null
        }
    }

    private fun confirmUnlink() {
        glassDialog(this).setTitle(R.string.tmdb_account_unlink).setMessage(R.string.tmdb_account_unlink_confirm)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.tmdb_account_unlink) { _, _ ->
                accountWork {
                    if (!sync.unlink()) Toast.makeText(this, R.string.tmdb_account_unlink_offline, Toast.LENGTH_LONG).show()
                }
            }.show()
    }

    private fun accountWork(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        render()
        scope.launch {
            try {
                action()
            } catch (error: TmdbAccountError) {
                message = when {
                    error.missingAppToken -> R.string.tmdb_account_needs_token
                    error.http in listOf(401, 422) && requestToken != null -> R.string.tmdb_account_approve
                    else -> R.string.tmdb_account_error
                }
            } catch (_: IOException) {
                message = R.string.tmdb_account_error
            } finally {
                busy = false
                if (!isFinishing && !isDestroyed) render()
            }
        }
    }
}

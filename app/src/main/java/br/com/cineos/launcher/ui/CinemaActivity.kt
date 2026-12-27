package br.com.cineos.launcher.ui

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.ViewConfiguration
import br.com.cineos.launcher.Locality
import br.com.cineos.launcher.catalog.HomePicks
import br.com.cineos.launcher.catalog.TmdbSync
import br.com.cineos.launcher.streaming.NowWatching
import br.com.cineos.launcher.streaming.askIfFinished
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

abstract class CinemaActivity : Activity() {
    private var controlCenter: ControlCenter? = null
    private var controlsScope: CoroutineScope? = null
    private var menuDownTime: Long? = null
    private var menuFocus: View? = null
    private var tmdbForeground: CoroutineScope? = null
    private var stamp = ""

    override fun attachBaseContext(base: Context) {
        stamp = Locality.stamp
        super.attachBaseContext(Locality.wrap(base))
    }

    internal fun showControlCenter() {
        if (isFinishing || isDestroyed || !hasWindowFocus() || controlCenter != null) return
        val scope = controlsScope ?: MainScope().also { controlsScope = it }
        val panel = ControlCenter(this, scope)
        controlCenter = panel
        panel.show { controlCenter = null }
    }

    /** Builds the page again when [change] gives it other words or another catalog, and calls [kept] when it does not. */
    internal fun changeLocality(kept: () -> Unit, change: () -> Unit) {
        val language = Locality.language
        change()
        if (language != Locality.language) {
            HomePicks.forget(this)
            AppArtwork.trim(critical = true)
        }
        if (stamp == Locality.stamp) kept() else recreate()
    }

    internal open fun openCineOsSettings() = cinemaSettings()
    /** The answer to "Terminou?" changed the records that this page may be showing. */
    internal open fun onLibraryChanged() = Unit

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_MENU) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                val focused = currentFocus
                // App tiles reserve Menu for their existing contextual actions.
                menuDownTime = event.downTime.takeIf { focused?.isLongClickable != true && hasWindowFocus() }
                menuFocus = focused
            } else if (event.action == KeyEvent.ACTION_UP) {
                val held = menuDownTime == event.downTime && menuFocus === currentFocus &&
                    !event.isCanceled && hasWindowFocus() &&
                    event.eventTime - event.downTime >= ViewConfiguration.getLongPressTimeout()
                menuDownTime = null
                menuFocus = null
                if (held) {
                    showControlCenter()
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) {
            menuDownTime = null
            menuFocus = null
        }
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        FocusTrace.watch(window.decorView, javaClass.simpleName)
    }

    override fun onStart() {
        super.onStart()
        if (onScreen++ == 0) returning = true
        // The language or the country changed while this page waited behind another one.
        if (stamp != Locality.stamp) recreate()
        tmdbForeground = MainScope().also { scope ->
            scope.launch {
                // Leave the first seconds to the opening screen.
                delay(5_000)
                while (isActive) {
                    TmdbSync.get(applicationContext).request()
                    delay(60_000)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        tmdbForeground?.launch { askAboutLastTitle() }
    }

    /** The page comes first and the question after it, only when nothing else is open. */
    private suspend fun askAboutLastTitle() {
        val watching = withContext(Dispatchers.IO) { NowWatching.get(applicationContext) }
        if (returning) {
            returning = false
            watching.returned()
        }
        if (watching.question() == null) return
        var waited = 0
        do {
            delay(QUESTION_DELAY)
            waited++
        } while (!hasWindowFocus() && waited < 10)
        if (!hasWindowFocus() || Sheet.of(this) != null || controlCenter != null) return
        val playing = watching.question() ?: return
        watching.asked()
        askIfFinished(questions, playing) { onLibraryChanged() }
    }

    private val questions by lazy { MainScope() }

    override fun onStop() {
        // One page starts before the other stops, so this only reaches zero when the CineOS leaves the screen.
        if (--onScreen == 0) NowWatching.current?.left()
        tmdbForeground?.cancel()
        tmdbForeground = null
        controlCenter?.dismiss()
        super.onStop()
    }

    override fun onDestroy() {
        controlCenter?.dismiss()
        Sheet.of(this)?.dismiss()
        controlsScope?.cancel()
        questions.cancel()
        super.onDestroy()
    }

    private companion object {
        const val QUESTION_DELAY = 700L
        /** Pages of the CineOS on screen in this process. */
        var onScreen = 0
        /** The CineOS has just come back, and nobody has looked at how long it was away. */
        var returning = false
    }
}

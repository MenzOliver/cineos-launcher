package br.com.cineos.launcher.catalog

import android.content.Context
import android.database.sqlite.SQLiteException
import android.os.SystemClock
import br.com.cineos.launcher.personal.PersonalStore
import br.com.cineos.launcher.personal.TmdbField
import br.com.cineos.launcher.personal.TmdbMarks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

internal class TmdbSync private constructor(private val context: Context) {
    data class Status(val name: String? = null, val syncing: Boolean = false, val error: Boolean = false,
                      val authorization: Boolean = false, val changedAt: Long = 0)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val account = TmdbAccount(TmdbRepository.get(context))
    private val sessions = TmdbTokenStore(context, "user_session")
    private val gate = Mutex()
    private val signals = Channel<Unit>(Channel.CONFLATED)
    private val forcePull = AtomicBoolean()
    private val mutableStatus = MutableStateFlow(Status())
    val status = mutableStatus.asStateFlow()
    private var loaded = false
    private var session: TmdbSession? = null
    private var lastPull: Long? = null
    private var retryAfter = 0L

    init {
        scope.launch {
            for (signal in signals) {
                delay(350)
                gate.withLock { sync() }
            }
        }
    }

    fun request(force: Boolean = false) {
        if (force) forcePull.set(true)
        signals.trySend(Unit)
    }

    suspend fun requestToken() = account.requestToken()
    suspend fun exchange(requestToken: String) = account.createSession(requestToken)

    suspend fun link(token: String) = withContext(Dispatchers.IO) {
        val newSession = account.details(token)
        gate.withLock {
            val secret = JSONObject().put("id", newSession.account).put("name", newSession.name).put("token", token)
            if (!sessions.write(secret.toString())) throw IOException("Session storage unavailable")
            session = newSession
            loaded = true
            lastPull = null
            retryAfter = 0
            mutableStatus.value = Status(name = newSession.name)
        }
        request(force = true)
    }

    suspend fun unlink(): Boolean = withContext(Dispatchers.IO) {
        gate.withLock {
            val previous = loadSession()
            if (!sessions.write(null)) throw IOException("Session storage unavailable")
            session = null
            lastPull = null
            retryAfter = 0
            mutableStatus.value = Status()
            if (previous == null) return@withLock true
            try {
                account.revoke(previous)
                true
            } catch (error: TmdbAccountError) { error.http == 401 || error.http == 404 }
            catch (_: IOException) { false }
        }
    }

    private fun loadSession(): TmdbSession? {
        if (!loaded) {
            loaded = true
            session = try {
                sessions.read()?.let(::JSONObject)?.let {
                    TmdbSession(it.getInt("id"), it.getString("name"), it.getString("token"))
                }
            } catch (_: JSONException) { null }
            mutableStatus.value = Status(name = session?.name)
        }
        return session
    }

    private suspend fun sync() {
        val current = loadSession() ?: return
        val now = SystemClock.elapsedRealtime()
        if (now < retryAfter) return
        val pull = forcePull.getAndSet(false) || lastPull?.let { now - it >= 5 * 60_000L } != false
        try {
            val store = PersonalStore.get(context)
            store.bindTmdb(current.account)
            if (!pull && store.pendingTmdb(current.account, 1).isEmpty()) return
            mutableStatus.value = Status(name = current.name, syncing = true, changedAt = mutableStatus.value.changedAt)
            val remote = if (pull) account.readAll(current) else null
            if (remote != null) {
                if (store.applyTmdb(current.account, remote)) changed()
                lastPull = SystemClock.elapsedRealtime()
            }
            var deferred = false
            val pending = store.pendingTmdb(current.account, 40)
            for (item in pending) {
                var ratingChanged = false
                var itemDeferred = false
                for (field in TmdbField.entries.filter { item.fields and it.bit != 0 }) {
                    val value = item.marks.value(field)
                    val server = remote?.let { (it[item.key]?.marks ?: TmdbMarks()).value(field) }
                    if (remote == null || value != server || (ratingChanged && field == TmdbField.WATCHLIST && value == 1.0)) {
                        try {
                            // TMDB can remove an item from its watchlist when a rating is posted.
                            if (field == TmdbField.RATING && value != null && item.fields and TmdbField.WATCHLIST.bit == 0) {
                                val listed = remote?.get(item.key)?.marks?.watchlist
                                    ?: if (remote == null) account.onWatchlist(current, item.key) else false
                                if (listed && store.protectTmdbWatchlist(current.account, item.key)) changed()
                            }
                            account.write(current, item.key, field, value)
                        } catch (error: TmdbAccountError) {
                            if (error.http !in listOf(400, 404, 422)) throw error
                            itemDeferred = true
                            continue
                        }
                        ratingChanged = ratingChanged || (field == TmdbField.RATING && value != null)
                    }
                    store.acknowledgeTmdb(current.account, item.key, field, value)
                }
                if (itemDeferred) {
                    deferred = true
                    store.postponeTmdb(current.account, item.key)
                }
            }
            mutableStatus.value = mutableStatus.value.copy(syncing = false, error = deferred)
            if (deferred) retryAfter = SystemClock.elapsedRealtime() + 60_000L
            else if (store.pendingTmdb(current.account, 1).isNotEmpty()) request()
        } catch (error: TmdbAccountError) {
            val expired = error.http == 401 || error.http == 403 || error.missingAppToken
            failure(expired, if (expired) 5 * 60_000L else 60_000L)
        } catch (_: IOException) { failure() }
        catch (_: SQLiteException) { failure() }
    }

    private fun changed() {
        mutableStatus.value = mutableStatus.value.copy(changedAt = SystemClock.elapsedRealtime())
    }

    private fun failure(authorization: Boolean = false, delay: Long = 60_000L) {
        retryAfter = SystemClock.elapsedRealtime() + delay
        mutableStatus.value = mutableStatus.value.copy(syncing = false, error = true, authorization = authorization)
    }

    companion object {
        @Volatile private var instance: TmdbSync? = null
        fun get(context: Context): TmdbSync = instance ?: synchronized(this) {
            instance ?: TmdbSync(context.applicationContext).also { instance = it }
        }
    }
}

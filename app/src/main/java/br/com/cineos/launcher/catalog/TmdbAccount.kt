package br.com.cineos.launcher.catalog

import br.com.cineos.launcher.Locality
import br.com.cineos.launcher.personal.TmdbField
import br.com.cineos.launcher.personal.TmdbMarks
import br.com.cineos.launcher.personal.TmdbRemoteEntry
import org.json.JSONObject
import java.io.IOException

internal class TmdbAccountError(val http: Int = 0, val missingAppToken: Boolean = false) : IOException()

internal class TmdbSession(val account: Int, val name: String, val token: String)

internal class TmdbAccount(private val repository: TmdbRepository) {
    suspend fun requestToken(): String = repository.accountRequest("authentication/token/new")
        .text("request_token")?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{10,150}")) } ?: throw TmdbAccountError()

    suspend fun createSession(requestToken: String): String = repository.accountRequest(
        "authentication/session/new", method = "POST", body = JSONObject().put("request_token", requestToken),
    ).text("session_id") ?: throw TmdbAccountError()

    suspend fun details(token: String): TmdbSession {
        val params = mapOf("session_id" to token)
        val account = try {
            repository.accountRequest("account", params)
        } catch (error: TmdbAccountError) {
            if (error.http != 404) throw error
            repository.accountRequest("account/0", params)
        }
        val id = account.optInt("id").takeIf { it > 0 } ?: throw TmdbAccountError()
        return TmdbSession(id, account.text("username") ?: account.text("name").orEmpty(), token)
    }

    suspend fun revoke(session: TmdbSession) {
        repository.accountRequest("authentication/session", method = "DELETE",
            body = JSONObject().put("session_id", session.token)).checkSuccess()
    }

    suspend fun readAll(session: TmdbSession): Map<MediaKey, TmdbRemoteEntry> {
        val all = linkedMapOf<MediaKey, TmdbRemoteEntry>()
        for (kind in MediaKind.entries) {
            val name = if (kind == MediaKind.MOVIE) "movies" else "tv"
            for (group in listOf("rated", "favorite", "watchlist")) {
                val seen = hashSetOf<MediaKey>()
                var page = 1
                var pages: Int
                var expected = -1
                do {
                    val response = repository.accountRequest("account/${session.account}/$group/$name",
                        session.params() + mapOf("language" to Locality.language.tag, "sort_by" to "created_at.asc", "page" to page.toString()))
                    val results = response.optJSONArray("results") ?: throw TmdbAccountError()
                    pages = response.optInt("total_pages", -1)
                    val count = response.optInt("total_results", -1)
                    if (count < 0 || pages < 0 || (expected >= 0 && count != expected)) throw TmdbAccountError()
                    expected = count
                    for (index in 0 until results.length()) {
                        val item = results.optJSONObject(index) ?: throw TmdbAccountError()
                        val title = item.toTitle(kind, allowAdult = true) ?: throw TmdbAccountError()
                        if (!seen.add(title.key)) throw TmdbAccountError()
                        val previous = all[title.key]?.marks ?: TmdbMarks()
                        val updated = when (group) {
                            "rated" -> previous.copy(rating = item.optDouble("rating").takeIf { it in .5..10.0 }
                                ?: throw TmdbAccountError())
                            "favorite" -> previous.copy(favorite = true)
                            else -> previous.copy(watchlist = true)
                        }
                        all[title.key] = TmdbRemoteEntry(title.copy(backdrop = null, synopsis = null), updated)
                    }
                    page++
                } while (page <= pages)
                if (seen.size != expected) throw TmdbAccountError()
            }
        }
        return all
    }

    suspend fun onWatchlist(session: TmdbSession, key: MediaKey): Boolean {
        val result = repository.accountRequest("${key.kind.path}/${key.id}/account_states", session.params())
        if (!result.has("watchlist")) throw TmdbAccountError()
        return result.optBoolean("watchlist")
    }

    suspend fun write(session: TmdbSession, key: MediaKey, field: TmdbField, value: Double?) {
        val params = session.params()
        when (field) {
            TmdbField.RATING -> {
                try {
                    repository.accountRequest("${key.kind.path}/${key.id}/rating", params,
                        method = if (value == null) "DELETE" else "POST",
                        body = value?.let { JSONObject().put("value", it) }).checkSuccess()
                } catch (error: TmdbAccountError) {
                    if (error.http != 404 || value != null) throw error
                }
            }
            TmdbField.FAVORITE, TmdbField.WATCHLIST -> {
                val fieldName = if (field == TmdbField.FAVORITE) "favorite" else "watchlist"
                repository.accountRequest("account/${session.account}/$fieldName", params, method = "POST",
                    body = JSONObject().put("media_type", key.kind.path).put("media_id", key.id)
                        .put(fieldName, value == 1.0)).checkSuccess()
            }
        }
    }

    private fun TmdbSession.params() = mapOf("session_id" to token)

    private fun JSONObject.checkSuccess() {
        if (optBoolean("success", true) && optInt("status_code", 1) in listOf(1, 12, 13)) return
        throw TmdbAccountError()
    }
}

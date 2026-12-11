package com.jamarr.tv.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.jamarr.android.auth.CookieStore
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.tvDataStore by preferencesDataStore(name = "jamarr_tv")

/** What the TV keeps between runs: the server, the session, its client id and playback choices. */
data class StoredTv(
    val serverUrl: String = "",
    val accessToken: String = "",
    val displayName: String = "",
    /** Stream quality asked of the server: `original` by default (the TV is on the home network). */
    val quality: String = "original",
)

class TvSettings(private val context: Context) : CookieStore {
    private val serverUrl = stringPreferencesKey("server_url")
    private val accessToken = stringPreferencesKey("access_token")
    private val displayName = stringPreferencesKey("display_name")
    private val quality = stringPreferencesKey("quality")
    private val cookies = stringSetPreferencesKey("cookies_v1")
    private val clientId = stringPreferencesKey("client_id")
    private val recentSearches = stringPreferencesKey("recent_searches")

    val stored: Flow<StoredTv> = context.tvDataStore.data.map { p ->
        StoredTv(
            serverUrl = p[serverUrl].orEmpty(),
            accessToken = p[accessToken].orEmpty(),
            displayName = p[displayName].orEmpty(),
            quality = p[quality] ?: "original",
        )
    }

    suspend fun current(): StoredTv = stored.first()

    suspend fun saveServer(url: String) = context.tvDataStore.edit { it[serverUrl] = url }

    suspend fun saveSession(token: String, name: String) = context.tvDataStore.edit {
        it[accessToken] = token
        it[displayName] = name
    }

    suspend fun saveAccessToken(token: String) = context.tvDataStore.edit { it[accessToken] = token }

    suspend fun clearSession() = context.tvDataStore.edit {
        it.remove(accessToken)
        it.remove(displayName)
        it.remove(cookies)
    }

    suspend fun saveQuality(value: String) = context.tvDataStore.edit { it[quality] = value }

    /** A stable id for this TV, sent as `X-Jamarr-Client-Id` with its play reports. */
    suspend fun clientId(): String {
        context.tvDataStore.data.first()[clientId]?.let { return it }
        val id = "tv-" + UUID.randomUUID().toString()
        context.tvDataStore.edit { it[clientId] = id }
        return id
    }

    /** Recent searches, newest first (at most 8). */
    val recent: Flow<List<String>> = context.tvDataStore.data.map { p ->
        p[recentSearches].orEmpty().split('\n').filter { it.isNotBlank() }
    }

    suspend fun addRecentSearch(query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        context.tvDataStore.edit { p ->
            val list = p[recentSearches].orEmpty().split('\n').filter { it.isNotBlank() && !it.equals(q, ignoreCase = true) }
            p[recentSearches] = (listOf(q) + list).take(8).joinToString("\n")
        }
    }

    suspend fun clearRecentSearches() = context.tvDataStore.edit { it.remove(recentSearches) }

    override suspend fun loadCookies(): Set<String> = context.tvDataStore.data.first()[cookies].orEmpty()

    override suspend fun saveCookies(cookies: Collection<String>) {
        context.tvDataStore.edit { p ->
            if (cookies.isEmpty()) p.remove(this.cookies) else p[this.cookies] = cookies.toSet()
        }
    }
}

package kr.ai.cw.music.data

import android.content.Context
import android.util.Base64
import org.json.JSONArray

/**
 * Per-account local library preferences (spec sections 7, UI-04,
 * UI-09, UI-10): recent searches, pinned playlists, and each list
 * screen's sort/view choice. Keyed by account scope
 * (server address + username, never the password) so accounts do
 * not leak into each other. Nothing here is sent to the server;
 * pinning and recent searches are device-local by design.
 */
class LibraryPrefs(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun scoped(scope: String, key: String): String {
        val encoded = Base64.encodeToString(
            scope.encodeToByteArray(),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
        )
        return key + "_" + encoded
    }

    // ---- Recent searches (spec UI-10) ----

    /** Whether recent searches are recorded at all (default on). */
    var recentSearchEnabled: Boolean
        get() = prefs.getBoolean(KEY_RECENT_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_RECENT_ENABLED, value).apply()
        }

    fun recentSearches(scope: String): List<String> {
        val raw = prefs.getString(scoped(scope, KEY_RECENT), null)
            ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                array.optString(i).takeIf { it.isNotBlank() }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Records [query] at the front, de-duplicated, capped. */
    fun addRecentSearch(scope: String, query: String) {
        if (!recentSearchEnabled) return
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        val updated = (listOf(trimmed) + recentSearches(scope)
            .filterNot { it.equals(trimmed, ignoreCase = true) })
            .take(MAX_RECENT)
        saveRecentSearches(scope, updated)
    }

    fun removeRecentSearch(scope: String, query: String) {
        saveRecentSearches(
            scope,
            recentSearches(scope).filterNot { it == query },
        )
    }

    fun clearRecentSearches(scope: String) {
        prefs.edit().remove(scoped(scope, KEY_RECENT)).apply()
    }

    private fun saveRecentSearches(scope: String, list: List<String>) {
        val array = JSONArray()
        list.forEach { array.put(it) }
        prefs.edit()
            .putString(scoped(scope, KEY_RECENT), array.toString())
            .apply()
    }

    // ---- Pinned playlists (spec UI-09, device-local) ----

    fun pinnedPlaylistIds(scope: String): Set<String> {
        val raw = prefs.getString(scoped(scope, KEY_PINNED), null)
            ?: return emptySet()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                array.optString(i).takeIf { it.isNotEmpty() }
            }.toSet()
        } catch (e: Exception) {
            emptySet()
        }
    }

    /** Toggles the pin; returns the new pinned set. */
    fun togglePinnedPlaylist(scope: String, playlistId: String): Set<String> {
        val current = pinnedPlaylistIds(scope)
        val updated = if (playlistId in current) {
            current - playlistId
        } else {
            current + playlistId
        }
        val array = JSONArray()
        updated.forEach { array.put(it) }
        prefs.edit()
            .putString(scoped(scope, KEY_PINNED), array.toString())
            .apply()
        return updated
    }

    // ---- Per-screen sort / view memory (spec section 7) ----

    /**
     * One screen's remembered view: [sort] is a screen-defined key,
     * [ascending] the direction, [grid] list-vs-grid,
     * [downloadedOnly] the downloaded-only filter.
     */
    data class ViewPref(
        val sort: String,
        val ascending: Boolean = true,
        val grid: Boolean = false,
        val downloadedOnly: Boolean = false,
    )

    fun viewPref(scope: String, screen: String, defaultSort: String): ViewPref {
        val raw = prefs.getString(
            scoped(scope, KEY_VIEW + "_" + screen), null,
        ) ?: return ViewPref(defaultSort)
        val parts = raw.split("|")
        return ViewPref(
            sort = parts.getOrNull(0)?.takeIf { it.isNotEmpty() }
                ?: defaultSort,
            ascending = parts.getOrNull(1) != "0",
            grid = parts.getOrNull(2) == "1",
            downloadedOnly = parts.getOrNull(3) == "1",
        )
    }

    fun saveViewPref(scope: String, screen: String, pref: ViewPref) {
        val raw = listOf(
            pref.sort,
            if (pref.ascending) "1" else "0",
            if (pref.grid) "1" else "0",
            if (pref.downloadedOnly) "1" else "0",
        ).joinToString("|")
        prefs.edit()
            .putString(scoped(scope, KEY_VIEW + "_" + screen), raw)
            .apply()
    }

    /**
     * Deletes every preference of one account scope (recent
     * searches, pins, view choices) on account deletion (9.12).
     */
    fun clearScope(scope: String) {
        val encoded = Base64.encodeToString(
            scope.encodeToByteArray(),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
        )
        val editor = prefs.edit()
        prefs.all.keys
            .filter { it.endsWith("_" + encoded) }
            .forEach { editor.remove(it) }
        editor.apply()
    }

    /** Full reset (spec 9.12). */
    fun clearAll() {
        prefs.edit().clear().apply()
    }

    private companion object {
        const val PREFS_NAME = "cw_music_library"
        const val KEY_RECENT = "recent_searches"
        const val KEY_RECENT_ENABLED = "recent_search_enabled"
        const val KEY_PINNED = "pinned_playlists"
        const val KEY_VIEW = "view"
        const val MAX_RECENT = 20
    }
}

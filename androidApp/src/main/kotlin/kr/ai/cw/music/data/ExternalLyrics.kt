package kr.ai.cw.music.data

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kr.ai.cw.music.shared.model.LyricLine
import kr.ai.cw.music.shared.model.Lyrics
import kr.ai.cw.music.shared.model.Track
import org.json.JSONArray
import org.json.JSONObject

/**
 * External lyrics (spec 9.9, phase 8): opt-in only. Nothing is
 * requested until the user turns it on in settings (or accepts the
 * first-lyrics prompt), and turning it off hides even cached
 * results. Only track title, artist, album and duration are sent
 * to the provider (LRCLIB, a public lyrics API); no account,
 * server address or credentials leave the device.
 *
 * Results are cached on-device for 30 days (spec 9.9). A wrong
 * result can be hidden per track ("곡별 외부 가사 사용 중지");
 * LRCLIB has no report endpoint, so hiding is local. Network or
 * provider failure falls back silently to server lyrics.
 */
class ExternalLyricsStore(context: Context) {

    private val appContext: Context = context.applicationContext

    private fun cacheFile(): File =
        File(appContext.filesDir, "external-lyrics/cache.json")

    private fun keyFor(track: Track): String = listOf(
        track.artist.orEmpty(),
        track.title,
        track.album.orEmpty(),
        (track.durationSeconds ?: 0L).toString(),
    ).joinToString("|") { it.trim().lowercase() }

    private data class Entry(
        val key: String,
        val fetchedAtMs: Long,
        val syncedText: String?,
        val plainText: String?,
        val blocked: Boolean,
    )

    private fun loadEntries(): MutableList<Entry> {
        val file = cacheFile()
        if (!file.isFile) return mutableListOf()
        return try {
            val array = JSONArray(file.readText())
            (0 until array.length()).mapNotNull { index ->
                val obj = array.optJSONObject(index) ?: return@mapNotNull null
                val key = obj.optString("key")
                if (key.isEmpty()) {
                    null
                } else {
                    Entry(
                        key = key,
                        fetchedAtMs = obj.optLong("fetchedAtMs"),
                        syncedText = if (obj.isNull("synced")) {
                            null
                        } else {
                            obj.optString("synced").ifEmpty { null }
                        },
                        plainText = if (obj.isNull("plain")) {
                            null
                        } else {
                            obj.optString("plain").ifEmpty { null }
                        },
                        blocked = obj.optBoolean("blocked"),
                    )
                }
            }.toMutableList()
        } catch (e: Exception) {
            mutableListOf()
        }
    }

    private fun saveEntries(entries: List<Entry>) {
        try {
            val array = JSONArray()
            entries.forEach { entry ->
                array.put(
                    JSONObject()
                        .put("key", entry.key)
                        .put("fetchedAtMs", entry.fetchedAtMs)
                        .put("synced", entry.syncedText ?: JSONObject.NULL)
                        .put("plain", entry.plainText ?: JSONObject.NULL)
                        .put("blocked", entry.blocked),
                )
            }
            val file = cacheFile()
            file.parentFile?.mkdirs()
            file.writeText(array.toString())
        } catch (e: Exception) {
            // Cache write failure only costs a refetch next time.
        }
    }

    fun isBlocked(track: Track): Boolean =
        loadEntries().any { it.key == keyFor(track) && it.blocked }

    /** Hides external lyrics for this track (spec 9.9) and drops its cache. */
    fun block(track: Track) {
        val key = keyFor(track)
        val entries = loadEntries().filterNot { it.key == key }.toMutableList()
        entries += Entry(key, System.currentTimeMillis(), null, null, true)
        saveEntries(entries)
    }

    fun blockedCount(): Int = loadEntries().count { it.blocked }

    fun clearBlocked() {
        saveEntries(loadEntries().filterNot { it.blocked })
    }

    /** Deletes cached external lyrics; blocked tracks stay blocked. */
    fun clearCache() {
        saveEntries(loadEntries().filter { it.blocked })
    }

    private fun entryToLyrics(entry: Entry): Lyrics? {
        entry.syncedText?.let { text ->
            val lines = parseLrc(text)
            if (lines.isNotEmpty()) return Lyrics(lines, synced = true)
        }
        entry.plainText?.let { text ->
            val lines = text.lines().map { LyricLine(null, it) }
            if (lines.any { it.text.isNotBlank() }) {
                return Lyrics(lines, synced = false)
            }
        }
        return null
    }

    /**
     * External lyrics for [track], or null when blocked, not found
     * or the request failed (caller falls back silently).
     * [forceRefresh] bypasses a fresh cache entry ("다시 검색").
     */
    suspend fun fetch(track: Track, forceRefresh: Boolean = false): Lyrics? =
        withContext(Dispatchers.IO) {
            val key = keyFor(track)
            val entries = loadEntries()
            val existing = entries.firstOrNull { it.key == key }
            if (existing != null && existing.blocked) return@withContext null
            val fresh = existing != null &&
                System.currentTimeMillis() - existing.fetchedAtMs <
                CACHE_TTL_MS
            if (fresh && !forceRefresh) {
                return@withContext entryToLyrics(existing)
            }
            val fetched = try {
                requestFromProvider(track)
            } catch (e: Exception) {
                null
            } ?: return@withContext null
            val entry = Entry(
                key = key,
                fetchedAtMs = System.currentTimeMillis(),
                syncedText = fetched.first,
                plainText = fetched.second,
                blocked = false,
            )
            saveEntries(entries.filterNot { it.key == key } + entry)
            entryToLyrics(entry)
        }

    /**
     * LRCLIB lookup. Exact `/api/get` when album and duration are
     * known, otherwise `/api/search` by artist + title, preferring
     * a synced result with a close duration. Returns
     * (synced LRC text, plain text), either may be null; null
     * overall means not found / request failed.
     */
    private fun requestFromProvider(track: Track): Pair<String?, String?>? {
        val artist = track.artist?.trim().orEmpty()
        if (track.title.isBlank() || artist.isEmpty()) return null
        val album = track.album?.trim().orEmpty()
        val duration = track.durationSeconds
        if (album.isNotEmpty() && duration != null && duration > 0L) {
            val url = "https://lrclib.net/api/get" +
                "?track_name=" + encode(track.title) +
                "&artist_name=" + encode(artist) +
                "&album_name=" + encode(album) +
                "&duration=" + duration.toString()
            val body = httpGet(url)
            if (body != null) {
                val obj = try {
                    JSONObject(body)
                } catch (e: Exception) {
                    null
                }
                if (obj != null) {
                    val synced = obj.optString("syncedLyrics")
                        .ifEmpty { null }
                    val plain = obj.optString("plainLyrics")
                        .ifEmpty { null }
                    if (synced != null || plain != null) {
                        return synced to plain
                    }
                }
            }
            // Fall through to search on any miss/failure.
        }
        val searchUrl = "https://lrclib.net/api/search?q=" +
            encode("$artist ${track.title}")
        val body = httpGet(searchUrl) ?: return null
        val array = try {
            JSONArray(body)
        } catch (e: Exception) {
            return null
        }
        var bestPlain: Pair<String?, String?>? = null
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val synced = obj.optString("syncedLyrics").ifEmpty { null }
            val plain = obj.optString("plainLyrics").ifEmpty { null }
            if (synced == null && plain == null) continue
            val candidateDuration = obj.optDouble("duration", -1.0)
            val durationClose = duration == null ||
                candidateDuration < 0.0 ||
                kotlin.math.abs(candidateDuration - duration.toDouble()) <= 5.0
            if (synced != null && durationClose) return synced to plain
            if (bestPlain == null && durationClose) bestPlain = synced to plain
        }
        return bestPlain
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8")

    private fun httpGet(url: String): String? {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 15_000
        connection.setRequestProperty(
            "User-Agent",
            "cwMusic Player (https://github.com/ImWanderMaker/cwMusic-Player)",
        )
        return try {
            if (connection.responseCode !in 200..299) {
                null
            } else {
                connection.inputStream.use {
                    it.readBytes().toString(Charsets.UTF_8)
                }
            }
        } catch (e: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        /** 30 days (spec 9.9 / 9.11). */
        const val CACHE_TTL_MS: Long = 30L * 24L * 60L * 60L * 1000L
    }
}

/**
 * Parses LRC synced lyrics: `[mm:ss.xx]text`, several timestamps
 * per line allowed, metadata tags ignored. Lines come back in
 * time order.
 */
fun parseLrc(text: String): List<LyricLine> {
    val pattern = Regex("""\[(\d+):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    val lines = mutableListOf<LyricLine>()
    text.lines().forEach { raw ->
        val matches = pattern.findAll(raw).toList()
        if (matches.isEmpty()) return@forEach
        val content = raw.substring(matches.last().range.last + 1)
        matches.forEach { match ->
            val minutes = match.groupValues[1].toLongOrNull() ?: 0L
            val seconds = match.groupValues[2].toLongOrNull() ?: 0L
            val fractionRaw = match.groupValues[3]
            val fractionMs = when (fractionRaw.length) {
                0 -> 0L
                1 -> (fractionRaw.toLongOrNull() ?: 0L) * 100L
                2 -> (fractionRaw.toLongOrNull() ?: 0L) * 10L
                else -> fractionRaw.take(3).toLongOrNull() ?: 0L
            }
            lines += LyricLine(
                startMs = minutes * 60_000L + seconds * 1_000L + fractionMs,
                text = content,
            )
        }
    }
    return lines.sortedBy { it.startMs ?: 0L }
}

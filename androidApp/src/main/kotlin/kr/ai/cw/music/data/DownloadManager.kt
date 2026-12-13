package kr.ai.cw.music.data

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kr.ai.cw.music.shared.model.MusicServer
import kr.ai.cw.music.shared.model.ReplayGainMode
import kr.ai.cw.music.shared.model.Track
import org.json.JSONArray
import org.json.JSONObject

/** One completed manual download (spec section 4). */
data class DownloadedTrack(
    val serverKey: String,
    val track: Track,
    val fileName: String,
    val sizeBytes: Long,
    val downloadedAtMs: Long,
)

/** In-progress / failed state for one track, keyed by server+song. */
sealed interface DownloadState {
    data object Queued : DownloadState
    data class Downloading(val fraction: Float?) : DownloadState
    data class Failed(val message: String) : DownloadState
}

/**
 * Manual downloads (spec section 4, phase 4 subset).
 *
 * Original files are stored as-is (no transcoding) in app-private
 * storage. TODO(phase 5): spec 4.1 default path
 * `Music/cwMusic/{서버명}/{앨범 아티스트}/{앨범명}/{트랙번호}. {곡제목}.{확장자}`
 * in the shared music folder plus SD/custom locations needs
 * MediaStore/SAF handling; app-private storage avoids broad storage
 * permission but files are removed with the app, unlike the spec's
 * shared-folder rule. Dedupe key is server identity + songId, so
 * accounts on the same server share download state (spec 4.1).
 *
 * Transfers run on a plain coroutine scope with at most 3 concurrent
 * downloads (spec 4.2). No WorkManager dependency: downloads do not
 * survive process death or reboot and there is no network-policy
 * (Wi-Fi only etc.), pause/resume or background-transfer guarantee
 * yet. Those are later phases.
 */
class DownloadManager(context: Context) {

    private val appContext: Context = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val semaphore = Semaphore(MAX_CONCURRENT)

    var downloads: List<DownloadedTrack> by mutableStateOf(emptyList())
        private set
    var states: Map<String, DownloadState> by mutableStateOf(emptyMap())
        private set

    init {
        downloads = loadIndex().filter { entry ->
            // Externally deleted file = not downloaded (spec 4.1).
            fileFor(entry).let { it.isFile && it.length() > 0L }
        }
    }

    /** Stable server identity: survives display-name changes. */
    fun serverKey(server: MusicServer): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(server.baseUrl.trimEnd('/').lowercase().toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(16)
    }

    private fun key(server: MusicServer, trackId: String): String =
        "${serverKey(server)}:$trackId"

    fun isDownloaded(server: MusicServer, trackId: String): Boolean =
        downloads.any { it.serverKey == serverKey(server) && it.track.id == trackId }

    fun stateFor(server: MusicServer, trackId: String): DownloadState? =
        states[key(server, trackId)]

    fun downloadsFor(server: MusicServer): List<DownloadedTrack> =
        downloads.filter { it.serverKey == serverKey(server) }

    /** Local file URI for playback, or null when not downloaded. */
    fun localUri(server: MusicServer, trackId: String): String? {
        val entry = downloads.firstOrNull {
            it.serverKey == serverKey(server) && it.track.id == trackId
        } ?: return null
        val file = fileFor(entry)
        return if (file.isFile && file.length() > 0L) {
            Uri.fromFile(file).toString()
        } else {
            null
        }
    }

    /**
     * Queues manual downloads. Already-downloaded or in-flight tracks
     * are skipped (dedupe). [downloadUrl] builds the token-bearing
     * original-file URL per track; it is used for the request only,
     * never logged or persisted.
     */
    fun enqueue(
        server: MusicServer,
        tracks: List<Track>,
        downloadUrl: (Track) -> String,
    ) {
        val serverKey = serverKey(server)
        tracks.forEach { track ->
            val key = "$serverKey:${track.id}"
            if (isDownloaded(server, track.id) || states.containsKey(key)) {
                return@forEach
            }
            setState(key, DownloadState.Queued)
            scope.launch {
                semaphore.withPermit {
                    downloadOne(server, serverKey, key, track, downloadUrl(track))
                }
            }
        }
    }

    private suspend fun downloadOne(
        server: MusicServer,
        serverKey: String,
        key: String,
        track: Track,
        url: String,
    ) {
        val dir = File(appContext.filesDir, "downloads/$serverKey")
        val suffix = track.suffix?.lowercase()?.filter { it.isLetterOrDigit() }
            ?.takeIf { it.isNotEmpty() } ?: "bin"
        val safeId = track.id.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val target = File(dir, "$safeId.$suffix")
        val partial = File(dir, "$safeId.$suffix.part")
        try {
            withContext(Dispatchers.Main) {
                setState(key, DownloadState.Downloading(null))
            }
            dir.mkdirs()
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            try {
                val code = connection.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("서버가 다운로드를 거부했습니다. ($code)")
                }
                val total = connection.contentLengthLong
                var copied = 0L
                var lastReported = -1
                connection.inputStream.use { input ->
                    partial.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            copied += read
                            if (total > 0L) {
                                val percent = (copied * 100L / total).toInt()
                                if (percent != lastReported) {
                                    lastReported = percent
                                    withContext(Dispatchers.Main) {
                                        setState(
                                            key,
                                            DownloadState.Downloading(
                                                (copied.toFloat() / total.toFloat())
                                                    .coerceIn(0f, 1f),
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (copied == 0L) {
                    throw IllegalStateException("빈 파일을 받았습니다.")
                }
            } finally {
                connection.disconnect()
            }
            if (target.exists()) target.delete()
            if (!partial.renameTo(target)) {
                partial.copyTo(target, overwrite = true)
                partial.delete()
            }
            val entry = DownloadedTrack(
                serverKey = serverKey,
                track = track,
                fileName = target.name,
                sizeBytes = target.length(),
                downloadedAtMs = System.currentTimeMillis(),
            )
            withContext(Dispatchers.Main) {
                downloads = (downloads.filterNot {
                    it.serverKey == serverKey && it.track.id == track.id
                } + entry).sortedByDescending { it.downloadedAtMs }
                states = states - key
                saveIndex()
            }
        } catch (e: Exception) {
            partial.delete()
            withContext(Dispatchers.Main) {
                setState(
                    key,
                    DownloadState.Failed(
                        e.message ?: "다운로드에 실패했습니다.",
                    ),
                )
            }
        }
    }

    /** Deletes the file and its index entry (spec 4.1). */
    fun delete(server: MusicServer, trackId: String) {
        val entry = downloads.firstOrNull {
            it.serverKey == serverKey(server) && it.track.id == trackId
        } ?: return
        scope.launch {
            fileFor(entry).delete()
            withContext(Dispatchers.Main) {
                downloads = downloads - entry
                states = states - key(server, trackId)
                saveIndex()
            }
        }
    }

    fun clearFailure(server: MusicServer, trackId: String) {
        states = states - key(server, trackId)
    }

    private fun setState(key: String, state: DownloadState) {
        states = states + (key to state)
    }

    private fun fileFor(entry: DownloadedTrack): File =
        File(appContext.filesDir, "downloads/${entry.serverKey}/${entry.fileName}")

    private fun indexFile(): File = File(appContext.filesDir, "downloads/index.json")

    private fun saveIndex() {
        scope.launch {
            try {
                val array = JSONArray()
                downloads.forEach { entry ->
                    val obj = JSONObject()
                    obj.put("serverKey", entry.serverKey)
                    obj.put("fileName", entry.fileName)
                    obj.put("sizeBytes", entry.sizeBytes)
                    obj.put("downloadedAtMs", entry.downloadedAtMs)
                    val track = entry.track
                    obj.put("id", track.id)
                    obj.put("title", track.title)
                    obj.put("artist", track.artist ?: JSONObject.NULL)
                    obj.put("album", track.album ?: JSONObject.NULL)
                    obj.put("albumId", track.albumId ?: JSONObject.NULL)
                    obj.put("durationSeconds", track.durationSeconds ?: JSONObject.NULL)
                    obj.put("trackNumber", track.trackNumber ?: JSONObject.NULL)
                    obj.put("suffix", track.suffix ?: JSONObject.NULL)
                    obj.put("coverArtId", track.coverArtId ?: JSONObject.NULL)
                    obj.put("starred", track.starred)
                    obj.put("rgTrack", track.replayGainTrackDb ?: JSONObject.NULL)
                    obj.put("rgAlbum", track.replayGainAlbumDb ?: JSONObject.NULL)
                    obj.put("rgTrackPeak", track.replayGainTrackPeak ?: JSONObject.NULL)
                    obj.put("rgAlbumPeak", track.replayGainAlbumPeak ?: JSONObject.NULL)
                    array.put(obj)
                }
                val file = indexFile()
                file.parentFile?.mkdirs()
                file.writeText(array.toString())
            } catch (e: Exception) {
                // Index write failure: files stay, next launch may not
                // list them. Surfaced as a limitation, not hidden data.
            }
        }
    }

    private fun loadIndex(): List<DownloadedTrack> {
        val file = indexFile()
        if (!file.isFile) return emptyList()
        return try {
            val array = JSONArray(file.readText())
            (0 until array.length()).mapNotNull { index ->
                val obj = array.optJSONObject(index) ?: return@mapNotNull null
                fun optString(key: String): String? =
                    if (obj.isNull(key)) null else obj.optString(key).ifEmpty { null }
                DownloadedTrack(
                    serverKey = obj.optString("serverKey"),
                    fileName = obj.optString("fileName"),
                    sizeBytes = obj.optLong("sizeBytes"),
                    downloadedAtMs = obj.optLong("downloadedAtMs"),
                    track = Track(
                        id = obj.optString("id"),
                        title = obj.optString("title"),
                        artist = optString("artist"),
                        album = optString("album"),
                        albumId = optString("albumId"),
                        durationSeconds = if (obj.isNull("durationSeconds")) {
                            null
                        } else {
                            obj.optLong("durationSeconds")
                        },
                        trackNumber = if (obj.isNull("trackNumber")) {
                            null
                        } else {
                            obj.optInt("trackNumber")
                        },
                        suffix = optString("suffix"),
                        coverArtId = optString("coverArtId"),
                        starred = obj.optBoolean("starred"),
                        replayGainTrackDb = if (obj.isNull("rgTrack")) null else obj.optDouble("rgTrack"),
                        replayGainAlbumDb = if (obj.isNull("rgAlbum")) null else obj.optDouble("rgAlbum"),
                        replayGainTrackPeak = if (obj.isNull("rgTrackPeak")) null else obj.optDouble("rgTrackPeak"),
                        replayGainAlbumPeak = if (obj.isNull("rgAlbumPeak")) null else obj.optDouble("rgAlbumPeak"),
                    ),
                )
            }.filter { it.serverKey.isNotEmpty() && it.track.id.isNotEmpty() }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private companion object {
        const val MAX_CONCURRENT = 3
    }
}

/** App theme choice (spec UI-17): black, white, or follow system. */
enum class ThemeMode { BLACK, WHITE, SYSTEM }

/**
 * Accent (point) color presets (spec UI-17). Orange is the default;
 * [argb] is applied to primary/highlight elements only, semantic
 * colors (error etc.) stay as they are.
 */
enum class AccentPreset(val label: String, val argb: Long) {
    ORANGE("오렌지", 0xFFFF7A00),
    RED("빨강", 0xFFE53935),
    PINK("분홍", 0xFFD81B60),
    PURPLE("보라", 0xFF8E24AA),
    BLUE("파랑", 0xFF1E88E5),
    TEAL("청록", 0xFF00897B),
    GREEN("초록", 0xFF43A047),
}

/** One counted play waiting to be reported (spec 4.3/7). */
data class PendingScrobble(
    val accountId: String,
    val trackId: String,
    val timeMs: Long,
)

/**
 * Persisted app settings (spec section 9): manual offline mode
 * (4.3, survives relaunch), theme/accent (UI-17), streaming quality
 * (3.1) and offline play reports waiting for the server (4.3/7).
 *
 * TODO(phase 6): Wi-Fi vs mobile quality split and roaming block
 * (spec 3.1) need network-type detection; phase 5 applies the one
 * selected quality to every stream. Custom accent color picking
 * (UI-17) is also later; presets only for now.
 */
class SettingsStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var offlineMode: Boolean
        get() = prefs.getBoolean(KEY_OFFLINE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_OFFLINE, value).apply()
        }

    var themeMode: ThemeMode
        get() = try {
            ThemeMode.valueOf(
                prefs.getString(KEY_THEME, ThemeMode.SYSTEM.name)
                    ?: ThemeMode.SYSTEM.name,
            )
        } catch (e: IllegalArgumentException) {
            ThemeMode.SYSTEM
        }
        set(value) {
            prefs.edit().putString(KEY_THEME, value.name).apply()
        }

    var accentPreset: AccentPreset
        get() = try {
            AccentPreset.valueOf(
                prefs.getString(KEY_ACCENT, AccentPreset.ORANGE.name)
                    ?: AccentPreset.ORANGE.name,
            )
        } catch (e: IllegalArgumentException) {
            AccentPreset.ORANGE
        }
        set(value) {
            prefs.edit().putString(KEY_ACCENT, value.name).apply()
        }

    /**
     * Streaming quality cap in kbps (spec 3.1): 0 means original
     * (`format=raw`), otherwise one of 320/256/192/128/96/64.
     * Downloaded originals always play locally regardless.
     */
    var streamQualityKbps: Int
        get() = prefs.getInt(KEY_QUALITY, 0)
        set(value) {
            prefs.edit().putInt(KEY_QUALITY, value).apply()
        }

    /** EQ + ReplayGain settings (spec 3.1, phase 6). */
    var audioSettings: AudioSettings
        get() {
            val bandsRaw = prefs.getString(KEY_EQ_BANDS, null)
            val bands = try {
                val array = JSONArray(bandsRaw ?: "[]")
                List(EQ_BAND_COUNT) { index ->
                    array.optDouble(index, 0.0).toFloat()
                }
            } catch (e: Exception) {
                List(EQ_BAND_COUNT) { 0f }
            }
            val mode = try {
                ReplayGainMode.valueOf(
                    prefs.getString(KEY_REPLAY_GAIN, ReplayGainMode.AUTO.name)
                        ?: ReplayGainMode.AUTO.name,
                )
            } catch (e: IllegalArgumentException) {
                ReplayGainMode.AUTO
            }
            return AudioSettings(
                eq = EqSettings(
                    enabled = prefs.getBoolean(KEY_EQ_ENABLED, false),
                    bandGainsDb = bands,
                    preampDb = prefs.getFloat(KEY_EQ_PREAMP, 0f),
                    presetName = prefs.getString(KEY_EQ_PRESET, EQ_PRESET_FLAT)
                        ?: EQ_PRESET_FLAT,
                ).normalized(),
                replayGainMode = mode,
            )
        }
        set(value) {
            val eq = value.eq.normalized()
            val array = JSONArray()
            eq.bandGainsDb.forEach { array.put(it.toDouble()) }
            prefs.edit()
                .putBoolean(KEY_EQ_ENABLED, eq.enabled)
                .putString(KEY_EQ_BANDS, array.toString())
                .putFloat(KEY_EQ_PREAMP, eq.preampDb)
                .putString(KEY_EQ_PRESET, eq.presetName)
                .putString(KEY_REPLAY_GAIN, value.replayGainMode.name)
                .apply()
        }

    /** User EQ presets (spec 3.1). */
    fun userEqPresets(): List<UserEqPreset> {
        val raw = prefs.getString(KEY_EQ_USER_PRESETS, null)
            ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val obj = array.optJSONObject(i) ?: return@mapNotNull null
                val name = obj.optString("name").takeIf { it.isNotEmpty() }
                    ?: return@mapNotNull null
                val bandsArray = obj.optJSONArray("bands") ?: JSONArray()
                UserEqPreset(
                    name = name,
                    bandGainsDb = List(EQ_BAND_COUNT) { index ->
                        bandsArray.optDouble(index, 0.0).toFloat()
                            .coerceIn(-12f, 12f)
                    },
                    preampDb = obj.optDouble("preamp", 0.0).toFloat()
                        .coerceIn(-12f, 12f),
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Saves (or replaces, same name) one user EQ preset. */
    fun saveUserEqPreset(preset: UserEqPreset) {
        val updated = userEqPresets().filterNot { it.name == preset.name } +
            preset
        saveUserEqPresets(updated)
    }

    fun deleteUserEqPreset(name: String) {
        saveUserEqPresets(userEqPresets().filterNot { it.name == name })
    }

    private fun saveUserEqPresets(list: List<UserEqPreset>) {
        val array = JSONArray()
        list.forEach { preset ->
            val bands = JSONArray()
            preset.bandGainsDb.forEach { bands.put(it.toDouble()) }
            array.put(
                JSONObject()
                    .put("name", preset.name)
                    .put("bands", bands)
                    .put("preamp", preset.preampDb.toDouble()),
            )
        }
        prefs.edit().putString(KEY_EQ_USER_PRESETS, array.toString()).apply()
    }

    fun pendingScrobbles(): List<PendingScrobble> {
        val raw = prefs.getString(KEY_PENDING_SCROBBLES, null)
            ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val obj = array.optJSONObject(i) ?: return@mapNotNull null
                val accountId = obj.optString("accountId")
                val trackId = obj.optString("trackId")
                if (accountId.isEmpty() || trackId.isEmpty()) {
                    null
                } else {
                    PendingScrobble(accountId, trackId, obj.optLong("timeMs"))
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun addPendingScrobble(scrobble: PendingScrobble) {
        savePendingScrobbles(pendingScrobbles() + scrobble)
    }

    fun removePendingScrobbles(sent: List<PendingScrobble>) {
        if (sent.isEmpty()) return
        savePendingScrobbles(pendingScrobbles() - sent.toSet())
    }

    private fun savePendingScrobbles(list: List<PendingScrobble>) {
        val array = JSONArray()
        list.forEach { item ->
            array.put(
                JSONObject()
                    .put("accountId", item.accountId)
                    .put("trackId", item.trackId)
                    .put("timeMs", item.timeMs),
            )
        }
        prefs.edit().putString(KEY_PENDING_SCROBBLES, array.toString()).apply()
    }

    private companion object {
        const val PREFS_NAME = "cw_music_settings"
        const val KEY_OFFLINE = "offline_mode"
        const val KEY_THEME = "theme_mode"
        const val KEY_ACCENT = "accent_preset"
        const val KEY_QUALITY = "stream_quality_kbps"
        const val KEY_PENDING_SCROBBLES = "pending_scrobbles"
        const val KEY_EQ_ENABLED = "eq_enabled"
        const val KEY_EQ_BANDS = "eq_bands_db"
        const val KEY_EQ_PREAMP = "eq_preamp_db"
        const val KEY_EQ_PRESET = "eq_preset_name"
        const val KEY_EQ_USER_PRESETS = "eq_user_presets"
        const val KEY_REPLAY_GAIN = "replay_gain_mode"
    }
}

package kr.ai.cw.music.data

import android.content.Context
import android.content.SharedPreferences
import kr.ai.cw.music.playback.RepeatMode
import kr.ai.cw.music.shared.model.Track
import org.json.JSONArray
import org.json.JSONObject

/**
 * Last playback state of one account (spec section 3.2): queue,
 * current track/index, position, shuffle, repeat and speed are
 * restored paused after relaunch, reboot or a crash. The account
 * itself is restored by [AccountStore] (auto-login); state is kept
 * per account so switching accounts saves the old queue and
 * restores the new account's (spec section 2).
 *
 * Only track metadata is stored: no stream/cover URLs (they carry
 * token-auth parameters), no credentials. URLs are rebuilt from
 * the restored account on restore.
 */
data class SavedPlaybackState(
    val accountId: String,
    val queue: List<Track>,
    val currentIndex: Int,
    val positionMs: Long,
    val shuffleEnabled: Boolean,
    val repeatMode: RepeatMode,
    val playbackSpeed: Float,
)

class PlaybackStateStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(
            PREFS_NAME,
            Context.MODE_PRIVATE,
        )

    /** Saves [state] for its account; an empty queue clears it. */
    fun save(state: SavedPlaybackState) {
        if (state.queue.isEmpty()) {
            clear(state.accountId)
            return
        }
        val all = loadAll()
        all.put(state.accountId, encode(state))
        // commit() rather than apply(): this runs on pause/switch
        // and periodically while playing, and the point is to
        // survive process death right after.
        prefs.edit().putString(KEY_STATES, all.toString()).commit()
    }

    fun load(accountId: String): SavedPlaybackState? {
        val obj = loadAll().optJSONObject(accountId) ?: return null
        return decode(accountId, obj)
    }

    fun clear(accountId: String) {
        val all = loadAll()
        if (!all.has(accountId)) return
        all.remove(accountId)
        prefs.edit().putString(KEY_STATES, all.toString()).commit()
    }

    /** Full reset (spec 9.12). */
    fun clearAll() {
        prefs.edit().clear().commit()
    }

    private fun loadAll(): JSONObject {
        val raw = prefs.getString(KEY_STATES, null) ?: return JSONObject()
        return try {
            JSONObject(raw)
        } catch (e: Exception) {
            JSONObject()
        }
    }

    private fun encode(state: SavedPlaybackState): JSONObject {
        val queue = JSONArray()
        // Cap the persisted queue: SharedPreferences is not a
        // database, and an unbounded queue would make every
        // periodic save rewrite megabytes. Tracks past the cap
        // are dropped from the saved copy only.
        state.queue.take(MAX_SAVED_QUEUE).forEach { track ->
            queue.put(encodeTrack(track))
        }
        return JSONObject()
            .put(KEY_QUEUE, queue)
            .put(
                KEY_INDEX,
                state.currentIndex.coerceIn(
                    0,
                    minOf(state.queue.size, MAX_SAVED_QUEUE) - 1,
                ),
            )
            .put(KEY_POSITION_MS, state.positionMs.coerceAtLeast(0L))
            .put(KEY_SHUFFLE, state.shuffleEnabled)
            .put(KEY_REPEAT, state.repeatMode.name)
            .put(KEY_SPEED, state.playbackSpeed.toDouble())
    }

    private fun decode(
        accountId: String,
        obj: JSONObject,
    ): SavedPlaybackState? {
        val array = obj.optJSONArray(KEY_QUEUE) ?: return null
        val queue = (0 until array.length()).mapNotNull { i ->
            array.optJSONObject(i)?.let { decodeTrack(it) }
        }
        if (queue.isEmpty()) return null
        val repeat = try {
            RepeatMode.valueOf(obj.optString(KEY_REPEAT))
        } catch (e: IllegalArgumentException) {
            RepeatMode.OFF
        }
        return SavedPlaybackState(
            accountId = accountId,
            queue = queue,
            currentIndex = obj.optInt(KEY_INDEX, 0)
                .coerceIn(0, queue.lastIndex),
            positionMs = obj.optLong(KEY_POSITION_MS, 0L)
                .coerceAtLeast(0L),
            shuffleEnabled = obj.optBoolean(KEY_SHUFFLE, false),
            repeatMode = repeat,
            playbackSpeed = obj.optDouble(KEY_SPEED, 1.0).toFloat()
                .coerceIn(0.5f, 2f),
        )
    }

    private fun encodeTrack(track: Track): JSONObject {
        val obj = JSONObject()
            .put("id", track.id)
            .put("title", track.title)
            .put("starred", track.starred)
        track.artist?.let { obj.put("artist", it) }
        track.albumArtist?.let { obj.put("albumArtist", it) }
        track.album?.let { obj.put("album", it) }
        track.albumId?.let { obj.put("albumId", it) }
        track.durationSeconds?.let { obj.put("durationSeconds", it) }
        track.trackNumber?.let { obj.put("trackNumber", it) }
        track.discNumber?.let { obj.put("discNumber", it) }
        track.suffix?.let { obj.put("suffix", it) }
        track.bitRateKbps?.let { obj.put("bitRateKbps", it) }
        track.coverArtId?.let { obj.put("coverArtId", it) }
        track.rating?.let { obj.put("rating", it) }
        track.replayGainTrackDb?.let { obj.put("rgTrackDb", it) }
        track.replayGainAlbumDb?.let { obj.put("rgAlbumDb", it) }
        track.replayGainTrackPeak?.let { obj.put("rgTrackPeak", it) }
        track.replayGainAlbumPeak?.let { obj.put("rgAlbumPeak", it) }
        return obj
    }

    private fun decodeTrack(obj: JSONObject): Track? {
        val id = obj.optString("id").takeIf { it.isNotEmpty() }
            ?: return null
        fun optStringOrNull(key: String): String? =
            if (obj.has(key) && !obj.isNull(key)) {
                obj.optString(key).takeIf { it.isNotEmpty() }
            } else {
                null
            }
        fun optLongOrNull(key: String): Long? =
            if (obj.has(key) && !obj.isNull(key)) {
                obj.optLong(key)
            } else {
                null
            }
        fun optIntOrNull(key: String): Int? =
            if (obj.has(key) && !obj.isNull(key)) {
                obj.optInt(key)
            } else {
                null
            }
        fun optDoubleOrNull(key: String): Double? =
            if (obj.has(key) && !obj.isNull(key)) {
                obj.optDouble(key).takeUnless { it.isNaN() }
            } else {
                null
            }
        return Track(
            id = id,
            title = obj.optString("title"),
            artist = optStringOrNull("artist"),
            albumArtist = optStringOrNull("albumArtist"),
            album = optStringOrNull("album"),
            albumId = optStringOrNull("albumId"),
            durationSeconds = optLongOrNull("durationSeconds"),
            trackNumber = optIntOrNull("trackNumber"),
            discNumber = optIntOrNull("discNumber"),
            suffix = optStringOrNull("suffix"),
            bitRateKbps = optIntOrNull("bitRateKbps"),
            coverArtId = optStringOrNull("coverArtId"),
            starred = obj.optBoolean("starred", false),
            rating = optIntOrNull("rating"),
            replayGainTrackDb = optDoubleOrNull("rgTrackDb"),
            replayGainAlbumDb = optDoubleOrNull("rgAlbumDb"),
            replayGainTrackPeak = optDoubleOrNull("rgTrackPeak"),
            replayGainAlbumPeak = optDoubleOrNull("rgAlbumPeak"),
        )
    }

    private companion object {
        const val PREFS_NAME = "cw_music_playback_state"
        const val KEY_STATES = "states_by_account"
        const val KEY_QUEUE = "queue"
        const val KEY_INDEX = "current_index"
        const val KEY_POSITION_MS = "position_ms"
        const val KEY_SHUFFLE = "shuffle"
        const val KEY_REPEAT = "repeat_mode"
        const val KEY_SPEED = "playback_speed"
        const val MAX_SAVED_QUEUE = 1000
    }
}

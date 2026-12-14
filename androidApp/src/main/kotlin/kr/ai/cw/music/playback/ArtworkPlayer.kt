package kr.ai.cw.music.playback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import androidx.media3.common.C
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import kr.ai.cw.music.data.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Publish actual cover bytes only on the session's current metadata.
 * Never replace a playing item or attach large byte arrays to the queue.
 */
internal class ArtworkPlayer(
    private val source: Player,
    private val context: Context,
    private val scope: CoroutineScope,
    private val onWidgetCover: (ByteArray?) -> Unit,
) : ForwardingSimpleBasePlayer(source) {
    // URIs may include credentials. Keys are private to this service and never logged.
    private data class Cover(val local: Uri?, val remote: Uri?)

    private fun cover(item: MediaItem?): Cover? {
        val local = item?.localConfiguration?.uri?.takeIf {
            it.scheme == "content" || it.scheme == "file"
        }
        val remote = item?.mediaMetadata?.artworkUri?.takeIf {
            it.scheme == "https" || it.scheme == "http"
        }
        return if (local == null && remote == null) null else Cover(local, remote)
    }

    private val cache = object : LruCache<Cover, ByteArray>(2 * 1024 * 1024) {
        override fun sizeOf(key: Cover, value: ByteArray) = value.size
    }
    private val jobs = mutableMapOf<Cover, Job>()
    private var initialized = false
    private var current: Cover? = null
    private var next: Cover? = null

    init {
        source.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(
                        Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED,
                        Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED,
                    )
                ) refresh()
            }
        })
    }

    override fun getState(): State {
        val state = super.getState()
        val key = cover(source.currentMediaItem) ?: return state
        val bytes = cache.get(key) ?: return state
        val metadata = source.mediaMetadata.buildUpon()
            .setArtworkData(bytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
            .build()
        return state.buildUpon()
            .setPlaylist(state.timeline, state.currentTracks, metadata)
            .build()
    }

    private fun refresh() {
        val active = cover(source.currentMediaItem)
        val nextIndex = source.nextMediaItemIndex
        val upcoming = if (nextIndex == C.INDEX_UNSET) null else cover(source.getMediaItemAt(nextIndex))
        if (initialized && current == active && next == upcoming) return
        val changed = !initialized || current != active
        initialized = true
        current = active
        next = upcoming
        val wanted = listOfNotNull(active, upcoming).distinct()
        for (key in jobs.keys.toList()) {
            if (key !in wanted) jobs.remove(key)?.cancel()
        }
        if (changed) onWidgetCover(active?.let { cache.get(it) })
        for (key in wanted) {
            if (cache.get(key) != null || key in jobs) continue
            jobs[key] = scope.launch(Dispatchers.Main) {
                val bytes = withContext(Dispatchers.IO) { load(key) }
                ensureActive()
                jobs.remove(key)
                if (bytes == null) return@launch
                cache.put(key, bytes)
                if (key == current && key == cover(source.currentMediaItem)) {
                    invalidateState()
                    onWidgetCover(bytes)
                }
            }
        }
    }

    private fun load(key: Cover): ByteArray? {
        key.local?.let { uri ->
            try {
                val reader = MediaMetadataRetriever()
                val embedded = try {
                    reader.setDataSource(context, uri)
                    reader.embeddedPicture
                } finally {
                    reader.release()
                }
                if (embedded != null) encode(embedded)?.let { return it }
            } catch (_: Exception) {
                // Missing or unsupported tags may still have a server cover.
            }
        }
        val uri = key.remote ?: return null
        return try {
            if (SettingsStore(context).offlineMode) return null
            val connection = URL(uri.toString()).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 5000
                connection.readTimeout = 5000
                if (connection.responseCode != 200 || connection.contentLengthLong > MAX_BYTES) return null
                val output = ByteArrayOutputStream()
                connection.inputStream.use { input ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (output.size() + read > MAX_BYTES) return null
                        output.write(buffer, 0, read)
                    }
                }
                encode(output.toByteArray())
            } finally {
                connection.disconnect()
            }
        } catch (_: Exception) {
            // Leave the original Media3 metadata intact on failure.
            null
        }
    }

    private fun encode(data: ByteArray): ByteArray? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, options)
        val longest = maxOf(options.outWidth, options.outHeight)
        if (longest <= 0) return null
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (longest / options.inSampleSize > 1024) options.inSampleSize *= 2
        val decoded = BitmapFactory.decodeByteArray(data, 0, data.size, options) ?: return null
        val scale = minOf(1f, 512f / maxOf(decoded.width, decoded.height))
        val image = Bitmap.createScaledBitmap(
            decoded, (decoded.width * scale).toInt().coerceAtLeast(1),
            (decoded.height * scale).toInt().coerceAtLeast(1), true,
        )
        if (image !== decoded) decoded.recycle()
        return try {
            val output = ByteArrayOutputStream()
            if (image.compress(Bitmap.CompressFormat.JPEG, 85, output)) output.toByteArray() else null
        } finally {
            image.recycle()
        }
    }

    private companion object {
        const val MAX_BYTES = 8L * 1024 * 1024
    }
}

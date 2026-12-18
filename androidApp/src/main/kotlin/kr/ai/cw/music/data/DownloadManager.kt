package kr.ai.cw.music.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    /**
     * Content URI when stored outside app-private storage:
     * MediaStore row (shared folder) or SAF document URI
     * (user-chosen folder / SD card).
     */
    val mediaStoreUri: String? = null,
    /** e.g. Music/cwMusic/{서버명}/{앨범 아티스트}/{앨범명}. */
    val relativePath: String? = null,
    /** Server display name at download time, for path rebuilds. */
    val serverName: String = "",
    val sha256: String? = null,
    val checkedAtMs: Long = 0L,
)

/** Where manual downloads are stored (spec 4.1). */
enum class DownloadLocation {
    /** App-private storage; removed with the app. */
    APP_PRIVATE,

    /** Shared Music/cwMusic folder via MediaStore; survives uninstall. */
    SHARED_MUSIC,

    /**
     * User-chosen folder (incl. SD card) via SAF tree URI with a
     * persisted permission (spec 4.1). The tree URI itself is in
     * SettingsStore.downloadSafTreeUri.
     */
    CUSTOM_SAF,
}

/** App start screen choice (spec UI-18). */
enum class StartScreen { LAST, HOME, SEARCH, LIBRARY, PLAYLISTS, DOWNLOADS }

/** Screen orientation lock (spec 9.1 category 9). */
enum class OrientationLock { AUTO, PORTRAIT, LANDSCAPE }

/** In-app language (spec 9.1 category 13). */
enum class AppLanguage { SYSTEM, KOREAN, ENGLISH }

/** Queue-end policy (spec 3.2); auto-selection is the default. */
enum class EndPolicy { AUTO_SELECT, STOP, RESTART }

/** Music-server failure handling (spec section 2 / 9.11). */
enum class ServerFailurePolicy { AUTO_OFFLINE, STOP, ASK }

/** Multi-device mode preference (spec 5.1, category 2). */
enum class MultiDeviceMode { LINKED, INDEPENDENT }

/**
 * Transfer state for one track, keyed by server+song (spec 4.2).
 * Every state carries its [track] so the management tabs can show
 * title/artist without a separate lookup.
 */
sealed interface DownloadState {
    val track: Track

    data class Queued(override val track: Track) : DownloadState

    /** Waiting for an allowed network (spec 4.2). */
    data class WaitingNetwork(override val track: Track) : DownloadState

    data class Downloading(
        override val track: Track,
        val fraction: Float?,
        val downloadedBytes: Long = 0L,
        val totalBytes: Long = -1L,
        val speedBytesPerSec: Long = 0L,
    ) : DownloadState

    /** Paused by the user; the partial file is kept for resume. */
    data class Paused(
        override val track: Track,
        val fraction: Float?,
        val downloadedBytes: Long = 0L,
        val totalBytes: Long = -1L,
    ) : DownloadState

    data class Failed(
        override val track: Track,
        val message: String,
    ) : DownloadState
}

/**
 * Manual downloads (spec section 4).
 *
 * Original files are stored as-is (no transcoding, tags and
 * embedded art preserved). Locations (spec 4.1): app-private,
 * shared `Music/cwMusic/{서버명}/{앨범 아티스트}/{앨범명}/`
 * `{트랙번호}. {곡제목}.{확장자}` via MediaStore, or a user-chosen
 * SAF folder (incl. SD card) with the same sub-path layout.
 * Existing files can be moved when the location changes; the
 * source is deleted only after the copy is size-verified, and a
 * failed move keeps the original registered. Dedupe key is
 * server identity + songId, so accounts on the same server share
 * download state (spec 4.1).
 *
 * Transfers (spec 4.2) honour the download network policy
 * (Wi-Fi only by default): a transfer that is not allowed waits
 * and resumes automatically when an allowed network returns,
 * including after a mid-transfer Wi-Fi loss. Pause keeps the
 * partial file and resume continues with an HTTP Range request
 * when the server answers 206 (otherwise it restarts that file).
 * Concurrency follows the setting (default 3).
 *
 * Limits: no WorkManager dependency, so transfers do not survive
 * process death/reboot as running jobs; partial files and the
 * completed index do survive, and re-requesting a download
 * resumes from the partial file. SD-card removal / revoked SAF
 * permission is not treated as deletion (spec 4.1): entries stay
 * registered until the file is confirmed gone.
 */
class DownloadManager(context: Context) {

    private val appContext: Context = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gateMutex = Mutex()
    private val moveMutex = Mutex()
    // Snapshot writes must finish in submission order, including an empty queue.
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val writer = Dispatchers.IO.limitedParallelism(1)

    private fun writeSnapshot(file: File, array: JSONArray) {
        val dir = requireNotNull(file.parentFile)
        dir.mkdirs()
        val temp = File.createTempFile("snapshot", ".tmp", dir)
        try {
            temp.outputStream().use {
                it.write(array.toString().toByteArray(Charsets.UTF_8))
                it.fd.sync()
            }
            check(temp.renameTo(file))
        } finally {
            temp.delete()
        }
    }
    private var runningTransfers = 0

    var downloads: List<DownloadedTrack> by mutableStateOf(emptyList())
        private set
    var states: Map<String, DownloadState> by mutableStateOf(emptyMap())
        private set

    /** One remembered transfer job for pause/resume/retry/cancel. */
    private class Job(
        val server: MusicServer,
        val track: Track,
        val downloadUrl: (Track) -> String,
        var allowOnce: Boolean,
        val repair: DownloadedTrack? = null,
    )

    private val jobs: MutableMap<String, Job> = java.util.concurrent.ConcurrentHashMap()
    private val pausedKeys: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val cancelledKeys: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val activeKeys: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    private class PausedException : Exception()
    private class CancelledException : Exception()
    private class NetworkLostException : Exception()

    init {
        // Content providers may be temporarily inaccessible at launch.
        downloads = loadIndex().filter { it.mediaStoreUri != null || fileFor(it).isFile }
    }

    /**
     * True when the file is present, or when presence cannot be
     * decided (revoked permission / detached SD card): those are
     * not deletions (spec 4.1). Only a confirmed missing file
     * returns false.
     */
    private fun entryExists(entry: DownloadedTrack): Boolean {
        val uri = entry.mediaStoreUri
        if (uri != null) {
            return try {
                val stream = appContext.contentResolver
                    .openInputStream(Uri.parse(uri))
                if (stream == null) {
                    false
                } else {
                    stream.close()
                    true
                }
            } catch (e: SecurityException) {
                true
            } catch (e: java.io.FileNotFoundException) {
                false
            } catch (e: Exception) {
                true
            }
        }
        return fileFor(entry).isFile
    }

    /**
     * External-deletion check (spec 4.2): drops registrations
     * whose file is confirmed gone; returns how many were dropped.
     */
    fun verifyExternalDeletions(): Int {
        val kept = downloads.filter { entryExists(it) }
        val removed = downloads.size - kept.size
        if (removed > 0) {
            downloads = kept
            saveIndex()
        }
        return removed
    }

    private val scanMutex = Mutex()

    /** One audio file found in the shared cwMusic folder. */
    private data class ScannedFile(
        val uri: String,
        val displayName: String,
        val relativePath: String,
        val sizeBytes: Long,
        val dateAddedMs: Long,
        val folderArtist: String?,
        val folderAlbum: String?,
        val folderDisc: Int?,
        val mediaTitle: String?,
        val mediaArtist: String?,
        val mediaAlbum: String?,
        val mediaAlbumArtist: String?,
        val mediaTrack: Int?,
        val mediaDurationMs: Long?,
    )

    /**
     * Re-registers download files already sitting in the shared
     * `Music/cwMusic/` folder (the spec
     * `{서버명}/{앨범 아티스트}/{앨범명}/` layout, plus the
     * server-less `{앨범 아티스트}/{앨범명}/` layout briefly
     * written by one build). This is what
     * makes downloads survive uninstall/reinstall: the files
     * stay in shared storage, but the registry (index.json) is
     * app-private and is gone, so without a scan only newly
     * downloaded files would be listed.
     *
     * Files are matched to server tracks from [knownTracks] by
     * title/artist/album (tag values from MediaStore first,
     * folder and file name as fallback); a file registered
     * earlier as local-only is upgraded to the matched server
     * track when a later scan can match it (e.g. after the
     * library sync finishes). Unmatched files are registered
     * as local-only tracks (id `local:...`) so they still list
     * and play from the file itself.
     *
     * Visibility note: after a reinstall the old files belong
     * to no app, so MediaStore only returns them when the
     * audio-read permission is granted; files this install
     * created are always visible. Returns how many entries
     * were newly registered or upgraded.
     */
    suspend fun scanSharedDownloads(
        server: MusicServer,
        knownTracks: List<Track> = emptyList(),
    ): Int = scanMutex.withLock {
        val files = withContext(Dispatchers.IO) {
            querySharedFolder(server)
        }
        if (files.isEmpty()) return@withLock 0
        val serverKey = serverKey(server)
        val knownByTitle = knownTracks.groupBy {
            normalizeForMatch(it.title)
        }
        var changed = 0
        val updated = downloads.toMutableList()
        for (file in files) {
            val existingIndex = updated.indexOfFirst {
                it.mediaStoreUri == file.uri
            }
            val existing = updated.getOrNull(existingIndex)
            // Already a real server track: nothing to do. A
            // local-only entry may still be upgradeable below.
            if (existing != null &&
                !existing.track.id.startsWith(LOCAL_TRACK_PREFIX)
            ) {
                continue
            }
            // Reuse the stored local track for matching instead
            // of re-reading embedded tags on every scan.
            val parsed = existing?.track ?: parseScannedFile(file)
            val matched = matchKnownTrack(
                parsed, file, knownByTitle,
            )
            if (existing != null && matched == null) continue
            val track = matched ?: parsed
            // The same server track is already registered from
            // another file (e.g. re-downloaded after reinstall
            // before this scan ran): keep one registration.
            val duplicate = updated.any {
                it.serverKey == serverKey &&
                    it.track.id == track.id &&
                    it.mediaStoreUri != file.uri
            }
            if (duplicate) continue
            val entry = DownloadedTrack(
                serverKey = serverKey,
                track = track,
                fileName = file.displayName,
                sizeBytes = file.sizeBytes,
                downloadedAtMs = file.dateAddedMs
                    .takeIf { it > 0L }
                    ?: existing?.downloadedAtMs
                    ?: System.currentTimeMillis(),
                mediaStoreUri = file.uri,
                relativePath = file.relativePath,
                serverName = server.name,
            )
            if (existingIndex >= 0) {
                updated[existingIndex] = entry
            } else {
                updated += entry
            }
            changed++
        }
        if (changed > 0) {
            withContext(Dispatchers.Main) {
                downloads = updated
                    .sortedByDescending { it.downloadedAtMs }
                saveIndex()
            }
        }
        changed
    }

    private fun querySharedFolder(
        server: MusicServer,
    ): List<ScannedFile> {
        val resolver = appContext.contentResolver
        val collection = MediaStore.Audio.Media
            .getContentUri(MediaStore.VOLUME_EXTERNAL)
        val hasAlbumArtist =
            android.os.Build.VERSION.SDK_INT >= 30
        val projection = mutableListOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.IS_PENDING,
            MediaStore.Audio.AudioColumns.TITLE,
            MediaStore.Audio.AudioColumns.ARTIST,
            MediaStore.Audio.AudioColumns.ALBUM,
            MediaStore.Audio.AudioColumns.TRACK,
            MediaStore.Audio.AudioColumns.DURATION,
        )
        if (hasAlbumArtist) {
            projection += MediaStore.Audio.AudioColumns.ALBUM_ARTIST
        }
        val result = mutableListOf<ScannedFile>()
        try {
            resolver.query(
                collection,
                projection.toTypedArray(),
                "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                arrayOf(
                    "${Environment.DIRECTORY_MUSIC}/cwMusic/%",
                ),
                null,
            )?.use { cursor ->
                fun column(name: String): Int =
                    cursor.getColumnIndex(name)
                fun text(name: String): String? {
                    val index = column(name)
                    if (index < 0 || cursor.isNull(index)) {
                        return null
                    }
                    return cursor.getString(index)
                        ?.takeIf {
                            it.isNotBlank() &&
                                it != MediaStore.UNKNOWN_STRING
                        }
                }
                fun long(name: String): Long? {
                    val index = column(name)
                    if (index < 0 || cursor.isNull(index)) {
                        return null
                    }
                    return cursor.getLong(index)
                }
                while (cursor.moveToNext()) {
                    if ((long(MediaStore.MediaColumns.IS_PENDING)
                            ?: 0L) != 0L
                    ) {
                        continue
                    }
                    val id = long(MediaStore.MediaColumns._ID)
                        ?: continue
                    val displayName = text(
                        MediaStore.MediaColumns.DISPLAY_NAME,
                    ) ?: continue
                    val relativePath = text(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                    )?.trim('/') ?: continue
                    val size = long(MediaStore.MediaColumns.SIZE)
                        ?: 0L
                    if (size <= 0L) continue
                    val parts = relativePath.split('/')
                        .filter { it.isNotEmpty() }
                    // Music/cwMusic/[서버명/]{앨범 아티스트}/
                    // {앨범명}[/Disc n]
                    if (parts.size < 4 ||
                        !parts[0].equals(
                            Environment.DIRECTORY_MUSIC, true,
                        ) ||
                        parts[1] != "cwMusic"
                    ) {
                        continue
                    }
                    var rest = parts.drop(2)
                    var disc: Int? = null
                    val discMatch = Regex("(?i)disc\\s*(\\d+)")
                        .matchEntire(rest.last())
                    if (discMatch != null && rest.size > 2) {
                        disc = discMatch.groupValues[1]
                            .toIntOrNull()
                        rest = rest.dropLast(1)
                    }
                    val folderArtist: String?
                    val folderAlbum: String?
                    when {
                        rest.size == 2 -> {
                            folderArtist = rest[0]
                            folderAlbum = rest[1]
                        }
                        rest.size >= 3 -> {
                            // Spec layout with a server-name
                            // segment. Files of a different
                            // server register when that server
                            // is active, not under this one.
                            // Keep pre-rename MediaStore files discoverable for the built-in server.
                            val legacy = server.kind == kr.ai.cw.music.shared.model.ServerKind.CW_MUSIC &&
                                rest[0].equals("cw Music", ignoreCase = true)
                            if (!legacy && !rest[0].equals(sanitizePathPart(server.name), ignoreCase = true)) {
                                continue
                            }
                            folderArtist = rest[rest.size - 2]
                            folderAlbum = rest.last()
                        }
                        else -> continue
                    }
                    result += ScannedFile(
                        uri = ContentUris.withAppendedId(
                            collection, id,
                        ).toString(),
                        displayName = displayName,
                        relativePath = relativePath,
                        sizeBytes = size,
                        dateAddedMs = (long(
                            MediaStore.MediaColumns.DATE_ADDED,
                        ) ?: 0L) * 1000L,
                        folderArtist = folderArtist,
                        folderAlbum = folderAlbum,
                        folderDisc = disc,
                        mediaTitle = text(
                            MediaStore.Audio.AudioColumns.TITLE,
                        ),
                        mediaArtist = text(
                            MediaStore.Audio.AudioColumns.ARTIST,
                        ),
                        mediaAlbum = text(
                            MediaStore.Audio.AudioColumns.ALBUM,
                        ),
                        mediaAlbumArtist = if (hasAlbumArtist) {
                            text(
                                MediaStore.Audio.AudioColumns
                                    .ALBUM_ARTIST,
                            )
                        } else {
                            null
                        },
                        mediaTrack = long(
                            MediaStore.Audio.AudioColumns.TRACK,
                        )?.toInt()?.takeIf { it > 0 },
                        mediaDurationMs = long(
                            MediaStore.Audio.AudioColumns.DURATION,
                        )?.takeIf { it > 0L },
                    )
                }
            }
        } catch (e: Exception) {
            // No permission / provider error: own files may
            // still be found on a later scan; never crash.
            return result
        }
        return result
    }

    /**
     * Builds the track for one scanned file from MediaStore tag
     * values, falling back to the folder layout and the
     * `{트랙번호}. {제목}.{확장자}` file name, plus embedded
     * tags (genre/year/duration) when readable.
     */
    private fun parseScannedFile(file: ScannedFile): Track {
        val dot = file.displayName.lastIndexOf('.')
        val baseName = if (dot > 0) {
            file.displayName.substring(0, dot)
        } else {
            file.displayName
        }
        val suffix = if (dot > 0) {
            file.displayName.substring(dot + 1).lowercase()
        } else {
            null
        }
        val nameMatch = Regex("^(\\d+)\\.\\s+(.+)$")
            .matchEntire(baseName)
        val nameTrackNumber = nameMatch?.groupValues?.get(1)
            ?.toIntOrNull()
        val nameTitle = nameMatch?.groupValues?.get(2) ?: baseName
        // MediaStore TRACK is disc*1000 + track when both exist.
        val mediaTrackNumber = file.mediaTrack?.let { raw ->
            if (raw >= 1000) raw % 1000 else raw
        }?.takeIf { it > 0 }
        val mediaDisc = file.mediaTrack
            ?.takeIf { it >= 1000 }?.let { it / 1000 }
        var genre: String? = null
        var year: Int? = null
        var durationMs = file.mediaDurationMs
        var tagTitle: String? = null
        var tagArtist: String? = null
        var tagAlbum: String? = null
        try {
            val retriever =
                android.media.MediaMetadataRetriever()
            try {
                retriever.setDataSource(
                    appContext, Uri.parse(file.uri),
                )
                fun meta(key: Int): String? = retriever
                    .extractMetadata(key)
                    ?.takeIf { it.isNotBlank() }
                tagTitle = meta(
                    android.media.MediaMetadataRetriever
                        .METADATA_KEY_TITLE,
                )
                tagArtist = meta(
                    android.media.MediaMetadataRetriever
                        .METADATA_KEY_ARTIST,
                )
                tagAlbum = meta(
                    android.media.MediaMetadataRetriever
                        .METADATA_KEY_ALBUM,
                )
                genre = meta(
                    android.media.MediaMetadataRetriever
                        .METADATA_KEY_GENRE,
                )
                year = meta(
                    android.media.MediaMetadataRetriever
                        .METADATA_KEY_YEAR,
                )?.take(4)?.toIntOrNull()
                if (durationMs == null) {
                    durationMs = meta(
                        android.media.MediaMetadataRetriever
                            .METADATA_KEY_DURATION,
                    )?.toLongOrNull()?.takeIf { it > 0L }
                }
            } finally {
                retriever.release()
            }
        } catch (e: Exception) {
            // Tags unreadable: folder/file-name data still lists
            // and plays the file.
        }
        val artist = file.mediaArtist ?: tagArtist
            ?: file.folderArtist
        return Track(
            id = LOCAL_TRACK_PREFIX + MessageDigest
                .getInstance("SHA-256")
                .digest(
                    "${file.relativePath}/${file.displayName}"
                        .toByteArray(Charsets.UTF_8),
                )
                .joinToString("") { "%02x".format(it) }
                .take(24),
            title = file.mediaTitle ?: tagTitle ?: nameTitle,
            artist = artist,
            albumArtist = file.mediaAlbumArtist
                ?: file.folderArtist ?: artist,
            album = file.mediaAlbum ?: tagAlbum
                ?: file.folderAlbum,
            durationSeconds = durationMs?.let { it / 1000L },
            trackNumber = mediaTrackNumber ?: nameTrackNumber,
            discNumber = mediaDisc ?: file.folderDisc,
            suffix = suffix,
            genre = genre,
            year = year,
            sizeBytes = file.sizeBytes,
        )
    }

    private fun normalizeForMatch(raw: String?): String =
        (raw ?: "").lowercase()
            .filter { it.isLetterOrDigit() }

    /**
     * Matches a scanned file to a server track by title, then
     * artist/album/track-number agreement. Ambiguous matches
     * (same title, no agreeing field) stay local-only rather
     * than guessing a wrong server identity.
     */
    private fun matchKnownTrack(
        parsed: Track,
        file: ScannedFile,
        knownByTitle: Map<String, List<Track>>,
    ): Track? {
        val candidates = knownByTitle[
            normalizeForMatch(parsed.title)
        ].orEmpty()
        if (candidates.isEmpty()) return null
        fun agrees(candidate: Track): Int {
            var score = 0
            val artists = listOfNotNull(
                normalizeForMatch(parsed.artist)
                    .takeIf { it.isNotEmpty() },
                normalizeForMatch(parsed.albumArtist)
                    .takeIf { it.isNotEmpty() },
            )
            if (artists.isNotEmpty() &&
                (normalizeForMatch(candidate.artist) in artists ||
                    normalizeForMatch(candidate.albumArtist)
                    in artists)
            ) {
                score += 2
            }
            if (normalizeForMatch(parsed.album).isNotEmpty() &&
                normalizeForMatch(parsed.album) ==
                normalizeForMatch(candidate.album)
            ) {
                score += 2
            }
            if (parsed.trackNumber != null &&
                parsed.trackNumber == candidate.trackNumber
            ) {
                score += 1
            }
            if (candidate.sizeBytes != null &&
                candidate.sizeBytes == file.sizeBytes
            ) {
                score += 2
            }
            val parsedDuration = parsed.durationSeconds
            val candidateDuration = candidate.durationSeconds
            if (parsedDuration != null &&
                candidateDuration != null &&
                kotlin.math.abs(
                    parsedDuration - candidateDuration,
                ) <= 2L
            ) {
                score += 1
            }
            return score
        }
        val scored = candidates.map { it to agrees(it) }
            .sortedByDescending { it.second }
        val best = scored.first()
        if (best.second < 2) return null
        // A tie at the top is ambiguous unless it is the same
        // track listed twice.
        val tied = scored.filter { it.second == best.second }
            .map { it.first.id }.distinct()
        return if (tied.size == 1) best.first else null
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

    fun downloadsFor(server: MusicServer): List<DownloadedTrack> {
        val id = serverKey(server)
        return downloads.filter { it.serverKey == id }
    }

    private fun openEntry(entry: DownloadedTrack): java.io.InputStream =
        entry.mediaStoreUri?.let { uri ->
            appContext.contentResolver.openInputStream(Uri.parse(uri))
                ?: throw java.io.IOException("파일을 열 수 없습니다.")
        } ?: fileFor(entry).inputStream()

    private fun checksum(stream: java.io.InputStream) =
        stream.use { digest(it) }.joinToString("") { "%02x".format(it) }

    private val auditMutex = Mutex()

    suspend fun auditDownloads(
        server: MusicServer, mayRepair: Boolean, downloadUrl: (Track) -> String,
    ) = auditMutex.withLock {
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val verified = mutableMapOf<DownloadedTrack, DownloadedTrack>()
            val missing = mutableSetOf<DownloadedTrack>()
            val broken = mutableListOf<DownloadedTrack>()
            for (entry in downloadsFor(server)) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (jobs.containsKey("${entry.serverKey}:${entry.track.id}")) continue
                val uri = entry.mediaStoreUri
                try {
                    val length = if (uri == null) {
                        val file = fileFor(entry)
                        if (!file.exists()) {
                            missing.add(entry)
                            continue
                        }
                        file.length()
                    } else {
                        val source = Uri.parse(uri)
                        if (source.authority == android.provider.MediaStore.AUTHORITY) {
                            val present = appContext.contentResolver.query(source,
                                arrayOf(android.provider.MediaStore.MediaColumns._ID), null, null, null)
                                ?.use { it.moveToFirst() }
                            val permission = if (android.os.Build.VERSION.SDK_INT >= 33)
                                "android.permission.READ_MEDIA_AUDIO" else "android.permission.READ_EXTERNAL_STORAGE"
                            if (present == false && appContext.checkSelfPermission(permission) ==
                                android.content.pm.PackageManager.PERMISSION_GRANTED &&
                                android.os.Environment.getExternalStorageState() ==
                                android.os.Environment.MEDIA_MOUNTED) {
                                missing.add(entry)
                                continue
                            }
                        }
                        appContext.contentResolver.openAssetFileDescriptor(source, "r")?.use { it.length }
                            ?: continue
                    }
                    val wrongLength = length >= 0 && entry.sizeBytes > 0 && entry.sizeBytes != length
                    if (!wrongLength && entry.sha256 != null && now - entry.checkedAtMs in 0L until 86_400_000L) continue
                    val actual = checksum(openEntry(entry))
                    if (wrongLength || (entry.sha256 != null && actual != entry.sha256)) {
                        if (!isLocalOnlyTrack(entry.track.id)) broken.add(entry)
                    } else if (length != 0L) {
                        verified[entry] = entry.copy(sha256 = actual, checkedAtMs = now)
                    }
                } catch (_: java.io.IOException) {
                    // Revoked/unmounted provider or a transient read error is not corruption.
                } catch (_: SecurityException) {
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: RuntimeException) {
                    // Some document providers signal disconnection with an unchecked exception.
                }
            }
            withContext(Dispatchers.Main) {
                if (verified.isNotEmpty() || missing.isNotEmpty()) {
                    downloads = downloads.filterNot { it in missing }.map { verified[it] ?: it }
                    saveIndex()
                }
                if (mayRepair && !SettingsStore(appContext).offlineMode) {
                    for (entry in broken) {
                        val id = key(server, entry.track.id)
                        if (entry !in downloads || jobs.containsKey(id)) continue
                        jobs[id] = Job(server, entry.track, downloadUrl, false, entry)
                        setState(id, DownloadState.Queued(entry.track))
                        launchJob(id)
                    }
                }
            }
        }
    }

    /** Total bytes of completed downloads for one server. */
    fun totalBytes(server: MusicServer): Long =
        downloadsFor(server).sumOf { it.sizeBytes }

    /** Free space on the app-private volume, for display (4.2). */
    fun freeSpaceBytes(): Long = try {
        appContext.filesDir.usableSpace
    } catch (e: Exception) {
        -1L
    }

    /** Local file/content URI for playback, or null if not downloaded. */
    fun localUri(server: MusicServer, trackId: String): String? {
        val entry = downloads.firstOrNull {
            it.serverKey == serverKey(server) && it.track.id == trackId
        } ?: return null
        entry.mediaStoreUri?.let { uri ->
            // Detached SD / revoked permission: not playable now,
            // but the registration is kept (spec 4.1).
            return if (entryExists(entry)) uri else null
        }
        val file = fileFor(entry)
        return if (file.isFile && file.length() > 0L) {
            Uri.fromFile(file).toString()
        } else {
            null
        }
    }

    /** Local URI of a completed entry, for embedded lyrics etc. */
    fun localUriOf(entry: DownloadedTrack): String? {
        entry.mediaStoreUri?.let { return it }
        val file = fileFor(entry)
        return if (file.isFile) Uri.fromFile(file).toString() else null
    }

    fun entryFor(server: MusicServer, trackId: String): DownloadedTrack? =
        downloads.firstOrNull {
            it.serverKey == serverKey(server) && it.track.id == trackId
        }

    /**
     * Queues manual downloads. Already-downloaded or in-flight
     * tracks are skipped (dedupe). [downloadUrl] builds the
     * token-bearing original-file URL per track; it is used for
     * requests only, never logged or persisted. [allowOnce]
     * bypasses the network policy for this batch only (spec 4.2
     * "이번만 허용").
     */
    fun enqueue(
        server: MusicServer,
        tracks: List<Track>,
        allowOnce: Boolean = false,
        downloadUrl: (Track) -> String,
    ) {
        val serverKey = serverKey(server)
        tracks.forEach { track ->
            val key = "$serverKey:${track.id}"
            if (isDownloaded(server, track.id) ||
                key in activeKeys
            ) {
                return@forEach
            }
            val existing = jobs[key]
            if (existing != null && states[key] is DownloadState.Paused) {
                // Re-requesting a paused track resumes it.
                resume(server, track.id)
                return@forEach
            }
            jobs[key] = Job(server, track, downloadUrl, allowOnce)
            pausedKeys.remove(key)
            cancelledKeys.remove(key)
            setState(key, DownloadState.Queued(track))
            savePending()
            launchJob(key)
        }
    }

    private fun launchJob(key: String) {
        if (!activeKeys.add(key)) return
        scope.launch {
            try {
                runJob(key)
            } finally {
                withContext(Dispatchers.Main) { activeKeys.remove(key) }
            }
        }
    }

    private suspend fun runJob(key: String) {
        val job = jobs[key] ?: return
        var interruptions = 0
        val settings = SettingsStore(appContext)
        while (true) {
            if (job.repair != null && (job.repair !in downloads || settings.offlineMode)) {
                finishCancelled(key)
                return
            }
            if (key in cancelledKeys) {
                finishCancelled(key)
                return
            }
            if (key in pausedKeys) {
                setStateMain(
                    key,
                    pausedState(job, partialFile(job)),
                )
                return
            }
            if (!NetworkPolicy.downloadAllowed(
                    appContext, settings, job.allowOnce,
                )
            ) {
                setStateMain(key, DownloadState.WaitingNetwork(job.track))
                delay(2_000L)
                continue
            }
            if (!acquireGate(settings)) {
                setStateMain(key, DownloadState.Queued(job.track))
                delay(500L)
                continue
            }
            try {
                downloadOne(job, key)
                jobs.remove(key)
                savePending()
                updateDownloadNotification()
                return
            } catch (e: PausedException) {
                setStateMain(key, pausedState(job, partialFile(job)))
                return
            } catch (e: CancelledException) {
                finishCancelled(key)
                return
            } catch (e: NetworkLostException) {
                // Wi-Fi dropped mid-transfer (spec 4.2): wait for an
                // allowed network, then resume from the partial.
                setStateMain(key, DownloadState.WaitingNetwork(job.track))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                setStateMain(
                    key,
                    DownloadState.Failed(
                        job.track,
                        e.message ?: "다운로드에 실패했습니다.",
                    ),
                )
                savePending()
                updateDownloadNotification()
                return
            } finally {
                releaseGate()
            }
            // Only interrupted transfers reach this point. Other jobs may use the slot.
            var remaining = networkRetryWait(interruptions++)
            while (remaining > 0 && key !in pausedKeys && key !in cancelledKeys) {
                delay(250L)
                remaining -= 250L
            }
        }
    }

    private suspend fun acquireGate(settings: SettingsStore): Boolean {
        gateMutex.withLock {
            val limit = settings.concurrentDownloads
            if (runningTransfers >= limit) return false
            runningTransfers++
            return true
        }
    }

    private suspend fun releaseGate() {
        gateMutex.withLock {
            runningTransfers = (runningTransfers - 1).coerceAtLeast(0)
        }
    }

    private fun pausedState(job: Job, partial: File): DownloadState.Paused {
        val downloaded = if (partial.isFile) partial.length() else 0L
        val total = job.track.sizeBytes ?: -1L
        return DownloadState.Paused(
            track = job.track,
            fraction = if (total > 0L) {
                (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
            } else {
                null
            },
            downloadedBytes = downloaded,
            totalBytes = total,
        )
    }

    private fun finishCancelled(key: String) {
        val job = jobs.remove(key)
        cancelledKeys.remove(key)
        pausedKeys.remove(key)
        if (job != null) {
            try {
                partialFile(job).delete()
            } catch (e: Exception) {
                // Partial cleanup is best effort.
            }
        }
        savePending()
        scope.launch(Dispatchers.Main) {
            states = states - key
            updateDownloadNotification()
        }
    }

    private fun pendingFile(): File =
        File(appContext.filesDir, "downloads/pending.json")

    /**
     * Persists unfinished jobs (server key + track only, never
     * the token-bearing URL) so they can be restored after
     * process death/reboot (spec 4.2). Partial files resume via
     * Range when the job runs again.
     */
    @Synchronized private fun savePending() {
        val snapshot = jobs.values.filter { it.repair == null }.map { job ->
            serverKey(job.server) to job.track
        }
        scope.launch(writer) {
            try {
                val array = JSONArray()
                snapshot.forEach { (serverKey, track) ->
                    array.put(
                        JSONObject()
                            .put("serverKey", serverKey)
                            .put("id", track.id)
                            .put("title", track.title)
                            .put("artist", track.artist ?: JSONObject.NULL)
                            .put(
                                "albumArtist",
                                track.albumArtist ?: JSONObject.NULL,
                            )
                            .put("album", track.album ?: JSONObject.NULL)
                            .put(
                                "albumId",
                                track.albumId ?: JSONObject.NULL,
                            )
                            .put(
                                "durationSeconds",
                                track.durationSeconds ?: JSONObject.NULL,
                            )
                            .put(
                                "trackNumber",
                                track.trackNumber ?: JSONObject.NULL,
                            )
                            .put(
                                "discNumber",
                                track.discNumber ?: JSONObject.NULL,
                            )
                            .put("suffix", track.suffix ?: JSONObject.NULL)
                            .put(
                                "coverArtId",
                                track.coverArtId ?: JSONObject.NULL,
                            )
                            .put(
                                "sizeBytes",
                                track.sizeBytes ?: JSONObject.NULL,
                            ),
                    )
                }
                writeSnapshot(pendingFile(), array)
            } catch (e: Exception) {
                // Restore is best effort; partial files remain.
            }
        }
    }

    /**
     * Restores unfinished downloads for [server] after relaunch
     * (spec 4.2), respecting the current network policy.
     * [downloadUrl] rebuilds fresh token URLs; nothing token-like
     * was persisted.
     */
    fun restorePending(
        server: MusicServer,
        downloadUrl: (Track) -> String,
    ) {
        val file = pendingFile()
        if (!file.isFile) return
        val tracks = try {
            val array = JSONArray(file.readText())
            (0 until array.length()).mapNotNull { index ->
                val obj = array.optJSONObject(index)
                    ?: return@mapNotNull null
                if (obj.optString("serverKey") != serverKey(server)) {
                    return@mapNotNull null
                }
                fun optString(key: String): String? =
                    if (obj.isNull(key)) {
                        null
                    } else {
                        obj.optString(key).ifEmpty { null }
                    }
                Track(
                    id = obj.optString("id"),
                    title = obj.optString("title"),
                    artist = optString("artist"),
                    albumArtist = optString("albumArtist"),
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
                    discNumber = if (obj.isNull("discNumber")) {
                        null
                    } else {
                        obj.optInt("discNumber")
                    },
                    suffix = optString("suffix"),
                    coverArtId = optString("coverArtId"),
                    sizeBytes = if (obj.isNull("sizeBytes")) {
                        null
                    } else {
                        obj.optLong("sizeBytes")
                    },
                )
            }.filter { it.id.isNotEmpty() }
        } catch (e: Exception) {
            emptyList()
        }
        if (tracks.isNotEmpty()) {
            enqueue(server, tracks, downloadUrl = downloadUrl)
        }
    }

    /**
     * Ongoing download notification (spec 4.2 background
     * transfer): shown while any transfer is queued/running/
     * waiting, removed when none remain. Uses the platform
     * Notification API; if the user denied notifications this
     * silently does nothing.
     */
    private fun updateDownloadNotification() {
        try {
            val manager = appContext.getSystemService(
                Context.NOTIFICATION_SERVICE,
            ) as? android.app.NotificationManager ?: return
            val active = states.values.count {
                it is DownloadState.Downloading ||
                    it is DownloadState.Queued ||
                    it is DownloadState.WaitingNetwork
            }
            if (active == 0) {
                manager.cancel(DOWNLOAD_NOTIFICATION_ID)
                return
            }
            val channelId = "cw_music_downloads"
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(
                    android.app.NotificationChannel(
                        channelId,
                        "cwMusic Player",
                        android.app.NotificationManager
                            .IMPORTANCE_LOW,
                    ),
                )
            }
            val downloading = states.values
                .filterIsInstance<DownloadState.Downloading>()
                .firstOrNull()
            val notification = android.app.Notification.Builder(
                appContext, channelId,
            )
                .setSmallIcon(
                    android.R.drawable.stat_sys_download,
                )
                .setContentTitle(
                    downloading?.track?.title ?: "cwMusic Player",
                )
                .setContentText(
                    downloading?.fraction?.let {
                        "${(it * 100).toInt()}%"
                    } ?: "",
                )
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .apply {
                    downloading?.fraction?.let { fraction ->
                        setProgress(
                            100, (fraction * 100).toInt(), false,
                        )
                    }
                }
                .build()
            manager.notify(DOWNLOAD_NOTIFICATION_ID, notification)
        } catch (e: Exception) {
            // Notifications are best effort.
        }
    }

    /** Pauses one transfer; the partial file is kept (spec 4.2). */
    fun pause(server: MusicServer, trackId: String) {
        val key = key(server, trackId)
        if (key !in jobs) return
        pausedKeys += key
        if (key !in activeKeys) {
            jobs[key]?.let { job ->
                setState(key, pausedState(job, partialFile(job)))
            }
        }
    }

    fun pauseAll(server: MusicServer) {
        val prefix = serverKey(server) + ":"
        jobs.keys.filter { it.startsWith(prefix) }.forEach { key ->
            pausedKeys += key
        }
    }

    /** Resumes a paused/failed transfer from its partial file. */
    fun resume(server: MusicServer, trackId: String) {
        val key = key(server, trackId)
        val job = jobs[key] ?: return
        pausedKeys.remove(key)
        cancelledKeys.remove(key)
        setState(key, DownloadState.Queued(job.track))
        launchJob(key)
    }

    fun resumeAll(server: MusicServer) {
        val prefix = serverKey(server) + ":"
        jobs.keys.filter { it.startsWith(prefix) }.forEach { key ->
            pausedKeys.remove(key)
            jobs[key]?.let { job ->
                setState(key, DownloadState.Queued(job.track))
            }
            launchJob(key)
        }
    }

    /** Retries a failed transfer (same as resume). */
    fun retry(server: MusicServer, trackId: String) =
        resume(server, trackId)

    /** Cancels one transfer and deletes its partial file. */
    fun cancel(server: MusicServer, trackId: String) {
        val key = key(server, trackId)
        if (key !in jobs) {
            states = states - key
            return
        }
        cancelledKeys += key
        pausedKeys.remove(key)
        if (key !in activeKeys) {
            finishCancelled(key)
        }
    }

    private fun partialFile(job: Job): File {
        val suffix = suffixOf(job.track)
        val safeId = job.track.id.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val dir = File(appContext.cacheDir, "downloads-partial")
        val marker = if (job.repair == null) "" else "-repair"
        return File(dir, "${serverKey(job.server)}-$safeId$marker.$suffix.part")
    }

    private fun suffixOf(track: Track): String =
        track.suffix?.lowercase()?.filter { it.isLetterOrDigit() }
            ?.takeIf { it.isNotEmpty() } ?: "bin"

    private suspend fun downloadOne(job: Job, key: String) {
        val server = job.server
        val track = job.track
        val serverKey = serverKey(server)
        val suffix = suffixOf(track)
        val partial = partialFile(job)
        partial.parentFile?.mkdirs()
        var publishedUri: Uri? = null
        try {
            setStateMain(
                key,
                DownloadState.Downloading(
                    track,
                    fraction = null,
                    downloadedBytes = if (partial.isFile) {
                        partial.length()
                    } else {
                        0L
                    },
                    totalBytes = track.sizeBytes ?: -1L,
                ),
            )
            val alreadyHave = if (partial.isFile) partial.length() else 0L
            val connection = URL(job.downloadUrl(track))
                .openConnection() as HttpURLConnection
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            if (alreadyHave > 0L) {
                connection.setRequestProperty(
                    "Range", "bytes=$alreadyHave-",
                )
            }
            var copied = 0L
            var total = -1L
            try {
                val code = connection.responseCode
                val append = alreadyHave > 0L && code == 206
                val mime = connection.contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
                if (mime.startsWith("text/") || mime == "application/json" ||
                    mime == "application/xml" || mime.endsWith("+json") || mime.endsWith("+xml")
                ) {
                    throw IllegalStateException("음원 대신 서버 오류 응답을 받았습니다.")
                }
                if (code != 200 && code != 206) {
                    throw IllegalStateException(
                        "서버가 다운로드를 거부했습니다. ($code)",
                    )
                }
                val remaining = connection.contentLengthLong
                val rangeTotal = if (code == 206) {
                    val range = Regex("""bytes (\d+)-(\d+)/(\d+)""", RegexOption.IGNORE_CASE)
                        .matchEntire(connection.getHeaderField("Content-Range").orEmpty().trim())
                    val start = range?.groupValues?.get(1)?.toLongOrNull()
                    val end = range?.groupValues?.get(2)?.toLongOrNull()
                    val length = range?.groupValues?.get(3)?.toLongOrNull()
                    if (start != alreadyHave || end == null || length == null ||
                        end < alreadyHave || end >= length ||
                        (remaining >= 0 && remaining != end - alreadyHave + 1)
                    ) {
                        throw IllegalStateException("이어받기 응답 범위가 일치하지 않습니다.")
                    }
                    length
                } else null
                total = rangeTotal ?: when {
                    append && remaining > 0L -> alreadyHave + remaining
                    remaining > 0L -> remaining
                    else -> track.sizeBytes ?: -1L
                }
                // Free-space guard (spec 4.1/7.12): do not start a
                // transfer that cannot fit in the partial volume.
                val needed = if (total > 0L) {
                    total - if (append) alreadyHave else 0L
                } else {
                    0L
                }
                if (needed > 0L &&
                    partial.parentFile?.usableSpace?.let {
                        it in 1 until needed
                    } == true
                ) {
                    throw IllegalStateException(
                        "저장 공간이 부족합니다.",
                    )
                }
                copied = if (append) alreadyHave else 0L
                var lastReportedAt = 0L
                var lastReportedBytes = copied
                val startedAt = System.currentTimeMillis()
                connection.inputStream.use { input ->
                    java.io.FileOutputStream(partial, append).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            if (key in cancelledKeys) {
                                throw CancelledException()
                            }
                            if (key in pausedKeys) {
                                throw PausedException()
                            }
                            val read = try {
                                input.read(buffer)
                            } catch (e: java.io.IOException) {
                                if (!NetworkPolicy.downloadAllowed(
                                        appContext,
                                        SettingsStore(appContext),
                                        job.allowOnce,
                                    )
                                ) {
                                    throw NetworkLostException()
                                }
                                throw e
                            }
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            copied += read
                            val now = System.currentTimeMillis()
                            if (now - lastReportedAt >= 500L) {
                                val elapsedSec =
                                    (now - startedAt).coerceAtLeast(1L) /
                                        1000.0
                                val speed = (
                                    (copied - if (append) {
                                        alreadyHave
                                    } else {
                                        0L
                                    }) / elapsedSec
                                    ).toLong()
                                lastReportedAt = now
                                lastReportedBytes = copied
                                setStateMain(
                                    key,
                                    DownloadState.Downloading(
                                        track = track,
                                        fraction = if (total > 0L) {
                                            (copied.toFloat() /
                                                total.toFloat())
                                                .coerceIn(0f, 1f)
                                        } else {
                                            null
                                        },
                                        downloadedBytes = copied,
                                        totalBytes = total,
                                        speedBytesPerSec = speed,
                                    ),
                                )
                            }
                        }
                    }
                }
                if (copied == 0L) {
                    throw IllegalStateException("빈 파일을 받았습니다.")
                }
                if (total > 0L && copied > total && (remaining > 0L || code == 206)) {
                    throw IllegalStateException("다운로드 파일 크기가 올바르지 않습니다.")
                }
                if (total > 0L && copied < total) {
                    // Short read: keep the partial for resume.
                    throw NetworkLostException()
                }
            } finally {
                connection.disconnect()
            }
            val settings = SettingsStore(appContext)
            val hash = checksum(partial.inputStream())
            val original = job.repair
            if (original != null) {
                if (!validRepair(original.sizeBytes, original.sha256, copied, hash)) {
                    partial.delete()
                    throw java.io.IOException("재다운로드한 음원이 원본과 일치하지 않습니다.")
                }
                if (original !in downloads || settings.offlineMode || key in cancelledKeys) throw CancelledException()
            }
            val entry = publish(
                source = partial,
                server = server,
                serverKey = serverKey,
                track = track,
                suffix = suffix,
                sizeBytes = copied,
                location = settings.downloadLocation,
                safTreeUri = settings.downloadSafTreeUri,
            ).copy(sha256 = hash, checkedAtMs = System.currentTimeMillis())
            publishedUri = entry.mediaStoreUri?.let { Uri.parse(it) }
            if (original != null) {
                val verified = try { checksum(openEntry(entry)) == hash } catch (_: Exception) { false }
                if (!verified || original !in downloads || key in cancelledKeys) {
                    publishedUri = null
                    deleteEntryFile(entry)
                    throw java.io.IOException("복구 파일을 확인하지 못했습니다.")
                }
            }
            withContext(Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
                if (original != null && original !in downloads) throw CancelledException()
                downloads = (downloads.filterNot {
                    it.serverKey == serverKey && it.track.id == track.id
                } + entry).sortedByDescending { it.downloadedAtMs }
                publishedUri = null
                if (!saveIndex().await()) {
                    downloads = if (original != null) downloads.map { if (it == entry) original else it }
                        else downloads - entry
                    throw java.io.IOException("다운로드 목록 저장에 실패했습니다.")
                }
                states = states - key
            }
            partial.delete()
            // Never remove an external file that may have been edited by the user.
            if (original != null && original.mediaStoreUri == null && entry in downloads) {
                deleteEntryFile(original)
            }
        } catch (e: PausedException) {
            throw e
        } catch (e: CancelledException) {
            throw e
        } catch (e: NetworkLostException) {
            throw e
        } catch (e: Exception) {
            // Keep the partial file so retry can Range-resume;
            // only an unpublished publish target is rolled back.
            publishedUri?.let { uri ->
                try {
                    appContext.contentResolver.delete(uri, null, null)
                } catch (ignored: Exception) {
                    // Best effort cleanup.
                }
            }
            throw e
        }
    }

    /**
     * Publishes a completed partial file to [location] and returns
     * its registration. The caller deletes the partial afterwards.
     */
    private fun publish(
        source: File,
        server: MusicServer,
        serverKey: String,
        track: Track,
        suffix: String,
        sizeBytes: Long,
        location: DownloadLocation,
        safTreeUri: String?,
    ): DownloadedTrack {
        return when (location) {
            DownloadLocation.SHARED_MUSIC -> {
                val relativePath = sharedRelativePath(server, track)
                val displayName = sharedDisplayName(track, suffix)
                val uri = publishToMediaStore(
                    source, displayName, relativePath, suffix,
                )
                DownloadedTrack(
                    serverKey = serverKey,
                    track = track,
                    fileName = displayName,
                    sizeBytes = sizeBytes,
                    downloadedAtMs = System.currentTimeMillis(),
                    mediaStoreUri = uri.toString(),
                    relativePath = relativePath,
                    serverName = server.name,
                )
            }
            DownloadLocation.CUSTOM_SAF -> {
                val tree = safTreeUri?.takeIf { it.isNotEmpty() }
                    ?: throw IllegalStateException(
                        "사용자 지정 저장 폴더가 선택되지 않았습니다.",
                    )
                val relativeParts = listOf(
                    "cwMusic",
                    sanitizePathPart(server.name),
                    sanitizePathPart(
                        track.albumArtist ?: track.artist
                            ?: "알 수 없는 아티스트",
                    ),
                    sanitizePathPart(track.album ?: "알 수 없는 앨범"),
                ) + discParts(track)
                val displayName = sharedDisplayName(track, suffix)
                val uri = publishToSaf(
                    source, tree, relativeParts, displayName, suffix,
                )
                DownloadedTrack(
                    serverKey = serverKey,
                    track = track,
                    fileName = displayName,
                    sizeBytes = sizeBytes,
                    downloadedAtMs = System.currentTimeMillis(),
                    mediaStoreUri = uri.toString(),
                    relativePath = relativeParts.joinToString("/"),
                    serverName = server.name,
                )
            }
            DownloadLocation.APP_PRIVATE -> {
                val dir = File(appContext.filesDir, "downloads/$serverKey")
                dir.mkdirs()
                val safeId = track.id
                    .replace(Regex("[^A-Za-z0-9._-]"), "_")
                val target = File(dir, "$safeId.$suffix").let { preferred ->
                    if (!preferred.exists()) preferred
                    else File(dir, "$safeId-${java.util.UUID.randomUUID()}.$suffix")
                }
                val staging = File.createTempFile("copy-", ".tmp", dir)
                try {
                    source.inputStream().use { input ->
                        staging.outputStream().use { output ->
                            check(input.copyTo(output) == sizeBytes)
                            output.fd.sync()
                        }
                    }
                    check(staging.renameTo(target))
                } finally {
                    staging.delete()
                }
                DownloadedTrack(
                    serverKey = serverKey,
                    track = track,
                    fileName = target.name,
                    sizeBytes = target.length(),
                    downloadedAtMs = System.currentTimeMillis(),
                    serverName = server.name,
                )
            }
        }
    }

    private fun discParts(track: Track): List<String> {
        val disc = track.discNumber
        return if (disc != null && disc > 1) listOf("Disc $disc")
        else emptyList()
    }

    /**
     * Shared path (spec 4.1):
     * Music/cwMusic/{서버명}/{앨범 아티스트}/{앨범명}, album
     * artist falling back to track artist. For the cwMusic
     * server this reads Music/cwMusic/cwMusic/... — app
     * folder plus server-name folder, as specified, not a
     * duplication. Server-less files written by one build
     * are still recognised by [scanSharedDownloads].
     * Multi-disc subfolder only when a later disc is known.
     */
    private fun sharedRelativePath(
        server: MusicServer,
        track: Track,
    ): String {
        val parts = mutableListOf(
            Environment.DIRECTORY_MUSIC,
            "cwMusic",
            sanitizePathPart(server.name),
            sanitizePathPart(track.albumArtist ?: track.artist ?: "알 수 없는 아티스트"),
            sanitizePathPart(track.album ?: "알 수 없는 앨범"),
        )
        parts += discParts(track)
        return parts.joinToString("/")
    }

    /** Spec 4.1 file name: {트랙번호}. {곡제목}.{확장자}. */
    private fun sharedDisplayName(track: Track, suffix: String): String {
        val title = sanitizePathPart(track.title)
        val number = track.trackNumber
        return if (number != null && number > 0) {
            "$number. $title.$suffix"
        } else {
            "$title.$suffix"
        }
    }

    /** Strips path separators and other unsafe characters (spec 4.1). */
    private fun sanitizePathPart(raw: String): String {
        val cleaned = raw
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .trim()
            .trim('.')
            .take(120)
            .trim()
        return cleaned.ifEmpty { "알 수 없음" }
    }

    private fun mimeTypeFor(suffix: String): String = when (suffix) {
        "flac" -> "audio/flac"
        "mp3" -> "audio/mpeg"
        "m4a", "aac" -> "audio/mp4"
        "ogg", "opus" -> "audio/ogg"
        "wav" -> "audio/wav"
        "aif", "aiff" -> "audio/aiff"
        "wma" -> "audio/x-ms-wma"
        else -> "audio/*"
    }

    /**
     * Publishes into the shared music folder. IS_PENDING keeps
     * other apps from seeing a half-written file; a same-name
     * collision is auto-renamed by MediaStore.
     */
    private fun publishToMediaStore(
        source: File,
        displayName: String,
        relativePath: String,
        suffix: String,
    ): Uri {
        val resolver = appContext.contentResolver
        val collection = MediaStore.Audio.Media
            .getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeTypeFor(suffix))
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values)
            ?: throw IllegalStateException("공유 폴더에 파일을 만들지 못했습니다.")
        try {
            val output = resolver.openOutputStream(uri)
                ?: throw IllegalStateException("공유 폴더 파일을 열지 못했습니다.")
            output.use { out ->
                source.inputStream().use { input -> input.copyTo(out) }
            }
            val done = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(uri, done, null, null)
        } catch (e: Exception) {
            try {
                resolver.delete(uri, null, null)
            } catch (ignored: Exception) {
                // Best effort: pending row stays hidden.
            }
            throw e
        }
        return uri
    }

    /**
     * Publishes into a SAF tree (user folder / SD card, spec 4.1),
     * creating the cwMusic/{서버명}/{아티스트}/{앨범} subfolders.
     * Same-name collisions get a " (2)" suffix instead of
     * overwriting an unrelated file.
     */
    private fun publishToSaf(
        source: File,
        treeUriString: String,
        relativeParts: List<String>,
        displayName: String,
        suffix: String,
    ): Uri {
        val resolver = appContext.contentResolver
        val treeUri = Uri.parse(treeUriString)
        var parentDocId = android.provider.DocumentsContract
            .getTreeDocumentId(treeUri)
        for (part in relativeParts) {
            parentDocId = findOrCreateSafFolder(
                treeUri, parentDocId, part,
            )
        }
        val parentUri = android.provider.DocumentsContract
            .buildDocumentUriUsingTree(treeUri, parentDocId)
        val uniqueName = uniqueSafName(treeUri, parentDocId, displayName)
        val documentUri = android.provider.DocumentsContract
            .createDocument(
                resolver, parentUri, mimeTypeFor(suffix), uniqueName,
            ) ?: throw IllegalStateException(
                "선택한 폴더에 파일을 만들지 못했습니다.",
            )
        try {
            val output = resolver.openOutputStream(documentUri)
                ?: throw IllegalStateException("선택한 폴더 파일을 열지 못했습니다.")
            output.use { out ->
                source.inputStream().use { input -> input.copyTo(out) }
            }
        } catch (e: Exception) {
            try {
                android.provider.DocumentsContract
                    .deleteDocument(resolver, documentUri)
            } catch (ignored: Exception) {
                // Best effort cleanup.
            }
            throw e
        }
        return documentUri
    }

    private fun safChildren(
        treeUri: Uri,
        parentDocId: String,
    ): List<Pair<String, String>> {
        val childrenUri = android.provider.DocumentsContract
            .buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val result = mutableListOf<Pair<String, String>>()
        appContext.contentResolver.query(
            childrenUri,
            arrayOf(
                android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            ),
            null, null, null,
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0) ?: continue
                val name = cursor.getString(1) ?: continue
                result += id to name
            }
        }
        return result
    }

    private fun findOrCreateSafFolder(
        treeUri: Uri,
        parentDocId: String,
        name: String,
    ): String {
        safChildren(treeUri, parentDocId)
            .firstOrNull { it.second == name }
            ?.let { return it.first }
        val parentUri = android.provider.DocumentsContract
            .buildDocumentUriUsingTree(treeUri, parentDocId)
        val created = android.provider.DocumentsContract.createDocument(
            appContext.contentResolver,
            parentUri,
            android.provider.DocumentsContract.Document.MIME_TYPE_DIR,
            name,
        ) ?: throw IllegalStateException("선택한 폴더에 하위 폴더를 만들지 못했습니다.")
        return android.provider.DocumentsContract
            .getDocumentId(created)
    }

    private fun uniqueSafName(
        treeUri: Uri,
        parentDocId: String,
        displayName: String,
    ): String {
        val existing = safChildren(treeUri, parentDocId)
            .map { it.second }.toSet()
        if (displayName !in existing) return displayName
        val dot = displayName.lastIndexOf('.')
        val base = if (dot > 0) displayName.substring(0, dot)
        else displayName
        val ext = if (dot > 0) displayName.substring(dot) else ""
        var counter = 2
        while ("$base ($counter)$ext" in existing) counter++
        return "$base ($counter)$ext"
    }

    /**
     * Moves every completed download of [server] to [target]
     * (spec 4.1 location change). Each file is copied, size
     * verified, registered at the new location, and only then is
     * the source deleted; a failure keeps the original. Returns
     * (moved, failed) counts. Runs on IO; call from a coroutine.
     */
    suspend fun moveDownloads(
        server: MusicServer,
        target: DownloadLocation,
        safTreeUri: String?,
    ): Pair<Int, Int> = moveMutex.withLock {
        moveFiles(server, target, safTreeUri)
    }

    private suspend fun moveFiles(
        server: MusicServer,
        target: DownloadLocation,
        safTreeUri: String?,
    ): Pair<Int, Int> = withContext(Dispatchers.IO) {
        var moved = 0
        var failed = 0
        val entries = downloadsFor(server).filterNot { entry ->
            val uri = entry.mediaStoreUri?.let { Uri.parse(it) }
            when (target) {
                DownloadLocation.APP_PRIVATE -> uri == null
                DownloadLocation.SHARED_MUSIC -> uri?.authority == android.provider.MediaStore.AUTHORITY
                DownloadLocation.CUSTOM_SAF -> uri != null && safTreeUri != null &&
                    runCatching {
                        val tree = Uri.parse(safTreeUri)
                        uri.authority == tree.authority &&
                            android.provider.DocumentsContract.getTreeDocumentId(uri) ==
                            android.provider.DocumentsContract.getTreeDocumentId(tree)
                    }.getOrDefault(false)
            }
        }
        if (entries.isEmpty()) return@withContext 0 to 0
        // Free-space precheck for known volumes (spec 4.1).
        val totalBytes = entries.sumOf { it.sizeBytes }
        val free = when (target) {
            DownloadLocation.APP_PRIVATE -> appContext.filesDir.usableSpace
            DownloadLocation.SHARED_MUSIC ->
                Environment.getExternalStorageDirectory().usableSpace
            DownloadLocation.CUSTOM_SAF -> -1L
        }
        if (free >= 0L && free < totalBytes) {
            return@withContext 0 to entries.size
        }
        for (entry in entries) {
            var unregistered: DownloadedTrack? = null
            val temp = try {
                File.createTempFile("move-", ".tmp", appContext.cacheDir)
            } catch (e: java.io.IOException) {
                failed++
                continue
            }
            try {
                temp.parentFile?.mkdirs()
                copyEntryTo(entry, temp)
                if (temp.length() != entry.sizeBytes &&
                    entry.sizeBytes > 0L
                ) {
                    throw IllegalStateException("이동 중 파일 크기가 달라졌습니다.")
                }
                val suffix = suffixOf(entry.track)
                val newEntry = publish(
                    source = temp,
                    server = server,
                    serverKey = entry.serverKey,
                    track = entry.track,
                    suffix = suffix,
                    sizeBytes = temp.length(),
                    location = target,
                    safTreeUri = safTreeUri,
                ).copy(downloadedAtMs = entry.downloadedAtMs, sha256 = entry.sha256, checkedAtMs = entry.checkedAtMs)
                unregistered = newEntry
                // Verify the destination itself before committing the new index.
                val input = newEntry.mediaStoreUri?.let {
                    requireNotNull(appContext.contentResolver.openInputStream(Uri.parse(it)))
                } ?: fileFor(newEntry).inputStream()
                val destinationHash = input.use { digest(it) }
                check(destinationHash.contentEquals(temp.inputStream().use { digest(it) }))
                val committed = withContext(Dispatchers.Main) {
                    check(entry in downloads)
                    unregistered = null
                    downloads = downloads.map { if (it == entry) newEntry else it }
                    val saved = saveIndex().await()
                    if (!saved) {
                        downloads = downloads.map { if (it == newEntry) entry else it }
                        saveIndex()
                    }
                    saved && newEntry in downloads
                }
                if (committed && deleteEntryFile(entry)) moved++ else failed++
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                failed++
            } finally {
                unregistered?.let { deleteEntryFile(it) }
                temp.delete()
            }
        }
        moved to failed
    }

    private fun digest(input: java.io.InputStream): ByteArray {
        val hash = java.security.MessageDigest.getInstance("SHA-256")
        val bytes = ByteArray(65536)
        while (true) {
            val count = input.read(bytes)
            if (count < 0) return hash.digest()
            hash.update(bytes, 0, count)
        }
    }

    private fun copyEntryTo(entry: DownloadedTrack, target: File) {
        val uri = entry.mediaStoreUri
        if (uri != null) {
            val input = appContext.contentResolver
                .openInputStream(Uri.parse(uri))
                ?: throw IllegalStateException("원본 파일을 열지 못했습니다.")
            input.use { stream ->
                target.outputStream().use { out -> stream.copyTo(out) }
            }
        } else {
            fileFor(entry).inputStream().use { stream ->
                target.outputStream().use { out -> stream.copyTo(out) }
            }
        }
    }

    private fun deleteEntryFile(entry: DownloadedTrack): Boolean = try {
        val uri = entry.mediaStoreUri?.let { Uri.parse(it) }
        when {
            uri == null -> fileFor(entry).delete()
            android.provider.DocumentsContract.isDocumentUri(appContext, uri) ->
                android.provider.DocumentsContract.deleteDocument(appContext.contentResolver, uri)
            else -> appContext.contentResolver.delete(uri, null, null) > 0
        }
    } catch (e: Exception) {
        false
    }

    /** Deletes the file and its index entry (spec 4.1). */
    fun delete(server: MusicServer, trackId: String) {
        val entry = downloads.firstOrNull {
            it.serverKey == serverKey(server) && it.track.id == trackId
        } ?: return
        scope.launch {
            val uri = entry.mediaStoreUri
            if (uri != null) {
                try {
                    appContext.contentResolver.delete(Uri.parse(uri), null, null)
                } catch (e: Exception) {
                    // Keep the entry so the state is not silently lost.
                    return@launch
                }
            } else {
                fileFor(entry).delete()
            }
            withContext(Dispatchers.Main) {
                downloads = downloads - entry
                states = states - key(server, trackId)
                saveIndex()
            }
        }
    }

    /** Deletes several completed downloads (spec 4.2 multi-delete). */
    fun deleteMany(server: MusicServer, trackIds: Collection<String>) {
        trackIds.forEach { delete(server, it) }
    }

    /** Deletes every completed download of one server (spec 4.2). */
    fun deleteAll(server: MusicServer) {
        deleteMany(server, downloadsFor(server).map { it.track.id })
    }

    /**
     * Download-registry rebuild (spec 9.12): re-checks every
     * registered file and drops confirmed-missing registrations.
     * Files themselves are never deleted or re-downloaded.
     * Returns how many registrations remain valid.
     */
    fun rebuildRegistry(): Int {
        verifyExternalDeletions()
        return downloads.size
    }

    /**
     * Full-reset helper (spec 9.12): deletes every downloaded
     * file on every server plus the registry. Only called when
     * the user explicitly chose to delete download files too.
     */
    fun deleteAllDownloadsEverywhere() {
        val entries = downloads
        scope.launch {
            entries.forEach { entry ->
                val uri = entry.mediaStoreUri
                if (uri != null) {
                    try {
                        appContext.contentResolver
                            .delete(Uri.parse(uri), null, null)
                    } catch (e: Exception) {
                        // Unregistered shared file may remain; the
                        // registry is still cleared below.
                    }
                } else {
                    fileFor(entry).delete()
                }
            }
            withContext(Dispatchers.Main) {
                downloads = emptyList()
                states = emptyMap()
                saveIndex()
            }
        }
    }

    /** Clears only the registry, keeping files (spec 9.12). */
    fun clearRegistryOnly() {
        downloads = emptyList()
        states = emptyMap()
        saveIndex()
    }

    fun clearFailure(server: MusicServer, trackId: String) {
        val key = key(server, trackId)
        jobs.remove(key)
        states = states - key
    }

    private fun setState(key: String, state: DownloadState) {
        states = states + (key to state)
        updateDownloadNotification()
    }

    private suspend fun setStateMain(key: String, state: DownloadState) {
        withContext(Dispatchers.Main) { setState(key, state) }
    }

    /**
     * Backup restore (spec 9.2): registers only entries whose file
     * actually exists here; returns the missing ones so the caller
     * can report them. Never starts a transfer by itself and never
     * duplicates an existing registration.
     */
    fun registerRestored(entries: List<DownloadedTrack>): List<DownloadedTrack> {
        val missing = mutableListOf<DownloadedTrack>()
        var changed = false
        entries.forEach { entry ->
            val already = downloads.any {
                it.serverKey == entry.serverKey && it.track.id == entry.track.id
            }
            when {
                already -> Unit
                entryExists(entry) -> {
                    downloads = downloads + entry
                    changed = true
                }
                else -> missing += entry
            }
        }
        if (changed) {
            downloads = downloads.sortedByDescending { it.downloadedAtMs }
            saveIndex()
        }
        return missing
    }

    /** True for scanned files with no matched server track. */
    fun isLocalOnlyTrack(trackId: String): Boolean =
        trackId.startsWith(LOCAL_TRACK_PREFIX)

    private companion object {
        const val DOWNLOAD_NOTIFICATION_ID = 4201
        const val LOCAL_TRACK_PREFIX = "local:"
    }

    private fun fileFor(entry: DownloadedTrack): File =
        File(appContext.filesDir, "downloads/${entry.serverKey}/${entry.fileName}")

    private fun indexFile(): File = File(appContext.filesDir, "downloads/index.json")

    private fun saveIndex(): kotlinx.coroutines.Deferred<Boolean> {
        val snapshot = downloads
        return scope.async(writer) {
            try {
                val array = JSONArray()
                snapshot.forEach { entry ->
                    val obj = JSONObject()
                    obj.put("serverKey", entry.serverKey)
                    obj.put("fileName", entry.fileName)
                    obj.put("sizeBytes", entry.sizeBytes)
                    obj.put("downloadedAtMs", entry.downloadedAtMs)
                    obj.put("sha256", entry.sha256 ?: JSONObject.NULL)
                    obj.put("checkedAtMs", entry.checkedAtMs)
                    obj.put("mediaStoreUri", entry.mediaStoreUri ?: JSONObject.NULL)
                    obj.put("relativePath", entry.relativePath ?: JSONObject.NULL)
                    obj.put("serverName", entry.serverName)
                    val track = entry.track
                    obj.put("id", track.id)
                    obj.put("title", track.title)
                    obj.put("artist", track.artist ?: JSONObject.NULL)
                    obj.put("albumArtist", track.albumArtist ?: JSONObject.NULL)
                    obj.put("discNumber", track.discNumber ?: JSONObject.NULL)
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
                writeSnapshot(indexFile(), array)
                true
            } catch (e: Exception) {
                false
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
                    sha256 = optString("sha256"),
                    checkedAtMs = obj.optLong("checkedAtMs"),
                    mediaStoreUri = optString("mediaStoreUri"),
                    relativePath = optString("relativePath"),
                    serverName = obj.optString("serverName"),
                    track = Track(
                        id = obj.optString("id"),
                        title = obj.optString("title"),
                        artist = optString("artist"),
                        albumArtist = optString("albumArtist"),
                        discNumber = if (obj.isNull("discNumber")) {
                            null
                        } else {
                            obj.optInt("discNumber")
                        },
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
 * Wi-Fi/mobile quality split, roaming policy (spec 3.1), download
 * network policy (4.2) and custom accent color (UI-17) live here;
 * transport detection is in [NetworkPolicy].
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
                prefs.getString(KEY_THEME, ThemeMode.BLACK.name)
                    ?: ThemeMode.BLACK.name,
            )
        } catch (e: IllegalArgumentException) {
            ThemeMode.BLACK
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
    /** Download storage location (spec 4.1); new downloads only. */
    var downloadLocation: DownloadLocation
        get() = try {
            DownloadLocation.valueOf(
                prefs.getString(
                    KEY_DOWNLOAD_LOCATION,
                    DownloadLocation.APP_PRIVATE.name,
                ) ?: DownloadLocation.APP_PRIVATE.name,
            )
        } catch (e: IllegalArgumentException) {
            DownloadLocation.APP_PRIVATE
        }
        set(value) {
            prefs.edit().putString(KEY_DOWNLOAD_LOCATION, value.name).apply()
        }

    /** Streaming auto-cache on/off (spec 4.2/9.4, default on). */
    var cacheEnabled: Boolean
        get() = prefs.getBoolean(KEY_CACHE_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_CACHE_ENABLED, value).apply()
        }

    /** Zero keeps covers until eviction, regardless of age. */
    var coverRefreshDays: Int
        get() = prefs.getInt("cover_refresh_days", 0)
        set(value) {
            prefs.edit().putInt("cover_refresh_days", value).apply()
        }

    var coverLimitMb: Int
        get() = prefs.getInt("cover_limit_mb", 1024).coerceIn(128, 4096)
        set(value) {
            prefs.edit().putInt("cover_limit_mb", value.coerceIn(128, 4096)).apply()
        }

    /** Streaming cache cap in GB (spec 9.4, default 5). */
    var cacheLimitGb: Int
        get() = prefs.getInt(KEY_CACHE_LIMIT_GB, 5).coerceAtLeast(1)
        set(value) {
            prefs.edit().putInt(KEY_CACHE_LIMIT_GB, value.coerceAtLeast(1)).apply()
        }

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
                    prefs.getString(KEY_REPLAY_GAIN, ReplayGainMode.OFF.name)
                        ?: ReplayGainMode.OFF.name,
                )
            } catch (e: IllegalArgumentException) {
                ReplayGainMode.OFF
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

    fun saveUserEqPresets(list: List<UserEqPreset>) {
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


    /** Home section order/visibility (spec category 10, phase 8). */
    var homeSections: List<HomeSectionConfig>
        get() = parseHomeSections(prefs.getString(KEY_HOME_SECTIONS, null))
        set(value) {
            prefs.edit()
                .putString(KEY_HOME_SECTIONS, serializeHomeSections(value))
                .apply()
        }

    /**
     * External lyrics opt-in (spec 9.9): null means the user has
     * not been asked yet (first lyrics screen asks), true/false
     * is the remembered choice. No external request is made
     * while this is not true.
     */
    var externalLyricsChoice: Boolean?
        get() = when (prefs.getInt(KEY_EXTERNAL_LYRICS, -1)) {
            1 -> true
            0 -> false
            else -> null
        }
        set(value) {
            prefs.edit()
                .putInt(
                    KEY_EXTERNAL_LYRICS,
                    when (value) {
                        true -> 1
                        false -> 0
                        null -> -1
                    },
                )
                .apply()
        }

    /**
     * Auto-selection at queue end (spec 3.2, phase 10): on by
     * default; repeat modes take priority over it.
     */
    var autoSelectEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SELECT, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_SELECT, value).apply()
        }

    /** Hidden developer mode (spec 9.6): version tapped 7 times. */
    var developerMode: Boolean
        get() = prefs.getBoolean(KEY_DEVELOPER_MODE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_DEVELOPER_MODE, value).apply()
            if (!value) {
                // Turning it off stops detailed recording (spec 9.6).
                detailedLogEnabled = false
            }
        }

    /** Detailed diagnostic recording toggle (spec 9.6). */
    var detailedLogEnabled: Boolean
        get() = prefs.getBoolean(KEY_DETAILED_LOG, false)
        set(value) {
            prefs.edit().putBoolean(KEY_DETAILED_LOG, value).apply()
        }


    /**
     * Wi-Fi streaming cap in kbps (spec 3.1, default original).
     * Migrates the pre-split single quality value on first read.
     */
    var wifiQualityKbps: Int
        get() = if (prefs.contains(KEY_WIFI_QUALITY)) {
            prefs.getInt(KEY_WIFI_QUALITY, 0)
        } else {
            prefs.getInt(KEY_QUALITY, 0)
        }
        set(value) {
            prefs.edit().putInt(KEY_WIFI_QUALITY, value).apply()
        }

    /** Mobile-data streaming cap in kbps (spec 3.1, default 320). */
    var mobileQualityKbps: Int
        get() = prefs.getInt(KEY_MOBILE_QUALITY, 320)
        set(value) {
            prefs.edit().putInt(KEY_MOBILE_QUALITY, value).apply()
        }

    /** Roaming streaming policy (spec 3.1, default blocked). */
    var roamingPolicy: RoamingPolicy
        get() = try {
            RoamingPolicy.valueOf(
                prefs.getString(KEY_ROAMING, RoamingPolicy.BLOCK.name)
                    ?: RoamingPolicy.BLOCK.name,
            )
        } catch (e: IllegalArgumentException) {
            RoamingPolicy.BLOCK
        }
        set(value) {
            prefs.edit().putString(KEY_ROAMING, value.name).apply()
        }

    /** Download network policy (spec 4.2, default Wi-Fi only). */
    var downloadNetworkPolicy: DownloadNetworkPolicy
        get() = try {
            DownloadNetworkPolicy.valueOf(
                prefs.getString(
                    KEY_DOWNLOAD_NETWORK,
                    DownloadNetworkPolicy.WIFI_ONLY.name,
                ) ?: DownloadNetworkPolicy.WIFI_ONLY.name,
            )
        } catch (e: IllegalArgumentException) {
            DownloadNetworkPolicy.WIFI_ONLY
        }
        set(value) {
            prefs.edit()
                .putString(KEY_DOWNLOAD_NETWORK, value.name).apply()
        }

    /** Concurrent download transfers (spec 4.2, default 3). */
    var concurrentDownloads: Int
        get() = prefs.getInt(KEY_CONCURRENT_DOWNLOADS, 3).coerceIn(1, 5)
        set(value) {
            prefs.edit()
                .putInt(KEY_CONCURRENT_DOWNLOADS, value.coerceIn(1, 5))
                .apply()
        }

    /**
     * Custom accent color ARGB (spec UI-17); -1 means a preset is
     * in use. Whichever was applied last wins: choosing a preset
     * clears this, choosing a custom color sets it.
     */
    var customAccentArgb: Long
        get() = prefs.getLong(KEY_CUSTOM_ACCENT, -1L)
        set(value) {
            prefs.edit().putLong(KEY_CUSTOM_ACCENT, value).apply()
        }

    /** Keep the screen on while the app is in front (spec 9.1-9). */
    var keepScreenOn: Boolean
        get() = prefs.getBoolean(KEY_KEEP_SCREEN_ON, false)
        set(value) {
            prefs.edit().putBoolean(KEY_KEEP_SCREEN_ON, value).apply()
        }

    /** Orientation lock (spec 9.1 category 9). */
    var orientationLock: OrientationLock
        get() = try {
            OrientationLock.valueOf(
                prefs.getString(
                    KEY_ORIENTATION,
                    OrientationLock.AUTO.name,
                ) ?: OrientationLock.AUTO.name,
            )
        } catch (e: IllegalArgumentException) {
            OrientationLock.AUTO
        }
        set(value) {
            prefs.edit().putString(KEY_ORIENTATION, value.name).apply()
        }

    /** Lyrics text scale (spec UI-02), 0.8-1.6. */
    var lyricsFontScale: Float
        get() = prefs.getFloat(KEY_LYRICS_FONT_SCALE, 1f)
            .coerceIn(0.8f, 1.6f)
        set(value) {
            prefs.edit()
                .putFloat(KEY_LYRICS_FONT_SCALE, value.coerceIn(0.8f, 1.6f))
                .apply()
        }

    /** Synced-lyrics offset in ms (spec UI-02), +/-5000. */
    var lyricsSyncOffsetMs: Long
        get() = prefs.getLong(KEY_LYRICS_SYNC_OFFSET, 0L)
            .coerceIn(-5_000L, 5_000L)
        set(value) {
            prefs.edit()
                .putLong(
                    KEY_LYRICS_SYNC_OFFSET,
                    value.coerceIn(-5_000L, 5_000L),
                )
                .apply()
        }

    /** Start screen on fresh launch (spec UI-18). */
    var startScreen: StartScreen
        get() = try {
            StartScreen.valueOf(
                prefs.getString(KEY_START_SCREEN, StartScreen.LAST.name)
                    ?: StartScreen.LAST.name,
            )
        } catch (e: IllegalArgumentException) {
            StartScreen.LAST
        }
        set(value) {
            prefs.edit().putString(KEY_START_SCREEN, value.name).apply()
        }

    /** Last top-level tab name, for StartScreen.LAST (UI-18). */
    var lastTabName: String?
        get() = prefs.getString(KEY_LAST_TAB, null)
        set(value) {
            prefs.edit().putString(KEY_LAST_TAB, value).apply()
        }

    /** Double-tap LP to favorite (spec UI-01, can be turned off). */
    var doubleTapFavorite: Boolean
        get() = prefs.getBoolean(KEY_DOUBLE_TAP_FAVORITE, true)
        set(value) {
            prefs.edit()
                .putBoolean(KEY_DOUBLE_TAP_FAVORITE, value).apply()
        }

    /**
     * Previous-track button always goes to the previous track
     * instead of the 3-second restart rule (spec section 6).
     */
    var previousAlways: Boolean
        get() = prefs.getBoolean(KEY_PREVIOUS_ALWAYS, false)
        set(value) {
            prefs.edit().putBoolean(KEY_PREVIOUS_ALWAYS, value).apply()
        }

    /** SAF tree URI for DownloadLocation.CUSTOM_SAF (spec 4.1). */
    var downloadSafTreeUri: String?
        get() = prefs.getString(KEY_DOWNLOAD_SAF_TREE, null)
        set(value) {
            prefs.edit().putString(KEY_DOWNLOAD_SAF_TREE, value).apply()
        }

    /** User volume 0-1 from the full-player slider (UI-01). */
    var userVolume: Float
        get() = prefs.getFloat(KEY_USER_VOLUME, 1f).coerceIn(0f, 1f)
        set(value) {
            prefs.edit()
                .putFloat(KEY_USER_VOLUME, value.coerceIn(0f, 1f))
                .apply()
        }

    /**
     * Output-device EQ preset assignments (spec 3.1):
     * device key (speaker/bluetooth/wired/usb) to preset name.
     */
    fun eqDevicePresets(): Map<String, String> {
        val raw = prefs.getString(KEY_EQ_DEVICE_PRESETS, null)
            ?: return emptyMap()
        return try {
            val obj = JSONObject(raw)
            obj.keys().asSequence()
                .associateWith { obj.optString(it) }
                .filterValues { it.isNotEmpty() }
        } catch (e: Exception) {
            emptyMap()
        }
    }

    fun saveEqDevicePreset(deviceKey: String, presetName: String?) {
        val updated = eqDevicePresets().toMutableMap()
        if (presetName == null) {
            updated.remove(deviceKey)
        } else {
            updated[deviceKey] = presetName
        }
        val obj = JSONObject()
        updated.forEach { (key, value) -> obj.put(key, value) }
        prefs.edit()
            .putString(KEY_EQ_DEVICE_PRESETS, obj.toString()).apply()
    }

    /** Initial-sync banner shown once (spec UI-18). */
    var initialSyncDone: Boolean
        get() = prefs.getBoolean(KEY_INITIAL_SYNC_DONE, false)
        set(value) {
            prefs.edit()
                .putBoolean(KEY_INITIAL_SYNC_DONE, value).apply()
        }

    /** In-app language (spec 9.1 category 13, default system). */
    var appLanguage: AppLanguage
        get() = try {
            AppLanguage.valueOf(
                prefs.getString(KEY_APP_LANGUAGE, AppLanguage.SYSTEM.name)
                    ?: AppLanguage.SYSTEM.name,
            )
        } catch (e: IllegalArgumentException) {
            AppLanguage.SYSTEM
        }
        set(value) {
            prefs.edit().putString(KEY_APP_LANGUAGE, value.name).apply()
        }

    /** Gapless playback (spec 3.1, default on). */
    var gaplessEnabled: Boolean
        get() = prefs.getBoolean(KEY_GAPLESS, true)
        set(value) {
            prefs.edit().putBoolean(KEY_GAPLESS, value).apply()
        }

    /** Queue-end policy (spec 3.2, default auto-selection). */
    var endPolicy: EndPolicy
        get() = try {
            EndPolicy.valueOf(
                prefs.getString(KEY_END_POLICY, EndPolicy.AUTO_SELECT.name)
                    ?: EndPolicy.AUTO_SELECT.name,
            )
        } catch (e: IllegalArgumentException) {
            EndPolicy.AUTO_SELECT
        }
        set(value) {
            prefs.edit().putString(KEY_END_POLICY, value.name).apply()
            // The queue switch and this policy are one setting.
            autoSelectEnabled = value == EndPolicy.AUTO_SELECT
        }

    /** Default repeat mode name for new queues (spec 9.1-3). */
    var repeatDefault: String
        get() = prefs.getString(KEY_REPEAT_DEFAULT, "OFF") ?: "OFF"
        set(value) {
            prefs.edit().putString(KEY_REPEAT_DEFAULT, value).apply()
        }

    /** Default shuffle mode name for new queues (spec 9.1-3). */
    var shuffleDefault: String
        get() = prefs.getString(KEY_SHUFFLE_DEFAULT, "OFF") ?: "OFF"
        set(value) {
            prefs.edit().putString(KEY_SHUFFLE_DEFAULT, value).apply()
        }

    /** Server-failure handling (spec 9.11, default stop). */
    var serverFailurePolicy: ServerFailurePolicy
        get() = try {
            ServerFailurePolicy.valueOf(
                prefs.getString(
                    KEY_SERVER_FAILURE,
                    ServerFailurePolicy.STOP.name,
                ) ?: ServerFailurePolicy.STOP.name,
            )
        } catch (e: IllegalArgumentException) {
            ServerFailurePolicy.STOP
        }
        set(value) {
            prefs.edit().putString(KEY_SERVER_FAILURE, value.name).apply()
        }

    /** Multi-device mode preference (spec 5.1, category 2). */
    var multiDeviceMode: MultiDeviceMode
        get() = try {
            MultiDeviceMode.valueOf(
                prefs.getString(
                    KEY_MULTI_MODE, MultiDeviceMode.LINKED.name,
                ) ?: MultiDeviceMode.LINKED.name,
            )
        } catch (e: IllegalArgumentException) {
            MultiDeviceMode.LINKED
        }
        set(value) {
            prefs.edit().putString(KEY_MULTI_MODE, value.name).apply()
        }

    /** Self-hosted connect server address (spec 5.1); blank = none. */
    var connectServerUrl: String
        get() = prefs.getString(KEY_CONNECT_URL, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_CONNECT_URL, value.trim()).apply()
        }

    /** This device's display name (spec 5.1); blank = model name. */
    var deviceName: String
        get() = prefs.getString(KEY_DEVICE_NAME, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_DEVICE_NAME, value.trim()).apply()
        }

    /** 공유 설정 동기화 켜짐 여부이다. 기본값은 켜짐이다. */
    var settingsSyncEnabled: Boolean
        get() = prefs.getBoolean(KEY_SETTINGS_SYNC, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SETTINGS_SYNC, value).apply()
        }

    /** Update notifications on/off (spec 9.7, default on). */
    var updateNotifyEnabled: Boolean
        get() = prefs.getBoolean(KEY_UPDATE_NOTIFY, true)
        set(value) {
            prefs.edit().putBoolean(KEY_UPDATE_NOTIFY, value).apply()
        }

    /** TV screensaver (spec UI-15/9.11, default on, 10 minutes). */
    var tvScreensaverEnabled: Boolean
        get() = prefs.getBoolean(KEY_TV_SCREENSAVER, true)
        set(value) {
            prefs.edit().putBoolean(KEY_TV_SCREENSAVER, value).apply()
        }

    var tvScreensaverMinutes: Int
        get() = prefs.getInt(KEY_TV_SCREENSAVER_MIN, 10).coerceIn(1, 60)
        set(value) {
            prefs.edit()
                .putInt(KEY_TV_SCREENSAVER_MIN, value.coerceIn(1, 60))
                .apply()
        }

    /**
     * Settings-only reset (spec 9.12): every preference back to
     * defaults. Accounts, downloads and server data are untouched;
     * pending play reports are kept so listening is not lost.
     */
    fun resetSettingsOnly() {
        val pending = pendingScrobbles()
        prefs.edit().clear().apply()
        savePendingScrobbles(pending)
    }

    /** Drops one account's pending play reports (account deletion). */
    fun removePendingScrobblesForAccount(accountId: String) {
        savePendingScrobbles(
            pendingScrobbles().filterNot { it.accountId == accountId },
        )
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
        const val KEY_DOWNLOAD_LOCATION = "download_location"
        const val KEY_CACHE_ENABLED = "cache_enabled"
        const val KEY_CACHE_LIMIT_GB = "cache_limit_gb"
        const val KEY_HOME_SECTIONS = "home_sections"
        const val KEY_EXTERNAL_LYRICS = "external_lyrics_choice"
        const val KEY_AUTO_SELECT = "auto_select_enabled"
        const val KEY_DEVELOPER_MODE = "developer_mode"
        const val KEY_DETAILED_LOG = "detailed_log"
        const val KEY_WIFI_QUALITY = "wifi_quality_kbps"
        const val KEY_MOBILE_QUALITY = "mobile_quality_kbps"
        const val KEY_ROAMING = "roaming_policy"
        const val KEY_DOWNLOAD_NETWORK = "download_network_policy"
        const val KEY_CONCURRENT_DOWNLOADS = "concurrent_downloads"
        const val KEY_CUSTOM_ACCENT = "custom_accent_argb"
        const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
        const val KEY_ORIENTATION = "orientation_lock"
        const val KEY_LYRICS_FONT_SCALE = "lyrics_font_scale"
        const val KEY_LYRICS_SYNC_OFFSET = "lyrics_sync_offset_ms"
        const val KEY_START_SCREEN = "start_screen"
        const val KEY_LAST_TAB = "last_tab"
        const val KEY_DOUBLE_TAP_FAVORITE = "double_tap_favorite"
        const val KEY_PREVIOUS_ALWAYS = "previous_always"
        const val KEY_DOWNLOAD_SAF_TREE = "download_saf_tree_uri"
        const val KEY_USER_VOLUME = "user_volume"
        const val KEY_EQ_DEVICE_PRESETS = "eq_device_presets"
        const val KEY_INITIAL_SYNC_DONE = "initial_sync_done"
        const val KEY_APP_LANGUAGE = "app_language"
        const val KEY_GAPLESS = "gapless_enabled"
        const val KEY_END_POLICY = "end_policy"
        const val KEY_REPEAT_DEFAULT = "repeat_default"
        const val KEY_SHUFFLE_DEFAULT = "shuffle_default"
        const val KEY_SERVER_FAILURE = "server_failure_policy"
        const val KEY_MULTI_MODE = "multi_device_mode"
        const val KEY_CONNECT_URL = "connect_server_url"
        const val KEY_SETTINGS_SYNC = "settings_sync_enabled"
        const val KEY_DEVICE_NAME = "device_name"
        const val KEY_UPDATE_NOTIFY = "update_notify"
        const val KEY_TV_SCREENSAVER = "tv_screensaver"
        const val KEY_TV_SCREENSAVER_MIN = "tv_screensaver_minutes"
    }
}

internal fun networkRetryWait(attempt: Int): Long =
    (2_000L shl attempt.coerceIn(0, 4)).coerceAtMost(30_000L)

internal fun validRepair(expectedSize: Long, expectedHash: String?, actualSize: Long, actualHash: String) =
    actualSize > 0 && (expectedSize <= 0 || expectedSize == actualSize) &&
        (expectedHash == null || actualHash == expectedHash)

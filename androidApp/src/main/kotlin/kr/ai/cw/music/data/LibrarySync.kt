package kr.ai.cw.music.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kr.ai.cw.music.shared.model.Album
import kr.ai.cw.music.shared.model.AlbumListType
import kr.ai.cw.music.shared.model.Artist
import kr.ai.cw.music.shared.model.Credentials
import kr.ai.cw.music.shared.model.Genre
import kr.ai.cw.music.shared.model.MusicServer
import kr.ai.cw.music.shared.model.Playlist
import kr.ai.cw.music.shared.model.Track
import kr.ai.cw.music.shared.navidrome.NavidromeClient
import kr.ai.cw.music.shared.navidrome.NavidromeResult
import org.json.JSONObject

/** Sync outcome for one account scope (spec 9.5). */
data class LibrarySyncStatus(
    val lastSyncMs: Long = 0L,
    val success: Boolean = false,
    val trackCount: Int = 0,
    val albumCount: Int = 0,
    val artistCount: Int = 0,
    val playlistCount: Int = 0,
    val errorCode: String? = null,
)

/**
 * Local library index (spec 9.5 / Player 8.4): account-scoped
 * track/album/artist/playlist rows in SQLite so browsing and
 * 초성 search work from stored data first and offline. Scope is
 * server address + username; rows of different accounts never mix.
 * Downloads stay keyed by server+songId elsewhere and are not
 * duplicated here. A full payload column keeps every server field
 * the models carry, so nothing is silently dropped on restore.
 */
class LibrarySyncStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE track(scope TEXT NOT NULL, song_id TEXT NOT NULL," +
                " album_id TEXT, artist_id TEXT, title TEXT, normalized TEXT," +
                " initials TEXT, genre TEXT, year INTEGER, rating INTEGER," +
                " starred INTEGER, play_count INTEGER, payload TEXT," +
                " PRIMARY KEY(scope, song_id))",
        )
        db.execSQL(
            "CREATE INDEX track_scope_norm ON track(scope, normalized)",
        )
        db.execSQL(
            "CREATE INDEX track_scope_initials ON track(scope, initials)",
        )
        db.execSQL(
            "CREATE TABLE album(scope TEXT NOT NULL, album_id TEXT NOT NULL," +
                " name TEXT, normalized TEXT, artist TEXT, year INTEGER," +
                " payload TEXT, PRIMARY KEY(scope, album_id))",
        )
        db.execSQL(
            "CREATE TABLE artist(scope TEXT NOT NULL, artist_id TEXT NOT NULL," +
                " name TEXT, normalized TEXT, payload TEXT," +
                " PRIMARY KEY(scope, artist_id))",
        )
        db.execSQL(
            "CREATE TABLE playlist(scope TEXT NOT NULL," +
                " playlist_id TEXT NOT NULL, name TEXT, payload TEXT," +
                " PRIMARY KEY(scope, playlist_id))",
        )
        db.execSQL(
            "CREATE TABLE sync_meta(scope TEXT PRIMARY KEY," +
                " last_sync_ms INTEGER, success INTEGER, track_count INTEGER," +
                " album_count INTEGER, artist_count INTEGER," +
                " playlist_count INTEGER, error_code TEXT)",
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        // The index is a cache of server data: dropping and
        // re-syncing is always safe and never touches downloads.
        listOf("track", "album", "artist", "playlist", "sync_meta")
            .forEach { db.execSQL("DROP TABLE IF EXISTS $it") }
        onCreate(db)
    }

    fun status(scope: String): LibrarySyncStatus {
        readableDatabase.query(
            "sync_meta", null, "scope=?", arrayOf(scope),
            null, null, null,
        ).use { cursor ->
            if (!cursor.moveToFirst()) return LibrarySyncStatus()
            return LibrarySyncStatus(
                lastSyncMs = cursor.getLong(1),
                success = cursor.getInt(2) == 1,
                trackCount = cursor.getInt(3),
                albumCount = cursor.getInt(4),
                artistCount = cursor.getInt(5),
                playlistCount = cursor.getInt(6),
                errorCode = cursor.getString(7),
            )
        }
    }

    // Read one payload at a time. Never retain the whole library for the home screen.
    internal fun homeSnapshot(scope: String): HomeSnapshot {
        val counts = status(scope)
        val sample = ArrayList<Track>(180)
        val recent = ArrayList<Track>(6)
        val folders = hashSetOf<String>()
        var bytes: Long? = 0
        var seconds: Long? = 0
        var knownPaths = true
        var seen = 0
        readableDatabase.query("track", arrayOf("payload"), "scope=?", arrayOf(scope),
            null, null, null).use { cursor ->
            while (cursor.moveToNext()) {
                val track = decodeTrack(JSONObject(cursor.getString(0))) ?: continue
                seen++
                bytes = track.sizeBytes?.let { n -> bytes?.plus(n) }
                seconds = track.durationSeconds?.let { n -> seconds?.plus(n) }
                val path = track.libraryPath?.replace('\\', '/')
                if (path.isNullOrBlank()) knownPaths = false
                else folders.add(path.substringBeforeLast('/', ""))
                if (!track.played.isNullOrBlank()) {
                    recent.add(track)
                    recent.sortByDescending { it.played }
                    if (recent.size > 5) recent.removeAt(5)
                }
                if (sample.size < 180) sample.add(track)
                else {
                    val slot = kotlin.random.Random.nextInt(seen)
                    if (slot < sample.size) sample[slot] = track
                }
            }
        }
        val complete = counts.lastSyncMs > 0 && seen == counts.trackCount
        return HomeSnapshot(counts, if (complete && knownPaths) folders.size else null,
            bytes.takeIf { complete }, seconds.takeIf { complete }, sample, recent.reversed())
    }

    fun hasData(scope: String): Boolean = status(scope).trackCount > 0 ||
        status(scope).albumCount > 0

    /**
     * Replaces one scope's index atomically. Called only after a
     * complete fetch, so a partial/failed sync never deletes the
     * previously stored library (spec 7.13).
     */
    fun replaceScope(
        scope: String,
        tracks: List<Track>,
        albums: List<Album>,
        artists: List<Artist>,
        playlists: List<Playlist>,
    ) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            listOf("track", "album", "artist", "playlist").forEach {
                db.delete(it, "scope=?", arrayOf(scope))
            }
            tracks.forEach { track ->
                db.insertWithOnConflict(
                    "track", null,
                    ContentValues().apply {
                        put("scope", scope)
                        put("song_id", track.id)
                        put("album_id", track.albumId)
                        put("artist_id", track.artistId)
                        put("title", track.title)
                        put(
                            "normalized",
                            normalizeSearchText(
                                listOfNotNull(
                                    track.title, track.artist, track.album,
                                ).joinToString(" "),
                            ),
                        )
                        put(
                            "initials",
                            hangulInitialsOf(
                                listOfNotNull(
                                    track.title, track.artist, track.album,
                                ).joinToString(" "),
                            ),
                        )
                        put("genre", track.genre)
                        track.year?.let { put("year", it) }
                        track.rating?.let { put("rating", it) }
                        put("starred", if (track.starred) 1 else 0)
                        track.playCount?.let { put("play_count", it) }
                        put("payload", encodeTrack(track).toString())
                    },
                    SQLiteDatabase.CONFLICT_REPLACE,
                )
            }
            albums.forEach { album ->
                db.insertWithOnConflict(
                    "album", null,
                    ContentValues().apply {
                        put("scope", scope)
                        put("album_id", album.id)
                        put("name", album.name)
                        put(
                            "normalized",
                            normalizeSearchText(
                                listOfNotNull(album.name, album.artist)
                                    .joinToString(" "),
                            ),
                        )
                        put("artist", album.artist)
                        album.year?.let { put("year", it) }
                        put("payload", encodeAlbum(album).toString())
                    },
                    SQLiteDatabase.CONFLICT_REPLACE,
                )
            }
            artists.forEach { artist ->
                db.insertWithOnConflict(
                    "artist", null,
                    ContentValues().apply {
                        put("scope", scope)
                        put("artist_id", artist.id)
                        put("name", artist.name)
                        put("normalized", normalizeSearchText(artist.name))
                        put("payload", encodeArtist(artist).toString())
                    },
                    SQLiteDatabase.CONFLICT_REPLACE,
                )
            }
            playlists.forEach { playlist ->
                db.insertWithOnConflict(
                    "playlist", null,
                    ContentValues().apply {
                        put("scope", scope)
                        put("playlist_id", playlist.id)
                        put("name", playlist.name)
                        put("payload", encodePlaylist(playlist).toString())
                    },
                    SQLiteDatabase.CONFLICT_REPLACE,
                )
            }
            db.insertWithOnConflict(
                "sync_meta", null,
                ContentValues().apply {
                    put("scope", scope)
                    put("last_sync_ms", System.currentTimeMillis())
                    put("success", 1)
                    put("track_count", tracks.size)
                    put("album_count", albums.size)
                    put("artist_count", artists.size)
                    put("playlist_count", playlists.size)
                    putNull("error_code")
                },
                SQLiteDatabase.CONFLICT_REPLACE,
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun recordFailure(scope: String, errorCode: String) {
        val previous = status(scope)
        writableDatabase.insertWithOnConflict(
            "sync_meta", null,
            ContentValues().apply {
                put("scope", scope)
                put("last_sync_ms", System.currentTimeMillis())
                put("success", 0)
                put("track_count", previous.trackCount)
                put("album_count", previous.albumCount)
                put("artist_count", previous.artistCount)
                put("playlist_count", previous.playlistCount)
                put("error_code", errorCode)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    fun tracks(scope: String): List<Track> =
        queryPayloads("track", scope).mapNotNull { decodeTrack(it) }

    fun ratedTracks(scope: String): List<Track> =
        tracks(scope).filter { (it.rating ?: 0) > 0 }

    fun albums(scope: String): List<Album> =
        queryPayloads("album", scope).mapNotNull { decodeAlbum(it) }

    fun artists(scope: String): List<Artist> =
        queryPayloads("artist", scope).mapNotNull { decodeArtist(it) }

    fun playlists(scope: String): List<Playlist> =
        queryPayloads("playlist", scope).mapNotNull { decodePlaylist(it) }

    fun genres(scope: String): List<Genre> =
        tracks(scope).mapNotNull { it.genre }
            .groupingBy { it }.eachCount()
            .map { (name, count) -> Genre(name, songCount = count) }
            .sortedBy { it.name.lowercase() }

    /** Local 초성/spacing-insensitive search over the whole index. */
    fun searchTracks(scope: String, query: String): List<Track> =
        tracks(scope).filter { track ->
            matchesSearchQuery(
                query,
                listOfNotNull(track.title, track.artist, track.album)
                    .joinToString(" "),
            )
        }

    fun searchAlbums(scope: String, query: String): List<Album> =
        albums(scope).filter { album ->
            matchesSearchQuery(
                query,
                listOfNotNull(album.name, album.artist).joinToString(" "),
            )
        }

    fun searchArtists(scope: String, query: String): List<Artist> =
        artists(scope).filter { matchesSearchQuery(query, it.name) }

    fun searchPlaylists(scope: String, query: String): List<Playlist> =
        playlists(scope).filter { playlist ->
            matchesSearchQuery(
                query,
                listOfNotNull(playlist.name, playlist.owner)
                    .joinToString(" "),
            )
        }

    /** Deletes one account's index (account deletion, spec 9.12). */
    fun clearScope(scope: String) {
        val db = writableDatabase
        listOf("track", "album", "artist", "playlist", "sync_meta")
            .forEach { db.delete(it, "scope=?", arrayOf(scope)) }
    }

    fun clearAll() {
        val db = writableDatabase
        listOf("track", "album", "artist", "playlist", "sync_meta")
            .forEach { db.delete(it, null, null) }
    }

    private fun queryPayloads(table: String, scope: String): List<JSONObject> {
        val result = mutableListOf<JSONObject>()
        readableDatabase.query(
            table, arrayOf("payload"), "scope=?", arrayOf(scope),
            null, null, null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val raw = cursor.getString(0) ?: continue
                try {
                    result += JSONObject(raw)
                } catch (e: Exception) {
                    // Skip a corrupt row; next sync rewrites it.
                }
            }
        }
        return result
    }

    private companion object {
        const val DB_NAME = "cw_music_library.db"
        const val DB_VERSION = 1
    }
}

/**
 * Fetches the whole accessible library in pages and stores it
 * (spec 9.5/9.13). Progress reports fetched track counts; no
 * percentage is invented while the total is unknown. Any failure
 * keeps the previous index and records the mapped error code.
 * Retryable failures retry with backoff (spec 11.5).
 */
suspend fun syncLibrary(
    store: LibrarySyncStore,
    client: NavidromeClient,
    server: MusicServer,
    credentials: Credentials,
    scope: String,
    onProgress: (Int) -> Unit = {},
): NavidromeResult<LibrarySyncStatus> {
    val tracks = mutableListOf<Track>()
    var offset = 0
    while (true) {
        val page = withAppRetry {
            client.search(
                server, credentials, "",
                artistCount = 0, albumCount = 0,
                songCount = PAGE_SIZE, songOffset = offset,
            )
        }
        when (page) {
            is NavidromeResult.Failure -> {
                store.recordFailure(scope, page.toAppError().code.name)
                return page
            }
            is NavidromeResult.Success -> {
                tracks += page.value.tracks
                onProgress(tracks.size)
                if (page.value.tracks.size < PAGE_SIZE) break
                offset += page.value.tracks.size
                if (offset > MAX_TRACKS) break
            }
        }
    }
    val albums = mutableListOf<Album>()
    offset = 0
    while (true) {
        val page = withAppRetry {
            client.getAlbumList(
                server, credentials,
                AlbumListType.ALPHABETICAL_BY_NAME,
                size = PAGE_SIZE, offset = offset,
            )
        }
        when (page) {
            is NavidromeResult.Failure -> {
                store.recordFailure(scope, page.toAppError().code.name)
                return page
            }
            is NavidromeResult.Success -> {
                albums += page.value
                if (page.value.size < PAGE_SIZE) break
                offset += page.value.size
                if (offset > MAX_TRACKS) break
            }
        }
    }
    val artistsResult = withAppRetry { client.getArtists(server, credentials) }
    val artists = when (artistsResult) {
        is NavidromeResult.Failure -> {
            store.recordFailure(scope, artistsResult.toAppError().code.name)
            return artistsResult
        }
        is NavidromeResult.Success -> artistsResult.value
    }
    val playlistsResult = withAppRetry {
        client.getPlaylists(server, credentials)
    }
    val playlists = when (playlistsResult) {
        is NavidromeResult.Failure -> {
            store.recordFailure(scope, playlistsResult.toAppError().code.name)
            return playlistsResult
        }
        is NavidromeResult.Success -> playlistsResult.value
    }
    store.replaceScope(
        scope,
        tracks.distinctBy { it.id },
        albums.distinctBy { it.id },
        artists.distinctBy { it.id },
        playlists.distinctBy { it.id },
    )
    return NavidromeResult.Success(store.status(scope))
}

private const val PAGE_SIZE = 500
private const val MAX_TRACKS = 500_000

// ---- Payload codecs (full model round-trip) ----

private fun JSONObject.putOrNull(key: String, value: Any?) {
    if (value == null) put(key, JSONObject.NULL) else put(key, value)
}

private fun JSONObject.stringOrNull(key: String): String? =
    if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }

private fun JSONObject.intOrNull(key: String): Int? =
    if (isNull(key) || !has(key)) null else optInt(key)

private fun JSONObject.longOrNull(key: String): Long? =
    if (isNull(key) || !has(key)) null else optLong(key)

private fun JSONObject.doubleOrNull(key: String): Double? =
    if (isNull(key) || !has(key)) null else optDouble(key)

private fun encodeTrack(track: Track): JSONObject = JSONObject().apply {
    put("id", track.id); put("title", track.title)
    putOrNull("artist", track.artist)
    putOrNull("albumArtist", track.albumArtist)
    putOrNull("album", track.album); putOrNull("albumId", track.albumId)
    putOrNull("durationSeconds", track.durationSeconds)
    putOrNull("trackNumber", track.trackNumber)
    putOrNull("discNumber", track.discNumber)
    putOrNull("suffix", track.suffix)
    putOrNull("bitRateKbps", track.bitRateKbps)
    putOrNull("coverArtId", track.coverArtId)
    put("starred", track.starred); putOrNull("rating", track.rating)
    putOrNull("artistId", track.artistId); putOrNull("genre", track.genre)
    putOrNull("year", track.year); putOrNull("playCount", track.playCount)
    putOrNull("rgTrack", track.replayGainTrackDb)
    putOrNull("rgAlbum", track.replayGainAlbumDb)
    putOrNull("rgTrackPeak", track.replayGainTrackPeak)
    putOrNull("rgAlbumPeak", track.replayGainAlbumPeak)
    putOrNull("sizeBytes", track.sizeBytes)
    putOrNull("contentType", track.contentType)
    putOrNull("samplingRateHz", track.samplingRateHz)
    putOrNull("bitDepth", track.bitDepth)
    putOrNull("channelCount", track.channelCount)
    putOrNull("bpm", track.bpm); putOrNull("composer", track.composer)
    putOrNull("created", track.created); putOrNull("played", track.played)
    putOrNull("libraryPath", track.libraryPath)
}

private fun decodeTrack(obj: JSONObject): Track? {
    val id = obj.stringOrNull("id") ?: return null
    return Track(
        id = id,
        title = obj.optString("title"),
        artist = obj.stringOrNull("artist"),
        albumArtist = obj.stringOrNull("albumArtist"),
        album = obj.stringOrNull("album"),
        albumId = obj.stringOrNull("albumId"),
        durationSeconds = obj.longOrNull("durationSeconds"),
        trackNumber = obj.intOrNull("trackNumber"),
        discNumber = obj.intOrNull("discNumber"),
        suffix = obj.stringOrNull("suffix"),
        bitRateKbps = obj.intOrNull("bitRateKbps"),
        coverArtId = obj.stringOrNull("coverArtId"),
        starred = obj.optBoolean("starred"),
        rating = obj.intOrNull("rating"),
        artistId = obj.stringOrNull("artistId"),
        genre = obj.stringOrNull("genre"),
        year = obj.intOrNull("year"),
        playCount = obj.intOrNull("playCount"),
        replayGainTrackDb = obj.doubleOrNull("rgTrack"),
        replayGainAlbumDb = obj.doubleOrNull("rgAlbum"),
        replayGainTrackPeak = obj.doubleOrNull("rgTrackPeak"),
        replayGainAlbumPeak = obj.doubleOrNull("rgAlbumPeak"),
        sizeBytes = obj.longOrNull("sizeBytes"),
        contentType = obj.stringOrNull("contentType"),
        samplingRateHz = obj.intOrNull("samplingRateHz"),
        bitDepth = obj.intOrNull("bitDepth"),
        channelCount = obj.intOrNull("channelCount"),
        bpm = obj.intOrNull("bpm"),
        composer = obj.stringOrNull("composer"),
        created = obj.stringOrNull("created"),
        played = obj.stringOrNull("played"),
        libraryPath = obj.stringOrNull("libraryPath"),
    )
}

private fun encodeAlbum(album: Album): JSONObject = JSONObject().apply {
    put("id", album.id); put("name", album.name)
    putOrNull("artist", album.artist); putOrNull("artistId", album.artistId)
    putOrNull("year", album.year); putOrNull("songCount", album.songCount)
    putOrNull("durationSeconds", album.durationSeconds)
    putOrNull("coverArtId", album.coverArtId)
    putOrNull("albumArtist", album.albumArtist)
    putOrNull("genre", album.genre); putOrNull("playCount", album.playCount)
    putOrNull("created", album.created)
    put("starred", album.starred); putOrNull("rating", album.rating)
}

private fun decodeAlbum(obj: JSONObject): Album? {
    val id = obj.stringOrNull("id") ?: return null
    return Album(
        id = id,
        name = obj.optString("name"),
        artist = obj.stringOrNull("artist"),
        artistId = obj.stringOrNull("artistId"),
        year = obj.intOrNull("year"),
        songCount = obj.intOrNull("songCount"),
        durationSeconds = obj.longOrNull("durationSeconds"),
        coverArtId = obj.stringOrNull("coverArtId"),
        albumArtist = obj.stringOrNull("albumArtist"),
        genre = obj.stringOrNull("genre"),
        playCount = obj.intOrNull("playCount"),
        created = obj.stringOrNull("created"),
        starred = obj.optBoolean("starred"),
        rating = obj.intOrNull("rating"),
    )
}

private fun encodeArtist(artist: Artist): JSONObject = JSONObject().apply {
    put("id", artist.id); put("name", artist.name)
    putOrNull("albumCount", artist.albumCount)
    putOrNull("coverArtId", artist.coverArtId)
    put("starred", artist.starred); putOrNull("rating", artist.rating)
}

private fun decodeArtist(obj: JSONObject): Artist? {
    val id = obj.stringOrNull("id") ?: return null
    return Artist(
        id = id,
        name = obj.optString("name"),
        albumCount = obj.intOrNull("albumCount"),
        coverArtId = obj.stringOrNull("coverArtId"),
        starred = obj.optBoolean("starred"),
        rating = obj.intOrNull("rating"),
    )
}

private fun encodePlaylist(playlist: Playlist): JSONObject =
    JSONObject().apply {
        put("id", playlist.id); put("name", playlist.name)
        putOrNull("comment", playlist.comment)
        putOrNull("owner", playlist.owner)
        put("public", playlist.public)
        putOrNull("songCount", playlist.songCount)
        putOrNull("durationSeconds", playlist.durationSeconds)
        putOrNull("coverArtId", playlist.coverArtId)
        putOrNull("created", playlist.created)
        putOrNull("changed", playlist.changed)
        put("readOnly", playlist.readOnly)
    }

private fun decodePlaylist(obj: JSONObject): Playlist? {
    val id = obj.stringOrNull("id") ?: return null
    return Playlist(
        id = id,
        name = obj.optString("name"),
        comment = obj.stringOrNull("comment"),
        owner = obj.stringOrNull("owner"),
        public = obj.optBoolean("public"),
        songCount = obj.intOrNull("songCount"),
        durationSeconds = obj.longOrNull("durationSeconds"),
        coverArtId = obj.stringOrNull("coverArtId"),
        created = obj.stringOrNull("created"),
        changed = obj.stringOrNull("changed"),
        readOnly = obj.optBoolean("readOnly"),
    )
}

internal data class HomeSnapshot(
    val counts: LibrarySyncStatus,
    val folderCount: Int?,
    val bytes: Long?,
    val seconds: Long?,
    val sample: List<Track>,
    val recent: List<Track>,
)

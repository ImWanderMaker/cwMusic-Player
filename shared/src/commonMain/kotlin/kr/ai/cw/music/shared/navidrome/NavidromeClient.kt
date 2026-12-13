package kr.ai.cw.music.shared.navidrome

import kr.ai.cw.music.shared.model.Album
import kr.ai.cw.music.shared.model.AlbumDetail
import kr.ai.cw.music.shared.model.AlbumListType
import kr.ai.cw.music.shared.model.Artist
import kr.ai.cw.music.shared.model.ArtistDetail
import kr.ai.cw.music.shared.model.ArtistInfo
import kr.ai.cw.music.shared.model.Credentials
import kr.ai.cw.music.shared.model.Genre
import kr.ai.cw.music.shared.model.Share
import kr.ai.cw.music.shared.model.UserRoles
import kr.ai.cw.music.shared.model.Lyrics
import kr.ai.cw.music.shared.model.Track
import kr.ai.cw.music.shared.model.MusicServer
import kr.ai.cw.music.shared.model.Playlist
import kr.ai.cw.music.shared.model.PlaylistDetail
import kr.ai.cw.music.shared.model.SearchResults
import kr.ai.cw.music.shared.model.ServerInfo
import kr.ai.cw.music.shared.model.Starred

/** Outcome of a Navidrome API call. Errors carry no credentials. */
sealed interface NavidromeResult<out T> {
    data class Success<T>(val value: T) : NavidromeResult<T>

    data class Failure(
        val message: String,
        /** Subsonic error code when the server reported one, else null. */
        val code: Int? = null,
    ) : NavidromeResult<Nothing>
}

/**
 * Navidrome (Subsonic / OpenSubsonic) API client.
 *
 * `ping` doubles as login validation: it only succeeds with valid
 * credentials. Phase 2 adds library browsing, search, favorites and
 * stream URL building (Player spec section 8.2). Phase 4 adds
 * playlist editing and original-file download URLs.
 */
interface NavidromeClient {
    suspend fun ping(server: MusicServer, credentials: Credentials): NavidromeResult<ServerInfo>

    suspend fun getAlbumList(
        server: MusicServer,
        credentials: Credentials,
        type: AlbumListType,
        size: Int = 50,
        offset: Int = 0,
    ): NavidromeResult<List<Album>>

    suspend fun getArtists(
        server: MusicServer,
        credentials: Credentials,
    ): NavidromeResult<List<Artist>>

    suspend fun getArtist(
        server: MusicServer,
        credentials: Credentials,
        artistId: String,
    ): NavidromeResult<ArtistDetail>

    suspend fun getAlbum(
        server: MusicServer,
        credentials: Credentials,
        albumId: String,
    ): NavidromeResult<AlbumDetail>

    suspend fun search(
        server: MusicServer,
        credentials: Credentials,
        query: String,
        artistCount: Int = 20,
        albumCount: Int = 20,
        songCount: Int = 50,
        artistOffset: Int = 0,
        albumOffset: Int = 0,
        songOffset: Int = 0,
    ): NavidromeResult<SearchResults>

    /** One track by id (`getSong`); used to resolve Auto/search items. */
    suspend fun getSong(
        server: MusicServer,
        credentials: Credentials,
        trackId: String,
    ): NavidromeResult<Track>

    /**
     * Similar songs for auto-selection (spec 3.2) via
     * `getSimilarSongs2`; empty when the server has no
     * similarity data for the track.
     */
    suspend fun getSimilarSongs(
        server: MusicServer,
        credentials: Credentials,
        trackId: String,
        count: Int = 30,
    ): NavidromeResult<List<Track>>

    /**
     * Random songs (`getRandomSongs`), optionally within one
     * [genre]; auto-selection candidate pool (spec 3.2).
     */
    suspend fun getRandomSongs(
        server: MusicServer,
        credentials: Credentials,
        count: Int = 30,
        genre: String? = null,
    ): NavidromeResult<List<Track>>

    suspend fun getStarred(
        server: MusicServer,
        credentials: Credentials,
    ): NavidromeResult<Starred>

    /** Stars or unstars one track (`star` / `unstar` with `id`). */
    suspend fun setTrackStarred(
        server: MusicServer,
        credentials: Credentials,
        trackId: String,
        starred: Boolean,
    ): NavidromeResult<Unit>

    /**
     * Builds a stream URL for the player. The URL carries token-auth
     * parameters, so it must never be logged or persisted (spec 8.2).
     * [maxBitRateKbps] null means the original file (`format=raw`).
     */
    fun streamUrl(
        server: MusicServer,
        credentials: Credentials,
        trackId: String,
        maxBitRateKbps: Int? = null,
    ): String

    suspend fun getPlaylists(
        server: MusicServer,
        credentials: Credentials,
    ): NavidromeResult<List<Playlist>>

    suspend fun getPlaylist(
        server: MusicServer,
        credentials: Credentials,
        playlistId: String,
    ): NavidromeResult<PlaylistDetail>

    /** Creates a playlist, optionally seeded with [songIds] in order. */
    suspend fun createPlaylist(
        server: MusicServer,
        credentials: Credentials,
        name: String,
        songIds: List<String> = emptyList(),
    ): NavidromeResult<PlaylistDetail>

    /**
     * Updates only the fields given (Player spec 8.2): null fields are
     * not sent. [songIndexesToRemove] are 0-based positions in the
     * playlist as last fetched, not song ids.
     */
    suspend fun updatePlaylist(
        server: MusicServer,
        credentials: Credentials,
        playlistId: String,
        name: String? = null,
        comment: String? = null,
        public: Boolean? = null,
        songIdsToAdd: List<String> = emptyList(),
        songIndexesToRemove: List<Int> = emptyList(),
    ): NavidromeResult<Unit>

    suspend fun deletePlaylist(
        server: MusicServer,
        credentials: Credentials,
        playlistId: String,
    ): NavidromeResult<Unit>

    /**
     * Original-file download URL (`download.view`, spec section 4.1:
     * no transcoding, tags/embedded art preserved). Same no-logging
     * rule as [streamUrl].
     */
    fun downloadUrl(
        server: MusicServer,
        credentials: Credentials,
        trackId: String,
    ): String

    /** Cover art URL; same no-logging rule as [streamUrl]. */
    fun coverArtUrl(
        server: MusicServer,
        credentials: Credentials,
        coverArtId: String,
        sizePx: Int = 300,
    ): String

    /**
     * Lyrics for [track] (spec 9.9): OpenSubsonic
     * `getLyricsBySongId` first (synced when available), then the
     * classic `getLyrics` artist/title lookup as plain-text
     * fallback. Success(null) means the server has no lyrics.
     * External lyrics search is opt-in (spec 9.9) and lives in
     * the Android layer, not in this client.
     */
    suspend fun getLyrics(
        server: MusicServer,
        credentials: Credentials,
        track: Track,
    ): NavidromeResult<Lyrics?>

    /**
     * Playback report (spec section 7, Player 8.2): `scrobble`
     * with [submission] false for now-playing, true for a counted
     * play. [timeMs] is Unix epoch milliseconds. Only the actual
     * output device reports (spec 3.2/7).
     */
    suspend fun scrobble(
        server: MusicServer,
        credentials: Credentials,
        trackId: String,
        submission: Boolean,
        timeMs: Long,
    ): NavidromeResult<Unit>


    /** Stars or unstars one album (`star` / `unstar` with `albumId`). */
    suspend fun setAlbumStarred(
        server: MusicServer,
        credentials: Credentials,
        albumId: String,
        starred: Boolean,
    ): NavidromeResult<Unit>

    /** Stars or unstars one artist (`star` / `unstar` with `artistId`). */
    suspend fun setArtistStarred(
        server: MusicServer,
        credentials: Credentials,
        artistId: String,
        starred: Boolean,
    ): NavidromeResult<Unit>

    /**
     * Sets the user rating 1..5 for a song, album or artist
     * (`setRating`, spec section 7); 0 clears the rating.
     */
    suspend fun setRating(
        server: MusicServer,
        credentials: Credentials,
        id: String,
        rating: Int,
    ): NavidromeResult<Unit>

    /** All genres with counts (`getGenres`, spec UI-04/UI-10). */
    suspend fun getGenres(
        server: MusicServer,
        credentials: Credentials,
    ): NavidromeResult<List<Genre>>

    /** Songs of one genre (`getSongsByGenre`). */
    suspend fun getSongsByGenre(
        server: MusicServer,
        credentials: Credentials,
        genre: String,
        count: Int = 200,
        offset: Int = 0,
    ): NavidromeResult<List<Track>>

    /** Top songs of an artist by name (`getTopSongs`, spec UI-08). */
    suspend fun getTopSongs(
        server: MusicServer,
        credentials: Credentials,
        artistName: String,
        count: Int = 5,
    ): NavidromeResult<List<Track>>

    /** Biography and similar artists (`getArtistInfo2`, spec UI-08). */
    suspend fun getArtistInfo(
        server: MusicServer,
        credentials: Credentials,
        artistId: String,
    ): NavidromeResult<ArtistInfo>

    /**
     * The account's roles (`getUser`, Player 8.2). Failure must not
     * block login or browsing; it only gates share/download UI.
     */
    suspend fun getUserRoles(
        server: MusicServer,
        credentials: Credentials,
    ): NavidromeResult<UserRoles>

    /** Existing share links of this account (`getShares`, UI-11). */
    suspend fun getShares(
        server: MusicServer,
        credentials: Credentials,
    ): NavidromeResult<List<Share>>

    /**
     * Creates a share link for [ids] (song, album or playlist ids;
     * playlist-id support depends on the server, Player 8.2).
     * [expiresMs] is Unix epoch milliseconds; null = no expiry.
     * Returns the created share(s) as reported by the server.
     */
    suspend fun createShare(
        server: MusicServer,
        credentials: Credentials,
        ids: List<String>,
        description: String? = null,
        expiresMs: Long? = null,
    ): NavidromeResult<List<Share>>

    /**
     * Updates a share's description/expiry (`updateShare`). To keep
     * the current expiry the caller must send it again (Player 8.2);
     * null [expiresMs] removes the expiry.
     */
    suspend fun updateShare(
        server: MusicServer,
        credentials: Credentials,
        shareId: String,
        description: String?,
        expiresMs: Long?,
    ): NavidromeResult<Unit>

    /** Deletes a share link (`deleteShare`). */
    suspend fun deleteShare(
        server: MusicServer,
        credentials: Credentials,
        shareId: String,
    ): NavidromeResult<Unit>

    /**
     * Replaces a playlist's whole track order (`createPlaylist`
     * with the existing playlistId and every songId in order,
     * Player 8.2 reorder contract). The caller re-queries and
     * compares order/length/duplicates afterwards.
     */
    suspend fun replacePlaylistTracks(
        server: MusicServer,
        credentials: Credentials,
        playlistId: String,
        songIds: List<String>,
    ): NavidromeResult<PlaylistDetail>

    /**
     * Uploads a custom playlist cover through the Navidrome native
     * API (spec UI-09, Player 8.2): `POST /auth/login` for a token,
     * then multipart `POST /api/playlist/{id}/image` with the file
     * in the `image` field. This is not a Subsonic call; servers
     * without artwork upload (or without permission) fail and the
     * existing cover must be kept.
     */
    suspend fun uploadPlaylistImage(
        server: MusicServer,
        credentials: Credentials,
        playlistId: String,
        imageBytes: ByteArray,
        fileName: String,
        contentType: String,
    ): NavidromeResult<Unit>

    /** Removes the custom playlist cover (`DELETE .../image`). */
    suspend fun deletePlaylistImage(
        server: MusicServer,
        credentials: Credentials,
        playlistId: String,
    ): NavidromeResult<Unit>

    fun close()
}

/** Platform factory (OkHttp engine on Android and JVM). */
expect fun createNavidromeClient(): NavidromeClient

/**
 * Normalizes a user-entered server address.
 * Adds `https://` when no scheme is present and strips trailing slashes.
 * Returns null when the input cannot be a server address.
 */
fun normalizeBaseUrl(input: String): String? {
    val trimmed = input.trim().trimEnd('/')
    if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
    val withScheme = when {
        trimmed.startsWith("https://", ignoreCase = true) -> trimmed
        trimmed.startsWith("http://", ignoreCase = true) -> trimmed
        "://" in trimmed -> return null
        else -> "https://$trimmed"
    }
    val host = withScheme.substringAfter("://").substringBefore('/').substringBefore(':')
    if (host.isEmpty() || '.' !in host && host != "localhost") return null
    return withScheme
}

/** True when [baseUrl] would send credentials over plain HTTP. */
fun isCleartextUrl(baseUrl: String): Boolean =
    baseUrl.startsWith("http://", ignoreCase = true)

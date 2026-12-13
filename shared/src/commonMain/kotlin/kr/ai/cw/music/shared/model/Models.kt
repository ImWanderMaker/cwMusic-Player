package kr.ai.cw.music.shared.model

/** Which kind of music server an account belongs to (spec section 2). */
enum class ServerKind {
    /** cw Music: fixed address, address field hidden in the UI. */
    CW_MUSIC,

    /** Any other Navidrome server: user enters name and address. */
    GENERIC_NAVIDROME,
}

/**
 * A registered music server. [baseUrl] is normalized (no trailing slash,
 * scheme included). The server identity must stay stable across display-name
 * changes in later phases (downloads are keyed by server id + song id).
 */
data class MusicServer(
    val name: String,
    val baseUrl: String,
    val kind: ServerKind,
) {
    companion object {
        const val CW_MUSIC_BASE_URL: String = "https://music.cw.ai.kr"
        const val CW_MUSIC_NAME: String = "cw Music"

        fun cwMusic(): MusicServer =
            MusicServer(name = CW_MUSIC_NAME, baseUrl = CW_MUSIC_BASE_URL, kind = ServerKind.CW_MUSIC)
    }
}

/**
 * Login credentials. The password must never be logged, persisted in plain
 * text, or included in backups/diagnostics (spec sections 9.2, 9.6, 9.8).
 * [toString] is redacted on purpose.
 */
class Credentials(
    val username: String,
    val password: String,
) {
    override fun toString(): String = "Credentials(username=$username, password=<redacted>)"
}

/** Result of a successful server ping / login validation. */
data class ServerInfo(
    val subsonicVersion: String?,
    val serverType: String?,
    val serverVersion: String?,
    val openSubsonic: Boolean,
)

/** Minimal library models; expanded in the library-sync phase. */
data class Artist(
    val id: String,
    val name: String,
    val albumCount: Int? = null,
    val coverArtId: String? = null,
    /** Favorite / user rating (spec section 7); null = unrated. */
    val starred: Boolean = false,
    val rating: Int? = null,
)

data class Album(
    val id: String,
    val name: String,
    val artist: String? = null,
    val artistId: String? = null,
    val year: Int? = null,
    val songCount: Int? = null,
    val durationSeconds: Long? = null,
    val coverArtId: String? = null,
    val albumArtist: String? = null,
    val genre: String? = null,
    val playCount: Int? = null,
    /** ISO timestamp the album was added, when the server sends it. */
    val created: String? = null,
    val starred: Boolean = false,
    val rating: Int? = null,
)

data class Track(
    val id: String,
    val title: String,
    val artist: String? = null,
    /** Album artist; download folders prefer it over [artist] (spec 4.1). */
    val albumArtist: String? = null,
    val album: String? = null,
    val albumId: String? = null,
    val durationSeconds: Long? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val suffix: String? = null,
    val bitRateKbps: Int? = null,
    val coverArtId: String? = null,
    val starred: Boolean = false,
    val rating: Int? = null,
    /** Artist id, genre, year and play count feed auto-selection
     *  scoring (spec 3.2); null when the server omits them. */
    val artistId: String? = null,
    val genre: String? = null,
    val year: Int? = null,
    val playCount: Int? = null,
    /** OpenSubsonic ReplayGain values in dB; null when server has none. */
    val replayGainTrackDb: Double? = null,
    val replayGainAlbumDb: Double? = null,
    val replayGainTrackPeak: Double? = null,
    val replayGainAlbumPeak: Double? = null,
    /** File facts for the track-details screen (spec UI-11 / 3.1).
     *  Every field is a server-reported value; absent stays null and
     *  is never shown as 0 (Player spec 8.2). */
    val sizeBytes: Long? = null,
    val contentType: String? = null,
    val samplingRateHz: Int? = null,
    val bitDepth: Int? = null,
    val channelCount: Int? = null,
    val bpm: Int? = null,
    val composer: String? = null,
    val created: String? = null,
    val played: String? = null,
    val libraryPath: String? = null,
)

/** ReplayGain mode (spec section 3.1): automatic is the default. */
enum class ReplayGainMode { AUTO, TRACK, ALBUM, OFF }

/**
 * Gain in dB to apply for [track], or null for no adjustment
 * (spec 3.1: no ReplayGain info means original volume, file is
 * never modified). AUTO uses album gain for album-sequential
 * playback and track gain otherwise, falling back to whichever
 * value the server provided.
 */
fun selectReplayGainDb(
    track: Track,
    mode: ReplayGainMode,
    albumSequential: Boolean,
): Double? = when (mode) {
    ReplayGainMode.OFF -> null
    ReplayGainMode.TRACK -> track.replayGainTrackDb ?: track.replayGainAlbumDb
    ReplayGainMode.ALBUM -> track.replayGainAlbumDb ?: track.replayGainTrackDb
    ReplayGainMode.AUTO ->
        if (albumSequential) {
            track.replayGainAlbumDb ?: track.replayGainTrackDb
        } else {
            track.replayGainTrackDb ?: track.replayGainAlbumDb
        }
}

/** Peak matching the gain [selectReplayGainDb] would pick, if any. */
fun selectReplayGainPeak(
    track: Track,
    mode: ReplayGainMode,
    albumSequential: Boolean,
): Double? = when (mode) {
    ReplayGainMode.OFF -> null
    ReplayGainMode.TRACK -> track.replayGainTrackPeak ?: track.replayGainAlbumPeak
    ReplayGainMode.ALBUM -> track.replayGainAlbumPeak ?: track.replayGainTrackPeak
    ReplayGainMode.AUTO ->
        if (albumSequential) {
            track.replayGainAlbumPeak ?: track.replayGainTrackPeak
        } else {
            track.replayGainTrackPeak ?: track.replayGainAlbumPeak
        }
}

/** Playback states from the Player spec section 8.3 (skeleton only). */
enum class PlaybackState {
    IDLE,
    PREPARING,
    PLAYING,
    PAUSED,
    BUFFERING,
    REMOTE,
    ENDED,
    ERROR,
}

/** Album list kinds for `getAlbumList2` (Player spec section 8.2). */
enum class AlbumListType(val apiValue: String) {
    NEWEST("newest"),
    RECENT("recent"),
    FREQUENT("frequent"),
    RANDOM("random"),
    ALPHABETICAL_BY_NAME("alphabeticalByName"),
    STARRED("starred"),
}

/** Artist with its albums (`getArtist`). */
data class ArtistDetail(
    val artist: Artist,
    val albums: List<Album>,
)

/** Album with its tracks (`getAlbum`). */
data class AlbumDetail(
    val album: Album,
    val tracks: List<Track>,
)

/** Grouped `search3` results. */
data class SearchResults(
    val artists: List<Artist> = emptyList(),
    val albums: List<Album> = emptyList(),
    val tracks: List<Track> = emptyList(),
)

/** Grouped `getStarred2` results. */
data class Starred(
    val artists: List<Artist> = emptyList(),
    val albums: List<Album> = emptyList(),
    val tracks: List<Track> = emptyList(),
)

/** Playlist summary (`getPlaylists`, spec section 7 / UI-09). */
data class Playlist(
    val id: String,
    val name: String,
    val comment: String? = null,
    val owner: String? = null,
    val public: Boolean = false,
    val songCount: Int? = null,
    val durationSeconds: Long? = null,
    val coverArtId: String? = null,
    val created: String? = null,
    val changed: String? = null,
    /** True for smart/read-only playlists the server will not edit. */
    val readOnly: Boolean = false,
)

/** Playlist with its entries in server order (`getPlaylist`). */
data class PlaylistDetail(
    val playlist: Playlist,
    val tracks: List<Track>,
)

/** One lyrics line; [startMs] is null for unsynced lyrics. */
data class LyricLine(
    val startMs: Long?,
    val text: String,
)

/**
 * Lyrics for one track (spec 9.9 / UI-02). [synced] lines carry
 * start times for highlight/auto-scroll; unsynced lines are plain
 * text. External lyrics search is opt-in and not included yet.
 */
data class Lyrics(
    val lines: List<LyricLine>,
    val synced: Boolean,
    val language: String? = null,
)

/** One genre (`getGenres`, spec section 7 / UI-04, UI-10). */
data class Genre(
    val name: String,
    val songCount: Int? = null,
    val albumCount: Int? = null,
)

/**
 * One Navidrome share link (`getShares` / `createShare`, spec
 * UI-11, Player 8.2). [expiresMs] is Unix epoch milliseconds;
 * null means the link does not expire. [entryIds] are the shared
 * song/album ids the server reports for this link.
 */
data class Share(
    val id: String,
    val url: String,
    val description: String? = null,
    val username: String? = null,
    val created: String? = null,
    val expiresMs: Long? = null,
    val lastVisited: String? = null,
    val visitCount: Int? = null,
    val entryIds: List<String> = emptyList(),
)

/** Roles from `getUser` (Player 8.2): gates share/download UI. */
data class UserRoles(
    val username: String,
    val adminRole: Boolean = false,
    val downloadRole: Boolean = false,
    val shareRole: Boolean = false,
    val playlistRole: Boolean = false,
)

/** Artist biography / similar artists (`getArtistInfo2`, UI-08). */
data class ArtistInfo(
    val biography: String? = null,
    val similarArtists: List<Artist> = emptyList(),
)

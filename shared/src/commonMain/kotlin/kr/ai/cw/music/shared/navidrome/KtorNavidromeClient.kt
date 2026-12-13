package kr.ai.cw.music.shared.navidrome

import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.statement.bodyAsText
import io.ktor.http.parameters
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kr.ai.cw.music.shared.model.Album
import kr.ai.cw.music.shared.model.AlbumDetail
import kr.ai.cw.music.shared.model.AlbumListType
import kr.ai.cw.music.shared.model.Artist
import kr.ai.cw.music.shared.model.ArtistDetail
import kr.ai.cw.music.shared.model.Credentials
import kr.ai.cw.music.shared.model.LyricLine
import kr.ai.cw.music.shared.model.Lyrics
import kr.ai.cw.music.shared.model.MusicServer
import kr.ai.cw.music.shared.model.Playlist
import kr.ai.cw.music.shared.model.PlaylistDetail
import kr.ai.cw.music.shared.model.SearchResults
import kr.ai.cw.music.shared.model.ServerInfo
import kr.ai.cw.music.shared.model.Starred
import kr.ai.cw.music.shared.model.Track

/** MD5 hex digest, needed for Subsonic token authentication. */
internal expect fun md5Hex(input: String): String

/** Fresh random salt for one Subsonic request. */
internal expect fun randomSalt(): String

internal const val SUBSONIC_API_VERSION: String = "1.16.1"
internal const val CLIENT_NAME: String = "cwMusic"

/**
 * Subsonic token-auth parameters (Player spec section 8.2):
 * `u`, `t = md5(password + salt)`, `s`, `v`, `c`, `f=json`.
 * The password itself is never sent and must never be logged.
 */
internal fun authParameters(credentials: Credentials, salt: String): Map<String, String> =
    linkedMapOf(
        "u" to credentials.username,
        "t" to md5Hex(credentials.password + salt),
        "s" to salt,
        "v" to SUBSONIC_API_VERSION,
        "c" to CLIENT_NAME,
        "f" to "json",
    )

/** Percent-encodes one query value (UTF-8, RFC 3986 unreserved kept). */
internal fun urlEncode(value: String): String {
    val hex = "0123456789ABCDEF"
    val out = StringBuilder()
    for (byte in value.encodeToByteArray()) {
        val b = byte.toInt() and 0xFF
        val c = b.toChar()
        if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' ||
            c == '-' || c == '_' || c == '.' || c == '~'
        ) {
            out.append(c)
        } else {
            out.append('%').append(hex[b shr 4]).append(hex[b and 0xF])
        }
    }
    return out.toString()
}

internal fun buildStreamUrl(
    server: MusicServer,
    credentials: Credentials,
    trackId: String,
    maxBitRateKbps: Int?,
    salt: String,
): String {
    val params = linkedMapOf<String, String>()
    params["id"] = trackId
    if (maxBitRateKbps == null) {
        params["format"] = "raw"
    } else {
        params["maxBitRate"] = maxBitRateKbps.toString()
    }
    params.putAll(authParameters(credentials, salt))
    val query = params.entries.joinToString("&") { (k, v) -> "$k=${urlEncode(v)}" }
    return "${server.baseUrl.trimEnd('/')}/rest/stream.view?$query"
}

internal fun buildCoverArtUrl(
    server: MusicServer,
    credentials: Credentials,
    coverArtId: String,
    sizePx: Int,
    salt: String,
): String {
    val params = linkedMapOf<String, String>()
    params["id"] = coverArtId
    params["size"] = sizePx.toString()
    params.putAll(authParameters(credentials, salt))
    val query = params.entries.joinToString("&") { (k, v) -> "$k=${urlEncode(v)}" }
    return "${server.baseUrl.trimEnd('/')}/rest/getCoverArt.view?$query"
}

internal fun buildDownloadUrl(
    server: MusicServer,
    credentials: Credentials,
    trackId: String,
    salt: String,
): String {
    val params = linkedMapOf<String, String>()
    params["id"] = trackId
    params.putAll(authParameters(credentials, salt))
    val query = params.entries.joinToString("&") { (k, v) -> "$k=${urlEncode(v)}" }
    return "${server.baseUrl.trimEnd('/')}/rest/download.view?$query"
}

/**
 * Parses the Subsonic envelope. On success returns the inner
 * `subsonic-response` object; on failure a [NavidromeResult.Failure].
 */
internal fun parseEnvelope(body: String): NavidromeResult<JsonObject> {
    val root = try {
        Json.parseToJsonElement(body).jsonObject
    } catch (e: Exception) {
        return NavidromeResult.Failure("서버 응답을 해석할 수 없습니다.")
    }
    val response = root["subsonic-response"]?.jsonObject
        ?: return NavidromeResult.Failure("서버 응답 형식이 올바르지 않습니다.")
    return when (response["status"]?.jsonPrimitive?.contentOrNull) {
        "ok" -> NavidromeResult.Success(response)
        "failed" -> {
            val error = response["error"]?.jsonObject
            NavidromeResult.Failure(
                message = error?.get("message")?.jsonPrimitive?.contentOrNull
                    ?: "서버가 요청을 거부했습니다.",
                code = error?.get("code")?.jsonPrimitive?.intOrNull,
            )
        }
        else -> NavidromeResult.Failure("서버 응답 형식이 올바르지 않습니다.")
    }
}

/** Parses a Subsonic `ping` response body. Pure function, unit-tested. */
internal fun parsePingResponse(body: String): NavidromeResult<ServerInfo> =
    when (val envelope = parseEnvelope(body)) {
        is NavidromeResult.Failure -> envelope
        is NavidromeResult.Success -> {
            val response = envelope.value
            NavidromeResult.Success(
                ServerInfo(
                    subsonicVersion = response["version"]?.jsonPrimitive?.contentOrNull,
                    serverType = response["type"]?.jsonPrimitive?.contentOrNull,
                    serverVersion = response["serverVersion"]?.jsonPrimitive?.contentOrNull,
                    openSubsonic = response["openSubsonic"]?.jsonPrimitive?.booleanOrNull ?: false,
                ),
            )
        }
    }

private fun JsonObject.str(key: String): String? =
    this[key]?.jsonPrimitive?.contentOrNull

private fun JsonObject.int(key: String): Int? =
    this[key]?.jsonPrimitive?.intOrNull

private fun JsonObject.long(key: String): Long? =
    this[key]?.jsonPrimitive?.longOrNull
        ?: this[key]?.jsonPrimitive?.intOrNull?.toLong()

private fun JsonObject.bool(key: String): Boolean? =
    this[key]?.jsonPrimitive?.booleanOrNull

private fun JsonObject.double(key: String): Double? =
    this[key]?.jsonPrimitive?.doubleOrNull
        ?: this[key]?.jsonPrimitive?.intOrNull?.toDouble()

private fun JsonObject.array(key: String): JsonArray? =
    try {
        this[key]?.jsonArray
    } catch (e: Exception) {
        null
    }

private fun JsonArray.objects(): List<JsonObject> =
    mapNotNull { element ->
        try {
            element.jsonObject
        } catch (e: Exception) {
            null
        }
    }

internal fun parseArtist(obj: JsonObject): Artist? {
    val id = obj.str("id") ?: return null
    val name = obj.str("name") ?: return null
    return Artist(
        id = id,
        name = name,
        albumCount = obj.int("albumCount"),
        coverArtId = obj.str("coverArt"),
    )
}

internal fun parseAlbum(obj: JsonObject): Album? {
    val id = obj.str("id") ?: return null
    val name = obj.str("name") ?: obj.str("title") ?: return null
    return Album(
        id = id,
        name = name,
        artist = obj.str("artist"),
        artistId = obj.str("artistId"),
        year = obj.int("year"),
        songCount = obj.int("songCount"),
        durationSeconds = obj.long("duration"),
        coverArtId = obj.str("coverArt"),
    )
}

internal fun parseTrack(obj: JsonObject): Track? {
    val id = obj.str("id") ?: return null
    val title = obj.str("title") ?: return null
    val replayGain = try {
        obj["replayGain"]?.jsonObject
    } catch (e: Exception) {
        null
    }
    return Track(
        id = id,
        title = title,
        artist = obj.str("artist"),
        // OpenSubsonic albumArtists list, else classic albumArtist.
        albumArtist = obj.str("albumArtist") ?: try {
            obj["albumArtists"]?.jsonArray?.firstOrNull()
                ?.jsonObject?.str("name")
        } catch (e: Exception) {
            null
        },
        album = obj.str("album"),
        albumId = obj.str("albumId"),
        durationSeconds = obj.long("duration"),
        trackNumber = obj.int("track"),
        discNumber = obj.int("discNumber"),
        suffix = obj.str("suffix"),
        bitRateKbps = obj.int("bitRate"),
        coverArtId = obj.str("coverArt"),
        // Subsonic reports `starred` as a timestamp when starred.
        starred = obj["starred"] != null,
        rating = obj.int("userRating"),
        artistId = obj.str("artistId"),
        // OpenSubsonic may report a genres list instead.
        genre = obj.str("genre") ?: try {
            obj["genres"]?.jsonArray?.firstOrNull()
                ?.jsonObject?.str("name")
        } catch (e: Exception) {
            null
        },
        year = obj.int("year"),
        playCount = obj.int("playCount"),
        // OpenSubsonic ReplayGain object (spec 3.1); absent on
        // servers/files without gain info -> no adjustment.
        replayGainTrackDb = replayGain?.double("trackGain"),
        replayGainAlbumDb = replayGain?.double("albumGain"),
        replayGainTrackPeak = replayGain?.double("trackPeak"),
        replayGainAlbumPeak = replayGain?.double("albumPeak"),
    )
}

internal fun parseSongResponse(body: String): NavidromeResult<Track> =
    when (val envelope = parseEnvelope(body)) {
        is NavidromeResult.Failure -> envelope
        is NavidromeResult.Success -> {
            val track = envelope.value["song"]?.jsonObject?.let(::parseTrack)
            if (track == null) {
                NavidromeResult.Failure("서버 응답 형식이 올바르지 않습니다.")
            } else {
                NavidromeResult.Success(track)
            }
        }
    }

/**
 * Parses a song-list envelope (`similarSongs2` / `randomSongs`,
 * each holding a `song` array) for auto-selection (spec 3.2).
 * Extra [keys] are fallbacks for servers using the classic name.
 */
internal fun parseSongListResponse(
    body: String,
    vararg keys: String,
): NavidromeResult<List<Track>> =
    when (val envelope = parseEnvelope(body)) {
        is NavidromeResult.Failure -> envelope
        is NavidromeResult.Success -> NavidromeResult.Success(
            keys.firstNotNullOfOrNull { key ->
                envelope.value[key]?.jsonObject?.array("song")
            }?.objects()?.mapNotNull(::parseTrack) ?: emptyList(),
        )
    }

internal fun parseAlbumListResponse(body: String): NavidromeResult<List<Album>> =
    when (val envelope = parseEnvelope(body)) {
        is NavidromeResult.Failure -> envelope
        is NavidromeResult.Success -> NavidromeResult.Success(
            envelope.value["albumList2"]?.jsonObject?.array("album")
                ?.objects()?.mapNotNull(::parseAlbum) ?: emptyList(),
        )
    }

internal fun parseArtistsResponse(body: String): NavidromeResult<List<Artist>> =
    when (val envelope = parseEnvelope(body)) {
        is NavidromeResult.Failure -> envelope
        is NavidromeResult.Success -> {
            val indexes = envelope.value["artists"]?.jsonObject?.array("index")
                ?.objects() ?: emptyList()
            NavidromeResult.Success(
                indexes.flatMap { index ->
                    index.array("artist")?.objects()?.mapNotNull(::parseArtist)
                        ?: emptyList()
                },
            )
        }
    }

internal fun parseArtistDetailResponse(body: String): NavidromeResult<ArtistDetail> =
    when (val envelope = parseEnvelope(body)) {
        is NavidromeResult.Failure -> envelope
        is NavidromeResult.Success -> {
            val obj = envelope.value["artist"]?.jsonObject
            val artist = obj?.let(::parseArtist)
            if (obj == null || artist == null) {
                NavidromeResult.Failure("서버 응답 형식이 올바르지 않습니다.")
            } else {
                NavidromeResult.Success(
                    ArtistDetail(
                        artist = artist,
                        albums = obj.array("album")?.objects()
                            ?.mapNotNull(::parseAlbum) ?: emptyList(),
                    ),
                )
            }
        }
    }

internal fun parseAlbumDetailResponse(body: String): NavidromeResult<AlbumDetail> =
    when (val envelope = parseEnvelope(body)) {
        is NavidromeResult.Failure -> envelope
        is NavidromeResult.Success -> {
            val obj = envelope.value["album"]?.jsonObject
            val album = obj?.let(::parseAlbum)
            if (obj == null || album == null) {
                NavidromeResult.Failure("서버 응답 형식이 올바르지 않습니다.")
            } else {
                NavidromeResult.Success(
                    AlbumDetail(
                        album = album,
                        tracks = obj.array("song")?.objects()
                            ?.mapNotNull(::parseTrack) ?: emptyList(),
                    ),
                )
            }
        }
    }

internal fun parseSearchResponse(body: String): NavidromeResult<SearchResults> =
    when (val envelope = parseEnvelope(body)) {
        is NavidromeResult.Failure -> envelope
        is NavidromeResult.Success -> {
            val result = envelope.value["searchResult3"]?.jsonObject
            NavidromeResult.Success(
                SearchResults(
                    artists = result?.array("artist")?.objects()
                        ?.mapNotNull(::parseArtist) ?: emptyList(),
                    albums = result?.array("album")?.objects()
                        ?.mapNotNull(::parseAlbum) ?: emptyList(),
                    tracks = result?.array("song")?.objects()
                        ?.mapNotNull(::parseTrack) ?: emptyList(),
                ),
            )
        }
    }

internal fun parseStarredResponse(body: String): NavidromeResult<Starred> =
    when (val envelope = parseEnvelope(body)) {
        is NavidromeResult.Failure -> envelope
        is NavidromeResult.Success -> {
            val result = envelope.value["starred2"]?.jsonObject
            NavidromeResult.Success(
                Starred(
                    artists = result?.array("artist")?.objects()
                        ?.mapNotNull(::parseArtist) ?: emptyList(),
                    albums = result?.array("album")?.objects()
                        ?.mapNotNull(::parseAlbum) ?: emptyList(),
                    tracks = result?.array("song")?.objects()
                        ?.mapNotNull(::parseTrack) ?: emptyList(),
                ),
            )
        }
    }

internal fun parsePlaylist(obj: JsonObject): Playlist? {
    val id = obj.str("id") ?: return null
    val name = obj.str("name") ?: return null
    return Playlist(
        id = id,
        name = name,
        comment = obj.str("comment"),
        owner = obj.str("owner"),
        public = obj.bool("public") ?: false,
        songCount = obj.int("songCount"),
        durationSeconds = obj.long("duration"),
        coverArtId = obj.str("coverArt"),
        created = obj.str("created"),
        changed = obj.str("changed"),
    )
}

internal fun parsePlaylistsResponse(body: String): NavidromeResult<List<Playlist>> =
    when (val envelope = parseEnvelope(body)) {
        is NavidromeResult.Failure -> envelope
        is NavidromeResult.Success -> NavidromeResult.Success(
            envelope.value["playlists"]?.jsonObject?.array("playlist")
                ?.objects()?.mapNotNull(::parsePlaylist) ?: emptyList(),
        )
    }

internal fun parsePlaylistDetailResponse(body: String): NavidromeResult<PlaylistDetail> =
    when (val envelope = parseEnvelope(body)) {
        is NavidromeResult.Failure -> envelope
        is NavidromeResult.Success -> {
            val obj = envelope.value["playlist"]?.jsonObject
            val playlist = obj?.let(::parsePlaylist)
            if (obj == null || playlist == null) {
                NavidromeResult.Failure("서버 응답 형식이 올바르지 않습니다.")
            } else {
                NavidromeResult.Success(
                    PlaylistDetail(
                        playlist = playlist,
                        tracks = obj.array("entry")?.objects()
                            ?.mapNotNull(::parseTrack) ?: emptyList(),
                    ),
                )
            }
        }
    }

internal fun parseOkResponse(body: String): NavidromeResult<Unit> =
    when (val envelope = parseEnvelope(body)) {
        is NavidromeResult.Failure -> envelope
        is NavidromeResult.Success -> NavidromeResult.Success(Unit)
    }


/**
 * Parses OpenSubsonic `getLyricsBySongId` (spec 9.9):
 * `lyricsList.structuredLyrics[].line[]` with `start` (ms) and
 * `value`. Prefers a synced entry; returns Success(null) when the
 * server has no structured lyrics for the song.
 */
internal fun parseStructuredLyricsResponse(body: String): NavidromeResult<Lyrics?> =
    when (val envelope = parseEnvelope(body)) {
        is NavidromeResult.Failure -> envelope
        is NavidromeResult.Success -> {
            val entries = envelope.value["lyricsList"]?.jsonObject
                ?.array("structuredLyrics")?.objects() ?: emptyList()
            val chosen = entries.firstOrNull { it.bool("synced") == true }
                ?: entries.firstOrNull()
            if (chosen == null) {
                NavidromeResult.Success(null)
            } else {
                val synced = chosen.bool("synced") ?: false
                val lines = chosen.array("line")?.objects()?.map { line ->
                    LyricLine(
                        startMs = if (synced) line.long("start") else null,
                        text = line.str("value") ?: "",
                    )
                } ?: emptyList()
                if (lines.isEmpty()) {
                    NavidromeResult.Success(null)
                } else {
                    NavidromeResult.Success(
                        Lyrics(
                            lines = lines,
                            synced = synced,
                            language = chosen.str("lang"),
                        ),
                    )
                }
            }
        }
    }

/**
 * Parses classic Subsonic `getLyrics` plain text
 * (`lyrics.value`), one [LyricLine] per text line.
 */
internal fun parsePlainLyricsResponse(body: String): NavidromeResult<Lyrics?> =
    when (val envelope = parseEnvelope(body)) {
        is NavidromeResult.Failure -> envelope
        is NavidromeResult.Success -> {
            val text = envelope.value["lyrics"]?.jsonObject?.str("value")
            if (text.isNullOrBlank()) {
                NavidromeResult.Success(null)
            } else {
                NavidromeResult.Success(
                    Lyrics(
                        lines = text.lines().map { LyricLine(null, it) },
                        synced = false,
                    ),
                )
            }
        }
    }

class KtorNavidromeClient(
    private val httpClient: HttpClient,
) : NavidromeClient {

    private suspend fun request(
        server: MusicServer,
        credentials: Credentials,
        method: String,
        extra: List<Pair<String, String>> = emptyList(),
    ): NavidromeResult<String> {
        val url = "${server.baseUrl.trimEnd('/')}/rest/$method.view"
        return try {
            val response = httpClient.submitForm(
                url = url,
                formParameters = parameters {
                    extra.forEach { (key, value) -> append(key, value) }
                    authParameters(credentials, randomSalt()).forEach { (key, value) ->
                        append(key, value)
                    }
                },
            )
            NavidromeResult.Success(response.bodyAsText())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Do not include the request URL or parameters here: they carry
            // authentication material (spec section 8.2).
            NavidromeResult.Failure("서버에 연결할 수 없습니다. 주소와 네트워크를 확인해 주세요.")
        }
    }

    private suspend fun <T> call(
        server: MusicServer,
        credentials: Credentials,
        method: String,
        extra: List<Pair<String, String>> = emptyList(),
        parse: (String) -> NavidromeResult<T>,
    ): NavidromeResult<T> =
        when (val body = request(server, credentials, method, extra)) {
            is NavidromeResult.Failure -> body
            is NavidromeResult.Success -> parse(body.value)
        }

    private suspend fun <T> call(
        server: MusicServer,
        credentials: Credentials,
        method: String,
        extra: Map<String, String>,
        parse: (String) -> NavidromeResult<T>,
    ): NavidromeResult<T> =
        call(server, credentials, method, extra.entries.map { it.key to it.value }, parse)

    override suspend fun ping(
        server: MusicServer,
        credentials: Credentials,
    ): NavidromeResult<ServerInfo> =
        call(server, credentials, "ping", parse = ::parsePingResponse)

    override suspend fun getAlbumList(
        server: MusicServer,
        credentials: Credentials,
        type: AlbumListType,
        size: Int,
        offset: Int,
    ): NavidromeResult<List<Album>> = call(
        server, credentials, "getAlbumList2",
        extra = mapOf(
            "type" to type.apiValue,
            "size" to size.toString(),
            "offset" to offset.toString(),
        ),
        parse = ::parseAlbumListResponse,
    )

    override suspend fun getArtists(
        server: MusicServer,
        credentials: Credentials,
    ): NavidromeResult<List<Artist>> =
        call(server, credentials, "getArtists", parse = ::parseArtistsResponse)

    override suspend fun getArtist(
        server: MusicServer,
        credentials: Credentials,
        artistId: String,
    ): NavidromeResult<ArtistDetail> = call(
        server, credentials, "getArtist",
        extra = mapOf("id" to artistId),
        parse = ::parseArtistDetailResponse,
    )

    override suspend fun getAlbum(
        server: MusicServer,
        credentials: Credentials,
        albumId: String,
    ): NavidromeResult<AlbumDetail> = call(
        server, credentials, "getAlbum",
        extra = mapOf("id" to albumId),
        parse = ::parseAlbumDetailResponse,
    )

    override suspend fun search(
        server: MusicServer,
        credentials: Credentials,
        query: String,
        artistCount: Int,
        albumCount: Int,
        songCount: Int,
    ): NavidromeResult<SearchResults> = call(
        server, credentials, "search3",
        extra = mapOf(
            "query" to query,
            "artistCount" to artistCount.toString(),
            "albumCount" to albumCount.toString(),
            "songCount" to songCount.toString(),
        ),
        parse = ::parseSearchResponse,
    )

    override suspend fun getSong(
        server: MusicServer,
        credentials: Credentials,
        trackId: String,
    ): NavidromeResult<Track> = call(
        server, credentials, "getSong",
        extra = mapOf("id" to trackId),
        parse = ::parseSongResponse,
    )

    override suspend fun getSimilarSongs(
        server: MusicServer,
        credentials: Credentials,
        trackId: String,
        count: Int,
    ): NavidromeResult<List<Track>> = call(
        server, credentials, "getSimilarSongs2",
        extra = mapOf(
            "id" to trackId,
            "count" to count.toString(),
        ),
        parse = { body -> parseSongListResponse(body, "similarSongs2", "similarSongs") },
    )

    override suspend fun getRandomSongs(
        server: MusicServer,
        credentials: Credentials,
        count: Int,
        genre: String?,
    ): NavidromeResult<List<Track>> = call(
        server, credentials, "getRandomSongs",
        extra = buildMap {
            put("size", count.toString())
            if (!genre.isNullOrBlank()) put("genre", genre)
        },
        parse = { body -> parseSongListResponse(body, "randomSongs") },
    )

    override suspend fun getStarred(
        server: MusicServer,
        credentials: Credentials,
    ): NavidromeResult<Starred> =
        call(server, credentials, "getStarred2", parse = ::parseStarredResponse)

    override suspend fun setTrackStarred(
        server: MusicServer,
        credentials: Credentials,
        trackId: String,
        starred: Boolean,
    ): NavidromeResult<Unit> = call(
        server, credentials, if (starred) "star" else "unstar",
        extra = mapOf("id" to trackId),
        parse = ::parseOkResponse,
    )

    override suspend fun getPlaylists(
        server: MusicServer,
        credentials: Credentials,
    ): NavidromeResult<List<Playlist>> =
        call(server, credentials, "getPlaylists", parse = ::parsePlaylistsResponse)

    override suspend fun getPlaylist(
        server: MusicServer,
        credentials: Credentials,
        playlistId: String,
    ): NavidromeResult<PlaylistDetail> = call(
        server, credentials, "getPlaylist",
        extra = mapOf("id" to playlistId),
        parse = ::parsePlaylistDetailResponse,
    )

    override suspend fun createPlaylist(
        server: MusicServer,
        credentials: Credentials,
        name: String,
        songIds: List<String>,
    ): NavidromeResult<PlaylistDetail> = call(
        server, credentials, "createPlaylist",
        extra = listOf("name" to name) + songIds.map { "songId" to it },
        parse = ::parsePlaylistDetailResponse,
    )

    override suspend fun updatePlaylist(
        server: MusicServer,
        credentials: Credentials,
        playlistId: String,
        name: String?,
        comment: String?,
        public: Boolean?,
        songIdsToAdd: List<String>,
        songIndexesToRemove: List<Int>,
    ): NavidromeResult<Unit> {
        val extra = mutableListOf("playlistId" to playlistId)
        if (name != null) extra += "name" to name
        if (comment != null) extra += "comment" to comment
        if (public != null) extra += "public" to public.toString()
        songIdsToAdd.forEach { extra += "songIdToAdd" to it }
        songIndexesToRemove.forEach { extra += "songIndexToRemove" to it.toString() }
        return call(server, credentials, "updatePlaylist", extra = extra, parse = ::parseOkResponse)
    }

    override suspend fun deletePlaylist(
        server: MusicServer,
        credentials: Credentials,
        playlistId: String,
    ): NavidromeResult<Unit> = call(
        server, credentials, "deletePlaylist",
        extra = mapOf("id" to playlistId),
        parse = ::parseOkResponse,
    )


    override suspend fun getLyrics(
        server: MusicServer,
        credentials: Credentials,
        track: Track,
    ): NavidromeResult<Lyrics?> {
        val structured = call(
            server, credentials, "getLyricsBySongId",
            extra = mapOf("id" to track.id),
            parse = ::parseStructuredLyricsResponse,
        )
        if (structured is NavidromeResult.Success && structured.value != null) {
            return structured
        }
        // Fallback: classic artist/title lookup (plain text). Also
        // covers servers without the OpenSubsonic endpoint.
        val artist = track.artist
        if (artist.isNullOrBlank()) return NavidromeResult.Success(null)
        return call(
            server, credentials, "getLyrics",
            extra = mapOf("artist" to artist, "title" to track.title),
            parse = ::parsePlainLyricsResponse,
        )
    }

    override suspend fun scrobble(
        server: MusicServer,
        credentials: Credentials,
        trackId: String,
        submission: Boolean,
        timeMs: Long,
    ): NavidromeResult<Unit> = call(
        server, credentials, "scrobble",
        extra = mapOf(
            "id" to trackId,
            "time" to timeMs.toString(),
            "submission" to submission.toString(),
        ),
        parse = ::parseOkResponse,
    )

    override fun downloadUrl(
        server: MusicServer,
        credentials: Credentials,
        trackId: String,
    ): String = buildDownloadUrl(server, credentials, trackId, randomSalt())

    override fun streamUrl(
        server: MusicServer,
        credentials: Credentials,
        trackId: String,
        maxBitRateKbps: Int?,
    ): String = buildStreamUrl(server, credentials, trackId, maxBitRateKbps, randomSalt())

    override fun coverArtUrl(
        server: MusicServer,
        credentials: Credentials,
        coverArtId: String,
        sizePx: Int,
    ): String = buildCoverArtUrl(server, credentials, coverArtId, sizePx, randomSalt())

    override fun close() {
        httpClient.close()
    }
}

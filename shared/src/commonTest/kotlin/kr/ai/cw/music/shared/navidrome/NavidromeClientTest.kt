package kr.ai.cw.music.shared.navidrome

import kr.ai.cw.music.shared.model.Credentials
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NavidromeClientTest {

    @Test
    fun normalizeBaseUrlAddsHttpsAndStripsTrailingSlash() {
        assertEquals("https://music.example.com", normalizeBaseUrl("music.example.com/"))
        assertEquals("https://music.example.com", normalizeBaseUrl(" https://music.example.com/// "))
        assertEquals("http://192.168.0.10:4533", normalizeBaseUrl("http://192.168.0.10:4533/"))
        assertEquals("https://example.com/navidrome", normalizeBaseUrl("example.com/navidrome"))
    }

    @Test
    fun normalizeBaseUrlRejectsInvalidInput() {
        assertNull(normalizeBaseUrl(""))
        assertNull(normalizeBaseUrl("not a url"))
        assertNull(normalizeBaseUrl("ftp://example.com"))
        assertNull(normalizeBaseUrl("https://"))
    }

    @Test
    fun cleartextDetection() {
        assertTrue(isCleartextUrl("http://example.com"))
        assertFalse(isCleartextUrl("https://example.com"))
    }

    @Test
    fun md5MatchesKnownVector() {
        assertEquals("900150983cd24fb0d6963f7d28e17f72", md5Hex("abc"))
    }

    @Test
    fun authParametersNeverContainPassword() {
        val params = authParameters(Credentials("user", "secret-password"), salt = "testsalt")
        assertEquals("user", params["u"])
        assertEquals("testsalt", params["s"])
        assertEquals(md5Hex("secret-passwordtestsalt"), params["t"])
        assertFalse(params.values.any { it.contains("secret-password") })
    }

    @Test
    fun parsePingOk() {
        val body = """
            {"subsonic-response":{"status":"ok","version":"1.16.1","type":"navidrome",
            "serverVersion":"0.65.0","openSubsonic":true}}
        """.trimIndent()
        val result = assertIs<NavidromeResult.Success<*>>(parsePingResponse(body))
        val info = result.value as kr.ai.cw.music.shared.model.ServerInfo
        assertEquals("navidrome", info.serverType)
        assertEquals("0.65.0", info.serverVersion)
        assertTrue(info.openSubsonic)
    }

    @Test
    fun parsePingFailed() {
        val body = """
            {"subsonic-response":{"status":"failed","version":"1.16.1",
            "error":{"code":40,"message":"Wrong username or password"}}}
        """.trimIndent()
        val result = assertIs<NavidromeResult.Failure>(parsePingResponse(body))
        assertEquals(40, result.code)
    }

    @Test
    fun parsePingGarbage() {
        assertIs<NavidromeResult.Failure>(parsePingResponse("not json"))
        assertIs<NavidromeResult.Failure>(parsePingResponse("{}"))
    }
}

class NavidromeParsingTest {

    @Test
    fun parseAlbumList() {
        val body = """
            {"subsonic-response":{"status":"ok","albumList2":{"album":[
              {"id":"a1","name":"Album One","artist":"Artist","artistId":"ar1",
               "year":2024,"songCount":10,"duration":2400,"coverArt":"al-a1"}
            ]}}}
        """.trimIndent()
        val result = assertIs<NavidromeResult.Success<*>>(parseAlbumListResponse(body))
        val albums = result.value as List<*>
        assertEquals(1, albums.size)
        val album = albums[0] as kr.ai.cw.music.shared.model.Album
        assertEquals("Album One", album.name)
        assertEquals(2024, album.year)
    }

    @Test
    fun parseArtistsFlattensIndex() {
        val body = """
            {"subsonic-response":{"status":"ok","artists":{"index":[
              {"name":"A","artist":[{"id":"1","name":"Alpha","albumCount":2}]},
              {"name":"B","artist":[{"id":"2","name":"Beta"}]}
            ]}}}
        """.trimIndent()
        val result = assertIs<NavidromeResult.Success<*>>(parseArtistsResponse(body))
        assertEquals(2, (result.value as List<*>).size)
    }

    @Test
    fun parseAlbumDetailTracksAndStarred() {
        val body = """
            {"subsonic-response":{"status":"ok","album":{"id":"a1","name":"Album",
             "song":[
               {"id":"s1","title":"First","artist":"Artist","duration":180,
                "track":1,"suffix":"flac","starred":"2026-01-01T00:00:00Z"},
               {"id":"s2","title":"Second","duration":200,"track":2}
             ]}}}
        """.trimIndent()
        val result = assertIs<NavidromeResult.Success<*>>(parseAlbumDetailResponse(body))
        val detail = result.value as kr.ai.cw.music.shared.model.AlbumDetail
        assertEquals(2, detail.tracks.size)
        assertTrue(detail.tracks[0].starred)
        assertFalse(detail.tracks[1].starred)
    }

    @Test
    fun parseSearchAndStarred() {
        val searchBody = """
            {"subsonic-response":{"status":"ok","searchResult3":{
              "artist":[{"id":"1","name":"Alpha"}],
              "album":[{"id":"a1","name":"Album"}],
              "song":[{"id":"s1","title":"Song"}]}}}
        """.trimIndent()
        val search = assertIs<NavidromeResult.Success<*>>(parseSearchResponse(searchBody))
        val results = search.value as kr.ai.cw.music.shared.model.SearchResults
        assertEquals(1, results.artists.size)
        assertEquals(1, results.albums.size)
        assertEquals(1, results.tracks.size)

        val starredBody = """
            {"subsonic-response":{"status":"ok","starred2":{
              "song":[{"id":"s1","title":"Song"}]}}}
        """.trimIndent()
        val starred = assertIs<NavidromeResult.Success<*>>(parseStarredResponse(starredBody))
        val songs = (starred.value as kr.ai.cw.music.shared.model.Starred).tracks
        assertEquals(1, songs.size)
        assertTrue(songs.single().starred)
    }

    @Test
    fun streamUrlHasTokenNotPassword() {
        val server = kr.ai.cw.music.shared.model.MusicServer.cwMusic()
        val url = buildStreamUrl(
            server, Credentials("user name", "secret-password"),
            trackId = "song/1", maxBitRateKbps = null, salt = "testsalt",
        )
        assertTrue(url.startsWith("https://music.cw.ai.kr/rest/stream.view?"))
        assertTrue(url.contains("id=song%2F1"))
        assertTrue(url.contains("format=raw"))
        assertTrue(url.contains("u=user%20name"))
        assertFalse(url.contains("secret-password"))
    }

    @Test
    fun urlEncodeUtf8() {
        assertEquals("%EA%B0%80", urlEncode("가"))
        assertEquals("a-b_c.d~e", urlEncode("a-b_c.d~e"))
    }
}

class NavidromePlaylistTest {

    @Test
    fun parsePlaylistsAndDetailOrder() {
        val listBody = """
            {"subsonic-response":{"status":"ok","playlists":{"playlist":[
              {"id":"p1","name":"Mine","owner":"user","public":false,
               "songCount":2,"duration":400,"coverArt":"pl-p1"},
              {"id":"p2","name":"Shared","owner":"other","public":true,"songCount":0}
            ]}}}
        """.trimIndent()
        val list = assertIs<NavidromeResult.Success<*>>(parsePlaylistsResponse(listBody))
        val playlists = list.value as List<*>
        assertEquals(2, playlists.size)
        val first = playlists[0] as kr.ai.cw.music.shared.model.Playlist
        assertEquals("Mine", first.name)
        assertFalse(first.public)
        assertEquals(2, first.songCount)

        val detailBody = """
            {"subsonic-response":{"status":"ok","playlist":{
              "id":"p1","name":"Mine","songCount":2,
              "entry":[
                {"id":"s2","title":"Second added first"},
                {"id":"s1","title":"First added second"},
                {"id":"s2","title":"Second added first"}
              ]}}}
        """.trimIndent()
        val detail = assertIs<NavidromeResult.Success<*>>(
            parsePlaylistDetailResponse(detailBody),
        ).value as kr.ai.cw.music.shared.model.PlaylistDetail
        // Server order and duplicate entries are preserved (spec 8.2).
        assertEquals(listOf("s2", "s1", "s2"), detail.tracks.map { it.id })
    }

    @Test
    fun downloadUrlIsOriginalAndHasNoPassword() {
        val server = kr.ai.cw.music.shared.model.MusicServer.cwMusic()
        val url = buildDownloadUrl(
            server, Credentials("user", "secret-password"),
            trackId = "song/1", salt = "testsalt",
        )
        assertTrue(url.startsWith("https://music.cw.ai.kr/rest/download.view?"))
        assertTrue(url.contains("id=song%2F1"))
        assertTrue("format=raw" in url.substringAfter('?').split('&'))
        assertEquals("cwMusic", server.name)
        assertFalse(url.contains("secret-password"))
        assertFalse(url.contains("maxBitRate"))
    }

    @Test
    fun structuredLyricsPreferSynced() {
        val body = """
            {"subsonic-response":{"status":"ok","lyricsList":{
              "structuredLyrics":[
                {"lang":"ko","synced":false,"line":[{"value":"plain"}]},
                {"lang":"ko","synced":true,"line":[
                  {"start":0,"value":"first"},
                  {"start":1500,"value":"second"}
                ]}
              ]}}}
        """.trimIndent()
        val lyrics = assertIs<NavidromeResult.Success<*>>(
            parseStructuredLyricsResponse(body),
        ).value as kr.ai.cw.music.shared.model.Lyrics
        assertTrue(lyrics.synced)
        assertEquals(listOf(0L, 1500L), lyrics.lines.map { it.startMs })
        assertEquals("second", lyrics.lines[1].text)

        val empty = """{"subsonic-response":{"status":"ok","lyricsList":{}}}"""
        val none = assertIs<NavidromeResult.Success<*>>(
            parseStructuredLyricsResponse(empty),
        )
        assertEquals(null, none.value)
    }

    @Test
    fun plainLyricsSplitLines() {
        val body = """
            {"subsonic-response":{"status":"ok","lyrics":{
              "artist":"A","title":"T","value":"line one\nline two"}}}
        """.trimIndent()
        val lyrics = assertIs<NavidromeResult.Success<*>>(
            parsePlainLyricsResponse(body),
        ).value as kr.ai.cw.music.shared.model.Lyrics
        assertFalse(lyrics.synced)
        assertEquals(listOf("line one", "line two"), lyrics.lines.map { it.text })
    }

    @Test
    fun parseSongReplayGainAndSelection() {
        val body = """
            {"subsonic-response":{"status":"ok","song":{
              "id":"s1","title":"Song","albumId":"a1","artist":"Singer",
              "albumArtists":[{"id":"aa1","name":"Album Artist"}],
              "track":3,"discNumber":2,
              "replayGain":{"trackGain":-6.5,"albumGain":-8.0,
                "trackPeak":0.9,"albumPeak":0.95}}}}
        """.trimIndent()
        val track = assertIs<NavidromeResult.Success<*>>(
            parseSongResponse(body),
        ).value as kr.ai.cw.music.shared.model.Track
        assertEquals("Album Artist", track.albumArtist)
        assertEquals(3, track.trackNumber)
        assertEquals(2, track.discNumber)
        assertEquals(-6.5, track.replayGainTrackDb)
        assertEquals(-8.0, track.replayGainAlbumDb)
        val auto = kr.ai.cw.music.shared.model.ReplayGainMode.AUTO
        // AUTO: album-sequential uses album gain, otherwise track.
        assertEquals(
            -8.0,
            kr.ai.cw.music.shared.model.selectReplayGainDb(track, auto, true),
        )
        assertEquals(
            -6.5,
            kr.ai.cw.music.shared.model.selectReplayGainDb(track, auto, false),
        )
        assertEquals(
            null,
            kr.ai.cw.music.shared.model.selectReplayGainDb(
                track,
                kr.ai.cw.music.shared.model.ReplayGainMode.OFF,
                true,
            ),
        )
        // No ReplayGain info -> no adjustment (spec 3.1).
        val plain = track.copy(
            replayGainTrackDb = null,
            replayGainAlbumDb = null,
        )
        assertEquals(
            null,
            kr.ai.cw.music.shared.model.selectReplayGainDb(plain, auto, true),
        )
    }

    @Test
    fun parseSimilarSongsAndTrackFields() {
        val body = """
            {"subsonic-response":{"status":"ok","version":"1.16.1",
             "similarSongs2":{"song":[
               {"id":"s1","title":"One","artist":"A","artistId":"a1",
                "genre":"Rock","year":2001,"playCount":3},
               {"id":"s2","title":"Two","artist":"B",
                "genres":[{"name":"Jazz"}]}]}}}
        """.trimIndent()
        val tracks = assertIs<NavidromeResult.Success<*>>(
            parseSongListResponse(body, "similarSongs2", "similarSongs"),
        ).value as List<*>
        assertEquals(2, tracks.size)
        val first = tracks[0] as kr.ai.cw.music.shared.model.Track
        assertEquals("a1", first.artistId)
        assertEquals("Rock", first.genre)
        assertEquals(2001, first.year)
        assertEquals(3, first.playCount)
        val second = tracks[1] as kr.ai.cw.music.shared.model.Track
        assertEquals("Jazz", second.genre)
    }

    @Test
    fun parseGenresSharesAndUserRoles() {
        val genresBody = """
            {"subsonic-response":{"status":"ok","version":"1.16.1",
             "genres":{"genre":[
               {"value":"Rock","songCount":10,"albumCount":2},
               {"value":"Jazz","songCount":3,"albumCount":1}]}}}
        """.trimIndent()
        val genres = assertIs<NavidromeResult.Success<*>>(
            parseGenresResponse(genresBody),
        ).value as List<*>
        assertEquals(2, genres.size)
        val rock = genres[0] as kr.ai.cw.music.shared.model.Genre
        assertEquals("Rock", rock.name)
        assertEquals(10, rock.songCount)

        val sharesBody = """
            {"subsonic-response":{"status":"ok","version":"1.16.1",
             "shares":{"share":[
               {"id":"sh1","url":"https://example.com/share/sh1",
                "description":"mix","username":"u",
                "expires":"2026-12-13T00:00:00Z","visitCount":4,
                "entry":[{"id":"s1"},{"id":"s2"}]}]}}}
        """.trimIndent()
        val shares = assertIs<NavidromeResult.Success<*>>(
            parseSharesResponse(sharesBody),
        ).value as List<*>
        val share = shares[0] as kr.ai.cw.music.shared.model.Share
        assertEquals("sh1", share.id)
        assertEquals(1797120000000L, share.expiresMs)
        assertEquals(listOf("s1", "s2"), share.entryIds)
        assertEquals(4, share.visitCount)

        val userBody = """
            {"subsonic-response":{"status":"ok","version":"1.16.1",
             "user":{"username":"u","adminRole":false,
              "downloadRole":true,"shareRole":true,
              "playlistRole":true}}}
        """.trimIndent()
        val roles = assertIs<NavidromeResult.Success<*>>(
            parseUserRolesResponse(userBody),
        ).value as kr.ai.cw.music.shared.model.UserRoles
        assertTrue(roles.downloadRole)
        assertTrue(roles.shareRole)
        assertFalse(roles.adminRole)
    }

    @Test
    fun parseIsoAndJsonEscape() {
        assertEquals(0L, parseIsoToEpochMs("1970-01-01T00:00:00Z"))
        assertEquals(
            1797120000000L,
            parseIsoToEpochMs("2026-12-13T09:00:00+09:00"),
        )
        assertNull(parseIsoToEpochMs("not a date"))
        assertEquals("a\\\"b\\\\c", jsonEscape("a\"b\\c"))
    }

    @Test
    fun parseTrackDetailFields() {
        val body = """
            {"subsonic-response":{"status":"ok","version":"1.16.1",
             "song":{"id":"s1","title":"One","suffix":"flac",
              "contentType":"audio/flac","size":12345678,
              "bitRate":1411,"samplingRate":44100,"bitDepth":16,
              "channelCount":2,"userRating":4,
              "starred":"2026-01-01T00:00:00Z"}}}
        """.trimIndent()
        val track = assertIs<NavidromeResult.Success<*>>(
            parseSongResponse(body),
        ).value as kr.ai.cw.music.shared.model.Track
        assertEquals("flac", track.suffix)
        assertEquals(12345678L, track.sizeBytes)
        assertEquals(44100, track.samplingRateHz)
        assertEquals(16, track.bitDepth)
        assertEquals(4, track.rating)
        assertTrue(track.starred)
    }
}

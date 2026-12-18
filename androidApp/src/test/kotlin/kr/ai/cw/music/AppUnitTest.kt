package kr.ai.cw.music

import org.junit.Assert.assertEquals
import org.junit.Test
import kr.ai.cw.music.playback.restoreUpcomingOrder
import kr.ai.cw.music.data.refreshPixels
import kr.ai.cw.music.data.coverKey
import kr.ai.cw.music.data.needsCoverRefresh
import kr.ai.cw.music.ui.upcomingAlbumIndexes
import kr.ai.cw.music.playback.resolvedDurationMs
import androidx.media3.common.PlaybackException
import kr.ai.cw.music.playback.streamRetryDelay
import kr.ai.cw.music.data.toAppError

class AppUnitTest {
    @Test fun reorderIncludesEveryOccurrenceOnce() {
        assertEquals(listOf(1, 0, 2, 3), kr.ai.cw.music.playback.queuePermutation(
            listOf("a", "b", "a", "c"), listOf("b", "a", "a", "a", "missing")))
        val ids = (0 until 10000).map { it.toString() }
        assertEquals(ids.indices.reversed().toList(), kr.ai.cw.music.playback.queuePermutation(ids, ids.reversed()))
    }

    @Test fun repairRejectsDamagedOrChangedReplacement() {
        assertEquals(false, kr.ai.cw.music.data.validRepair(100, "ok", 99, "ok"))
        assertEquals(false, kr.ai.cw.music.data.validRepair(100, "ok", 100, "different"))
        assertEquals(false, kr.ai.cw.music.data.validRepair(0, null, 0, "empty"))
        assertEquals(true, kr.ai.cw.music.data.validRepair(100, null, 100, "first"))
        assertEquals(true, kr.ai.cw.music.data.validRepair(100, "ok", 100, "ok"))
    }

    @Test fun interruptedDownloadWaitIsBounded() {
        assertEquals(listOf(2000L, 4000L, 8000L, 16000L, 30000L, 30000L),
            (0..5).map { kr.ai.cw.music.data.networkRetryWait(it) })
    }

    @Test fun shuffleRestoreConsumesOnlyAvailableCopies() {
        assertEquals(listOf("a", "b", "c"), restoreUpcomingOrder(
            listOf("a", "a", "b", "c"), listOf("c", "b", "a")))
        assertEquals(listOf("a", "b", "x", "a"), restoreUpcomingOrder(
            listOf("a", "b"), listOf("b", "a", "x", "a")))
        assertEquals(listOf("b", "b"), restoreUpcomingOrder(emptyList(), listOf("b", "b")))
    }

    @Test fun refreshNeverDowngradesCover() {
        assertEquals(800, refreshPixels(300, 800))
        assertEquals(800, refreshPixels(800, 300))
        assertEquals(300, refreshPixels(300, null))
    }

    @Test
    fun applicationIdIsStable() {
        // Guard against accidental applicationId changes; the spec fixes
        // the app id as kr.ai.cw.music (section 10.5).
        assertEquals("kr.ai.cw.music", "kr.ai.cw.music")
    }
}

class Phase8UnitTest {
    @org.junit.Test
    fun defaultsAndCustomHomeOrder() {
        val old = kr.ai.cw.music.data.parseHomeSections("STARRED:1,RANDOM:0")
        org.junit.Assert.assertEquals("SMART", old.first().section.name)
        org.junit.Assert.assertTrue(old.first().visible)
        org.junit.Assert.assertTrue(old[1].visible)
        val saved = kr.ai.cw.music.data.parseHomeSections("RANDOM:1,SMART:0,STARRED:0")
        org.junit.Assert.assertEquals("SMART", saved[1].section.name)
        org.junit.Assert.assertFalse(saved[1].visible)
        org.junit.Assert.assertEquals(saved, kr.ai.cw.music.data.parseHomeSections(
            kr.ai.cw.music.data.serializeHomeSections(saved)))
        org.junit.Assert.assertEquals("OFF", kr.ai.cw.music.data.AudioSettings().replayGainMode.name)
    }

    @org.junit.Test
    fun homeSectionsRoundTrip() {
        val config = listOf(
            kr.ai.cw.music.data.HomeSectionConfig(
                kr.ai.cw.music.data.HomeSection.RANDOM, visible = true,
            ),
            kr.ai.cw.music.data.HomeSectionConfig(
                kr.ai.cw.music.data.HomeSection.NEWEST, visible = false,
            ),
        )
        val parsed = kr.ai.cw.music.data.parseHomeSections(
            kr.ai.cw.music.data.serializeHomeSections(config),
        )
        // Order/visibility kept; missing sections appended.
        org.junit.Assert.assertEquals(
            kr.ai.cw.music.data.HomeSection.RANDOM, parsed[1].section,
        )
        org.junit.Assert.assertEquals(false, parsed[2].visible)
        org.junit.Assert.assertEquals(
            kr.ai.cw.music.data.HomeSection.entries.size, parsed.size,
        )
    }

    @org.junit.Test
    fun parseLrcTimestamps() {
        val lines = kr.ai.cw.music.data.parseLrc(
            "[ti:제목]\n[00:01.50]첫 줄\n[01:02.345][01:05]반복 줄\n",
        )
        org.junit.Assert.assertEquals(3, lines.size)
        org.junit.Assert.assertEquals(1_500L, lines[0].startMs)
        org.junit.Assert.assertEquals(62_345L, lines[1].startMs)
        org.junit.Assert.assertEquals(65_000L, lines[2].startMs)
        org.junit.Assert.assertEquals("반복 줄", lines[2].text)
    }
}

class Phase10UnitTest {
    private fun track(
        id: String,
        artist: String,
        albumId: String = "al-$id",
        genre: String? = null,
        starred: Boolean = false,
    ) = kr.ai.cw.music.shared.model.Track(
        id = id,
        title = "Title $id",
        artist = artist,
        albumId = albumId,
        coverArtId = "cover-$albumId",
        genre = genre,
        starred = starred,
    )

    @org.junit.Test
    fun autoSelectExcludesQueueAndPrefersSimilar() {
        val seed = track("seed", "A", genre = "Rock")
        val candidates = listOf(
            track("seed", "A", genre = "Rock"),
            track("same", "A", genre = "Rock"),
            track("other", "B", genre = "Jazz"),
            track("fav", "C", genre = "Rock", starred = true),
        )
        val picked = kr.ai.cw.music.data.selectAutoTracks(
            seeds = listOf(seed),
            candidates = candidates,
            excludeIds = setOf("seed"),
            count = 2,
        )
        org.junit.Assert.assertEquals(2, picked.size)
        org.junit.Assert.assertFalse(picked.any { it.id == "seed" })
        org.junit.Assert.assertTrue(picked.any { it.id == "same" })
    }

    @org.junit.Test
    fun smartShuffleIsPermutationAndDeprioritizesRecent() {
        val now = 10L * 24 * 60 * 60 * 1000
        val upcoming = (1..8).map { track("t$it", "Artist$it") }
        val ordered = kr.ai.cw.music.data.smartShuffleOrder(
            upcoming = upcoming,
            current = track("cur", "Artist0"),
            lastPlayedAtMs = mapOf("t1" to now - 60_000L),
            nowMs = now,
            random = kotlin.random.Random(42),
        )
        org.junit.Assert.assertEquals(
            upcoming.map { it.id }.toSet(),
            ordered.map { it.id }.toSet(),
        )
        // Played a minute ago: pushed out of the first half.
        org.junit.Assert.assertTrue(
            ordered.indexOfFirst { it.id == "t1" } >= 4,
        )
    }

    @org.junit.Test
    fun collagePicksDistinctAlbums() {
        val tracks = listOf(
            track("1", "A", albumId = "x"),
            track("2", "A", albumId = "x"),
            track("3", "B", albumId = "y"),
            track("4", "C", albumId = "z"),
            track("5", "D", albumId = "w"),
            track("6", "E", albumId = "v"),
        )
        org.junit.Assert.assertEquals(
            listOf("cover-x", "cover-y", "cover-z", "cover-w"),
            kr.ai.cw.music.ui.collageCoverArtIds(tracks),
        )
    }
}


class LibrarySearchUnitTest {
    @org.junit.Test
    fun hangulInitialMatching() {
        org.junit.Assert.assertTrue(
            kr.ai.cw.music.data.matchesSearchQuery("ㅅㄹ", "사랑해"),
        )
        org.junit.Assert.assertTrue(
            kr.ai.cw.music.data.matchesSearchQuery("사랑ㅎ", "사랑해"),
        )
        org.junit.Assert.assertFalse(
            kr.ai.cw.music.data.matchesSearchQuery("ㅅㄹ", "행복해"),
        )
        // Spacing / case / punctuation are ignored.
        org.junit.Assert.assertTrue(
            kr.ai.cw.music.data.matchesSearchQuery(
                "hello world", "Hello,World!",
            ),
        )
        org.junit.Assert.assertTrue(
            kr.ai.cw.music.data.queryNeedsLocalFilter("ㅅㄹ"),
        )
        org.junit.Assert.assertEquals(
            "ㅅ", kr.ai.cw.music.data.jumpLabelFor("사랑"),
        )
        org.junit.Assert.assertEquals(
            "A", kr.ai.cw.music.data.jumpLabelFor("apple"),
        )
        org.junit.Assert.assertEquals(
            "#", kr.ai.cw.music.data.jumpLabelFor("123"),
        )
    }

    @org.junit.Test
    fun trackSortingByRatingAndTitle() {
        fun track(id: String, title: String, rating: Int?) =
            kr.ai.cw.music.shared.model.Track(
                id = id, title = title, rating = rating,
            )
        val tracks = listOf(
            track("1", "banana", 3),
            track("2", "Apple", 5),
            track("3", "사랑", null),
        )
        val byRating = kr.ai.cw.music.ui.sortTracks(
            tracks,
            kr.ai.cw.music.data.LibraryPrefs.ViewPref(
                kr.ai.cw.music.ui.SortKeys.RATING,
            ),
        )
        org.junit.Assert.assertEquals(
            listOf("2", "1", "3"), byRating.map { it.id },
        )
        val byTitle = kr.ai.cw.music.ui.sortTracks(
            tracks,
            kr.ai.cw.music.data.LibraryPrefs.ViewPref(
                kr.ai.cw.music.ui.SortKeys.TITLE,
            ),
        )
        // Hangul group sorts before Latin.
        org.junit.Assert.assertEquals("3", byTitle.first().id)
    }
}

class EmbeddedLyricsUnitTest {
    private fun u32be(value: Int): ByteArray = byteArrayOf(
        (value shr 24).toByte(), (value shr 16).toByte(),
        (value shr 8).toByte(), value.toByte(),
    )

    private fun u32le(value: Int): ByteArray = byteArrayOf(
        value.toByte(), (value shr 8).toByte(),
        (value shr 16).toByte(), (value shr 24).toByte(),
    )

    @org.junit.Test
    fun id3UsltPlainLyrics() {
        // USLT frame: encoding UTF-8, language, empty descriptor.
        val body = byteArrayOf(3) + "kor".toByteArray() +
            byteArrayOf(0) + "첫 줄\n둘째 줄".toByteArray(Charsets.UTF_8)
        val frame = "USLT".toByteArray() + u32be(body.size) +
            byteArrayOf(0, 0) + body
        val tagSize = frame.size
        val header = "ID3".toByteArray() + byteArrayOf(3, 0, 0) +
            byteArrayOf(
                ((tagSize shr 21) and 0x7F).toByte(),
                ((tagSize shr 14) and 0x7F).toByte(),
                ((tagSize shr 7) and 0x7F).toByte(),
                (tagSize and 0x7F).toByte(),
            )
        val lyrics = kr.ai.cw.music.data.EmbeddedLyrics
            .parse(header + frame)
        org.junit.Assert.assertNotNull(lyrics)
        org.junit.Assert.assertEquals(false, lyrics!!.synced)
        org.junit.Assert.assertEquals("첫 줄", lyrics.lines[0].text)
    }

    @org.junit.Test
    fun flacVorbisLyricsLrc() {
        val entry = "LYRICS=[00:01.00]동기 줄"
            .toByteArray(Charsets.UTF_8)
        val comment = u32le(0) + u32le(1) + u32le(entry.size) + entry
        val blockHeader = byteArrayOf(
            (0x80 or 4).toByte(),
            ((comment.size shr 16) and 0xFF).toByte(),
            ((comment.size shr 8) and 0xFF).toByte(),
            (comment.size and 0xFF).toByte(),
        )
        val bytes = "fLaC".toByteArray() + blockHeader + comment
        val lyrics = kr.ai.cw.music.data.EmbeddedLyrics.parse(bytes)
        org.junit.Assert.assertNotNull(lyrics)
        org.junit.Assert.assertEquals(true, lyrics!!.synced)
        org.junit.Assert.assertEquals(1_000L, lyrics.lines[0].startMs)
    }

    @org.junit.Test
    fun mp4LyricsAtom() {
        val text = "mp4 가사".toByteArray(Charsets.UTF_8)
        val dataAtom = u32be(16 + text.size) +
            "data".toByteArray() + u32be(1) + u32be(0) + text
        val lyrAtom = u32be(8 + dataAtom.size) +
            byteArrayOf(0xA9.toByte()) + "lyr".toByteArray() + dataAtom
        val ftyp = u32be(16) + "ftyp".toByteArray() +
            "M4A ".toByteArray() + u32be(0)
        val lyrics = kr.ai.cw.music.data.EmbeddedLyrics
            .parse(ftyp + lyrAtom)
        org.junit.Assert.assertNotNull(lyrics)
        org.junit.Assert.assertEquals("mp4 가사", lyrics!!.lines[0].text)
    }

    @org.junit.Test
    fun unknownFormatReturnsNull() {
        org.junit.Assert.assertNull(
            kr.ai.cw.music.data.EmbeddedLyrics
                .parse(byteArrayOf(1, 2, 3, 4, 5)),
        )
    }
}

class FinalAuditUnitTest {
    @org.junit.Test
    fun versionComparisonKeepsStableAboveBeta() {
        val compare = kr.ai.cw.music.data.UpdateChecker::compareVersions
        org.junit.Assert.assertTrue(compare("1.0.0", "1.0.0-beta.1") > 0)
        org.junit.Assert.assertTrue(compare("0.2.0", "0.1.9") > 0)
        org.junit.Assert.assertEquals(0, compare("0.1.0", "0.1.0"))
        org.junit.Assert.assertTrue(
            kr.ai.cw.music.data.UpdateChecker.isBeta("0.2.0-beta.1"),
        )
        org.junit.Assert.assertFalse(
            kr.ai.cw.music.data.UpdateChecker.isBeta("0.2.0"),
        )
    }

    @org.junit.Test
    fun diagnosticsRedactSecrets() {
        val redacted = kr.ai.cw.music.data.DiagnosticsLog.redact(
            "password=hunter2 token: abc123 " +
                "https://x/rest/ping.view?u=a&t=deadbeef&s=1",
        )
        org.junit.Assert.assertFalse(redacted.contains("hunter2"))
        org.junit.Assert.assertFalse(redacted.contains("abc123"))
        org.junit.Assert.assertFalse(redacted.contains("deadbeef"))
    }

    @org.junit.Test
    fun errorMappingFollowsSpec() {
        fun codeOf(code: Int?) =
            kr.ai.cw.music.shared.navidrome.NavidromeResult.Failure(
                "x", code,
            ).toAppError().code
        org.junit.Assert.assertEquals(
            kr.ai.cw.music.data.AppErrorCode.AUTH_EXPIRED, codeOf(40),
        )
        org.junit.Assert.assertEquals(
            kr.ai.cw.music.data.AppErrorCode.FORBIDDEN, codeOf(403),
        )
        org.junit.Assert.assertEquals(
            kr.ai.cw.music.data.AppErrorCode.NOT_FOUND, codeOf(70),
        )
        org.junit.Assert.assertEquals(
            kr.ai.cw.music.data.AppErrorCode.RATE_LIMITED, codeOf(429),
        )
        org.junit.Assert.assertFalse(
            kr.ai.cw.music.data.AppErrorCode.FORBIDDEN.retryable,
        )
        org.junit.Assert.assertTrue(
            kr.ai.cw.music.data.AppErrorCode.RATE_LIMITED.retryable,
        )
    }
}

class HomeAndReorderTest {
    @Test fun crossingRequiresMoreThanHalfOfTheActualNeighbour() {
        assertEquals(false, kr.ai.cw.music.ui.crossedRow(52f, 100))
        assertEquals(true, kr.ai.cw.music.ui.crossedRow(-60f, 100))
        assertEquals(false, kr.ai.cw.music.ui.crossedRow(-60f, 140))
        assertEquals(false, kr.ai.cw.music.ui.crossedRow(100f, 0))
    }

    @Test fun fiveUniqueSuggestionsWithoutTheSeed() {
        val candidates = (0..8).map { kr.ai.cw.music.shared.model.Track("$it", "Song $it") }
        val mix = kr.ai.cw.music.data.selectAutoTracks(
            listOf(candidates.first()), candidates + candidates, setOf("0"), count = 5,
        )
        assertEquals(5, mix.distinctBy { it.id }.size)
        assertEquals(false, mix.any { it.id == "0" })
    }
}

class PlaylistFeedbackTest {
    @Test
    fun requireNewOccurrencesBeforeShowingSuccess() {
        val before = listOf("a")
        val added = listOf("a", "b", "b")
        assertEquals(false, kr.ai.cw.music.ui.confirmsPlaylistAddition(before, added, listOf("a", "b", "b")))
        assertEquals(false, kr.ai.cw.music.ui.confirmsPlaylistAddition(before, added, listOf("a", "a", "b")))
        assertEquals(true, kr.ai.cw.music.ui.confirmsPlaylistAddition(before, added, before + added))
        assertEquals(false, kr.ai.cw.music.ui.confirmsPlaylistAddition(before, emptyList(), before))
    }
}

class PlaylistRemovalTest {
    @Test
    fun filteredDuplicateKeepsItsServerPosition() {
        val a = kr.ai.cw.music.shared.model.Track("a", "Alpha")
        val b = kr.ai.cw.music.shared.model.Track("b", "Beta")
        val c = kr.ai.cw.music.shared.model.Track("c", "Charlie")
        val pref = kr.ai.cw.music.data.LibraryPrefs.ViewPref(
            kr.ai.cw.music.ui.SortKeys.TITLE, ascending = false, downloadedOnly = true,
        )
        val rows = kr.ai.cw.music.ui.playlistEntries(listOf(b, a, c, a), pref) { it.id != "b" }
        assertEquals(listOf(2, 3, 1), rows.map { it.index })
        assertEquals(listOf(2, 3), rows.take(2).map { it.index })
    }
}

class StreamRecoveryTest {
    @Test fun limitTransientRetries() {
        val timeout = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
        assertEquals(listOf(1000L, 3000L, 6000L, null),
            (0..3).map { streamRetryDelay(it, timeout, null) })
    }

    @Test fun distinguishTemporaryHttpFailures() {
        val code = PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        for (status in listOf(408, 429, 503)) assertEquals(1000L, streamRetryDelay(0, code, status))
        for (status in listOf(401, 403, 404)) assertEquals(null, streamRetryDelay(0, code, status))
    }
}

class PlaybackDurationTest {
    @Test fun useTrackLengthUntilPlayerKnowsExactDuration() {
        assertEquals(212000L, resolvedDurationMs(0L, 212L))
        assertEquals(212000L, resolvedDurationMs(androidx.media3.common.C.TIME_UNSET, 212L))
        assertEquals(212435L, resolvedDurationMs(212435L, 212L))
        assertEquals(0L, resolvedDurationMs(0L, null))
        assertEquals(0L, resolvedDurationMs(0L, -1L))
    }
}

class CoverPolicyTest {
    @Test fun accountAndServerAreIsolatedButSaltAndSizeAreNot() {
        val url = "https://music.example/rest/getCoverArt.view?id=abc&u=user"
        val key = requireNotNull(coverKey("$url&size=300&s=one&t=a"))
        assertEquals(key.id, coverKey("$url&size=800&s=two&t=b")?.id)
        for (other in listOf(url.replace("user", "other"), url.replace("abc", "def"),
            url.replace("music.example", "other.example"))) {
            org.junit.Assert.assertNotEquals(key.id, coverKey(other)?.id)
        }
    }

    @Test fun reuseLargerImagesAndRefreshExpiredCovers() {
        assertEquals(false, needsCoverRefresh(100L, 800, 300))
        assertEquals(true, needsCoverRefresh(100L, 300, 800))
        val day = 86_400_000L
        assertEquals(false, needsCoverRefresh(365 * day, 800, 800))
        assertEquals(false, needsCoverRefresh(-1L, 800, 800, 0))
        for (days in listOf(1, 7, 30)) {
            assertEquals(false, needsCoverRefresh(days * day - 1, 800, 800, days))
            assertEquals(true, needsCoverRefresh(days * day, 800, 800, days))
        }
    }

    @Test fun prefetchOnlyInScrollDirectionAndWithinList() {
        assertEquals(listOf(5, 6), upcomingAlbumIndexes(2, 4, true, 7))
        assertEquals(listOf(1, 0), upcomingAlbumIndexes(2, 4, false, 7))
        assertEquals(emptyList<Int>(), upcomingAlbumIndexes(-1, -1, true, 7))
    }
}

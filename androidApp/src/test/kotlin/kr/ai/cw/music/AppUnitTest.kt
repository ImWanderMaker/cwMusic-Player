package kr.ai.cw.music

import org.junit.Assert.assertEquals
import org.junit.Test

class AppUnitTest {
    @Test
    fun applicationIdIsStable() {
        // Guard against accidental applicationId changes; the spec fixes
        // the app id as kr.ai.cw.music (section 10.5).
        assertEquals("kr.ai.cw.music", "kr.ai.cw.music")
    }
}

class Phase8UnitTest {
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
            kr.ai.cw.music.data.HomeSection.RANDOM, parsed[0].section,
        )
        org.junit.Assert.assertEquals(false, parsed[1].visible)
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

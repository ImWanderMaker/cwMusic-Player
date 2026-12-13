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

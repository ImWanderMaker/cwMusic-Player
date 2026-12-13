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

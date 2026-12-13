package kr.ai.cw.music.shared.model

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ListenClockTest {
    @Test
    fun pausesAndRebufferingDoNotCount() {
        var time = 0L
        val clock = ListenClock { time }
        clock.setPlaying(true)
        time = 30_000
        clock.setPlaying(false)
        time += 120_000
        assertFalse(clock.claim(180_000))
        clock.setPlaying(true)
        time += 59_999
        assertFalse(clock.claim(180_000))
        time++
        assertTrue(clock.claim(180_000))
        assertFalse(clock.claim(180_000))
    }

    @Test
    fun capAtFourMinutesAndResetEvenForSameTrack() {
        var time = 0L
        val clock = ListenClock { time }
        repeat(2) {
            clock.reset(true)
            time += 239_999
            assertFalse(clock.claim(600_000))
            time++
            assertTrue(clock.claim(600_000))
        }
    }
}

package kr.ai.cw.music.shared.model

/** One local playback occurrence. Use a monotonic clock, never the seek position. */
class ListenClock(private val now: () -> Long) {
    private var accumulated = 0L
    private var started: Long? = null
    private var counted = false

    fun reset(playing: Boolean) {
        accumulated = 0L
        started = if (playing) now() else null
        counted = false
    }

    fun setPlaying(playing: Boolean) {
        val since = started
        if (playing && since == null) started = now()
        if (!playing && since != null) {
            accumulated += now() - since
            started = null
        }
    }

    fun claim(durationMs: Long): Boolean {
        if (counted || durationMs <= 0) return false
        val elapsed = accumulated + (started?.let { now() - it } ?: 0L)
        if (elapsed < minOf((durationMs + 1) / 2, 240_000L)) return false
        counted = true
        return true
    }
}

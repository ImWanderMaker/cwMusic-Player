package kr.ai.cw.music.playback

import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import androidx.media3.exoplayer.ExoPlayer
import kotlin.math.log10
import kotlin.math.pow
import kr.ai.cw.music.data.AudioSettings
import kr.ai.cw.music.data.EQ_BAND_FREQUENCIES_HZ
import kr.ai.cw.music.shared.model.ReplayGainMode
import kr.ai.cw.music.shared.model.Track
import kr.ai.cw.music.shared.model.selectReplayGainDb
import kr.ai.cw.music.shared.model.selectReplayGainPeak

/**
 * Applies EQ + ReplayGain to the service player (spec 3.1, phase 6).
 *
 * Choice: platform audio-session effects instead of a Media3 audio
 * processor. A custom processor means intercepting every PCM buffer
 * (sample formats, channel counts, gapless boundaries) and is much
 * easier to get subtly wrong without local compilation; the
 * session [Equalizer] is a stable platform API. Trade-offs, stated
 * plainly:
 * - The device decides the real band count/frequencies (often 5).
 *   Our 10 model bands are mapped onto device bands by nearest
 *   center frequency, so adjacent model bands can land on the same
 *   device band (the later one wins). The stored setting stays
 *   10-band +/-12 dB as the spec says.
 * - Some devices/ROMs have no Equalizer or ignore it for some
 *   outputs; failures are swallowed and playback continues plain.
 * - Output-device presets are resolved by the service before
 *   calling apply(); this class just applies what it is given.
 *
 * Overall gain (EQ preamp + ReplayGain - clipping-prevention
 * offset) is applied with player volume for attenuation and a
 * [LoudnessEnhancer] for boost, since player volume cannot exceed
 * 1. When the track peak is known, total gain is capped so the
 * peak cannot exceed full scale.
 */
class AudioEffects(private val player: ExoPlayer) {

    private var equalizer: Equalizer? = null
    private var loudness: LoudnessEnhancer? = null
    private var sessionId: Int = 0

    /**
     * (Re)applies [settings] for [track]. [albumSequential] is true
     * when the whole queue is one album (AUTO ReplayGain rule).
     * Safe to call on every track transition and settings change.
     */
    fun apply(
        settings: AudioSettings,
        track: Track?,
        albumSequential: Boolean,
        userVolume: Float = 1f,
    ) {
        ensureEffects()
        applyEqualizer(settings)
        applyGain(settings, track, albumSequential, userVolume)
    }

    fun release() {
        try {
            equalizer?.release()
        } catch (e: Exception) {
            // Releasing a dead effect must not crash the service.
        }
        try {
            loudness?.release()
        } catch (e: Exception) {
            // Same as above.
        }
        equalizer = null
        loudness = null
        sessionId = 0
    }

    private fun ensureEffects() {
        val current = player.audioSessionId
        if (current == 0 || current == sessionId) return
        release()
        sessionId = current
        equalizer = try {
            Equalizer(0, current)
        } catch (e: Exception) {
            null
        }
        loudness = try {
            LoudnessEnhancer(current)
        } catch (e: Exception) {
            null
        }
    }

    private fun applyEqualizer(settings: AudioSettings) {
        val eq = equalizer ?: return
        try {
            eq.enabled = settings.eq.enabled
            if (!settings.eq.enabled) return
            val range = eq.bandLevelRange
            val minMb = range[0].toInt()
            val maxMb = range[1].toInt()
            val bands = eq.numberOfBands.toInt()
            for (band in 0 until bands) {
                val freqRange = eq.getBandFreqRange(band.toShort())
                // getBandFreqRange returns milliHz; geometric center.
                val centerHz = kotlin.math.sqrt(
                    (freqRange[0].toDouble() / 1000.0) *
                        (freqRange[1].toDouble() / 1000.0),
                )
                val modelIndex = EQ_BAND_FREQUENCIES_HZ.indices.minByOrNull {
                    kotlin.math.abs(
                        log10(EQ_BAND_FREQUENCIES_HZ[it].toDouble()) -
                            log10(centerHz.coerceAtLeast(1.0)),
                    )
                } ?: 0
                val gainDb = settings.eq.bandGainsDb
                    .getOrNull(modelIndex) ?: 0f
                val levelMb = (gainDb * 100f).toInt()
                    .coerceIn(minMb, maxMb)
                    .coerceIn(-1200, 1200)
                eq.setBandLevel(band.toShort(), levelMb.toShort())
            }
        } catch (e: Exception) {
            // Device rejected the effect; keep playing without EQ.
            try {
                eq.enabled = false
            } catch (ignored: Exception) {
                // Nothing sensible left to do.
            }
        }
    }

    private fun applyGain(
        settings: AudioSettings,
        track: Track?,
        albumSequential: Boolean,
        userVolume: Float,
    ) {
        val replayGainDb = if (track == null) {
            null
        } else {
            selectReplayGainDb(track, settings.replayGainMode, albumSequential)
        }
        val peak = if (track == null) {
            null
        } else {
            selectReplayGainPeak(track, settings.replayGainMode, albumSequential)
        }
        val preampDb = if (settings.eq.enabled) settings.eq.preampDb else 0f
        // Clipping prevention (spec 3.1): offset the largest band
        // boost so EQ alone cannot push the signal over full scale.
        var totalDb = preampDb + (replayGainDb ?: 0.0) -
            settings.eq.maxPositiveGainDb
        if (peak != null && peak > 0.0) {
            val peakCapDb = -20.0 * log10(peak)
            if (totalDb > peakCapDb) totalDb = peakCapDb
        }
        totalDb = totalDb.coerceIn(-24.0, 12.0)

        try {
            if (totalDb <= 0.0) {
                loudness?.enabled = false
                // User slider volume multiplies the gain stage.
                player.volume = (userVolume *
                    10.0.pow(totalDb / 20.0).toFloat())
                    .coerceIn(0f, 1f)
            } else {
                player.volume = userVolume.coerceIn(0f, 1f)
                val enhancer = loudness
                if (enhancer != null) {
                    enhancer.setTargetGain((totalDb * 100.0).toInt())
                    enhancer.enabled = true
                }
                // No LoudnessEnhancer: boost is dropped, never faked
                // by exceeding volume 1 (which the player clamps).
            }
        } catch (e: Exception) {
            // Gain application must never break playback.
            try {
                player.volume = 1f
            } catch (ignored: Exception) {
                // Player already gone.
            }
        }
    }

    companion object {
        /** True when every queue item belongs to one album. */
        fun isAlbumSequential(tracks: List<Track>): Boolean {
            if (tracks.isEmpty()) return false
            val albumId = tracks.first().albumId ?: return false
            return tracks.all { it.albumId == albumId }
        }

        /** Mode label for logs/UI summaries. */
        fun modeLabel(mode: ReplayGainMode): String = when (mode) {
            ReplayGainMode.AUTO -> "자동"
            ReplayGainMode.TRACK -> "트랙"
            ReplayGainMode.ALBUM -> "앨범"
            ReplayGainMode.OFF -> "끄기"
        }
    }
}

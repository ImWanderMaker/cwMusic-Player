package kr.ai.cw.music.data

import kr.ai.cw.music.shared.model.ReplayGainMode

/**
 * Equalizer + ReplayGain settings (spec section 3.1, phase 6).
 *
 * The EQ is the app's own 10-band model: band gains in dB, each
 * clamped to +/-12 dB, plus a preamp in dB. It is applied through
 * the platform audio-session Equalizer (see AudioEffects), mapping
 * these 10 bands onto however many bands the device exposes.
 * Output-device-specific presets (spec 3.1) are assigned in
 * SettingsStore.eqDevicePresets and resolved by the service.
 */
data class EqSettings(
    val enabled: Boolean = false,
    /** 10 band gains in dB, index-aligned with [EQ_BAND_FREQUENCIES_HZ]. */
    val bandGainsDb: List<Float> = List(EQ_BAND_COUNT) { 0f },
    val preampDb: Float = 0f,
    val presetName: String = EQ_PRESET_FLAT,
) {
    fun normalized(): EqSettings = copy(
        bandGainsDb = List(EQ_BAND_COUNT) { index ->
            (bandGainsDb.getOrNull(index) ?: 0f).coerceIn(-12f, 12f)
        },
        preampDb = preampDb.coerceIn(-12f, 12f),
    )

    /** Largest positive band gain; clipping prevention offsets it. */
    val maxPositiveGainDb: Float
        get() = if (enabled) {
            bandGainsDb.maxOrNull()?.coerceAtLeast(0f) ?: 0f
        } else {
            0f
        }
}

const val EQ_BAND_COUNT: Int = 10

/** Center frequencies of the 10 bands, in Hz. */
val EQ_BAND_FREQUENCIES_HZ: List<Int> =
    listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)

fun eqBandLabel(hz: Int): String =
    if (hz >= 1000) "${hz / 1000}k" else hz.toString()

const val EQ_PRESET_FLAT: String = "플랫"
const val EQ_PRESET_CUSTOM: String = "사용자 설정"

/** Built-in presets (spec 3.1): name to 10 band gains in dB. */
val EQ_BUILT_IN_PRESETS: List<Pair<String, List<Float>>> = listOf(
    EQ_PRESET_FLAT to listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
    "베이스" to listOf(6f, 5f, 4f, 2f, 0f, 0f, 0f, 0f, 0f, 0f),
    "고음" to listOf(0f, 0f, 0f, 0f, 0f, 0f, 2f, 4f, 5f, 6f),
    "보컬" to listOf(-2f, -1f, 0f, 2f, 4f, 4f, 3f, 1f, 0f, -1f),
    "록" to listOf(5f, 4f, 2f, 0f, -1f, 0f, 2f, 4f, 5f, 4f),
    "재즈" to listOf(3f, 2f, 1f, 2f, -1f, -1f, 0f, 2f, 3f, 3f),
    "클래식" to listOf(4f, 3f, 2f, 1f, -1f, -1f, 0f, 2f, 3f, 4f),
    "팝" to listOf(-1f, 1f, 3f, 4f, 2f, 0f, -1f, -1f, 1f, 2f),
)

/** A user-saved EQ preset (spec 3.1: create / edit / delete). */
data class UserEqPreset(
    val name: String,
    val bandGainsDb: List<Float>,
    val preampDb: Float,
)

/** Everything AudioEffects needs, read from SettingsStore. */
data class AudioSettings(
    val eq: EqSettings = EqSettings(),
    /** Off unless the listener selects a gain mode. */
    val replayGainMode: ReplayGainMode = ReplayGainMode.OFF,
)

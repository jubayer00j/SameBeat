package com.listen.samebeat.playback

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.util.Log
import com.listen.samebeat.data.local.PreferencesRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import kotlin.math.roundToInt

data class EqualizerBandUi(
    val index: Int,
    val centerFreqMilliHz: Int,
    val label: String,
    val levelMb: Int
)

data class EqualizerUiState(
    val enabled: Boolean = false,
    val preset: String = EqualizerPresetEngine.PRESET_FLAT,
    val bands: List<EqualizerBandUi> = EqualizerPresetEngine.defaultBands(),
    val minLevelMb: Int = EqualizerPresetEngine.DEFAULT_MIN_LEVEL_MB,
    val maxLevelMb: Int = EqualizerPresetEngine.DEFAULT_MAX_LEVEL_MB,
    val bassBoostStrength: Int = 0,
    val supported: Boolean = true,
    val bassBoostSupported: Boolean = true
)

/**
 * Pure equalizer preset curves, band interpolation, clamping, and label formatting
 * (unit-tested independently of Android AudioEffect hardware).
 */
object EqualizerPresetEngine {
    const val PRESET_FLAT = "Flat"
    const val PRESET_BASS_BOOST = "Bass Boost"
    const val PRESET_VOCAL = "Vocal"
    const val PRESET_POP = "Pop"
    const val PRESET_ROCK = "Rock"
    const val PRESET_JAZZ = "Jazz"
    const val PRESET_CLASSICAL = "Classical"
    const val PRESET_NIGHT = "Night"
    const val PRESET_CUSTOM = "Custom"

    const val DEFAULT_MIN_LEVEL_MB = -1500
    const val DEFAULT_MAX_LEVEL_MB = 1500
    const val MAX_BASS_BOOST_STRENGTH = 1000

    val ALL_PRESETS: List<String> = listOf(
        PRESET_FLAT,
        PRESET_BASS_BOOST,
        PRESET_VOCAL,
        PRESET_POP,
        PRESET_ROCK,
        PRESET_JAZZ,
        PRESET_CLASSICAL,
        PRESET_NIGHT
    )

    private val DEFAULT_CENTER_FREQS_MHZ = listOf(60_000, 230_000, 910_000, 3_600_000, 14_000_000)

    // 5-band reference curves in millibels (100 mB = 1.0 dB)
    private val PRESET_CURVES_MB: Map<String, List<Int>> = mapOf(
        PRESET_FLAT to listOf(0, 0, 0, 0, 0),
        PRESET_BASS_BOOST to listOf(600, 350, 0, 100, 200),
        PRESET_VOCAL to listOf(-200, 100, 450, 350, 100),
        PRESET_POP to listOf(-100, 250, 450, 200, -100),
        PRESET_ROCK to listOf(450, 200, -150, 300, 500),
        PRESET_JAZZ to listOf(350, 150, -100, 200, 400),
        PRESET_CLASSICAL to listOf(400, 200, -100, 250, 450),
        PRESET_NIGHT to listOf(-250, 150, 250, 100, -350)
    )

    private val PRESET_BASS_BOOST_DEFAULTS: Map<String, Int> = mapOf(
        PRESET_FLAT to 0,
        PRESET_BASS_BOOST to 550,
        PRESET_VOCAL to 0,
        PRESET_POP to 200,
        PRESET_ROCK to 300,
        PRESET_JAZZ to 250,
        PRESET_CLASSICAL to 100,
        PRESET_NIGHT to 0
    )

    fun defaultBands(): List<EqualizerBandUi> =
        DEFAULT_CENTER_FREQS_MHZ.mapIndexed { idx, freq ->
            EqualizerBandUi(
                index = idx,
                centerFreqMilliHz = freq,
                label = formatFreqLabel(freq),
                levelMb = 0
            )
        }

    fun clampBandLevel(
        levelMb: Int,
        minLevelMb: Int = DEFAULT_MIN_LEVEL_MB,
        maxLevelMb: Int = DEFAULT_MAX_LEVEL_MB
    ): Int {
        val low = minOf(minLevelMb, maxLevelMb)
        val high = maxOf(minLevelMb, maxLevelMb)
        return levelMb.coerceIn(low, high)
    }

    fun clampBassBoost(strength: Int): Int = strength.coerceIn(0, MAX_BASS_BOOST_STRENGTH)

    /**
     * Returns band levels for [presetName] adapted to [bandCount] and strictly clamped
     * to [minLevelMb]..[maxLevelMb]. Unknown presets safely fall back to [PRESET_FLAT].
     */
    fun levelsForPreset(
        presetName: String,
        bandCount: Int,
        minLevelMb: Int = DEFAULT_MIN_LEVEL_MB,
        maxLevelMb: Int = DEFAULT_MAX_LEVEL_MB
    ): List<Int> {
        val count = bandCount.coerceAtLeast(1)
        val ref = PRESET_CURVES_MB[presetName] ?: PRESET_CURVES_MB.getValue(PRESET_FLAT)
        if (count == ref.size) {
            return ref.map { clampBandLevel(it, minLevelMb, maxLevelMb) }
        }
        if (count == 1) {
            return listOf(clampBandLevel(ref[ref.size / 2], minLevelMb, maxLevelMb))
        }
        return List(count) { i ->
            val pos = i.toFloat() * (ref.size - 1) / (count - 1)
            val lo = pos.toInt().coerceIn(0, ref.lastIndex)
            val hi = (lo + 1).coerceIn(0, ref.lastIndex)
            val frac = pos - lo
            val interpolated = (ref[lo] + (ref[hi] - ref[lo]) * frac).roundToInt()
            clampBandLevel(interpolated, minLevelMb, maxLevelMb)
        }
    }

    fun defaultBassBoostForPreset(presetName: String): Int =
        clampBassBoost(PRESET_BASS_BOOST_DEFAULTS[presetName] ?: 0)

    fun formatFreqLabel(centerFreqMilliHz: Int): String {
        val hz = (centerFreqMilliHz / 1000.0).coerceAtLeast(1.0)
        return if (hz >= 1000.0) {
            val khz = hz / 1000.0
            if (khz >= 10.0 || khz % 1.0 < 0.05) {
                "${khz.roundToInt()} kHz"
            } else {
                String.format(Locale.US, "%.1f kHz", khz)
            }
        } else {
            "${hz.roundToInt()} Hz"
        }
    }

    fun formatDbLabel(levelMb: Int): String {
        val db = levelMb / 100.0
        val sign = if (db > 0.05) "+" else ""
        return String.format(Locale.US, "%s%.1f dB", sign, db)
    }

    fun encodeLevels(levels: List<Int>): String = levels.joinToString(",")

    fun decodeLevels(raw: String?): List<Int> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(",").mapNotNull { it.trim().toIntOrNull() }
    }
}

/**
 * Manages Android native [Equalizer] and [BassBoost] attached to ExoPlayer's `audioSessionId`.
 * Re-attaches safely on `onAudioSessionIdChanged`, persists settings via [PreferencesRepository],
 * and degrades gracefully on devices without audio effect support.
 */
class AudioEqualizerManager(
    private val preferencesRepository: PreferencesRepository
) {
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var attachedSessionId: Int = 0

    private val _state = MutableStateFlow(buildInitialStateFromPrefs())
    val state: StateFlow<EqualizerUiState> = _state.asStateFlow()

    private fun buildInitialStateFromPrefs(): EqualizerUiState {
        val prefs = preferencesRepository.preferences.value
        val defaultBands = EqualizerPresetEngine.defaultBands()
        val stored = prefs.eqBandLevelsMb
        val bands = defaultBands.mapIndexed { idx, band ->
            val level = stored.getOrElse(idx) { 0 }
            band.copy(levelMb = EqualizerPresetEngine.clampBandLevel(level))
        }
        return EqualizerUiState(
            enabled = prefs.eqEnabled,
            preset = prefs.eqPreset,
            bands = bands,
            bassBoostStrength = EqualizerPresetEngine.clampBassBoost(prefs.eqBassBoost)
        )
    }

    @Synchronized
    fun attachToAudioSession(audioSessionId: Int) {
        if (audioSessionId <= 0) return
        if (attachedSessionId == audioSessionId && equalizer != null) {
            applyCurrentStateToHardware()
            return
        }
        releaseEffectsInternal()
        attachedSessionId = audioSessionId

        val prefs = preferencesRepository.preferences.value
        var eqSupported = false
        var minMb = EqualizerPresetEngine.DEFAULT_MIN_LEVEL_MB
        var maxMb = EqualizerPresetEngine.DEFAULT_MAX_LEVEL_MB
        var hwBands = EqualizerPresetEngine.defaultBands()

        runCatching {
            val eq = Equalizer(0, audioSessionId)
            val count = eq.numberOfBands.toInt().coerceAtLeast(1)
            val range = eq.bandLevelRange
            minMb = range.getOrNull(0)?.toInt() ?: EqualizerPresetEngine.DEFAULT_MIN_LEVEL_MB
            maxMb = range.getOrNull(1)?.toInt() ?: EqualizerPresetEngine.DEFAULT_MAX_LEVEL_MB

            val initialLevels = if (prefs.eqBandLevelsMb.size == count) {
                prefs.eqBandLevelsMb.map { EqualizerPresetEngine.clampBandLevel(it, minMb, maxMb) }
            } else {
                EqualizerPresetEngine.levelsForPreset(prefs.eqPreset, count, minMb, maxMb)
            }

            hwBands = List(count) { idx ->
                val centerMhz = runCatching { eq.getCenterFreq(idx.toShort()) }.getOrDefault(1_000_000)
                EqualizerBandUi(
                    index = idx,
                    centerFreqMilliHz = centerMhz,
                    label = EqualizerPresetEngine.formatFreqLabel(centerMhz),
                    levelMb = initialLevels[idx]
                )
            }
            equalizer = eq
            eqSupported = true
        }.onFailure { err ->
            Log.w(TAG, "Equalizer AudioEffect unavailable for session $audioSessionId: ${err.message}")
            equalizer = null
        }

        var bassSupported = false
        runCatching {
            val bb = BassBoost(0, audioSessionId)
            bassBoost = bb
            bassSupported = bb.strengthSupported
        }.onFailure { err ->
            Log.w(TAG, "BassBoost AudioEffect unavailable for session $audioSessionId: ${err.message}")
            bassBoost = null
        }

        _state.value = EqualizerUiState(
            enabled = prefs.eqEnabled,
            preset = prefs.eqPreset,
            bands = hwBands,
            minLevelMb = minMb,
            maxLevelMb = maxMb,
            bassBoostStrength = EqualizerPresetEngine.clampBassBoost(prefs.eqBassBoost),
            supported = eqSupported,
            bassBoostSupported = bassSupported
        )
        applyCurrentStateToHardware()
    }

    @Synchronized
    fun setEnabled(enabled: Boolean) {
        _state.value = _state.value.copy(enabled = enabled)
        preferencesRepository.update { it.copy(eqEnabled = enabled) }
        applyCurrentStateToHardware()
    }

    @Synchronized
    fun selectPreset(presetName: String) {
        val current = _state.value
        val newLevels = EqualizerPresetEngine.levelsForPreset(
            presetName = presetName,
            bandCount = current.bands.size,
            minLevelMb = current.minLevelMb,
            maxLevelMb = current.maxLevelMb
        )
        val newBass = EqualizerPresetEngine.defaultBassBoostForPreset(presetName)
        val updatedBands = current.bands.mapIndexed { idx, band ->
            band.copy(levelMb = newLevels.getOrElse(idx) { 0 })
        }
        _state.value = current.copy(
            enabled = true,
            preset = presetName,
            bands = updatedBands,
            bassBoostStrength = newBass
        )
        preferencesRepository.update {
            it.copy(
                eqEnabled = true,
                eqPreset = presetName,
                eqBandLevelsMb = newLevels,
                eqBassBoost = newBass
            )
        }
        applyCurrentStateToHardware()
    }

    @Synchronized
    fun setBandLevel(bandIndex: Int, levelMb: Int) {
        val current = _state.value
        if (bandIndex !in current.bands.indices) return
        val clamped = EqualizerPresetEngine.clampBandLevel(levelMb, current.minLevelMb, current.maxLevelMb)
        val updatedBands = current.bands.map { band ->
            if (band.index == bandIndex) band.copy(levelMb = clamped) else band
        }
        val levelsList = updatedBands.map { it.levelMb }
        _state.value = current.copy(
            enabled = true,
            preset = EqualizerPresetEngine.PRESET_CUSTOM,
            bands = updatedBands
        )
        preferencesRepository.update {
            it.copy(
                eqEnabled = true,
                eqPreset = EqualizerPresetEngine.PRESET_CUSTOM,
                eqBandLevelsMb = levelsList
            )
        }
        applyCurrentStateToHardware()
    }

    @Synchronized
    fun setBassBoost(strength: Int) {
        val clamped = EqualizerPresetEngine.clampBassBoost(strength)
        val current = _state.value
        _state.value = current.copy(
            enabled = true,
            bassBoostStrength = clamped
        )
        preferencesRepository.update {
            it.copy(
                eqEnabled = true,
                eqBassBoost = clamped
            )
        }
        applyCurrentStateToHardware()
    }

    @Synchronized
    fun resetFlat() {
        selectPreset(EqualizerPresetEngine.PRESET_FLAT)
    }

    @Synchronized
    fun release() {
        releaseEffectsInternal()
        attachedSessionId = 0
    }

    private fun releaseEffectsInternal() {
        runCatching { equalizer?.release() }
        equalizer = null
        runCatching { bassBoost?.release() }
        bassBoost = null
    }

    private fun applyCurrentStateToHardware() {
        val st = _state.value
        equalizer?.let { eq ->
            runCatching {
                eq.enabled = st.enabled
                if (st.enabled) {
                    st.bands.forEach { band ->
                        val clamped = EqualizerPresetEngine.clampBandLevel(
                            band.levelMb,
                            st.minLevelMb,
                            st.maxLevelMb
                        )
                        eq.setBandLevel(band.index.toShort(), clamped.toShort())
                    }
                }
            }.onFailure { err ->
                Log.w(TAG, "Failed applying equalizer levels: ${err.message}")
            }
        }
        bassBoost?.let { bb ->
            runCatching {
                val active = st.enabled && st.bassBoostStrength > 0
                bb.enabled = active
                if (active && bb.strengthSupported) {
                    bb.setStrength(EqualizerPresetEngine.clampBassBoost(st.bassBoostStrength).toShort())
                }
            }.onFailure { err ->
                Log.w(TAG, "Failed applying bass boost: ${err.message}")
            }
        }
    }

    companion object {
        private const val TAG = "SameBeatEqualizer"
    }
}

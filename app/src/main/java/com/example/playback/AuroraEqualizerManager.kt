package com.example.playback

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import com.example.domain.model.EqualizerPreset
import com.example.domain.model.EqualizerState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object AuroraPresets {
    const val MAX_CUSTOM_PRESETS = 12
    const val CLIPPING_WARNING_SUM_MB = 1_500
    const val CLIPPING_WARNING_PEAK_MB = 600
    const val CLIPPING_WARNING_BASS = 600

    val all: List<EqualizerPreset> = listOf(
        EqualizerPreset("flat", "Flat", listOf(0, 0, 0, 0, 0), bassBoost = 0, virtualizer = 0),
        EqualizerPreset("pop", "Pop", listOf(200, 150, -50, 200, 250), bassBoost = 200, virtualizer = 150),
        EqualizerPreset("rock", "Rock", listOf(400, 150, -150, 250, 400), bassBoost = 300, virtualizer = 180),
        EqualizerPreset("classical", "Clásica", listOf(250, 100, 0, 150, 300), bassBoost = 100, virtualizer = 250),
        EqualizerPreset("jazz", "Jazz", listOf(300, 150, -50, 200, 250), bassBoost = 150, virtualizer = 200),
        EqualizerPreset("bass", "Bass Boost", listOf(500, 300, 0, -100, 100), bassBoost = 550, virtualizer = 120),
        EqualizerPreset("vocal", "Vocal", listOf(-250, 0, 400, 350, 120), bassBoost = 0, virtualizer = 80),
        EqualizerPreset("acoustic", "Acústica", listOf(200, 150, 100, 250, 300), bassBoost = 120, virtualizer = 180),
        EqualizerPreset("gaming", "Gaming Clarity", listOf(-200, 100, 350, 450, 200), bassBoost = 150, virtualizer = 250),
        EqualizerPreset("electronic", "Electrónica", listOf(450, 200, -100, 300, 450), bassBoost = 400, virtualizer = 300)
    )

    fun hasClippingRisk(state: EqualizerState): Boolean {
        if (!state.enabled) return false
        val positiveSum = state.bandLevelsMb.filter { it > 0 }.sum()
        val peak = state.bandLevelsMb.maxOrNull() ?: 0
        return peak >= CLIPPING_WARNING_PEAK_MB && state.bassBoostStrength >= CLIPPING_WARNING_BASS ||
            positiveSum >= CLIPPING_WARNING_SUM_MB
    }

    fun sanitizeCustomPresetName(raw: String): String {
        return raw.replace(Regex("\\s+"), " ").trim().take(28)
    }
}

/**
 * Lightweight hardware-backed AudioEffect wrapper.
 * Zero DSP cost when disabled: native Equalizer / BassBoost / Virtualizer handles are released.
 * Retains Android AudioEffect Virtualizer inside a compatibility wrapper because minSdk = 24
 * (target Android 11 / Galaxy A10) precedes Spatializer (API 32+), which has no per-session
 * stereo widening strength control.
 */
class AuroraEqualizerManager {

    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null

    @Suppress("DEPRECATION")
    private var virtualizer: android.media.audiofx.Virtualizer? = null

    private var attachedSessionId: Int = 0
    private var probedSessionId: Int = 0

    private var lastSupported: Boolean = false
    private var lastBassSupported: Boolean = true
    private var lastVirtSupported: Boolean = true
    private var lastBandFreqsHz: List<Int> = listOf(60, 230, 910, 3600, 14000)
    private var lastMinLevelMb: Int = -1500
    private var lastMaxLevelMb: Int = 1500

    private val _state = MutableStateFlow(EqualizerState())
    val state: StateFlow<EqualizerState> = _state.asStateFlow()

    fun attachToAudioSession(audioSessionId: Int, currentState: EqualizerState) {
        if (audioSessionId <= 0) return
        if (attachedSessionId == audioSessionId && equalizer != null) {
            applyConfig(currentState)
            return
        }
        releaseEffectsOnly()
        attachedSessionId = audioSessionId

        if (!currentState.enabled) {
            // Probe hardware capabilities accurately once per audio session, then release immediately
            // so native DSP consumes 0% CPU and RAM while disabled or in Gaming Extreme.
            if (probedSessionId != audioSessionId) {
                probeCapabilitiesOnce(audioSessionId)
            }
            _state.value = mergeProbedMetadata(currentState)
            return
        }

        initEffects(audioSessionId, currentState)
    }

    private fun probeCapabilitiesOnce(audioSessionId: Int) {
        probedSessionId = audioSessionId
        try {
            val eq = Equalizer(0, audioSessionId)
            equalizer = eq
            val bandsCount = eq.numberOfBands.toInt().coerceAtLeast(1)
            val range = eq.bandLevelRange
            lastMinLevelMb = range[0].toInt()
            lastMaxLevelMb = range[1].toInt()
            lastBandFreqsHz = (0 until bandsCount).map { idx ->
                eq.getCenterFreq(idx.toShort()) / 1000
            }

            val bass = runCatching { BassBoost(0, audioSessionId) }.getOrNull()
            bassBoost = bass
            val virt = runCatching { createPlatformVirtualizer(audioSessionId) }.getOrNull()
            virtualizer = virt

            lastSupported = true
            lastBassSupported = bass?.strengthSupported == true
            lastVirtSupported = isVirtualizerStrengthSupported(virt)
        } catch (_: Throwable) {
            lastSupported = false
            lastBassSupported = false
            lastVirtSupported = false
        } finally {
            releaseEffectsOnly()
        }
    }

    private fun mergeProbedMetadata(desired: EqualizerState): EqualizerState {
        val targetCount = lastBandFreqsHz.size.coerceAtLeast(1)
        val normalizedLevels = List(targetCount) { idx ->
            desired.bandLevelsMb.getOrElse(idx) { 0 }.coerceIn(lastMinLevelMb, lastMaxLevelMb)
        }
        return desired.copy(
            supported = lastSupported,
            bassSupported = lastBassSupported,
            virtualizerSupported = lastVirtSupported,
            bandFrequenciesHz = lastBandFreqsHz,
            bandLevelsMb = normalizedLevels,
            minLevelMb = lastMinLevelMb,
            maxLevelMb = lastMaxLevelMb
        )
    }

    private fun initEffects(audioSessionId: Int, desired: EqualizerState) {
        try {
            val eq = Equalizer(0, audioSessionId)
            val bandsCount = eq.numberOfBands.toInt().coerceAtLeast(1)
            val range = eq.bandLevelRange
            val minMb = range[0].toInt()
            val maxMb = range[1].toInt()
            val freqs = (0 until bandsCount).map { idx ->
                eq.getCenterFreq(idx.toShort()) / 1000 // milliHz -> Hz
            }

            val normalizedLevels = List(bandsCount) { idx ->
                desired.bandLevelsMb.getOrElse(idx) { 0 }.coerceIn(minMb, maxMb)
            }
            normalizedLevels.forEachIndexed { idx, mb ->
                eq.setBandLevel(idx.toShort(), mb.toShort())
            }
            eq.enabled = desired.enabled
            equalizer = eq

            val bass = runCatching {
                BassBoost(0, audioSessionId).apply {
                    if (strengthSupported) {
                        setStrength(desired.bassBoostStrength.coerceIn(0, 1000).toShort())
                    }
                    enabled = desired.enabled && desired.bassBoostStrength > 0
                }
            }.getOrNull()
            bassBoost = bass

            val virt = runCatching {
                createPlatformVirtualizer(audioSessionId).also { instance ->
                    configurePlatformVirtualizer(
                        virt = instance,
                        strength = desired.virtualizerStrength,
                        enabled = desired.enabled && desired.virtualizerStrength > 0
                    )
                }
            }.getOrNull()
            virtualizer = virt

            probedSessionId = audioSessionId
            lastSupported = true
            lastBassSupported = bass?.strengthSupported == true
            lastVirtSupported = isVirtualizerStrengthSupported(virt)
            lastBandFreqsHz = freqs
            lastMinLevelMb = minMb
            lastMaxLevelMb = maxMb

            _state.value = mergeProbedMetadata(desired)
        } catch (_: Throwable) {
            releaseEffectsOnly()
            lastSupported = false
            lastBassSupported = false
            lastVirtSupported = false
            _state.value = desired.copy(
                supported = false,
                bassSupported = false,
                virtualizerSupported = false,
                enabled = false
            )
        }
    }

    fun applyConfig(newState: EqualizerState) {
        val normalized = mergeProbedMetadata(newState)
        _state.value = normalized
        if (!normalized.enabled) {
            // Free native DSP pipeline immediately to save CPU/battery during gaming
            releaseEffectsOnly()
            return
        }

        if (attachedSessionId > 0 && equalizer == null) {
            initEffects(attachedSessionId, normalized)
            return
        }

        try {
            equalizer?.let { eq ->
                eq.enabled = true
                val count = eq.numberOfBands.toInt()
                for (i in 0 until count) {
                    val level = normalized.bandLevelsMb.getOrElse(i) { 0 }
                        .coerceIn(lastMinLevelMb, lastMaxLevelMb)
                    eq.setBandLevel(i.toShort(), level.toShort())
                }
            }
            bassBoost?.let { bb ->
                if (bb.strengthSupported) {
                    bb.setStrength(normalized.bassBoostStrength.coerceIn(0, 1000).toShort())
                }
                bb.enabled = normalized.bassBoostStrength > 0
            }
            virtualizer?.let { vt ->
                configurePlatformVirtualizer(
                    virt = vt,
                    strength = normalized.virtualizerStrength,
                    enabled = normalized.virtualizerStrength > 0
                )
            }
        } catch (_: Throwable) {
            _state.value = normalized.copy(supported = false)
        }
    }

    @Suppress("DEPRECATION")
    private fun createPlatformVirtualizer(audioSessionId: Int): android.media.audiofx.Virtualizer {
        return android.media.audiofx.Virtualizer(0, audioSessionId)
    }

    @Suppress("DEPRECATION")
    private fun isVirtualizerStrengthSupported(virt: android.media.audiofx.Virtualizer?): Boolean {
        return virt?.strengthSupported == true
    }

    @Suppress("DEPRECATION")
    private fun configurePlatformVirtualizer(
        virt: android.media.audiofx.Virtualizer,
        strength: Int,
        enabled: Boolean
    ) {
        if (virt.strengthSupported) {
            virt.setStrength(strength.coerceIn(0, 1000).toShort())
        }
        virt.enabled = enabled
    }

    private fun releaseEffectsOnly() {
        runCatching { equalizer?.release() }
        runCatching { bassBoost?.release() }
        @Suppress("DEPRECATION")
        runCatching { virtualizer?.release() }
        equalizer = null
        bassBoost = null
        virtualizer = null
    }

    fun release() {
        releaseEffectsOnly()
        attachedSessionId = 0
        probedSessionId = 0
        lastSupported = false
    }
}

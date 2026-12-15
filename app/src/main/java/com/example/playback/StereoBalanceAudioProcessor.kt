package com.example.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs

/**
 * Zero-allocation stereo balance AudioProcessor for 16-bit stereo PCM.
 * Automatically inactive (0% CPU cost) when balance is centered (~0.0f).
 */
@UnstableApi
class StereoBalanceAudioProcessor : BaseAudioProcessor() {

    @Volatile
    private var balance: Float = 0f

    @Volatile
    private var forcedBypass: Boolean = false

    fun setBalance(newBalance: Float) {
        balance = newBalance.coerceIn(-1f, 1f)
    }

    fun setForcedBypass(bypass: Boolean) {
        forcedBypass = bypass
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (forcedBypass) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount != 2) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val b = balance
        val out = replaceOutputBuffer(remaining)
        if (forcedBypass || abs(b) < 0.02f) {
            // Fast bulk passthrough when centered or Gaming Extreme bypass active: zero per-sample math
            out.put(inputBuffer)
            out.flip()
            return
        }

        val leftGain = if (b > 0f) (1f - b).coerceIn(0f, 1f) else 1f
        val rightGain = if (b < 0f) (1f + b).coerceIn(0f, 1f) else 1f

        while (inputBuffer.remaining() >= 4) {
            val left = (inputBuffer.short * leftGain).toInt().coerceIn(-32768, 32767).toShort()
            val right = (inputBuffer.short * rightGain).toInt().coerceIn(-32768, 32767).toShort()
            out.putShort(left)
            out.putShort(right)
        }
        while (inputBuffer.hasRemaining()) {
            out.put(inputBuffer.get())
        }
        out.flip()
    }
}

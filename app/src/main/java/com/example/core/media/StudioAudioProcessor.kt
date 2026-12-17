package com.example.core.media

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.example.core.model.AudioStudioConfig
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

@OptIn(UnstableApi::class)
class StudioAudioProcessor(
    @Volatile var config: AudioStudioConfig = AudioStudioConfig()
) : BaseAudioProcessor() {

    private var lowState = FloatArray(8)
    private var highState = FloatArray(8)
    private var notchX1 = FloatArray(8)
    private var notchX2 = FloatArray(8)
    private var notchY1 = FloatArray(8)
    private var notchY2 = FloatArray(8)
    private var lastNotchHz = 0
    private var env = 0f

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        val ch = inputAudioFormat.channelCount.coerceIn(1, 8)
        lowState = FloatArray(ch)
        highState = FloatArray(ch)
        notchX1 = FloatArray(ch)
        notchX2 = FloatArray(ch)
        notchY1 = FloatArray(ch)
        notchY2 = FloatArray(ch)
        lastNotchHz = 0
        env = 0f
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val cfg = config
        val channels = inputAudioFormat.channelCount.coerceAtLeast(1)
        val sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8000).toFloat()

        val outBuffer = replaceOutputBuffer(remaining)
        val inShorts = inputBuffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val outShorts = outBuffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()

        val lowAlpha = (1f - exp((-2.0 * PI * 140.0 / sampleRate).toFloat()))
        val highAlpha = (1f - exp((-2.0 * PI * 4200.0 / sampleRate).toFloat()))

        val notchHz = if (cfg.humRemovalHz == 50 || cfg.humRemovalHz == 60) cfg.humRemovalHz else 0
        if (notchHz != lastNotchHz) {
            notchX1.fill(0f)
            notchX2.fill(0f)
            notchY1.fill(0f)
            notchY2.fill(0f)
            lastNotchHz = notchHz
        }
        val useNotch = notchHz > 0 && sampleRate > notchHz * 2.5f
        val w0 = (2.0 * PI * notchHz / sampleRate)
        val cosW0 = kotlin.math.cos(w0).toFloat()
        val notchAlpha = (sin(w0) / (2.0 * 6.0)).toFloat() // Q = 6.0 tight mains hum notch
        val a0Inv = 1f / (1f + notchAlpha)
        val b0 = 1f * a0Inv
        val b1 = (-2f * cosW0) * a0Inv
        val b2 = b0
        val a1 = b1
        val a2 = (1f - notchAlpha) * a0Inv

        val lowGain = 10f.pow(cfg.eqLowDb / 20f)
        val midGain = 10f.pow((cfg.eqMidDb + cfg.voiceClarity * 2.5f) / 20f)
        val highGain = 10f.pow((cfg.eqHighDb + cfg.voiceClarity * 2.0f - cfg.deEsserAmount * 2.5f) / 20f)
        val limiterCeiling = 10f.pow(cfg.limiterCeilingDb.coerceIn(-12f, -0.1f) / 20f)
        val masterGain = cfg.voiceVolume.coerceIn(0f, 2f) * (if (cfg.normalizeEnabled) 1.18f else 1.0f)
        val noiseGateThreshold = cfg.noiseReduction * 0.025f

        val frames = remaining / (2 * channels)
        for (f in 0 until frames) {
            for (c in 0 until channels) {
                val raw = inShorts.get() / 32768f
                val chIdx = c.coerceAtMost(lowState.lastIndex)

                // 2nd-order IIR biquad notch filter for 50Hz / 60Hz AC hum removal
                val humFiltered = if (useNotch) {
                    val y = b0 * raw + b1 * notchX1[chIdx] + b2 * notchX2[chIdx] -
                        a1 * notchY1[chIdx] - a2 * notchY2[chIdx]
                    notchX2[chIdx] = notchX1[chIdx]
                    notchX1[chIdx] = raw
                    notchY2[chIdx] = notchY1[chIdx]
                    notchY1[chIdx] = y
                    y
                } else raw

                // Soft noise gate
                val absSample = abs(humFiltered)
                val gateMul = if (cfg.noiseReduction > 0.02f && absSample < noiseGateThreshold) {
                    (absSample / noiseGateThreshold).coerceIn(0.15f, 1f)
                } else 1f
                val gated = humFiltered * gateMul

                // 3-band crossover EQ
                lowState[chIdx] += lowAlpha * (gated - lowState[chIdx])
                val lowBand = lowState[chIdx]
                highState[chIdx] += highAlpha * (gated - highState[chIdx])
                val highBand = gated - highState[chIdx]
                val midBand = gated - lowBand - highBand

                var shaped = (lowBand * lowGain) + (midBand * midGain) + (highBand * highGain)

                // Soft-knee speech compressor
                env = 0.995f * env + 0.005f * abs(shaped)
                if (cfg.compressorAmount > 0.02f && env > 0.12f) {
                    val ratio = 1f + cfg.compressorAmount * 3f
                    val compressed = 0.12f + (env - 0.12f) / ratio
                    shaped *= (compressed / env).coerceIn(0.25f, 1f)
                }

                // Master gain + soft-clipping brickwall limiter (preserves natural voice)
                shaped *= masterGain
                if (abs(shaped) > limiterCeiling) {
                    shaped = limiterCeiling * tanh(shaped / limiterCeiling)
                }

                val outShort = (shaped * 32767f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                outShorts.put(outShort)
            }
        }

        inputBuffer.position(inputBuffer.limit())
        outBuffer.position(0)
        outBuffer.limit(remaining)
    }

    override fun onReset() {
        lowState = FloatArray(8)
        highState = FloatArray(8)
        notchX1 = FloatArray(8)
        notchX2 = FloatArray(8)
        notchY1 = FloatArray(8)
        notchY2 = FloatArray(8)
        lastNotchHz = 0
        env = 0f
    }
}

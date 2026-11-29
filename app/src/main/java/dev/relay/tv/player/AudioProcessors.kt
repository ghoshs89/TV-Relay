package dev.relay.tv.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.tanh

/**
 * Volume boost and night mode for decoded audio (16-bit PCM; audio passed through to a receiver is
 * never touched). Written for Relay; the sums live in [Dynamics] so they can be tested without a device.
 *
 * - Boost: +3, +6 or +9 dB of gain, with a soft knee near full scale so loud passages round off
 *   instead of crackling.
 * - Night mode: a compressor (fast attack, slow release) that lifts quiet dialogue and pulls down
 *   explosions, followed by the same soft limiter.
 */
class Dynamics(private val sampleRate: Int, boostDb: Int, private val night: Boolean) {
    private val gain = dbToGain(boostDb.toFloat())
    private val attack = coefficient(5f)
    private val release = coefficient(250f)
    private var envelope = 0f

    private fun coefficient(ms: Float): Float = exp(-1f / (sampleRate * ms / 1000f).coerceAtLeast(1f))

    /** Processes one frame in place: one value per channel, scaled to -1..1. */
    fun frame(samples: FloatArray, channels: Int) {
        var peak = 0f
        for (i in 0 until channels) peak = maxOf(peak, abs(samples[i]))
        var g = gain
        if (night) {
            val c = if (peak > envelope) attack else release
            envelope = c * envelope + (1 - c) * peak
            g *= compressorGain(envelope)
        }
        for (i in 0 until channels) samples[i] = softClip(samples[i] * g)
    }

    companion object {
        const val THRESHOLD_DB = -24f
        const val RATIO = 3f
        const val MAKEUP_DB = 8f

        fun dbToGain(db: Float): Float = 10f.pow(db / 20f)

        /** Gain the compressor applies at a given level: above the threshold, 3:1; plus make-up gain. */
        fun compressorGain(level: Float): Float {
            val db = if (level <= 1e-6f) -120f else 20f * log10(level)
            val over = db - THRESHOLD_DB
            val reduction = if (over > 0) over - over / RATIO else 0f
            return dbToGain(MAKEUP_DB - reduction)
        }

        /** Unchanged below 0.8 of full scale; above it, rounded off so nothing exceeds full scale. */
        fun softClip(x: Float): Float {
            val a = abs(x)
            if (a <= 0.8f) return x
            val shaped = 0.8f + 0.2f * tanh((a - 0.8f) / 0.2f)
            return if (x < 0) -shaped else shaped
        }
    }
}

/** Media3 wrapper around [Dynamics]; inactive (and free) when boost is 0 and night mode is off. */
@OptIn(UnstableApi::class)
class BoostNightProcessor(private val boostDb: Int, private val night: Boolean) : BaseAudioProcessor() {
    private var dynamics: Dynamics? = null
    private var channels = 0
    private val frame = FloatArray(8)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (boostDb == 0 && !night) return AudioProcessor.AudioFormat.NOT_SET
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        if (inputAudioFormat.channelCount !in 1..8) return AudioProcessor.AudioFormat.NOT_SET
        // Nothing changes yet: audio in the old format may still be draining through. The new format
        // takes over at the next flush (see onFlush).
        return inputAudioFormat
    }

    override fun onFlush() {
        // Media3 makes the configured format current just before this; a fresh compressor starts with it.
        channels = inputAudioFormat.channelCount
        dynamics = Dynamics(inputAudioFormat.sampleRate, boostDb, night)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val out = replaceOutputBuffer(remaining)
        val d = dynamics
        val src = inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        val frameBytes = channels * 2
        while (src.remaining() >= frameBytes) {
            for (i in 0 until channels) frame[i] = src.short / 32768f
            d?.frame(frame, channels)
            for (i in 0 until channels) out.putShort((frame[i] * 32767f).toInt().coerceIn(-32768, 32767).toShort())
        }
        // A partial frame (shouldn't happen) is passed on unchanged.
        while (src.hasRemaining()) out.put(src.get())
        out.flip()
    }

    override fun onReset() {
        dynamics = null
    }
}

/** Downmixes 5.1 and 7.1 (and mono) to stereo, for TVs and sound bars that drop surround channels. */
@OptIn(UnstableApi::class)
object StereoDownmix {
    private const val C = 0.7071f

    /**
     * Coefficients, rows = input channels in Android's order for that count, cols = L R:
     * 3 = FL FR FC; 4 = FL FR BL BR (quad); 5 = FL FR FC BL BR; 6 = FL FR FC LFE BL BR;
     * 7 = FL FR FC LFE BL BR BC (6.1); 8 = FL FR FC LFE BL BR SL SR. Every count from 1 to 8 has one:
     * Media3 stops playback when a stream's channel count has no matrix.
     */
    fun coefficients(inputChannels: Int): FloatArray? {
        val rows: List<FloatArray> = when (inputChannels) {
            1 -> listOf(floatArrayOf(1f, 1f))
            2 -> listOf(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f))
            3 -> listOf(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f), floatArrayOf(C, C))
            4 -> listOf(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f), floatArrayOf(C, 0f), floatArrayOf(0f, C))
            5 -> listOf(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f), floatArrayOf(C, C), floatArrayOf(C, 0f), floatArrayOf(0f, C))
            6 -> listOf(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f), floatArrayOf(C, C), floatArrayOf(0f, 0f), floatArrayOf(C, 0f), floatArrayOf(0f, C))
            7 -> listOf(
                floatArrayOf(1f, 0f), floatArrayOf(0f, 1f), floatArrayOf(C, C), floatArrayOf(0f, 0f),
                floatArrayOf(C, 0f), floatArrayOf(0f, C), floatArrayOf(0.5f, 0.5f),
            )
            8 -> listOf(
                floatArrayOf(1f, 0f), floatArrayOf(0f, 1f), floatArrayOf(C, C), floatArrayOf(0f, 0f),
                floatArrayOf(C, 0f), floatArrayOf(0f, C), floatArrayOf(C, 0f), floatArrayOf(0f, C),
            )
            else -> return null
        }
        // Scale so a full-scale signal on every channel can't exceed full scale on either side.
        val maxSum = (0..1).maxOf { col -> rows.sumOf { it[col].toDouble() } }.toFloat()
        val scale = if (maxSum > 1f) 1f / maxSum else 1f
        return FloatArray(inputChannels * 2) { i -> rows[i / 2][i % 2] * scale }
    }

    fun processor(): ChannelMixingAudioProcessor = ChannelMixingAudioProcessor().apply {
        for (n in 1..8) coefficients(n)?.let { putChannelMixingMatrix(ChannelMixingMatrix(n, 2, it)) }
    }
}

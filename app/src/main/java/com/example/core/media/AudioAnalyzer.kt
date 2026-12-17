package com.example.core.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.example.core.model.BRollItem
import com.example.core.model.CaptionSegment
import com.example.core.model.ClipItem
import com.example.core.model.SilenceEditorConfig
import com.example.core.model.SilenceSegment
import com.example.core.model.TrackType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteOrder
import kotlin.math.log10
import kotlin.math.sqrt

data class AudioAnalysisResult(
    val waveformNormalized: List<Float>,
    val windowDbValues: List<Float>,
    val windowStepMs: Long,
    val totalDurationMs: Long
)

object AudioAnalyzer {

    suspend fun analyzeAudioEnvelope(
        context: Context,
        videoUriString: String,
        windowStepMs: Long = 50L
    ): Result<AudioAnalysisResult> = withContext(Dispatchers.IO) {
        runCatching {
            val extractor = MediaExtractor()
            var codec: MediaCodec? = null
            try {
                val uri = Uri.parse(videoUriString)
                if (uri.scheme == "file") {
                    extractor.setDataSource(uri.path!!)
                } else {
                    extractor.setDataSource(context, uri, null)
                }

                var audioTrackIndex = -1
                var audioFormat: MediaFormat? = null
                for (i in 0 until extractor.trackCount) {
                    val format = extractor.getTrackFormat(i)
                    val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("audio/")) {
                        audioTrackIndex = i
                        audioFormat = format
                        break
                    }
                }
                if (audioTrackIndex < 0 || audioFormat == null) {
                    return@runCatching AudioAnalysisResult(emptyList(), emptyList(), windowStepMs, 0L)
                }

                extractor.selectTrack(audioTrackIndex)
                val mime = audioFormat.getString(MediaFormat.KEY_MIME)!!
                val sampleRate = audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
                val channels = audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                val durationMs = if (audioFormat.containsKey(MediaFormat.KEY_DURATION)) {
                    audioFormat.getLong(MediaFormat.KEY_DURATION) / 1000L
                } else 0L

                codec = MediaCodec.createDecoderByType(mime).apply {
                    configure(audioFormat, null, null, 0)
                    start()
                }

                val samplesPerWindow = ((sampleRate * windowStepMs) / 1000L).toInt().coerceAtLeast(1)
                val windowDbList = mutableListOf<Float>()
                var sumSquares = 0.0
                var sampleCountInWindow = 0

                val bufferInfo = MediaCodec.BufferInfo()
                var sawInputEos = false
                var sawOutputEos = false

                while (!sawOutputEos) {
                    if (!sawInputEos) {
                        val inputIdx = codec.dequeueInputBuffer(10_000L)
                        if (inputIdx >= 0) {
                            val inputBuf = codec.getInputBuffer(inputIdx)!!
                            val sampleSize = extractor.readSampleData(inputBuf, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inputIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawInputEos = true
                            } else {
                                codec.queueInputBuffer(inputIdx, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                    if (outIdx >= 0) {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            while (shortBuf.remaining() >= channels) {
                                var mono = 0.0
                                for (c in 0 until channels) {
                                    mono += shortBuf.get() / 32768.0
                                }
                                mono /= channels
                                sumSquares += mono * mono
                                sampleCountInWindow++
                                if (sampleCountInWindow >= samplesPerWindow) {
                                    val rms = sqrt(sumSquares / sampleCountInWindow).coerceAtLeast(1e-6)
                                    val db = (20.0 * log10(rms)).toFloat().coerceIn(-72f, 0f)
                                    windowDbList.add(db)
                                    sumSquares = 0.0
                                    sampleCountInWindow = 0
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            sawOutputEos = true
                        }
                    }
                }

                if (sampleCountInWindow > 0) {
                    val rms = sqrt(sumSquares / sampleCountInWindow).coerceAtLeast(1e-6)
                    windowDbList.add((20.0 * log10(rms)).toFloat().coerceIn(-72f, 0f))
                }

                val waveformBars = downsampleWaveform(windowDbList, 140)
                val computedDuration = maxOf(durationMs, windowDbList.size * windowStepMs)
                AudioAnalysisResult(
                    waveformNormalized = waveformBars,
                    windowDbValues = windowDbList,
                    windowStepMs = windowStepMs,
                    totalDurationMs = computedDuration
                )
            } finally {
                runCatching { codec?.stop(); codec?.release() }
                runCatching { extractor.release() }
            }
        }
    }

    /**
     * Pure PCM RMS energy analyzer usable both for real decoded WAV/PCM buffers and automated verification.
     */
    fun analyzePcmSamples(
        pcmShorts: ShortArray,
        sampleRate: Int,
        channels: Int = 1,
        windowStepMs: Long = 50L
    ): AudioAnalysisResult {
        if (pcmShorts.isEmpty()) {
            return AudioAnalysisResult(emptyList(), emptyList(), windowStepMs, 0L)
        }
        val ch = channels.coerceAtLeast(1)
        val sr = sampleRate.coerceAtLeast(8000)
        val samplesPerWindow = ((sr * windowStepMs) / 1000L).toInt().coerceAtLeast(1)
        val windowDbList = mutableListOf<Float>()

        var sumSquares = 0.0
        var countInWin = 0
        var i = 0
        while (i + ch <= pcmShorts.size) {
            var mono = 0.0
            for (c in 0 until ch) {
                mono += pcmShorts[i + c] / 32768.0
            }
            mono /= ch
            sumSquares += mono * mono
            countInWin++
            if (countInWin >= samplesPerWindow) {
                val rms = sqrt(sumSquares / countInWin).coerceAtLeast(1e-6)
                windowDbList.add((20.0 * log10(rms)).toFloat().coerceIn(-72f, 0f))
                sumSquares = 0.0
                countInWin = 0
            }
            i += ch
        }
        if (countInWin > 0) {
            val rms = sqrt(sumSquares / countInWin).coerceAtLeast(1e-6)
            windowDbList.add((20.0 * log10(rms)).toFloat().coerceIn(-72f, 0f))
        }
        val durationMs = ((pcmShorts.size / ch) * 1000L) / sr
        return AudioAnalysisResult(
            waveformNormalized = downsampleWaveform(windowDbList, 140),
            windowDbValues = windowDbList,
            windowStepMs = windowStepMs,
            totalDurationMs = maxOf(durationMs, windowDbList.size * windowStepMs)
        )
    }

    /**
     * Parses a 16-bit PCM WAV file into ShortArray + (sampleRate, channels) by walking RIFF subchunks.
     */
    fun decodeWavPcm(wavBytes: ByteArray): Triple<ShortArray, Int, Int> {
        require(wavBytes.size > 44) { "Invalid WAV header" }
        fun leInt(offset: Int): Int {
            return (wavBytes[offset].toInt() and 0xFF) or
                ((wavBytes[offset + 1].toInt() and 0xFF) shl 8) or
                ((wavBytes[offset + 2].toInt() and 0xFF) shl 16) or
                ((wavBytes[offset + 3].toInt() and 0xFF) shl 24)
        }
        fun leShort(offset: Int): Int {
            return (wavBytes[offset].toInt() and 0xFF) or
                ((wavBytes[offset + 1].toInt() and 0xFF) shl 8)
        }

        var sampleRate = 16000
        var channels = 1
        var dataOffset = 44
        var dataSize = (wavBytes.size - 44).coerceAtLeast(0)

        var pos = 12
        while (pos + 8 <= wavBytes.size) {
            val chunkId = String(wavBytes, pos, 4, Charsets.US_ASCII)
            val chunkSize = leInt(pos + 4).coerceAtLeast(0)
            val bodyPos = pos + 8
            if (chunkId == "fmt " && bodyPos + 16 <= wavBytes.size) {
                channels = leShort(bodyPos + 2).coerceAtLeast(1)
                sampleRate = leInt(bodyPos + 4).coerceAtLeast(8000)
            } else if (chunkId == "data") {
                dataOffset = bodyPos
                dataSize = chunkSize.coerceAtMost((wavBytes.size - bodyPos).coerceAtLeast(0))
                break
            }
            val paddedSize = chunkSize + (chunkSize and 1)
            pos = bodyPos + paddedSize
        }

        val sampleCount = dataSize / 2
        val shorts = ShortArray(sampleCount)
        var idx = 0
        var bIdx = dataOffset
        while (idx < sampleCount && bIdx + 1 < wavBytes.size) {
            val lo = wavBytes[bIdx].toInt() and 0xFF
            val hi = wavBytes[bIdx + 1].toInt() shl 8
            shorts[idx++] = (lo or hi).toShort()
            bIdx += 2
        }
        return Triple(shorts, sampleRate, channels)
    }

    /**
     * Estimates an adaptive noise-floor threshold between ambient quiet windows and speech peaks.
     */
    fun estimateSuggestedThresholdDb(analysis: AudioAnalysisResult): Float {
        if (analysis.windowDbValues.isEmpty()) return -36f
        val sorted = analysis.windowDbValues.sorted()
        val p20 = sorted[(sorted.size * 0.20f).toInt().coerceIn(0, sorted.lastIndex)]
        val p85 = sorted[(sorted.size * 0.85f).toInt().coerceIn(0, sorted.lastIndex)]
        val floor = maxOf(p20, -64f)
        val midpoint = floor + (p85 - floor) * 0.35f
        return midpoint.coerceIn(-52f, -22f)
    }

    fun detectSilenceSegments(
        analysis: AudioAnalysisResult,
        config: SilenceEditorConfig
    ): List<SilenceSegment> {
        val windows = analysis.windowDbValues
        if (windows.isEmpty()) return emptyList()

        val step = analysis.windowStepMs
        val segments = mutableListOf<SilenceSegment>()
        var silentStartIdx: Int? = null
        var dbSum = 0f
        var count = 0

        for (i in windows.indices) {
            val db = windows[i]
            val isQuiet = db <= config.thresholdDb
            if (isQuiet) {
                if (silentStartIdx == null) {
                    silentStartIdx = i
                    dbSum = db
                    count = 1
                } else {
                    dbSum += db
                    count++
                }
            } else if (silentStartIdx != null) {
                val rawStart = silentStartIdx * step
                val rawEnd = i * step
                val paddedStart = rawStart + config.prePadMs
                val paddedEnd = rawEnd - config.postPadMs
                val minRequired = if (config.preserveNaturalPauses) maxOf(config.minSilenceMs, 550L) else config.minSilenceMs
                if (paddedEnd - paddedStart >= minRequired) {
                    val avg = dbSum / count
                    val isBreath = avg > (config.thresholdDb - 6f)
                    val isLongPause = (paddedEnd - paddedStart) >= 1800L
                    segments.add(
                        SilenceSegment(
                            startMs = paddedStart,
                            endMs = paddedEnd,
                            avgDb = avg,
                            isBreathOrNoise = isBreath,
                            removeSelected = !isLongPause,
                            isSuspectedMistake = isLongPause,
                            mistakeLabel = if (isLongPause) {
                                "Long pause (${String.format(java.util.Locale.US, "%.1f", (paddedEnd - paddedStart) / 1000f)}s) — confirm before cutting"
                            } else null
                        )
                    )
                }
                silentStartIdx = null
            }
        }

        if (silentStartIdx != null) {
            val rawStart = silentStartIdx * step + config.prePadMs
            val rawEnd = windows.size * step
            if (rawEnd - rawStart >= config.minSilenceMs) {
                segments.add(
                    SilenceSegment(
                        startMs = rawStart,
                        endMs = rawEnd,
                        avgDb = dbSum / count.coerceAtLeast(1),
                        isBreathOrNoise = false,
                        removeSelected = true
                    )
                )
            }
        }
        return segments
    }

    /**
     * Merges selected silence intervals AND any excluded speech-mistake caption segments into sorted
     * non-overlapping time intervals for clean non-destructive video clip splitting.
     */
    fun buildMergedRemovalIntervals(
        silenceSegments: List<SilenceSegment>,
        removedMistakeCaptions: List<CaptionSegment> = emptyList()
    ): List<Pair<Long, Long>> {
        val raw = mutableListOf<Pair<Long, Long>>()
        silenceSegments.filter { it.removeSelected && it.endMs > it.startMs }
            .forEach { raw.add(it.startMs to it.endMs) }
        removedMistakeCaptions.filter { it.markedForRemoval && it.endMs > it.startMs }
            .forEach { raw.add(it.startMs to it.endMs) }
        if (raw.isEmpty()) return emptyList()

        val sorted = raw.sortedBy { it.first }
        val merged = mutableListOf<Pair<Long, Long>>()
        var curStart = sorted[0].first
        var curEnd = sorted[0].second
        for (idx in 1 until sorted.size) {
            val (s, e) = sorted[idx]
            if (s <= curEnd + 40L) {
                curEnd = maxOf(curEnd, e)
            } else {
                merged.add(curStart to curEnd)
                curStart = s
                curEnd = e
            }
        }
        merged.add(curStart to curEnd)
        return merged
    }

    fun applySilenceCutsToClips(
        sourceUri: String,
        title: String,
        totalDurationMs: Long,
        silenceSegments: List<SilenceSegment>,
        removedMistakeCaptions: List<CaptionSegment> = emptyList()
    ): List<ClipItem> {
        val cuts = buildMergedRemovalIntervals(silenceSegments, removedMistakeCaptions)
        if (cuts.isEmpty()) {
            return listOf(
                ClipItem(
                    uri = sourceUri,
                    title = title,
                    trackType = TrackType.MAIN_VIDEO,
                    sourceDurationMs = totalDurationMs,
                    trimStartMs = 0L,
                    trimEndMs = totalDurationMs,
                    timelineStartMs = 0L
                )
            )
        }

        val kept = mutableListOf<ClipItem>()
        var cursor = 0L
        var timelineOffset = 0L
        cuts.forEach { (cutStart, cutEnd) ->
            if (cutStart > cursor + 120L) {
                val clip = ClipItem(
                    uri = sourceUri,
                    title = "$title #${kept.size + 1}",
                    trackType = TrackType.MAIN_VIDEO,
                    sourceDurationMs = totalDurationMs,
                    trimStartMs = cursor,
                    trimEndMs = cutStart,
                    timelineStartMs = timelineOffset
                )
                kept.add(clip)
                timelineOffset += clip.activeDurationMs
            }
            cursor = maxOf(cursor, cutEnd)
        }
        if (totalDurationMs > cursor + 120L) {
            kept.add(
                ClipItem(
                    uri = sourceUri,
                    title = "$title #${kept.size + 1}",
                    trackType = TrackType.MAIN_VIDEO,
                    sourceDurationMs = totalDurationMs,
                    trimStartMs = cursor,
                    trimEndMs = totalDurationMs,
                    timelineStartMs = timelineOffset
                )
            )
        }
        return kept
    }

    fun remapTimestampAfterCuts(t: Long, mergedCuts: List<Pair<Long, Long>>): Long {
        var removedBefore = 0L
        for ((s, e) in mergedCuts) {
            if (t >= e) {
                removedBefore += (e - s)
            } else if (t > s) {
                removedBefore += (t - s)
            }
        }
        return (t - removedBefore).coerceAtLeast(0L)
    }

    fun recalculateCaptionsAfterCuts(
        captions: List<CaptionSegment>,
        removedSilences: List<SilenceSegment>,
        removedMistakeCaptions: List<CaptionSegment> = emptyList()
    ): List<CaptionSegment> {
        val cuts = buildMergedRemovalIntervals(removedSilences, removedMistakeCaptions)
        if (cuts.isEmpty()) return captions

        return captions.filter { !it.markedForRemoval }.mapNotNull { seg ->
            val newStart = remapTimestampAfterCuts(seg.startMs, cuts)
            val newEnd = remapTimestampAfterCuts(seg.endMs, cuts)
            if (newEnd <= newStart) null
            else seg.copy(
                startMs = newStart,
                endMs = newEnd,
                words = seg.words.map { w ->
                    val ws = remapTimestampAfterCuts(w.startMs, cuts)
                    val we = remapTimestampAfterCuts(w.endMs, cuts).coerceAtLeast(ws + 50L)
                    w.copy(startMs = ws, endMs = we)
                }
            )
        }
    }

    fun recalculateBRollAfterCuts(
        bRollItems: List<BRollItem>,
        removedSilences: List<SilenceSegment>,
        removedMistakeCaptions: List<CaptionSegment> = emptyList()
    ): List<BRollItem> {
        val cuts = buildMergedRemovalIntervals(removedSilences, removedMistakeCaptions)
        if (cuts.isEmpty()) return bRollItems

        return bRollItems.map { item ->
            val newStart = remapTimestampAfterCuts(item.startMs, cuts)
            val newEnd = remapTimestampAfterCuts(item.startMs + item.durationMs, cuts)
            val clampedDur = (newEnd - newStart).coerceAtLeast(1200L)
            item.copy(startMs = newStart, durationMs = clampedDur)
        }
    }

    suspend fun extractCompactWavForGemini(
        context: Context,
        videoUriString: String,
        maxBytes: Int = 14 * 1024 * 1024
    ): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            val extractor = MediaExtractor()
            var codec: MediaCodec? = null
            try {
                val uri = Uri.parse(videoUriString)
                if (uri.scheme == "file") extractor.setDataSource(uri.path!!) else extractor.setDataSource(context, uri, null)

                var audioTrackIndex = -1
                var audioFormat: MediaFormat? = null
                for (i in 0 until extractor.trackCount) {
                    val format = extractor.getTrackFormat(i)
                    if (format.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) {
                        audioTrackIndex = i
                        audioFormat = format
                        break
                    }
                }
                require(audioTrackIndex >= 0 && audioFormat != null) { "No audio track found in video." }

                extractor.selectTrack(audioTrackIndex)
                val mime = audioFormat.getString(MediaFormat.KEY_MIME)!!
                val srcSampleRate = audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
                val channels = audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)

                val targetRate = 16000
                val stride = (srcSampleRate / targetRate).coerceAtLeast(1)
                val actualRate = srcSampleRate / stride

                codec = MediaCodec.createDecoderByType(mime).apply {
                    configure(audioFormat, null, null, 0)
                    start()
                }

                val pcmOut = ByteArrayOutputStream()
                val bufferInfo = MediaCodec.BufferInfo()
                var sawInputEos = false
                var sawOutputEos = false
                var frameIndex = 0

                while (!sawOutputEos && pcmOut.size() < maxBytes - 64) {
                    if (!sawInputEos) {
                        val inIdx = codec.dequeueInputBuffer(10_000L)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx)!!
                            val size = extractor.readSampleData(inBuf, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawInputEos = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                    if (outIdx >= 0) {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            while (shortBuf.remaining() >= channels && pcmOut.size() < maxBytes - 64) {
                                var sum = 0
                                for (c in 0 until channels) sum += shortBuf.get().toInt()
                                if (frameIndex % stride == 0) {
                                    val mono = (sum / channels).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                                    pcmOut.write(mono and 0xFF)
                                    pcmOut.write((mono ushr 8) and 0xFF)
                                }
                                frameIndex++
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            sawOutputEos = true
                        }
                    }
                }

                val pcmBytes = pcmOut.toByteArray()
                val wavStream = ByteArrayOutputStream(pcmBytes.size + 44)
                writeWavHeader(wavStream, pcmBytes.size, actualRate, 1, 16)
                wavStream.write(pcmBytes)
                wavStream.toByteArray()
            } finally {
                runCatching { codec?.stop(); codec?.release() }
                runCatching { extractor.release() }
            }
        }
    }

    private fun writeWavHeader(out: ByteArrayOutputStream, dataLen: Int, sampleRate: Int, channels: Int, bits: Int) {
        val dos = DataOutputStream(out)
        fun writeLEInt(v: Int) {
            dos.write(v and 0xFF)
            dos.write((v ushr 8) and 0xFF)
            dos.write((v ushr 16) and 0xFF)
            dos.write((v ushr 24) and 0xFF)
        }
        fun writeLEShort(v: Int) {
            dos.write(v and 0xFF)
            dos.write((v ushr 8) and 0xFF)
        }
        dos.writeBytes("RIFF")
        writeLEInt(36 + dataLen)
        dos.writeBytes("WAVEfmt ")
        writeLEInt(16)
        writeLEShort(1)
        writeLEShort(channels)
        writeLEInt(sampleRate)
        writeLEInt(sampleRate * channels * bits / 8)
        writeLEShort(channels * bits / 8)
        writeLEShort(bits)
        dos.writeBytes("data")
        writeLEInt(dataLen)
    }

    private fun downsampleWaveform(dbValues: List<Float>, targetBars: Int): List<Float> {
        if (dbValues.isEmpty()) return emptyList()
        val result = MutableList(targetBars) { 0f }
        for (i in 0 until targetBars) {
            val start = (i * dbValues.size) / targetBars
            val end = (((i + 1) * dbValues.size) / targetBars).coerceAtLeast(start + 1).coerceAtMost(dbValues.size)
            var peak = -72f
            for (j in start until end) {
                if (dbValues[j] > peak) peak = dbValues[j]
            }
            result[i] = ((peak + 60f) / 57f).coerceIn(0.05f, 1.0f)
        }
        return result
    }
}

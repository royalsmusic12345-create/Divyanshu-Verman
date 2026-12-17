package com.example

import com.example.core.media.AudioAnalysisResult
import com.example.core.media.AudioAnalyzer
import com.example.core.media.CaptionRenderer
import com.example.core.media.CubeLutParser
import com.example.core.model.CaptionSegment
import com.example.core.model.CaptionWord
import com.example.core.model.SilenceEditorConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class ExampleUnitTest {

    @Test
    fun `cube lut parser extracts title size and gain`() {
        val sampleCube = """
            TITLE "Creator Warm"
            LUT_3D_SIZE 2
            0.0 0.0 0.0
            0.9 0.1 0.1
            0.1 0.8 0.1
            0.9 0.9 0.8
        """.trimIndent()

        val result = CubeLutParser.parse(ByteArrayInputStream(sampleCube.toByteArray()), "Fallback")
        assertTrue(result.isSuccess)
        val lut = result.getOrThrow()
        assertEquals("Creator Warm", lut.title)
        assertEquals(2, lut.size)
        assertEquals(3, lut.averageGain.size)
    }

    @Test
    fun `audio analyzer detects silence and recalculates captions after cuts`() {
        // 0-1s loud, 1-2s silent (-55dB), 2-3s loud
        val windows = MutableList(60) { idx -> if (idx in 20..39) -55f else -14f }
        val analysis = AudioAnalysisResult(
            waveformNormalized = List(60) { 0.5f },
            windowDbValues = windows,
            windowStepMs = 50L,
            totalDurationMs = 3000L
        )
        val config = SilenceEditorConfig(thresholdDb = -36f, minSilenceMs = 450L, prePadMs = 50L, postPadMs = 50L)
        val silences = AudioAnalyzer.detectSilenceSegments(analysis, config)
        assertEquals(1, silences.size)
        assertTrue(silences.first().durationMs >= 800L)

        val clips = AudioAnalyzer.applySilenceCutsToClips("file:///test.mp4", "Test", 3000L, silences)
        assertEquals(2, clips.size)

        val captions = listOf(
            CaptionSegment(
                startMs = 2100L,
                endMs = 2800L,
                text = "After pause",
                words = listOf(CaptionWord(text = "After", startMs = 2100L, endMs = 2400L))
            )
        )
        val shifted = AudioAnalyzer.recalculateCaptionsAfterCuts(captions, silences)
        assertEquals(1, shifted.size)
        assertTrue(shifted.first().startMs < 2100L)
    }

    @Test
    fun `caption renderer formats valid srt and vtt`() {
        val captions = listOf(
            CaptionSegment(startMs = 500L, endMs = 2250L, text = "Hello creators!")
        )
        val srt = CaptionRenderer.exportSrt(captions)
        val vtt = CaptionRenderer.exportVtt(captions)
        assertTrue(srt.contains("00:00:00,500 --> 00:00:02,250"))
        assertTrue(vtt.startsWith("WEBVTT"))
        assertTrue(vtt.contains("00:00:00.500 --> 00:00:02.250"))
    }
}

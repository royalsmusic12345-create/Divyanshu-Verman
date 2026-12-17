package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import com.example.core.data.ProjectRepository
import com.example.core.data.StudioDatabase
import com.example.core.media.BRollBitmapOverlay
import com.example.core.media.CaptionBitmapOverlay
import com.example.core.media.ColorGradingEffects
import com.example.core.media.PreparedBRollResources
import com.example.core.media.StudioAudioProcessor
import com.example.core.media.VideoExportEngine
import com.example.core.model.AspectRatioOption
import com.example.core.model.AudioStudioConfig
import com.example.core.model.BRollItem
import com.example.core.model.BRollStatus
import com.example.core.model.CaptionSegment
import com.example.core.model.CaptionStyleConfig
import com.example.core.model.CaptionWord
import com.example.core.model.ClipItem
import com.example.core.model.StudioProject
import com.example.core.model.TrackType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@UnstableApi
class CompleteAppVerificationTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    private fun dftMagnitude(samples: FloatArray, sampleRate: Int, targetHz: Double): Double {
        var re = 0.0
        var im = 0.0
        val start = samples.size / 4 // measure steady state after filter warmup
        val n = samples.size - start
        for (i in start until samples.size) {
            val angle = 2.0 * PI * targetHz * i / sampleRate
            re += samples[i] * cos(angle)
            im -= samples[i] * sin(angle)
        }
        return sqrt(re * re + im * im) / n.coerceAtLeast(1)
    }

    @Test
    fun `studio audio processor notch filter attenuates 60Hz hum while preserving voice tone`() {
        val sampleRate = 48000
        val numFrames = sampleRate / 2 // 0.5s
        val inBytes = ByteBuffer.allocateDirect(numFrames * 2).order(ByteOrder.LITTLE_ENDIAN)
        val rawFloats = FloatArray(numFrames)
        for (i in 0 until numFrames) {
            val t = i.toDouble() / sampleRate
            val hum = 0.35 * sin(2.0 * PI * 60.0 * t)
            val voice = 0.35 * sin(2.0 * PI * 440.0 * t)
            val mixed = (hum + voice).toFloat()
            rawFloats[i] = mixed
            inBytes.putShort((mixed * 32767f).toInt().coerceIn(-32768, 32767).toShort())
        }
        inBytes.flip()

        val processor = StudioAudioProcessor(
            AudioStudioConfig(
                noiseReduction = 0f,
                humRemovalHz = 60,
                voiceClarity = 0f,
                eqLowDb = 0f,
                eqMidDb = 0f,
                eqHighDb = 0f,
                compressorAmount = 0f,
                normalizeEnabled = false,
                deEsserAmount = 0f,
                voiceVolume = 1.0f
            )
        )
        processor.configure(AudioProcessor.AudioFormat(sampleRate, 1, C.ENCODING_PCM_16BIT))
        processor.flush()
        processor.queueInput(inBytes)
        val outBuf = processor.output.order(ByteOrder.LITTLE_ENDIAN)
        val outFloats = FloatArray(outBuf.remaining() / 2)
        for (i in outFloats.indices) {
            outFloats[i] = outBuf.short / 32768f
        }

        val in60 = dftMagnitude(rawFloats, sampleRate, 60.0)
        val out60 = dftMagnitude(outFloats, sampleRate, 60.0)
        val in440 = dftMagnitude(rawFloats, sampleRate, 440.0)
        val out440 = dftMagnitude(outFloats, sampleRate, 440.0)

        assertTrue("60Hz hum must be strongly attenuated (in=$in60, out=$out60)", out60 < in60 * 0.25)
        assertTrue("440Hz speech energy must be preserved (in=$in440, out=$out440)", out440 > in440 * 0.65)
    }

    @Test
    fun `custom aspect ratio dimensions and even alignment work across all orientations`() {
        val portraitCustom = ColorGradingEffects.resolveDimensions(AspectRatioOption.CUSTOM, 720, 4, 5)
        assertEquals(720 to 900, portraitCustom)
        assertEquals(0, portraitCustom.first % 2)
        assertEquals(0, portraitCustom.second % 2)

        val landscapeCustom = ColorGradingEffects.resolveDimensions(AspectRatioOption.CUSTOM, 721, 16, 10)
        assertEquals(0, landscapeCustom.first % 2)
        assertEquals(0, landscapeCustom.second % 2)
        assertTrue(landscapeCustom.first > landscapeCustom.second)
    }

    @Test
    fun `multi-clip export overlays isolate clip lifecycles and recycle stale bitmaps safely`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val clip1 = ClipItem(id = "c1", uri = "file:///tmp/v.mp4", title = "Part 1", trimStartMs = 0L, trimEndMs = 2000L)
        val clip2 = ClipItem(id = "c2", uri = "file:///tmp/v.mp4", title = "Part 2", trimStartMs = 3000L, trimEndMs = 5500L)
        val normalized = VideoExportEngine.normalizeClipTimeline(listOf(clip1, clip2))
        assertEquals(0L, normalized[0].timelineStartMs)
        assertEquals(2000L, normalized[1].timelineStartMs)

        val track2Overlay = ClipItem(
            id = "ov1",
            uri = "file:///tmp/logo.png",
            title = "Channel Logo",
            trackType = TrackType.IMAGE,
            trimStartMs = 0L,
            trimEndMs = 1500L,
            timelineStartMs = 2200L,
            isImage = true
        )
        val project = StudioProject(
            name = "MultiClip",
            sourceUri = "file:///tmp/v.mp4",
            durationMs = 5500L,
            clips = normalized,
            overlayClips = listOf(track2Overlay),
            bRollItems = listOf(
                BRollItem(
                    id = "br1",
                    keyword = "Laptop",
                    searchQuery = "laptop",
                    rationale = "Test",
                    startMs = 400L,
                    durationMs = 1200L,
                    title = "Laptop",
                    status = BRollStatus.APPROVED
                )
            )
        )

        val combined = VideoExportEngine.buildCutawayOverlayItems(project)
        assertEquals(2, combined.size)
        assertEquals("br1", combined[0].id)
        assertEquals("overlay_ov1", combined[1].id)

        val b1 = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.CYAN) }
        val b2 = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) }
        val resources = PreparedBRollResources(
            staticBitmaps = mapOf("br1" to b1, "overlay_ov1" to b2),
            videoFiles = emptyMap()
        )

        // Clip 1 overlay renders br1 and releasing clip 1 MUST NOT destroy shared staticBitmaps for clip 2
        val overlayClip1 = BRollBitmapOverlay(combined, resources, 180, 320, normalized[0].timelineStartMs * 1000L)
        val frameClip1 = overlayClip1.getBitmap(600_000L)
        assertEquals(180, frameClip1.width)
        overlayClip1.release()
        assertFalse("Shared B-roll resources must remain intact after clip 1 finishes", b2.isRecycled)

        // Clip 2 starts at timeline offset 2000ms -> at local t=300ms global time is 2300ms (inside Track 2 overlay_ov1)
        val overlayClip2 = BRollBitmapOverlay(combined, resources, 180, 320, normalized[1].timelineStartMs * 1000L)
        val frameClip2 = overlayClip2.getBitmap(300_000L)
        assertEquals(180, frameClip2.width)
        assertEquals(Color.MAGENTA, frameClip2.getPixel(90, 160))
        overlayClip2.release()
        resources.release()
        assertTrue(b1.isRecycled && b2.isRecycled)

        // CaptionBitmapOverlay stress: 30 rapid word updates recycle old bitmaps and clean up on release()
        val words = (0 until 30).map { i ->
            CaptionWord(text = "w$i", startMs = i * 100L, endMs = (i + 1) * 100L, isKeyword = i % 5 == 0)
        }
        val captions = listOf(CaptionSegment(startMs = 0L, endMs = 3000L, text = words.joinToString(" ") { it.text }, words = words))
        val capOverlay = CaptionBitmapOverlay(context, 360, 640, captions, CaptionStyleConfig())
        var latestCapBmp: Bitmap? = null
        for (i in 0 until 30) {
            latestCapBmp = capOverlay.getBitmap(i * 100_000L + 20_000L)
        }
        assertEquals(360, latestCapBmp?.width)
        capOverlay.release()
        assertTrue("Final caption overlay bitmap must be recycled on release()", latestCapBmp!!.isRecycled)
    }

    @Test
    fun `full app CUJ navigates across every studio screen and exercises key controls`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = StudioDatabase.getInstance(context)
        val repo = ProjectRepository(db.projectDao(), db.colorPresetDao(), db.exportHistoryDao())
        val dummyVideo = File(context.cacheDir, "cuj_test_video.mp4").apply {
            if (!exists()) writeBytes(byteArrayOf(0, 0, 0, 24))
        }
        val seeded = StudioProject(
            id = "proj_cuj_1",
            name = "CUJ Demo Reel",
            sourceUri = android.net.Uri.fromFile(dummyVideo).toString(),
            width = 1080,
            height = 1920,
            durationMs = 6000L,
            clips = listOf(
                ClipItem(
                    id = "clip_cuj_1",
                    uri = android.net.Uri.fromFile(dummyVideo).toString(),
                    title = "Main Take",
                    sourceDurationMs = 6000L,
                    trimStartMs = 0L,
                    trimEndMs = 6000L
                )
            ),
            captions = listOf(
                CaptionSegment(
                    startMs = 200L,
                    endMs = 2200L,
                    text = "Aaj hum creator workflow test karenge",
                    language = "hi-Latn",
                    words = listOf(CaptionWord(text = "Aaj", startMs = 200L, endMs = 700L))
                )
            )
        )
        runBlocking { repo.saveProject(seeded) }

        composeTestRule.waitForIdle()
        // Wait for Room Flow to populate HomeScreen
        composeTestRule.waitUntil(timeoutMillis = 5000L) {
            composeTestRule.onAllNodesWithText("CUJ Demo Reel").fetchSemanticsNodes().isNotEmpty()
        }

        // Open seeded project into Main Editor
        composeTestRule.onNodeWithTag("project_card_proj_cuj_1").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("video_play_pause_button").assertIsDisplayed()

        // Exercise Main Editor controls (Timeline Rotate, Aspect Ratio 16:9, Clip Props & Enhance tabs)
        composeTestRule.onNodeWithText("Rotate 90°").performScrollTo().performClick()
        composeTestRule.onNodeWithText("16:9").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Clip Props").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Transition").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Enhance").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Face-Aware Portrait Reframe").performScrollTo().assertIsDisplayed()

        // Undo & Redo
        composeTestRule.onNodeWithTag("undo_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("redo_button").performClick()
        composeTestRule.waitForIdle()

        // Navigate via Workflow Stepper across every studio screen
        composeTestRule.onNodeWithTag("workflow_step_bg_studio").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("bg_replacement_switch").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Relighting Engine").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("workflow_step_color").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Split Before/After").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Cinematic Warm").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Reset All").performScrollTo().performClick()

        composeTestRule.onNodeWithTag("workflow_step_silence").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("rescan_audio_button").performScrollTo().assertIsDisplayed()

        composeTestRule.onNodeWithTag("workflow_step_captions").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Karaoke Highlight").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("add_manual_caption_button").performScrollTo().assertIsDisplayed()

        composeTestRule.onNodeWithTag("workflow_step_b-roll").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("add_manual_broll_button").performScrollTo().assertIsDisplayed()

        composeTestRule.onNodeWithTag("workflow_step_audio").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("60 Hz").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Loudness Normalization").performScrollTo().assertIsDisplayed()

        composeTestRule.onNodeWithTag("workflow_step_export").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("720p HD").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Custom").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("start_mp4_export_button").performScrollTo().assertIsDisplayed()

        // Navigate back to Home -> Export Manager -> Settings
        composeTestRule.onNodeWithTag("nav_back_button").performClick()
        composeTestRule.waitForIdle()
        while (composeTestRule.onAllNodesWithText("Production Suite").fetchSemanticsNodes().isEmpty()) {
            composeTestRule.onNodeWithTag("nav_back_button").performClick()
            composeTestRule.waitForIdle()
        }
        composeTestRule.onNodeWithTag("home_lazy_column").performScrollToNode(hasTestTag("tile_export_manager"))
        composeTestRule.onNodeWithTag("tile_export_manager").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Export Manager").assertIsDisplayed()

        composeTestRule.onNodeWithTag("nav_back_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_lazy_column").performScrollToNode(hasTestTag("home_settings_button"))
        composeTestRule.onNodeWithTag("home_settings_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Proxy Video Editing (540p)").assertIsDisplayed()
    }
}

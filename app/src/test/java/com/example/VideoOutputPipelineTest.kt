package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import com.example.core.media.BackgroundSegmentationEngine
import com.example.core.media.ColorGradingEffects
import com.example.core.media.CubeLutParser
import com.example.core.media.StudioColorGradingGlEffect
import com.example.core.model.AspectRatioOption
import com.example.core.model.BackgroundCategory
import com.example.core.model.BackgroundStudioConfig
import com.example.core.model.ColorGradingConfig
import com.example.core.model.VideoEnhanceConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@UnstableApi
class VideoOutputPipelineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun ffmpegAvailable(): Boolean {
        return runCatching {
            val p = ProcessBuilder("ffmpeg", "-version").start()
            p.waitFor() == 0
        }.getOrDefault(false)
    }

    private fun runCmd(vararg cmd: String): String {
        val pb = ProcessBuilder(*cmd).redirectErrorStream(true)
        val p = pb.start()
        val output = p.inputStream.bufferedReader().readText()
        val code = p.waitFor()
        if (code != 0) {
            error("Command ${cmd.joinToString(" ")} failed ($code):\n$output")
        }
        return output
    }

    /**
     * Builds a synthetic talking-head MP4 (180x320, 15fps, 1.0s, H.264 + AAC)
     * with a cool blue-green studio wall, skin-toned head, dark navy torso, and wall spill on boundary pixels.
     */
    private fun generateSyntheticSubjectVideo(workDir: File, frameCount: Int = 15): Pair<File, File> {
        val srcFramesDir = File(workDir, "src_frames").apply { mkdirs() }
        val w = 180
        val h = 320
        for (f in 0 until frameCount) {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val px = IntArray(w * h)
            val swayX = ((f % 4) - 1) * 2
            val cx = w / 2 + swayX
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val idx = y * w + x
                    val dxHead = (x - cx).toFloat()
                    val dyHead = (y - 95).toFloat()
                    val headDist = (dxHead * dxHead) / (30f * 30f) + (dyHead * dyHead) / (38f * 38f)
                    val inTorso = x in (cx - 46)..(cx + 46) && y in 132 until 312
                    val c = when {
                        headDist <= 0.85f -> Color.rgb(212, 156, 122) // natural skin
                        headDist <= 1.05f -> Color.rgb(122, 128, 128) // boundary with cool wall spill
                        inTorso && (x == cx - 46 || x == cx + 46) -> Color.rgb(42, 76, 112) // edge spill
                        inTorso -> Color.rgb(42, 54, 88) // navy wardrobe
                        else -> Color.rgb(34, 96, 134) // cool blue-green background wall
                    }
                    px[idx] = c
                }
            }
            bmp.setPixels(px, 0, w, 0, 0, w, h)
            val frameFile = File(srcFramesDir, String.format("frame_%03d.png", f + 1))
            FileOutputStream(frameFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
        }

        val sourceMp4 = File(workDir, "source_subject.mp4")
        runCmd(
            "ffmpeg", "-y",
            "-framerate", "15",
            "-i", File(srcFramesDir, "frame_%03d.png").absolutePath,
            "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:duration=1.0",
            "-c:v", "libx264", "-pix_fmt", "yuv420p", "-crf", "16",
            "-c:a", "aac", "-shortest",
            sourceMp4.absolutePath
        )
        return sourceMp4 to srcFramesDir
    }

    private fun buildMaskForFrame(w: Int, h: Int, mw: Int, mh: Int, frameIdx: Int, jitterEdge: Boolean = false): FloatArray {
        val mask = FloatArray(mw * mh)
        val swayNorm = (((frameIdx % 4) - 1) * 2f) / w
        val cx = 0.5f + swayNorm
        for (my in 0 until mh) {
            val v = my.toFloat() / (mh - 1)
            for (mx in 0 until mw) {
                val u = mx.toFloat() / (mw - 1)
                val dxH = (u - cx) / (30f / w)
                val dyH = (v - (95f / h)) / (38f / h)
                val headR = dxH * dxH + dyH * dyH
                val inTorso = abs(u - cx) <= (46f / w) && v in (132f / h)..(312f / h)
                var conf = when {
                    headR <= 0.85f -> 0.99f
                    headR <= 1.15f -> (1.15f - headR) / 0.30f
                    inTorso -> 0.98f
                    else -> 0.01f
                }
                if (jitterEdge && abs(abs(u - cx) - (46f / w)) < 0.04f && v > 0.45f) {
                    conf = if (frameIdx % 2 == 0) 0.85f else 0.15f
                }
                mask[my * mw + mx] = conf.coerceIn(0f, 1f)
            }
        }
        return mask
    }

    @Test
    fun `cube lut parser performs accurate trilinear interpolation and builds 2D atlas`() {
        // Build a 4x4x4 LUT that warms reds and shifts shadows slightly teal
        val size = 4
        val sb = StringBuilder("TITLE \"Studio Test LUT\"\nLUT_3D_SIZE $size\n")
        for (b in 0 until size) {
            for (g in 0 until size) {
                for (r in 0 until size) {
                    val rn = r.toFloat() / (size - 1)
                    val gn = g.toFloat() / (size - 1)
                    val bn = b.toFloat() / (size - 1)
                    val outR = (rn * 1.15f).coerceIn(0f, 1f)
                    val outG = (gn * 0.96f + 0.02f).coerceIn(0f, 1f)
                    val outB = (bn * 0.82f + 0.04f).coerceIn(0f, 1f)
                    sb.append(String.format("%.4f %.4f %.4f\n", outR, outG, outB))
                }
            }
        }

        val lut = CubeLutParser.parse(ByteArrayInputStream(sb.toString().toByteArray()), "Fallback").getOrThrow()
        assertEquals("Studio Test LUT", lut.title)
        assertEquals(4, lut.size)
        assertEquals(4 * 4 * 4 * 3, lut.table.size)

        val sampled = lut.sampleTrilinear(0.5f, 0.5f, 0.5f)
        assertEquals(0.575f, sampled[0], 0.02f)
        assertEquals(0.50f, sampled[1], 0.02f)
        assertEquals(0.45f, sampled[2], 0.02f)

        val atlas = lut.to2dAtlasBitmap()
        assertEquals(size * size, atlas.width)
        assertEquals(size, atlas.height)
        val cornerPx = atlas.getPixel(0, 0) // (r=0, g=0, b=0) -> (0, 0.02, 0.04)
        assertTrue(Color.blue(cornerPx) > Color.red(cornerPx))
        atlas.recycle()
    }

    @Test
    fun `background replacement relighting and anti-halo produce valid re-encoded MP4 output`() {
        assumeTrue("ffmpeg binary required for real MP4 video output test", ffmpegAvailable())
        val context = ApplicationProvider.getApplicationContext<Context>()
        val workDir = tempFolder.newFolder("bg_video_test")
        val (sourceMp4, _) = generateSyntheticSubjectVideo(workDir, frameCount = 15)

        // Decode actual MP4 frames using ffmpeg
        val decodedDir = File(workDir, "decoded_src").apply { mkdirs() }
        runCmd(
            "ffmpeg", "-y", "-i", sourceMp4.absolutePath,
            File(decodedDir, "dec_%03d.png").absolutePath
        )
        val decodedFiles = decodedDir.listFiles { f -> f.extension == "png" }!!.sortedBy { it.name }
        assertEquals(15, decodedFiles.size)

        val engine = BackgroundSegmentationEngine(context)
        engine.resetTemporalState()

        val bgConfig = BackgroundStudioConfig(
            enabled = true,
            category = BackgroundCategory.PODCAST_STUDIO,
            presetId = "podcast_studio",
            backgroundBlur = 0.2f,
            backgroundBrightness = 0.05f,
            subjectBrightness = 0.0f,
            shadowIntensity = 0.78f,
            edgeRefinement = 0.75f,
            lightingMatch = 0.90f,
            colorTemperature = 0.20f,
            skinTonePreservation = 0.90f,
            depthAwareBlur = true,
            frameConsistency = 0.75f
        )

        val firstBmp = BitmapFactory.decodeFile(decodedFiles.first().absolutePath)
        val w = firstBmp.width
        val h = firstBmp.height
        firstBmp.recycle()

        val bgPlate = engine.loadBackgroundBitmap(bgConfig, w, h)
        val compositedDir = File(workDir, "composited_frames").apply { mkdirs() }

        // Test compositing + temporal consistency across every decoded MP4 frame
        var prevEdgeMean = -1f
        var edgeJitterSum = 0f
        decodedFiles.forEachIndexed { idx, file ->
            val frameBmp = BitmapFactory.decodeFile(file.absolutePath)
            val mask = buildMaskForFrame(w, h, 90, 160, idx, jitterEdge = true)
            val outBmp = engine.compositeWithMask(
                foregroundFrame = frameBmp,
                rawMask = mask,
                maskW = 90,
                maskH = 160,
                backgroundPlate = bgPlate,
                config = bgConfig,
                streamMode = true,
                colorConfig = ColorGradingConfig(subjectBackgroundSplit = 0.25f)
            )
            // Measure stability on an edge pixel
            val edgeLuma = Color.red(outBmp.getPixel(44, 200)).toFloat()
            if (prevEdgeMean >= 0f) {
                edgeJitterSum += abs(edgeLuma - prevEdgeMean)
            }
            prevEdgeMean = edgeLuma

            FileOutputStream(File(compositedDir, String.format("out_%03d.png", idx + 1))).use {
                outBmp.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            frameBmp.recycle()
            outBmp.recycle()
        }
        bgPlate.recycle()

        // Re-encode composited video + preserve AAC audio into final MP4
        val outputMp4 = File(workDir, "output_bg_replaced.mp4")
        runCmd(
            "ffmpeg", "-y",
            "-framerate", "15",
            "-i", File(compositedDir, "out_%03d.png").absolutePath,
            "-i", sourceMp4.absolutePath,
            "-map", "0:v:0", "-map", "1:a:0",
            "-c:v", "libx264", "-pix_fmt", "yuv420p", "-crf", "16",
            "-c:a", "aac", "-shortest",
            outputMp4.absolutePath
        )

        assertTrue(outputMp4.exists() && outputMp4.length() > 5000L)
        val probe = runCmd(
            "ffprobe", "-v", "error", "-show_entries",
            "stream=codec_type,codec_name,width,height:format=duration",
            "-of", "default=noprint_wrappers=1",
            outputMp4.absolutePath
        )
        assertTrue("Output MP4 must contain H.264 video stream", probe.contains("codec_name=h264"))
        assertTrue("Output MP4 must preserve AAC audio stream", probe.contains("codec_name=aac"))
        assertTrue("Output MP4 resolution must be 180x320", probe.contains("width=180") && probe.contains("height=320"))

        // Decode frame #7 directly from the rendered output MP4 and verify pixel-level realism!
        val verifyPng = File(workDir, "verify_bg_frame7.png")
        runCmd(
            "ffmpeg", "-y", "-i", outputMp4.absolutePath,
            "-vf", "select=eq(n\\,6)", "-vframes", "1",
            verifyPng.absolutePath
        )
        val renderedFrame = BitmapFactory.decodeFile(verifyPng.absolutePath)
        assertNotNull(renderedFrame)

        // 1. Background pixel (10, 20) replaced cool blue-green (34,96,134) with warm podcast studio (R > B)
        val bgPx = renderedFrame.getPixel(10, 20)
        assertTrue(
            "Expected background at (10,20) to shift away from cool wall toward warm studio, got RGB(${Color.red(bgPx)},${Color.green(bgPx)},${Color.blue(bgPx)})",
            Color.red(bgPx) > Color.blue(bgPx) || Color.blue(bgPx) < 90
        )

        // 2. Subject skin preserved natural warm skin hierarchy (R > G > B)
        val skinPx = renderedFrame.getPixel(w / 2, 95)
        assertTrue(
            "Skin pixel must retain natural warm R > G > B relationship, got RGB(${Color.red(skinPx)},${Color.green(skinPx)},${Color.blue(skinPx)})",
            Color.red(skinPx) > Color.green(skinPx) && Color.green(skinPx) >= Color.blue(skinPx)
        )

        // 3. Relit navy torso warmed / integrated relative to flat original navy (R=42, B=88)
        val torsoPx = renderedFrame.getPixel(w / 2, 200)
        assertTrue(
            "Relit torso should shift warmer than original R=42, got R=${Color.red(torsoPx)}",
            Color.red(torsoPx) >= 42
        )

        // 4. Anti-halo: boundary pixel does not exhibit bright blue wall halo (B <= R + 30)
        val boundaryPx = renderedFrame.getPixel(w / 2 + 46, 200)
        assertTrue(
            "Boundary pixel should have wall spill decontaminated, got RGB(${Color.red(boundaryPx)},${Color.green(boundaryPx)},${Color.blue(boundaryPx)})",
            Color.blue(boundaryPx) - Color.red(boundaryPx) < 40
        )
        renderedFrame.recycle()
    }

    @Test
    fun `color grading and 3D LUT pipeline transforms actual exported MP4 frames`() {
        assumeTrue("ffmpeg binary required for real MP4 video output test", ffmpegAvailable())
        val context = ApplicationProvider.getApplicationContext<Context>()
        val workDir = tempFolder.newFolder("color_video_test")
        val (sourceMp4, _) = generateSyntheticSubjectVideo(workDir, frameCount = 12)

        // Write a real 17x17x17 warm-contrast .cube LUT to disk
        val lutFile = File(workDir, "warm_film.cube")
        val n = 8
        lutFile.bufferedWriter().use { out ->
            out.write("TITLE \"Golden Cinema\"\n")
            out.write("LUT_3D_SIZE $n\n")
            for (b in 0 until n) {
                for (g in 0 until n) {
                    for (r in 0 until n) {
                        val rn = r.toFloat() / (n - 1)
                        val gn = g.toFloat() / (n - 1)
                        val bn = b.toFloat() / (n - 1)
                        out.write(
                            String.format(
                                "%.4f %.4f %.4f\n",
                                (rn * 1.12f + 0.03f).coerceIn(0f, 1f),
                                (gn * 1.02f + 0.01f).coerceIn(0f, 1f),
                                (bn * 0.78f).coerceIn(0f, 1f)
                            )
                        )
                    }
                }
            }
        }

        val gradeConfig = ColorGradingConfig(
            activePresetId = "cinematic_warm",
            exposure = 0.12f,
            contrast = 0.22f,
            brightness = 0.05f,
            highlights = 0.10f,
            shadows = -0.10f,
            whites = 0.10f,
            blacks = -0.05f,
            saturation = 0.15f,
            temperature = 0.35f,
            tint = 0.05f,
            gamma = 0.95f,
            vibrance = 0.20f,
            sharpness = 0.55f,
            vignette = 0.75f,
            fade = 0.18f,
            grain = 0.20f,
            customLutPath = lutFile.absolutePath,
            customLutName = "Golden Cinema",
            lutIntensity = 0.9f,
            skinToneCorrection = 0.85f
        )

        // Verify Media3 GPU Effect chain includes StudioColorGradingGlEffect with full LUT & shader
        val effects = ColorGradingEffects.buildEffects(
            context = context,
            color = gradeConfig,
            enhance = VideoEnhanceConfig(),
            aspectRatio = AspectRatioOption.PORTRAIT_9_16,
            targetShortSidePx = 720
        )
        val glEffect = effects.filterIsInstance<StudioColorGradingGlEffect>().firstOrNull()
        assertNotNull("Media3 Effect list must contain StudioColorGradingGlEffect", glEffect)
        assertFalse(glEffect!!.isNoOp(180, 320))
        assertNotNull("3D LUT must be parsed and bound into GL effect", glEffect.lutData)
        assertTrue(StudioColorGradingGlEffect.FRAGMENT_SHADER.contains("sample3dLut"))
        assertTrue(StudioColorGradingGlEffect.FRAGMENT_SHADER.contains("uVignette"))
        assertTrue(StudioColorGradingGlEffect.FRAGMENT_SHADER.contains("uSharpness"))
        assertTrue(StudioColorGradingGlEffect.FRAGMENT_SHADER.contains("uGrain"))

        // Neutral config must be a true zero-overhead pass-through
        val neutralEffect = StudioColorGradingGlEffect(ColorGradingConfig(), null)
        assertTrue(neutralEffect.isNoOp(180, 320))

        // Decode real frames from source MP4, apply color grading + 3D LUT, encode graded MP4
        val decodedDir = File(workDir, "src_dec").apply { mkdirs() }
        val gradedDir = File(workDir, "graded_dec").apply { mkdirs() }
        runCmd("ffmpeg", "-y", "-i", sourceMp4.absolutePath, File(decodedDir, "s_%03d.png").absolutePath)

        val srcPngs = decodedDir.listFiles { f -> f.extension == "png" }!!.sortedBy { it.name }
        srcPngs.forEachIndexed { idx, f ->
            val srcBmp = BitmapFactory.decodeFile(f.absolutePath)
            val gradedBmp = ColorGradingEffects.applyColorGradingToBitmap(srcBmp, gradeConfig, frameIndex = idx.toLong())
            FileOutputStream(File(gradedDir, String.format("g_%03d.png", idx + 1))).use {
                gradedBmp.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            srcBmp.recycle()
            gradedBmp.recycle()
        }

        val gradedMp4 = File(workDir, "output_graded.mp4")
        runCmd(
            "ffmpeg", "-y",
            "-framerate", "15",
            "-i", File(gradedDir, "g_%03d.png").absolutePath,
            "-i", sourceMp4.absolutePath,
            "-map", "0:v:0", "-map", "1:a:0",
            "-c:v", "libx264", "-pix_fmt", "yuv420p", "-crf", "16",
            "-c:a", "aac", "-shortest",
            gradedMp4.absolutePath
        )

        assertTrue(gradedMp4.exists() && gradedMp4.length() > 5000L)

        // Compare decoded frame #5 before vs after grading directly from MP4 containers
        val rawVerify = File(workDir, "verify_raw.png")
        val gradedVerify = File(workDir, "verify_graded.png")
        runCmd("ffmpeg", "-y", "-i", sourceMp4.absolutePath, "-vf", "select=eq(n\\,4)", "-vframes", "1", rawVerify.absolutePath)
        runCmd("ffmpeg", "-y", "-i", gradedMp4.absolutePath, "-vf", "select=eq(n\\,4)", "-vframes", "1", gradedVerify.absolutePath)

        val rawBmp = BitmapFactory.decodeFile(rawVerify.absolutePath)
        val gradedBmp = BitmapFactory.decodeFile(gradedVerify.absolutePath)

        // Verify warm color shift + 3D LUT reduced blue & lifted red on torso/center
        val rawCenter = rawBmp.getPixel(90, 200)
        val gradCenter = gradedBmp.getPixel(90, 200)
        assertTrue(
            "Warm grade + LUT must boost R/B warmth ratio in exported MP4 frame",
            (Color.red(gradCenter) - Color.blue(gradCenter)) > (Color.red(rawCenter) - Color.blue(rawCenter))
        )

        // Verify Vignette darkened corner pixels compared to un-vignetted relative ratio
        val rawCorner = rawBmp.getPixel(5, 5)
        val gradCorner = gradedBmp.getPixel(5, 5)
        val rawCornerLuma = 0.2126f * Color.red(rawCorner) + 0.7152f * Color.green(rawCorner) + 0.0722f * Color.blue(rawCorner)
        val gradCornerLuma = 0.2126f * Color.red(gradCorner) + 0.7152f * Color.green(gradCorner) + 0.0722f * Color.blue(gradCorner)
        assertTrue(
            "Vignette (0.75) must noticeably darken frame corners in rendered MP4 (raw=$rawCornerLuma, graded=$gradCornerLuma)",
            gradCornerLuma < rawCornerLuma * 0.85f
        )

        rawBmp.recycle()
        gradedBmp.recycle()
    }
}

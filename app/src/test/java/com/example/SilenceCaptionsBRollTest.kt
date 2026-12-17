package com.example

import android.content.Context
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.example.core.ai.GeminiStudioRepository
import com.example.core.ai.StockMediaRepository
import com.example.core.media.AudioAnalyzer
import com.example.core.media.CaptionRenderer
import com.example.core.model.BRollItem
import com.example.core.model.BRollStatus
import com.example.core.model.CaptionAnimationStyle
import com.example.core.model.CaptionSegment
import com.example.core.model.CaptionStyleConfig
import com.example.core.model.SilenceEditorConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SilenceCaptionsBRollTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun ffmpegAvailable(): Boolean = runCatching {
        ProcessBuilder("ffmpeg", "-version").start().waitFor() == 0
    }.getOrDefault(false)

    private fun runCmd(vararg cmd: String): String {
        val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        val code = p.waitFor()
        if (code != 0) error("Command failed ($code): $out")
        return out
    }

    @Test
    fun `real ffmpeg audio silence detection cuts pauses and syncs captions and B-roll`() {
        assumeTrue("ffmpeg required for audio WAV generation", ffmpegAvailable())
        val workDir = tempFolder.newFolder("silence_test")
        val wavFile = File(workDir, "speech_with_silence.wav")

        // Generate real 16kHz mono PCM WAV:
        // 0.0-1.0s speech (~-9dB RMS), 1.0-1.9s pure silence (-72dB), 1.9-2.8s speech (~-11dB RMS), 2.8-3.6s breath/room noise (~-45dB)
        runCmd(
            "ffmpeg", "-y",
            "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=16000:duration=1.0,volume=4.0",
            "-f", "lavfi", "-i", "anullsrc=r=16000:cl=mono:d=0.9",
            "-f", "lavfi", "-i", "sine=frequency=550:sample_rate=16000:duration=0.9,volume=3.0",
            "-f", "lavfi", "-i", "anoisesrc=r=16000:color=pink:amplitude=0.03:duration=0.8",
            "-filter_complex", "[0:a][1:a][2:a][3:a]concat=n=4:v=0:a=1[out]",
            "-map", "[out]",
            "-c:a", "pcm_s16le",
            wavFile.absolutePath
        )

        val wavBytes = wavFile.readBytes()
        val (pcm, sampleRate, channels) = AudioAnalyzer.decodeWavPcm(wavBytes)
        assertEquals(16000, sampleRate)
        assertEquals(1, channels)

        val analysis = AudioAnalyzer.analyzePcmSamples(pcm, sampleRate, channels, windowStepMs = 50L)
        assertTrue(analysis.totalDurationMs >= 3400L)
        assertTrue(analysis.waveformNormalized.size == 140)

        val suggestedDb = AudioAnalyzer.estimateSuggestedThresholdDb(analysis)
        assertTrue("Suggested threshold should sit between room floor and speech ($suggestedDb dB)", suggestedDb in -52f..-22f)

        val silenceSegments = AudioAnalyzer.detectSilenceSegments(
            analysis,
            SilenceEditorConfig(
                thresholdDb = -32f,
                minSilenceMs = 450L,
                prePadMs = 80L,
                postPadMs = 80L,
                preserveNaturalPauses = true
            )
        )
        assertTrue("Should detect middle silence + trailing breath noise, got ${silenceSegments.size}: $silenceSegments", silenceSegments.size >= 2)
        assertTrue(silenceSegments.any { it.startMs in 900L..1250L && it.durationMs >= 450L })

        val captions = listOf(
            CaptionSegment(
                id = "c1",
                startMs = 100L,
                endMs = 950L,
                text = "नमस्ते दोस्तों",
                language = "hi"
            ),
            CaptionSegment(
                id = "c2",
                startMs = 1950L,
                endMs = 2700L,
                text = "Aaj hum audio clean karenge",
                language = "hi-Latn"
            )
        )
        val bRoll = listOf(
            BRollItem(
                id = "b1",
                keyword = "Creator Studio",
                searchQuery = "video editor microphone studio",
                rationale = "Matches Hinglish editing line",
                startMs = 2000L,
                durationMs = 700L,
                title = "Studio Mic"
            )
        )

        val clips = AudioAnalyzer.applySilenceCutsToClips(
            sourceUri = "file://${wavFile.absolutePath}",
            title = "HindiVlog",
            totalDurationMs = analysis.totalDurationMs,
            silenceSegments = silenceSegments
        )
        assertEquals("Two spoken segments must remain after cutting 2 silent regions", 2, clips.size)
        assertTrue("Second speech clip should start timeline early after middle pause removal", clips[1].timelineStartMs < 1300L)

        val syncedCaptions = AudioAnalyzer.recalculateCaptionsAfterCuts(captions, silenceSegments)
        assertEquals(2, syncedCaptions.size)
        assertTrue("Second caption must shift earlier from 1950ms -> ${syncedCaptions[1].startMs}ms", syncedCaptions[1].startMs < 1400L)

        val syncedBRoll = AudioAnalyzer.recalculateBRollAfterCuts(bRoll, silenceSegments)
        assertEquals(1, syncedBRoll.size)
        assertTrue("B-roll slot must shift in sync with speech from 2000ms -> ${syncedBRoll[0].startMs}ms", syncedBRoll[0].startMs < 1450L)
    }

    @Test
    fun `hindi devanagari and hinglish transcription JSON mistake flagging and SRT VTT export work cleanly`() {
        val rawJson = """
            {
              "detectedLanguage": "hi-Latn",
              "segments": [
                {
                  "startMs": 150,
                  "endMs": 1850,
                  "text": "नमस्ते दोस्तों आज हम एडिटिंग सीखेंगे",
                  "language": "hi",
                  "isSuspectedMistake": false,
                  "mistakeNote": null,
                  "words": [
                    {"word": "नमस्ते", "startMs": 150, "endMs": 600, "isKeyword": true},
                    {"word": "दोस्तों", "startMs": 600, "endMs": 1000, "isKeyword": false},
                    {"word": "एडिटिंग", "startMs": 1200, "endMs": 1850, "isKeyword": true}
                  ]
                },
                {
                  "startMs": 1900,
                  "endMs": 2650,
                  "text": "umm matlab phir se bolta hoon",
                  "language": "hi-Latn",
                  "isSuspectedMistake": true,
                  "mistakeNote": "False start / retake"
                },
                {
                  "startMs": 2800,
                  "endMs": 5400,
                  "text": "Aaj hum apna B-roll workflow fast banayenge",
                  "language": "hi-Latn",
                  "isSuspectedMistake": false
                }
              ]
            }
        """.trimIndent()

        val parsed = GeminiStudioRepository.parseTranscriptionJson(rawJson, fallbackLang = "Auto", maxDurationMs = 5000L)
        assertEquals("hi-Latn", parsed.detectedLanguage)
        assertEquals(3, parsed.segments.size)
        assertTrue(CaptionRenderer.containsDevanagari(parsed.segments[0].text))
        assertFalse(CaptionRenderer.containsDevanagari(parsed.segments[2].text))
        assertEquals(5000L, parsed.segments[2].endMs)
        assertTrue(parsed.segments[2].words.isNotEmpty())
        assertTrue(parsed.segments[1].isSuspectedMistake)

        // Mark mistake retake for removal and verify export excludes it cleanly
        val filteredList = parsed.segments.mapIndexed { idx, seg ->
            if (idx == 1) seg.copy(markedForRemoval = true) else seg
        }
        val srt = CaptionRenderer.exportSrt(filteredList)
        val vtt = CaptionRenderer.exportVtt(filteredList)

        assertTrue(srt.contains("नमस्ते दोस्तों आज हम एडिटिंग सीखेंगे"))
        assertTrue(srt.contains("Aaj hum apna B-roll workflow fast banayenge"))
        assertFalse("Removed retake must be excluded from exported SRT", srt.contains("matlab phir se"))
        assertTrue(vtt.startsWith("WEBVTT"))
        assertTrue(vtt.contains("00:00:02.800 --> 00:00:05.000"))
    }

    @Test
    fun `caption bitmap renderer draws visible Hindi Devanagari karaoke highlight and Lower Third bar`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val hindiSeg = CaptionSegment(
            startMs = 0L,
            endMs = 2000L,
            text = "आज हम नया वीडियो बनाएंगे",
            language = "hi",
            words = GeminiStudioRepository.synthesizeWordTimings("आज हम नया वीडियो बनाएंगे", 0L, 2000L)
        )

        val karaokeBmp = CaptionRenderer.renderCaptionOverlayBitmap(
            context = context,
            width = 720,
            height = 1280,
            captions = listOf(hindiSeg),
            style = CaptionStyleConfig(
                style = CaptionAnimationStyle.KARAOKE,
                highlightColorHex = "#22D3EE",
                positionYFraction = 0.78f
            ),
            timeMs = 500L
        )
        var nonTransparentPx = 0
        var cyanishPx = 0
        for (y in (1280 * 0.65f).toInt() until (1280 * 0.92f).toInt()) {
            for (x in 60 until 660 step 2) {
                val p = karaokeBmp.getPixel(x, y)
                if (Color.alpha(p) > 40) {
                    nonTransparentPx++
                    if (Color.blue(p) > Color.red(p) + 40 && Color.green(p) > Color.red(p) + 30) {
                        cyanishPx++
                    }
                }
            }
        }
        assertTrue("Hindi karaoke overlay must render visible pixels, got $nonTransparentPx", nonTransparentPx > 300)
        assertTrue("Active word karaoke pill/text must render cyan highlight, got $cyanishPx", cyanishPx > 20)
        karaokeBmp.recycle()

        val hinglishSeg = CaptionSegment(
            startMs = 0L,
            endMs = 2000L,
            text = "Creator setup ready hai",
            language = "hi-Latn",
            words = GeminiStudioRepository.synthesizeWordTimings("Creator setup ready hai", 0L, 2000L)
        )
        val lowerThirdBmp = CaptionRenderer.renderCaptionOverlayBitmap(
            context = context,
            width = 720,
            height = 1280,
            captions = listOf(hinglishSeg),
            style = CaptionStyleConfig(
                style = CaptionAnimationStyle.LOWER_THIRD,
                highlightColorHex = "#F59E0B",
                backgroundBoxEnabled = true
            ),
            timeMs = 600L
        )
        var amberAccentPx = 0
        for (y in (1280 * 0.65f).toInt() until (1280 * 0.92f).toInt()) {
            for (x in 40 until 680 step 2) {
                val p = lowerThirdBmp.getPixel(x, y)
                if (Color.alpha(p) > 200 && Color.red(p) > 200 && Color.blue(p) < 80) {
                    amberAccentPx++
                }
            }
        }
        assertTrue("Lower Third style must draw left amber accent bar + text, got $amberAccentPx", amberAccentPx > 20)
        lowerThirdBmp.recycle()
    }

    @Test
    fun `AI B-roll parser and Pexels Pixabay Unsplash Wikimedia NASA stock parsers extract real assets`() {
        val aiBRollJson = """
            {
              "suggestions": [
                {
                  "startMs": 3200,
                  "durationMs": 3000,
                  "keyword": "Coffee Brew",
                  "searchQuery": "barista pouring latte coffee slow motion",
                  "rationale": "Visualizes morning creator routine mentioned in Hinglish dialogue"
                }
              ]
            }
        """.trimIndent()
        val slots = GeminiStudioRepository.parseBRollJson(aiBRollJson)
        assertEquals(1, slots.size)
        assertEquals("barista pouring latte coffee slow motion", slots[0].searchQuery)
        assertEquals(BRollStatus.SUGGESTED, slots[0].status)

        val pexelsJson = """
            {
              "videos": [
                {
                  "id": 9912,
                  "url": "https://www.pexels.com/video/studio-9912/",
                  "image": "https://images.pexels.com/videos/9912/thumb.jpg",
                  "user": {"name": "Aarav Films"},
                  "video_files": [
                    {"link": "https://videos.pexels.com/9912-sd.mp4", "width": 640, "file_type": "video/mp4"},
                    {"link": "https://videos.pexels.com/9912-hd.mp4", "width": 1280, "file_type": "video/mp4"}
                  ]
                }
              ]
            }
        """.trimIndent()
        val pexelsList = StockMediaRepository.parsePexelsVideosJson(pexelsJson)
        assertEquals(1, pexelsList.size)
        assertTrue(pexelsList[0].isVideo)
        assertEquals("https://videos.pexels.com/9912-hd.mp4", pexelsList[0].mediaUrl)
        assertEquals("Pexels", pexelsList[0].provider)

        val pixabayJson = """
            {
              "hits": [
                {
                  "id": 441,
                  "tags": "camera, lens, studio",
                  "pageURL": "https://pixabay.com/videos/441/",
                  "videos": {
                    "medium": {
                      "url": "https://cdn.pixabay.com/441-med.mp4",
                      "thumbnail": "https://i.vimeocdn.com/video/441.jpg"
                    }
                  }
                }
              ]
            }
        """.trimIndent()
        val pixabayList = StockMediaRepository.parsePixabayVideosJson(pixabayJson)
        assertEquals(1, pixabayList.size)
        assertTrue(pixabayList[0].isVideo)
        assertEquals("https://cdn.pixabay.com/441-med.mp4", pixabayList[0].mediaUrl)

        val unsplashJson = """
            {
              "results": [
                {
                  "id": "u-77",
                  "alt_description": "Creator desk neon glow",
                  "links": {"html": "https://unsplash.com/photos/u-77"},
                  "urls": {
                    "regular": "https://images.unsplash.com/photo-u77-reg.jpg",
                    "small": "https://images.unsplash.com/photo-u77-sm.jpg"
                  },
                  "user": {"name": "Riya"}
                }
              ]
            }
        """.trimIndent()
        val unsplashList = StockMediaRepository.parseUnsplashPhotosJson(unsplashJson)
        assertEquals(1, unsplashList.size)
        assertFalse(unsplashList[0].isVideo)
        assertEquals("Unsplash", unsplashList[0].provider)

        val wikiJson = """
            {
              "query": {
                "pages": {
                  "101": {
                    "title": "File:Microphone studio setup.jpg",
                    "imageinfo": [
                      {
                        "url": "https://upload.wikimedia.org/mic.jpg",
                        "thumburl": "https://upload.wikimedia.org/thumb/mic.jpg",
                        "descriptionurl": "https://commons.wikimedia.org/wiki/File:Microphone_studio_setup.jpg",
                        "mime": "image/jpeg",
                        "extmetadata": {"LicenseShortName": {"value": "CC BY 4.0"}}
                      }
                    ]
                  }
                }
              }
            }
        """.trimIndent()
        val wikiList = StockMediaRepository.parseWikimediaJson(wikiJson)
        assertEquals(1, wikiList.size)
        assertEquals("Wikimedia Commons", wikiList[0].provider)
        assertEquals("CC BY 4.0", wikiList[0].licenseText)

        val nasaJson = """
            {
              "collection": {
                "items": [
                  {
                    "data": [{"nasa_id": "ARC-123", "title": "Earth Horizon 4K", "media_type": "image"}],
                    "links": [{"rel": "preview", "href": "https://images-assets.nasa.gov/image/ARC-123/ARC-123~thumb.jpg"}]
                  }
                ]
              }
            }
        """.trimIndent()
        val nasaList = StockMediaRepository.parseNasaJson(nasaJson)
        assertEquals(1, nasaList.size)
        assertEquals("NASA Library", nasaList[0].provider)
    }
}

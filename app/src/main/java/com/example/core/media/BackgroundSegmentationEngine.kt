package com.example.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.util.Log
import com.example.R
import com.example.core.model.BackgroundCategory
import com.example.core.model.BackgroundStudioConfig
import com.example.core.model.ColorGradingConfig
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.Segmenter
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.roundToInt

private const val TAG = "BgSegmentationEngine"

data class StudioBackgroundPreset(
    val id: String,
    val category: BackgroundCategory,
    val title: String,
    val drawableResId: Int? = null,
    val ambientColors: IntArray = intArrayOf(0xFF1A2233.toInt(), 0xFF0E131D.toInt())
)

data class EnvironmentLightingProfile(
    val avgR: Float,
    val avgG: Float,
    val avgB: Float,
    val avgLuma: Float,
    val keyLightBiasX: Float // -1f = brighter on left, +1f = brighter on right
)

class BackgroundSegmentationEngine(private val context: Context) {

    private val streamSegmenter: Segmenter by lazy {
        val options = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.STREAM_MODE)
            .enableRawSizeMask()
            .build()
        Segmentation.getClient(options)
    }

    private val singleSegmenter: Segmenter by lazy {
        val options = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .enableRawSizeMask()
            .build()
        Segmentation.getClient(options)
    }

    private var previousMask: FloatArray? = null
    private var previousMaskW = 0
    private var previousMaskH = 0

    fun resetTemporalState() {
        previousMask = null
        previousMaskW = 0
        previousMaskH = 0
    }

    fun availablePresets(): List<StudioBackgroundPreset> = listOf(
        StudioBackgroundPreset(
            id = "creator_studio",
            category = BackgroundCategory.CREATOR_STUDIO,
            title = "Modern Creator Studio",
            drawableResId = R.drawable.img_bg_creator_studio,
            ambientColors = intArrayOf(0xFF142838.toInt(), 0xFF281E17.toInt())
        ),
        StudioBackgroundPreset(
            id = "podcast_studio",
            category = BackgroundCategory.PODCAST_STUDIO,
            title = "Warm Podcast Studio",
            drawableResId = R.drawable.img_bg_podcast_studio,
            ambientColors = intArrayOf(0xFF332014.toInt(), 0xFF141110.toInt())
        ),
        StudioBackgroundPreset(
            id = "pro_office",
            category = BackgroundCategory.OFFICE,
            title = "Executive Daylight Office",
            drawableResId = R.drawable.img_bg_pro_office,
            ambientColors = intArrayOf(0xFF9FB2C4.toInt(), 0xFF53483D.toInt())
        ),
        StudioBackgroundPreset(
            id = "luxury_interior",
            category = BackgroundCategory.LUXURY_INTERIOR,
            title = "Luxury Lounge Interior",
            drawableResId = R.drawable.img_bg_luxury_interior,
            ambientColors = intArrayOf(0xFF3A3129.toInt(), 0xFF181615.toInt())
        ),
        StudioBackgroundPreset(
            id = "newsroom",
            category = BackgroundCategory.NEWSROOM,
            title = "Broadcast Newsroom",
            drawableResId = R.drawable.img_bg_creator_studio,
            ambientColors = intArrayOf(0xFF0E2A47.toInt(), 0xFF091321.toInt())
        ),
        StudioBackgroundPreset(
            id = "home_studio",
            category = BackgroundCategory.HOME_STUDIO,
            title = "Cozy Home Studio",
            drawableResId = R.drawable.img_bg_podcast_studio,
            ambientColors = intArrayOf(0xFF2C2623.toInt(), 0xFF171514.toInt())
        ),
        StudioBackgroundPreset(
            id = "outdoor_golden",
            category = BackgroundCategory.OUTDOOR,
            title = "Outdoor Golden Daylight",
            drawableResId = R.drawable.img_bg_pro_office,
            ambientColors = intArrayOf(0xFF6B8A9E.toInt(), 0xFF8C6B48.toInt())
        ),
        StudioBackgroundPreset(
            id = "cinematic_set",
            category = BackgroundCategory.CINEMATIC,
            title = "Cinematic Anamorphic Set",
            drawableResId = R.drawable.img_bg_luxury_interior,
            ambientColors = intArrayOf(0xFF102833.toInt(), 0xFF332011.toInt())
        )
    )

    fun loadBackgroundBitmap(config: BackgroundStudioConfig, targetW: Int, targetH: Int): Bitmap {
        val raw: Bitmap? = when (config.category) {
            BackgroundCategory.CUSTOM_UPLOAD, BackgroundCategory.AI_GENERATED -> {
                config.customImagePath?.let { path ->
                    val f = File(path)
                    if (f.exists()) BitmapFactory.decodeFile(f.absolutePath) else null
                }
            }
            else -> {
                val preset = availablePresets().firstOrNull { it.id == config.presetId }
                    ?: availablePresets().firstOrNull { it.category == config.category }
                    ?: availablePresets().first()
                preset.drawableResId?.let { BitmapFactory.decodeResource(context.resources, it) }
            }
        }

        val out = Bitmap.createBitmap(targetW.coerceAtLeast(64), targetH.coerceAtLeast(64), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        if (raw != null) {
            val srcRatio = raw.width.toFloat() / raw.height.coerceAtLeast(1).toFloat()
            val dstRatio = out.width.toFloat() / out.height.coerceAtLeast(1).toFloat()
            val scaleBase = if (srcRatio > dstRatio) {
                out.height.toFloat() / raw.height.coerceAtLeast(1).toFloat()
            } else {
                out.width.toFloat() / raw.width.coerceAtLeast(1).toFloat()
            }
            val perspectiveZoom = 1f + abs(config.backgroundPerspective) * 0.14f
            val finalScale = scaleBase * perspectiveZoom
            val dx = (out.width - raw.width * finalScale) * 0.5f + config.backgroundPerspective * out.width * 0.04f
            val dy = (out.height - raw.height * finalScale) * 0.5f

            val matrix = Matrix().apply {
                postScale(finalScale, finalScale)
                postTranslate(dx, dy)
            }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(raw, matrix, paint)
            raw.recycle()
        } else {
            val grad = LinearGradient(
                0f, 0f, 0f, out.height.toFloat(),
                0xFF152030.toInt(), 0xFF0A0D14.toInt(),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, out.width.toFloat(), out.height.toFloat(), Paint().apply { shader = grad })
        }

        when (config.category) {
            BackgroundCategory.NEWSROOM -> canvas.drawColor(0x330B2E59)
            BackgroundCategory.OUTDOOR -> canvas.drawColor(0x22FFD79A)
            BackgroundCategory.CINEMATIC -> canvas.drawColor(0x3008242C)
            else -> Unit
        }

        val blurStrength = if (config.depthAwareBlur) config.backgroundBlur else config.backgroundBlur * 0.5f
        val blurred = if (blurStrength > 0.03f) {
            fastBlur(out, blurStrength)
        } else out

        if (abs(config.backgroundBrightness) > 0.02f) {
            val brightOut = Bitmap.createBitmap(blurred.width, blurred.height, Bitmap.Config.ARGB_8888)
            val bCanvas = Canvas(brightOut)
            val offset = config.backgroundBrightness * 100f
            val cm = ColorMatrix(
                floatArrayOf(
                    1f, 0f, 0f, 0f, offset,
                    0f, 1f, 0f, 0f, offset,
                    0f, 0f, 1f, 0f, offset,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            bCanvas.drawBitmap(blurred, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(cm) })
            if (blurred !== out) blurred.recycle()
            out.recycle()
            return brightOut
        }
        if (blurred !== out) out.recycle()
        return blurred
    }

    suspend fun compositeFrame(
        foregroundFrame: Bitmap,
        backgroundPlate: Bitmap,
        config: BackgroundStudioConfig,
        streamMode: Boolean,
        colorConfig: ColorGradingConfig = ColorGradingConfig()
    ): Bitmap = withContext(Dispatchers.Default) {
        if (!config.enabled || config.category == BackgroundCategory.NONE) {
            return@withContext foregroundFrame.copy(Bitmap.Config.ARGB_8888, false)
        }
        val segmenter = if (streamMode) streamSegmenter else singleSegmenter
        val maskData = runSegmentation(segmenter, foregroundFrame)
        compositeWithMask(
            foregroundFrame = foregroundFrame,
            rawMask = maskData.third,
            maskW = maskData.first,
            maskH = maskData.second,
            backgroundPlate = backgroundPlate,
            config = config,
            streamMode = streamMode,
            colorConfig = colorConfig
        )
    }

    /**
     * Deterministic pixel-level AI compositing & relighting engine given a segmentation confidence mask.
     * Applies:
     * 1. Spatial 3x3 edge refinement & temporal EMA smoothing (anti-flicker)
     * 2. Source background spill decontamination around semi-transparent hair/clothing boundaries
     * 3. Ambient + directional key-light estimation & skin-tone-protected subject relighting
     * 4. Key-light-aware directional contact shadow
     * 5. Optional subject/background exposure separation (subjectBackgroundSplit)
     */
    fun compositeWithMask(
        foregroundFrame: Bitmap,
        rawMask: FloatArray,
        maskW: Int,
        maskH: Int,
        backgroundPlate: Bitmap,
        config: BackgroundStudioConfig,
        streamMode: Boolean,
        colorConfig: ColorGradingConfig = ColorGradingConfig()
    ): Bitmap {
        if (!config.enabled || config.category == BackgroundCategory.NONE) {
            return foregroundFrame.copy(Bitmap.Config.ARGB_8888, false)
        }

        val w = foregroundFrame.width
        val h = foregroundFrame.height
        val refine = config.edgeRefinement.coerceIn(0f, 1f)

        // 1. Spatial feather pass on mask if edge refinement enabled
        var processedMask = if (refine > 0.15f && maskW >= 3 && maskH >= 3) {
            spatialRefineMask(rawMask, maskW, maskH, refine)
        } else {
            rawMask.copyOf()
        }

        // 2. Temporal EMA consistency for video streams (stronger smoothing on unstable edge pixels)
        if (streamMode && previousMask != null && previousMaskW == maskW && previousMaskH == maskH) {
            val prev = previousMask!!
            val baseStay = config.frameConsistency.coerceIn(0f, 0.85f)
            val smoothed = FloatArray(processedMask.size)
            for (i in processedMask.indices) {
                val curr = processedMask[i]
                val old = prev[i]
                val isBoundary = curr in 0.08f..0.92f || old in 0.08f..0.92f
                val stayWeight = if (isBoundary) baseStay else (baseStay * 0.55f)
                val diff = abs(curr - old)
                // Relax smoothing on fast subject motion so subject doesn't ghost
                val motionAdaptiveStay = if (diff > 0.45f) stayWeight * 0.35f else stayWeight
                smoothed[i] = old * motionAdaptiveStay + curr * (1f - motionAdaptiveStay)
            }
            processedMask = smoothed
        }
        previousMask = processedMask
        previousMaskW = maskW
        previousMaskH = maskH

        val bgScaled = if (backgroundPlate.width == w && backgroundPlate.height == h) {
            backgroundPlate
        } else {
            Bitmap.createScaledBitmap(backgroundPlate, w, h, true)
        }

        val fgPixels = IntArray(w * h)
        foregroundFrame.getPixels(fgPixels, 0, w, 0, 0, w, h)

        val bgPixels = IntArray(w * h)
        bgScaled.getPixels(bgPixels, 0, w, 0, 0, w, h)
        if (bgScaled !== backgroundPlate) bgScaled.recycle()

        val bgLighting = analyzeBackgroundLighting(bgPixels, w, h)
        val fgSubjectLuma = estimateSubjectLuma(fgPixels, processedMask, w, h, maskW, maskH)
        val origWallRgb = estimateOriginalBackgroundRgb(fgPixels, processedMask, w, h, maskW, maskH)

        val outPixels = IntArray(w * h)

        val lightMatch = config.lightingMatch.coerceIn(0f, 1f)
        val skinKeep = config.skinTonePreservation.coerceIn(0f, 1f)
        val split = colorConfig.subjectBackgroundSplit.coerceIn(-1f, 1f)

        val bgExposureScale = (1f - split * 0.22f).coerceIn(0.65f, 1.35f)
        val subjSplitBoost = split * 24f

        val bgMeanChannel = (bgLighting.avgR + bgLighting.avgG + bgLighting.avgB) / 3f
        val bgCastR = bgLighting.avgR - bgMeanChannel
        val bgCastG = bgLighting.avgG - bgMeanChannel
        val bgCastB = bgLighting.avgB - bgMeanChannel

        // Bounded multiplicative exposure match preserves shadow detail without crushing blacks in dim studios
        val exposureGain = (1f + ((bgLighting.avgLuma - fgSubjectLuma) / 255f) * 0.35f * lightMatch)
            .coerceIn(0.78f, 1.25f)
        val subjBrightOffset = config.subjectBrightness * 52f + subjSplitBoost
        val tempShift = config.colorTemperature * 32f
        val ambientRShift = (bgCastR * 0.65f * lightMatch) + tempShift
        val ambientGShift = (bgCastG * 0.45f * lightMatch)
        val ambientBShift = (bgCastB * 0.65f * lightMatch) - tempShift

        val lowCut = 0.14f + refine * 0.22f
        val highCut = 0.90f - refine * 0.08f
        val invRange = 1f / (highCut - lowCut).coerceAtLeast(0.05f)

        val subjScale = config.subjectScale.coerceIn(0.6f, 1.5f)
        val offsetXPx = (config.subjectOffsetX * w * 0.35f).roundToInt()
        val offsetYPx = (config.subjectOffsetY * h * 0.35f).roundToInt()

        // Cast shadow opposite the key-light horizontal bias
        val shadowDirX = if (abs(bgLighting.keyLightBiasX) > 0.05f) -bgLighting.keyLightBiasX else 0.7f
        val shadowShiftX = (w * 0.028f * shadowDirX).roundToInt()
        val shadowShiftY = (h * 0.015f).roundToInt()
        val shadowStrength = config.shadowIntensity.coerceIn(0f, 1f) * 0.58f
        val deconStrength = (0.35f + refine * 0.55f).coerceIn(0f, 0.9f)

        for (y in 0 until h) {
            val rowOffset = y * w
            val verticalShadowWeight = (0.35f + 0.65f * (y.toFloat() / h.coerceAtLeast(1))).coerceIn(0.35f, 1f)
            for (x in 0 until w) {
                val idx = rowOffset + x
                val nx = if (w > 1) x.toFloat() / (w - 1) - 0.5f else 0f

                val srcX = (((x - w * 0.5f - offsetXPx) / subjScale) + w * 0.5f).roundToInt()
                val srcY = (((y - h * 0.5f - offsetYPx) / subjScale) + h * 0.5f).roundToInt()

                val bgPx = bgPixels[idx]
                var bgR = ((bgPx ushr 16) and 0xFF) * bgExposureScale
                var bgG = ((bgPx ushr 8) and 0xFF) * bgExposureScale
                var bgB = (bgPx and 0xFF) * bgExposureScale

                // Contact & directional shadow onto background
                if (shadowStrength > 0.02f) {
                    val shSrcX = srcX - shadowShiftX
                    val shSrcY = srcY - shadowShiftY
                    if (shSrcX in 0 until w && shSrcY in 0 until h) {
                        val shAlpha = sampleBilinearMask(processedMask, maskW, maskH, shSrcX.toFloat() / w, shSrcY.toFloat() / h)
                        if (shAlpha > 0.30f) {
                            val dim = 1f - (shAlpha * shadowStrength * verticalShadowWeight)
                            bgR *= dim
                            bgG *= dim
                            bgB *= dim
                        }
                    }
                }

                if (srcX !in 0 until w || srcY !in 0 until h) {
                    outPixels[idx] = (0xFF shl 24) or
                        (bgR.roundToInt().coerceIn(0, 255) shl 16) or
                        (bgG.roundToInt().coerceIn(0, 255) shl 8) or
                        bgB.roundToInt().coerceIn(0, 255)
                    continue
                }

                val rawAlpha = sampleBilinearMask(processedMask, maskW, maskH, srcX.toFloat() / w, srcY.toFloat() / h)
                val alpha = ((rawAlpha - lowCut) * invRange).coerceIn(0f, 1f)

                if (alpha <= 0.01f) {
                    outPixels[idx] = (0xFF shl 24) or
                        (bgR.roundToInt().coerceIn(0, 255) shl 16) or
                        (bgG.roundToInt().coerceIn(0, 255) shl 8) or
                        bgB.roundToInt().coerceIn(0, 255)
                    continue
                }

                val fgPx = fgPixels[srcY * w + srcX]
                var fgR = ((fgPx ushr 16) and 0xFF).toFloat()
                var fgG = ((fgPx ushr 8) and 0xFF).toFloat()
                var fgB = (fgPx and 0xFF).toFloat()

                // 3. Color Spill Decontamination along hair/body boundary (prevents original background halo)
                if (alpha < 0.90f && deconStrength > 0.05f) {
                    val boundaryWeight = (1f - alpha) * deconStrength
                    fgR += (fgR - origWallRgb[0]) * boundaryWeight * 0.45f
                    fgG += (fgG - origWallRgb[1]) * boundaryWeight * 0.45f
                    fgB += (fgB - origWallRgb[2]) * boundaryWeight * 0.45f
                    fgR = fgR.coerceIn(0f, 255f)
                    fgG = fgG.coerceIn(0f, 255f)
                    fgB = fgB.coerceIn(0f, 255f)
                }

                // 4. Skin-tone protection + Directional Key-Light gradient + Rim light wrap
                val isSkinLike = fgR > fgG && fgG > fgB && (fgR - fgB) > 16f
                val envWeight = if (isSkinLike) (1f - skinKeep * 0.68f) else 1f
                val directionalGain = 1f + (bgLighting.keyLightBiasX * nx * 0.24f * lightMatch * envWeight)
                val edgeWrap = if (alpha < 0.88f) (1f - alpha) * 0.50f * lightMatch else 0f

                fgR = ((fgR * directionalGain) + subjBrightOffset + ambientRShift * envWeight + (bgR - fgR) * edgeWrap).coerceIn(0f, 255f)
                fgG = ((fgG * directionalGain) + subjBrightOffset + ambientGShift * envWeight + (bgG - fgG) * edgeWrap).coerceIn(0f, 255f)
                fgB = ((fgB * directionalGain) + subjBrightOffset + ambientBShift * envWeight + (bgB - fgB) * edgeWrap).coerceIn(0f, 255f)

                val invAlpha = 1f - alpha
                val outR = (fgR * alpha + bgR * invAlpha).roundToInt().coerceIn(0, 255)
                val outG = (fgG * alpha + bgG * invAlpha).roundToInt().coerceIn(0, 255)
                val outB = (fgB * alpha + bgB * invAlpha).roundToInt().coerceIn(0, 255)
                outPixels[idx] = (0xFF shl 24) or (outR shl 16) or (outG shl 8) or outB
            }
        }

        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(outPixels, 0, w, 0, 0, w, h)
        }
    }

    private fun spatialRefineMask(mask: FloatArray, mw: Int, mh: Int, refine: Float): FloatArray {
        val out = FloatArray(mask.size)
        val centerW = (1f - refine * 0.45f).coerceIn(0.45f, 1f)
        val neighborW = (1f - centerW) * 0.25f
        for (y in 0 until mh) {
            val row = y * mw
            val yUp = (y - 1).coerceAtLeast(0) * mw
            val yDn = (y + 1).coerceAtMost(mh - 1) * mw
            for (x in 0 until mw) {
                val c = mask[row + x]
                // Only feather near edges to keep solid subject/background crisp
                if (c in 0.03f..0.97f) {
                    val xL = (x - 1).coerceAtLeast(0)
                    val xR = (x + 1).coerceAtMost(mw - 1)
                    out[row + x] = (
                        c * centerW +
                            (mask[yUp + x] + mask[yDn + x] + mask[row + xL] + mask[row + xR]) * neighborW
                        ).coerceIn(0f, 1f)
                } else {
                    out[row + x] = c
                }
            }
        }
        return out
    }

    fun analyzeBackgroundLighting(bgPixels: IntArray, w: Int, h: Int): EnvironmentLightingProfile {
        var rSum = 0.0
        var gSum = 0.0
        var bSum = 0.0
        var leftLuma = 0.0
        var leftCount = 0
        var rightLuma = 0.0
        var rightCount = 0
        var count = 0

        val stepX = (w / 16).coerceAtLeast(1)
        val stepY = (h / 16).coerceAtLeast(1)
        for (y in 0 until h step stepY) {
            val row = y * w
            for (x in 0 until w step stepX) {
                val px = bgPixels[row + x]
                val r = (px ushr 16) and 0xFF
                val g = (px ushr 8) and 0xFF
                val b = px and 0xFF
                rSum += r
                gSum += g
                bSum += b
                val luma = 0.2126 * r + 0.7152 * g + 0.0722 * b
                if (x < w / 2) {
                    leftLuma += luma
                    leftCount++
                } else {
                    rightLuma += luma
                    rightCount++
                }
                count++
            }
        }
        val n = count.coerceAtLeast(1).toFloat()
        val avgR = (rSum / n).toFloat()
        val avgG = (gSum / n).toFloat()
        val avgB = (bSum / n).toFloat()
        val avgLuma = (0.2126f * avgR + 0.7152f * avgG + 0.0722f * avgB)
        val lAvg = (leftLuma / leftCount.coerceAtLeast(1)).toFloat()
        val rAvg = (rightLuma / rightCount.coerceAtLeast(1)).toFloat()
        val bias = ((rAvg - lAvg) / 96f).coerceIn(-1f, 1f)
        return EnvironmentLightingProfile(avgR, avgG, avgB, avgLuma, bias)
    }

    private fun estimateSubjectLuma(
        fgPixels: IntArray,
        mask: FloatArray,
        w: Int,
        h: Int,
        mw: Int,
        mh: Int
    ): Float {
        var lumaSum = 0.0
        var count = 0
        val stepX = (w / 16).coerceAtLeast(1)
        val stepY = (h / 16).coerceAtLeast(1)
        for (y in 0 until h step stepY) {
            val mY = ((y * mh) / h).coerceIn(0, mh - 1)
            val row = y * w
            for (x in 0 until w step stepX) {
                val mX = ((x * mw) / w).coerceIn(0, mw - 1)
                if (mask[mY * mw + mX] > 0.70f) {
                    val px = fgPixels[row + x]
                    val r = (px ushr 16) and 0xFF
                    val g = (px ushr 8) and 0xFF
                    val b = px and 0xFF
                    lumaSum += 0.2126 * r + 0.7152 * g + 0.0722 * b
                    count++
                }
            }
        }
        return if (count > 0) (lumaSum / count).toFloat() else 128f
    }

    private fun estimateOriginalBackgroundRgb(
        fgPixels: IntArray,
        mask: FloatArray,
        w: Int,
        h: Int,
        mw: Int,
        mh: Int
    ): FloatArray {
        var rSum = 0.0
        var gSum = 0.0
        var bSum = 0.0
        var count = 0
        val stepX = (w / 16).coerceAtLeast(1)
        val stepY = (h / 16).coerceAtLeast(1)
        for (y in 0 until h step stepY) {
            val mY = ((y * mh) / h).coerceIn(0, mh - 1)
            val row = y * w
            for (x in 0 until w step stepX) {
                val mX = ((x * mw) / w).coerceIn(0, mw - 1)
                if (mask[mY * mw + mX] < 0.12f) {
                    val px = fgPixels[row + x]
                    rSum += (px ushr 16) and 0xFF
                    gSum += (px ushr 8) and 0xFF
                    bSum += px and 0xFF
                    count++
                }
            }
        }
        if (count == 0) return floatArrayOf(128f, 128f, 128f)
        return floatArrayOf((rSum / count).toFloat(), (gSum / count).toFloat(), (bSum / count).toFloat())
    }

    private suspend fun runSegmentation(
        segmenter: Segmenter,
        bitmap: Bitmap
    ): Triple<Int, Int, FloatArray> = suspendCancellableCoroutine { cont ->
        val input = InputImage.fromBitmap(bitmap, 0)
        segmenter.process(input)
            .addOnSuccessListener { mask ->
                val mw = mask.width
                val mh = mask.height
                val buf = mask.buffer
                buf.rewind()
                val arr = FloatArray(mw * mh)
                for (i in arr.indices) {
                    arr[i] = buf.float
                }
                if (cont.isActive) cont.resume(Triple(mw, mh, arr))
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "ML Kit segmentation failed", e)
                if (cont.isActive) cont.resumeWithException(e)
            }
    }

    private fun sampleBilinearMask(mask: FloatArray, mw: Int, mh: Int, u: Float, v: Float): Float {
        val fx = (u * (mw - 1)).coerceIn(0f, (mw - 1).toFloat())
        val fy = (v * (mh - 1)).coerceIn(0f, (mh - 1).toFloat())
        val x0 = fx.toInt()
        val y0 = fy.toInt()
        val x1 = (x0 + 1).coerceAtMost(mw - 1)
        val y1 = (y0 + 1).coerceAtMost(mh - 1)
        val dx = fx - x0
        val dy = fy - y0

        val c00 = mask[y0 * mw + x0]
        val c10 = mask[y0 * mw + x1]
        val c01 = mask[y1 * mw + x0]
        val c11 = mask[y1 * mw + x1]
        val top = c00 + (c10 - c00) * dx
        val bot = c01 + (c11 - c01) * dx
        return top + (bot - top) * dy
    }

    private fun fastBlur(source: Bitmap, amount: Float): Bitmap {
        val scale = (1f - amount.coerceIn(0f, 1f) * 0.88f).coerceIn(0.08f, 0.9f)
        val smallW = (source.width * scale).roundToInt().coerceAtLeast(16)
        val smallH = (source.height * scale).roundToInt().coerceAtLeast(16)
        val down = Bitmap.createScaledBitmap(source, smallW, smallH, true)
        val up = Bitmap.createScaledBitmap(down, source.width, source.height, true)
        down.recycle()
        return up
    }
}

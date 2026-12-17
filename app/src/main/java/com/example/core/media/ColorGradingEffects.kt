package com.example.core.media

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES20
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.Crop
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import androidx.media3.effect.Presentation
import androidx.media3.effect.ScaleAndRotateTransformation
import com.example.core.model.AspectRatioOption
import com.example.core.model.ClipItem
import com.example.core.model.ColorGradingConfig
import com.example.core.model.VideoEnhanceConfig
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

@OptIn(UnstableApi::class)
object ColorGradingEffects {

    @Volatile
    private var cachedLutPath: String? = null

    @Volatile
    private var cachedLutData: CubeLutData? = null

    fun loadLutData(color: ColorGradingConfig): CubeLutData? {
        val path = color.customLutPath ?: return null
        if (path == cachedLutPath && cachedLutData != null) {
            return cachedLutData
        }
        val file = File(path)
        if (!file.exists()) return null
        val parsed = runCatching {
            file.inputStream().use { stream ->
                CubeLutParser.parse(stream, color.customLutName ?: file.nameWithoutExtension).getOrNull()
            }
        }.getOrNull()
        if (parsed != null) {
            cachedLutPath = path
            cachedLutData = parsed
        }
        return parsed
    }

    fun resolveDimensions(
        aspectRatio: AspectRatioOption,
        shortSidePx: Int,
        customAspectWidth: Int = 4,
        customAspectHeight: Int = 5
    ): Pair<Int, Int> {
        val safeShort = (shortSidePx / 2 * 2).coerceAtLeast(160)
        val (rawW, rawH) = when (aspectRatio) {
            AspectRatioOption.PORTRAIT_9_16 -> safeShort to (safeShort * 16 / 9)
            AspectRatioOption.LANDSCAPE_16_9 -> (safeShort * 16 / 9) to safeShort
            AspectRatioOption.SQUARE_1_1 -> safeShort to safeShort
            AspectRatioOption.CUSTOM -> {
                val cw = customAspectWidth.coerceAtLeast(1)
                val ch = customAspectHeight.coerceAtLeast(1)
                if (cw <= ch) {
                    safeShort to (safeShort * ch / cw)
                } else {
                    (safeShort * cw / ch) to safeShort
                }
            }
        }
        return ((rawW / 2) * 2).coerceAtLeast(160) to ((rawH / 2) * 2).coerceAtLeast(160)
    }

    fun buildEffects(
        context: Context,
        color: ColorGradingConfig,
        enhance: VideoEnhanceConfig,
        clip: ClipItem? = null,
        aspectRatio: AspectRatioOption? = null,
        targetShortSidePx: Int? = null,
        customAspectWidth: Int = 4,
        customAspectHeight: Int = 5
    ): List<Effect> {
        val effects = mutableListOf<Effect>()

        // 1. Clip geometric edits (crop, rotation, scale)
        if (clip != null) {
            val hasCrop = clip.cropLeft > 0.01f || clip.cropTop > 0.01f ||
                clip.cropRight < 0.99f || clip.cropBottom < 0.99f
            if (hasCrop) {
                val left = (clip.cropLeft * 2f - 1f).coerceIn(-1f, 0.9f)
                val right = (clip.cropRight * 2f - 1f).coerceIn(left + 0.05f, 1f)
                val bottom = (1f - clip.cropBottom * 2f).coerceIn(-1f, 0.9f)
                val top = (1f - clip.cropTop * 2f).coerceIn(bottom + 0.05f, 1f)
                effects.add(Crop(left, right, bottom, top))
            }
            if (clip.rotationDegrees != 0f || clip.scale != 1.0f) {
                effects.add(
                    ScaleAndRotateTransformation.Builder()
                        .setRotationDegrees(clip.rotationDegrees)
                        .setScale(clip.scale, clip.scale)
                        .build()
                )
            }
        }

        // 2. Unified GPU Shader for all 17 Color Grading controls + 3D .cube LUT + Sharpness + Vignette + Film Grain
        val mergedColor = mergeEnhanceIntoColor(color, enhance)
        val lutData = loadLutData(mergedColor)
        val gradingEffect = StudioColorGradingGlEffect(mergedColor, lutData)
        if (!gradingEffect.isNoOp(1, 1)) {
            effects.add(gradingEffect)
        }

        // 3. Presentation aspect ratio and resolution (used for export / aspect framing)
        if (aspectRatio != null && targetShortSidePx != null) {
            val (w, h) = resolveDimensions(aspectRatio, targetShortSidePx, customAspectWidth, customAspectHeight)
            effects.add(Presentation.createForWidthAndHeight(w, h, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP))
        }

        return effects
    }

    fun mergeEnhanceIntoColor(color: ColorGradingConfig, enhance: VideoEnhanceConfig): ColorGradingConfig {
        return color.copy(
            exposure = (color.exposure + enhance.exposureCorrection * 0.65f).coerceIn(-1f, 1f),
            contrast = (color.contrast + enhance.contrastCorrection * 0.65f).coerceIn(-1f, 1f),
            sharpness = (color.sharpness + enhance.sharpen * 0.55f).coerceIn(0f, 1f)
        )
    }

    /**
     * Exact CPU frame-level Color Grading + 3D LUT + Sharpness + Vignette + Grain evaluator.
     * Matches the GLSL fragment shader math so Before/After split previews and software
     * prepasses produce consistent color science with the GPU Media3 export pipeline.
     */
    fun applyColorGradingToBitmap(
        source: Bitmap,
        color: ColorGradingConfig,
        explicitLut: CubeLutData? = null,
        frameIndex: Long = 0L
    ): Bitmap {
        val lut = explicitLut ?: loadLutData(color)
        val w = source.width
        val h = source.height
        val srcPx = IntArray(w * h)
        source.getPixels(srcPx, 0, w, 0, 0, w, h)
        val outPx = applyColorGradingToPixels(srcPx, w, h, color, lut, frameIndex)
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(outPx, 0, w, 0, 0, w, h)
        }
    }

    fun applyColorGradingToPixels(
        srcPx: IntArray,
        w: Int,
        h: Int,
        color: ColorGradingConfig,
        lut: CubeLutData? = null,
        frameIndex: Long = 0L
    ): IntArray {
        val outPx = IntArray(w * h)
        val sharp = color.sharpness.coerceIn(0f, 1f) * 1.15f
        val vignetteAmt = color.vignette.coerceIn(0f, 1f)
        val grainAmt = color.grain.coerceIn(0f, 1f) * 0.14f
        val lutMix = if (lut != null) color.lutIntensity.coerceIn(0f, 1f) else 0f
        val lutScratch = FloatArray(3)
        val timeSeed = (frameIndex % 1000L).toFloat() * 0.137f

        val hueRad = Math.toRadians(color.hue.coerceIn(-180f, 180f).toDouble())
        val cosH = cos(hueRad).toFloat()
        val sinH = sin(hueRad).toFloat()

        val expMult = 2.0f.pow(color.exposure * 1.15f)
        val contrastFactor = 1f + color.contrast * 0.85f
        val gammaPow = (1f / color.gamma.coerceIn(0.5f, 2.0f)).coerceIn(0.45f, 2.1f)
        val skinKeep = color.skinToneCorrection.coerceIn(0f, 1f)

        for (y in 0 until h) {
            val row = y * w
            val ny = if (h > 1) y.toFloat() / (h - 1) - 0.5f else 0f
            val yUp = max(0, y - 1) * w
            val yDn = min(h - 1, y + 1) * w

            for (x in 0 until w) {
                val idx = row + x
                val px = srcPx[idx]
                val a = (px ushr 24) and 0xFF
                var r = ((px ushr 16) and 0xFF) / 255f
                var g = ((px ushr 8) and 0xFF) / 255f
                var b = (px and 0xFF) / 255f

                // 1. 3x3 Unsharp Mask Sharpness
                if (sharp > 0.01f && w >= 3 && h >= 3) {
                    val xL = max(0, x - 1)
                    val xR = min(w - 1, x + 1)
                    val pU = srcPx[yUp + x]
                    val pD = srcPx[yDn + x]
                    val pL = srcPx[row + xL]
                    val pR = srcPx[row + xR]
                    val avgR = (((pU ushr 16) and 0xFF) + ((pD ushr 16) and 0xFF) + ((pL ushr 16) and 0xFF) + ((pR ushr 16) and 0xFF)) / (4f * 255f)
                    val avgG = (((pU ushr 8) and 0xFF) + ((pD ushr 8) and 0xFF) + ((pL ushr 8) and 0xFF) + ((pR ushr 8) and 0xFF)) / (4f * 255f)
                    val avgB = ((pU and 0xFF) + (pD and 0xFF) + (pL and 0xFF) + (pR and 0xFF)) / (4f * 255f)
                    r = (r + (r - avgR) * sharp).coerceIn(0f, 1f)
                    g = (g + (g - avgG) * sharp).coerceIn(0f, 1f)
                    b = (b + (b - avgB) * sharp).coerceIn(0f, 1f)
                }

                // 2. Exposure & Brightness
                r = (r * expMult + color.brightness * 0.35f).coerceIn(0f, 1f)
                g = (g * expMult + color.brightness * 0.35f).coerceIn(0f, 1f)
                b = (b * expMult + color.brightness * 0.35f).coerceIn(0f, 1f)

                // 3. Temperature & Tint with Skin-Tone Protection
                val skinWeight = computeSkinWeight(r, g, b)
                val tempReduce = 1f - skinWeight * skinKeep * 0.45f
                val tempShift = color.temperature * 0.16f * tempReduce
                val tintShift = color.tint * 0.12f * tempReduce
                r = (r + tempShift + tintShift * 0.5f).coerceIn(0f, 1f)
                g = (g - tintShift * 0.7f).coerceIn(0f, 1f)
                b = (b - tempShift + tintShift * 0.5f).coerceIn(0f, 1f)

                // 4. Blacks & Whites Pivot + Highlights & Shadows Tone Mapping
                val lum = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val shadowWeight = (1f - lum) * (1f - lum)
                val highlightWeight = lum * lum
                val toneDelta = color.shadows * 0.28f * shadowWeight +
                    color.highlights * 0.28f * highlightWeight +
                    color.blacks * 0.14f * ((1f - lum).pow(3)) +
                    color.whites * 0.14f * (lum.pow(3))
                r = (r + toneDelta).coerceIn(0f, 1f)
                g = (g + toneDelta).coerceIn(0f, 1f)
                b = (b + toneDelta).coerceIn(0f, 1f)

                // 5. Contrast & Gamma
                r = (((r - 0.5f) * contrastFactor) + 0.5f).coerceIn(0f, 1f).pow(gammaPow)
                g = (((g - 0.5f) * contrastFactor) + 0.5f).coerceIn(0f, 1f).pow(gammaPow)
                b = (((b - 0.5f) * contrastFactor) + 0.5f).coerceIn(0f, 1f).pow(gammaPow)

                // 6. Saturation & Skin-Protected Vibrance
                val lum2 = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val cMax = max(r, max(g, b))
                val cMin = min(r, min(g, b))
                val satEstimate = cMax - cMin
                val vibGain = color.vibrance * (1f - satEstimate) * (1f - skinWeight * skinKeep * 0.55f)
                val satMult = (1f + color.saturation + vibGain).coerceIn(0f, 2.5f)
                r = (lum2 + (r - lum2) * satMult).coerceIn(0f, 1f)
                g = (lum2 + (g - lum2) * satMult).coerceIn(0f, 1f)
                b = (lum2 + (b - lum2) * satMult).coerceIn(0f, 1f)

                // 7. Hue Rotation
                if (abs(color.hue) > 0.5f) {
                    val yiqY = 0.299f * r + 0.587f * g + 0.114f * b
                    val yiqI = 0.596f * r - 0.274f * g - 0.322f * b
                    val yiqQ = 0.211f * r - 0.523f * g + 0.312f * b
                    val rotI = yiqI * cosH - yiqQ * sinH
                    val rotQ = yiqI * sinH + yiqQ * cosH
                    r = (yiqY + 0.956f * rotI + 0.621f * rotQ).coerceIn(0f, 1f)
                    g = (yiqY - 0.272f * rotI - 0.647f * rotQ).coerceIn(0f, 1f)
                    b = (yiqY - 1.106f * rotI + 1.703f * rotQ).coerceIn(0f, 1f)
                }

                // 8. True 3D .cube LUT Trilinear Blending
                if (lut != null && lutMix > 0.005f) {
                    lut.sampleTrilinearInto(r, g, b, lutScratch)
                    r += (lutScratch[0] - r) * lutMix
                    g += (lutScratch[1] - g) * lutMix
                    b += (lutScratch[2] - b) * lutMix
                }

                // 9. Fade (lifted film blacks)
                if (color.fade > 0.005f) {
                    val fadeFloor = color.fade * 0.16f
                    val fadeScale = 1f - fadeFloor * 0.65f
                    r = (r * fadeScale + fadeFloor).coerceIn(0f, 1f)
                    g = (g * fadeScale + fadeFloor).coerceIn(0f, 1f)
                    b = (b * fadeScale + fadeFloor).coerceIn(0f, 1f)
                }

                // 10. Radial Vignette
                if (vignetteAmt > 0.01f) {
                    val nx = if (w > 1) x.toFloat() / (w - 1) - 0.5f else 0f
                    val dist = sqrt(nx * nx + ny * ny)
                    val falloff = ((dist - 0.28f) / 0.44f).coerceIn(0f, 1f)
                    val vigMask = 1f - vignetteAmt * 0.78f * (falloff * falloff)
                    r *= vigMask
                    g *= vigMask
                    b *= vigMask
                }

                // 11. Film Grain
                if (grainAmt > 0.001f) {
                    val hash = sin((x * 12.9898f + y * 78.233f + timeSeed).toDouble()) * 43758.5453
                    val frac = (hash - kotlin.math.floor(hash)).toFloat() - 0.5f
                    val noise = frac * grainAmt
                    r = (r + noise).coerceIn(0f, 1f)
                    g = (g + noise).coerceIn(0f, 1f)
                    b = (b + noise).coerceIn(0f, 1f)
                }

                val rr = (r * 255f).roundToInt().coerceIn(0, 255)
                val gg = (g * 255f).roundToInt().coerceIn(0, 255)
                val bb = (b * 255f).roundToInt().coerceIn(0, 255)
                outPx[idx] = (a shl 24) or (rr shl 16) or (gg shl 8) or bb
            }
        }
        return outPx
    }

    private fun computeSkinWeight(r: Float, g: Float, b: Float): Float {
        if (r <= g || g <= b) return 0f
        val rgDiff = (r - g).coerceIn(0f, 1f)
        val rbDiff = (r - b).coerceIn(0f, 1f)
        return ((rgDiff * 3.5f).coerceIn(0f, 1f) * (rbDiff * 2.5f).coerceIn(0f, 1f)).coerceIn(0f, 1f)
    }
}

@OptIn(UnstableApi::class)
internal class StudioColorGradingGlEffect(
    val color: ColorGradingConfig,
    val lutData: CubeLutData?
) : GlEffect {

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        return StudioColorGradingShaderProgram(color, lutData, useHdr)
    }

    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean {
        val noLut = lutData == null || color.lutIntensity <= 0.005f
        return noLut &&
            abs(color.exposure) < 0.005f &&
            abs(color.contrast) < 0.005f &&
            abs(color.brightness) < 0.005f &&
            abs(color.highlights) < 0.005f &&
            abs(color.shadows) < 0.005f &&
            abs(color.whites) < 0.005f &&
            abs(color.blacks) < 0.005f &&
            abs(color.saturation) < 0.005f &&
            abs(color.temperature) < 0.005f &&
            abs(color.tint) < 0.005f &&
            abs(color.gamma - 1.0f) < 0.01f &&
            abs(color.vibrance) < 0.005f &&
            abs(color.hue) < 0.5f &&
            color.sharpness < 0.01f &&
            color.vignette < 0.01f &&
            color.fade < 0.005f &&
            color.grain < 0.005f
    }

    companion object {
        const val VERTEX_SHADER = """
            attribute vec4 aFramePosition;
            varying vec2 vTexSamplingCoord;
            void main() {
              gl_Position = aFramePosition;
              vTexSamplingCoord = (aFramePosition.xy * 0.5) + 0.5;
            }
        """

        const val FRAGMENT_SHADER = """
            precision mediump float;
            uniform sampler2D uTexSampler;
            uniform sampler2D uLutTexture;
            uniform vec2 uTexelSize;
            uniform float uExposure;
            uniform float uBrightness;
            uniform float uContrast;
            uniform float uHighlights;
            uniform float uShadows;
            uniform float uWhites;
            uniform float uBlacks;
            uniform float uSaturation;
            uniform float uTemperature;
            uniform float uTint;
            uniform float uGamma;
            uniform float uVibrance;
            uniform float uHueRad;
            uniform float uSharpness;
            uniform float uVignette;
            uniform float uFade;
            uniform float uGrain;
            uniform float uSkinProtect;
            uniform float uTimeSec;
            uniform float uHasLut;
            uniform float uLutSize;
            uniform float uLutIntensity;
            varying vec2 vTexSamplingCoord;

            vec3 sample3dLut(vec3 c) {
              float n = max(uLutSize, 2.0);
              float n2 = n * n;
              float bSlice = clamp(c.b, 0.0, 1.0) * (n - 1.0);
              float b0 = floor(bSlice);
              float b1 = min(b0 + 1.0, n - 1.0);
              float bf = bSlice - b0;
              float vCoord = (0.5 + clamp(c.g, 0.0, 1.0) * (n - 1.0)) / n;
              float u0 = (b0 * n + 0.5 + clamp(c.r, 0.0, 1.0) * (n - 1.0)) / n2;
              float u1 = (b1 * n + 0.5 + clamp(c.r, 0.0, 1.0) * (n - 1.0)) / n2;
              vec3 s0 = texture2D(uLutTexture, vec2(u0, vCoord)).rgb;
              vec3 s1 = texture2D(uLutTexture, vec2(u1, vCoord)).rgb;
              return mix(s0, s1, bf);
            }

            void main() {
              vec4 base = texture2D(uTexSampler, vTexSamplingCoord);
              vec3 rgb = base.rgb;

              if (uSharpness > 0.01) {
                vec3 nU = texture2D(uTexSampler, clamp(vTexSamplingCoord + vec2(0.0, -uTexelSize.y), 0.0, 1.0)).rgb;
                vec3 nD = texture2D(uTexSampler, clamp(vTexSamplingCoord + vec2(0.0, uTexelSize.y), 0.0, 1.0)).rgb;
                vec3 nL = texture2D(uTexSampler, clamp(vTexSamplingCoord + vec2(-uTexelSize.x, 0.0), 0.0, 1.0)).rgb;
                vec3 nR = texture2D(uTexSampler, clamp(vTexSamplingCoord + vec2(uTexelSize.x, 0.0), 0.0, 1.0)).rgb;
                vec3 blurAvg = (nU + nD + nL + nR) * 0.25;
                rgb = clamp(rgb + (rgb - blurAvg) * (uSharpness * 1.15), 0.0, 1.0);
              }

              float expMult = pow(2.0, uExposure * 1.15);
              rgb = clamp(rgb * expMult + vec3(uBrightness * 0.35), 0.0, 1.0);

              float skinW = 0.0;
              if (rgb.r > rgb.g && rgb.g > rgb.b) {
                skinW = clamp((rgb.r - rgb.g) * 3.5, 0.0, 1.0) * clamp((rgb.r - rgb.b) * 2.5, 0.0, 1.0);
              }
              float tempReduce = 1.0 - skinW * uSkinProtect * 0.45;
              float tShift = uTemperature * 0.16 * tempReduce;
              float tintShift = uTint * 0.12 * tempReduce;
              rgb = clamp(rgb + vec3(tShift + tintShift * 0.5, -tintShift * 0.7, -tShift + tintShift * 0.5), 0.0, 1.0);

              float lum = dot(rgb, vec3(0.2126, 0.7152, 0.0722));
              float invLum = 1.0 - lum;
              float toneDelta = uShadows * 0.28 * (invLum * invLum)
                              + uHighlights * 0.28 * (lum * lum)
                              + uBlacks * 0.14 * (invLum * invLum * invLum)
                              + uWhites * 0.14 * (lum * lum * lum);
              rgb = clamp(rgb + vec3(toneDelta), 0.0, 1.0);

              float contrastScale = 1.0 + uContrast * 0.85;
              rgb = clamp((rgb - 0.5) * contrastScale + 0.5, 0.0, 1.0);
              float gammaPow = clamp(1.0 / clamp(uGamma, 0.5, 2.0), 0.45, 2.1);
              rgb = pow(max(rgb, vec3(0.0001)), vec3(gammaPow));

              float lum2 = dot(rgb, vec3(0.2126, 0.7152, 0.0722));
              float satEst = max(rgb.r, max(rgb.g, rgb.b)) - min(rgb.r, min(rgb.g, rgb.b));
              float vibGain = uVibrance * (1.0 - satEst) * (1.0 - skinW * uSkinProtect * 0.55);
              float satMult = clamp(1.0 + uSaturation + vibGain, 0.0, 2.5);
              rgb = clamp(mix(vec3(lum2), rgb, satMult), 0.0, 1.0);

              if (abs(uHueRad) > 0.008) {
                float cH = cos(uHueRad);
                float sH = sin(uHueRad);
                float Y = dot(rgb, vec3(0.299, 0.587, 0.114));
                float I = dot(rgb, vec3(0.596, -0.274, -0.322));
                float Q = dot(rgb, vec3(0.211, -0.523, 0.312));
                float rI = I * cH - Q * sH;
                float rQ = I * sH + Q * cH;
                rgb = clamp(vec3(
                  Y + 0.956 * rI + 0.621 * rQ,
                  Y - 0.272 * rI - 0.647 * rQ,
                  Y - 1.106 * rI + 1.703 * rQ
                ), 0.0, 1.0);
              }

              if (uHasLut > 0.5 && uLutIntensity > 0.005) {
                vec3 lutRgb = sample3dLut(rgb);
                rgb = mix(rgb, lutRgb, clamp(uLutIntensity, 0.0, 1.0));
              }

              if (uFade > 0.005) {
                float fFloor = uFade * 0.16;
                rgb = clamp(rgb * (1.0 - fFloor * 0.65) + vec3(fFloor), 0.0, 1.0);
              }

              if (uVignette > 0.01) {
                vec2 dv = vTexSamplingCoord - vec2(0.5);
                float falloff = clamp((length(dv) - 0.28) / 0.44, 0.0, 1.0);
                rgb *= (1.0 - uVignette * 0.78 * falloff * falloff);
              }

              if (uGrain > 0.005) {
                float seed = dot(gl_FragCoord.xy + vec2(uTimeSec * 13.7, uTimeSec * 7.3), vec2(12.9898, 78.233));
                float noise = (fract(sin(seed) * 43758.5453) - 0.5) * (uGrain * 0.14);
                rgb = clamp(rgb + vec3(noise), 0.0, 1.0);
              }

              gl_FragColor = vec4(rgb, base.a);
            }
        """
    }
}

@OptIn(UnstableApi::class)
private class StudioColorGradingShaderProgram(
    private val color: ColorGradingConfig,
    private val lutData: CubeLutData?,
    useHdr: Boolean
) : BaseGlShaderProgram(useHdr, 1) {

    private val glProgram: GlProgram
    private val lutTextureId: Int
    private var frameW = 1
    private var frameH = 1

    init {
        try {
            glProgram = GlProgram(
                StudioColorGradingGlEffect.VERTEX_SHADER,
                StudioColorGradingGlEffect.FRAGMENT_SHADER
            )
            glProgram.setBufferAttribute(
                "aFramePosition",
                GlUtil.getNormalizedCoordinateBounds(),
                GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE
            )
            lutTextureId = if (lutData != null) {
                val atlas = lutData.to2dAtlasBitmap()
                val texId = GlUtil.createTexture(atlas)
                atlas.recycle()
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                texId
            } else {
                -1
            }
        } catch (e: Exception) {
            throw VideoFrameProcessingException(e)
        }
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        frameW = inputWidth.coerceAtLeast(1)
        frameH = inputHeight.coerceAtLeast(1)
        return Size(frameW, frameH)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            glProgram.use()
            glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            if (lutTextureId >= 0) {
                glProgram.setSamplerTexIdUniform("uLutTexture", lutTextureId, 1)
                glProgram.setFloatUniform("uHasLut", 1f)
                glProgram.setFloatUniform("uLutSize", (lutData?.size ?: 17).toFloat())
                glProgram.setFloatUniform("uLutIntensity", color.lutIntensity.coerceIn(0f, 1f))
            } else {
                glProgram.setSamplerTexIdUniform("uLutTexture", inputTexId, 1)
                glProgram.setFloatUniform("uHasLut", 0f)
                glProgram.setFloatUniform("uLutSize", 2f)
                glProgram.setFloatUniform("uLutIntensity", 0f)
            }

            glProgram.setFloatsUniform("uTexelSize", floatArrayOf(1f / frameW, 1f / frameH))
            glProgram.setFloatUniform("uExposure", color.exposure)
            glProgram.setFloatUniform("uBrightness", color.brightness)
            glProgram.setFloatUniform("uContrast", color.contrast)
            glProgram.setFloatUniform("uHighlights", color.highlights)
            glProgram.setFloatUniform("uShadows", color.shadows)
            glProgram.setFloatUniform("uWhites", color.whites)
            glProgram.setFloatUniform("uBlacks", color.blacks)
            glProgram.setFloatUniform("uSaturation", color.saturation)
            glProgram.setFloatUniform("uTemperature", color.temperature)
            glProgram.setFloatUniform("uTint", color.tint)
            glProgram.setFloatUniform("uGamma", color.gamma)
            glProgram.setFloatUniform("uVibrance", color.vibrance)
            glProgram.setFloatUniform("uHueRad", Math.toRadians(color.hue.toDouble()).toFloat())
            glProgram.setFloatUniform("uSharpness", color.sharpness)
            glProgram.setFloatUniform("uVignette", color.vignette)
            glProgram.setFloatUniform("uFade", color.fade)
            glProgram.setFloatUniform("uGrain", color.grain)
            glProgram.setFloatUniform("uSkinProtect", color.skinToneCorrection)
            glProgram.setFloatUniform("uTimeSec", (presentationTimeUs / 1_000_000.0).toFloat())

            glProgram.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        } catch (e: Exception) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    override fun release() {
        super.release()
        runCatching {
            if (lutTextureId >= 0) GlUtil.deleteTexture(lutTextureId)
            glProgram.delete()
        }
    }
}

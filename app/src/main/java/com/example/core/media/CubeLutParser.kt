package com.example.core.media

import android.graphics.Bitmap
import com.example.core.model.ColorGradingConfig
import com.example.core.model.ColorPresetItem
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

data class CubeLutData(
    val title: String,
    val size: Int,
    val table: FloatArray, // length = size * size * size * 3 in B-major, G-mid, R-fastest order
    val domainMin: FloatArray = floatArrayOf(0f, 0f, 0f),
    val domainMax: FloatArray = floatArrayOf(1f, 1f, 1f),
    val averageGain: FloatArray, // [r, g, b]
    val shadowTint: FloatArray,  // [r, g, b]
    val highlightTint: FloatArray // [r, g, b]
) {
    fun sampleTrilinear(r: Float, g: Float, b: Float): FloatArray {
        val out = FloatArray(3)
        sampleTrilinearInto(r, g, b, out)
        return out
    }

    fun sampleTrilinearInto(r: Float, g: Float, b: Float, out: FloatArray) {
        if (size < 2 || table.size < size * size * size * 3) {
            out[0] = r.coerceIn(0f, 1f)
            out[1] = g.coerceIn(0f, 1f)
            out[2] = b.coerceIn(0f, 1f)
            return
        }
        val maxIdx = (size - 1).toFloat()
        val rn = ((r - domainMin[0]) / (domainMax[0] - domainMin[0]).coerceAtLeast(1e-4f)).coerceIn(0f, 1f) * maxIdx
        val gn = ((g - domainMin[1]) / (domainMax[1] - domainMin[1]).coerceAtLeast(1e-4f)).coerceIn(0f, 1f) * maxIdx
        val bn = ((b - domainMin[2]) / (domainMax[2] - domainMin[2]).coerceAtLeast(1e-4f)).coerceIn(0f, 1f) * maxIdx

        val r0 = floor(rn).toInt().coerceIn(0, size - 1)
        val g0 = floor(gn).toInt().coerceIn(0, size - 1)
        val b0 = floor(bn).toInt().coerceIn(0, size - 1)
        val r1 = ceil(rn).toInt().coerceIn(0, size - 1)
        val g1 = ceil(gn).toInt().coerceIn(0, size - 1)
        val b1 = ceil(bn).toInt().coerceIn(0, size - 1)

        val dr = rn - r0
        val dg = gn - g0
        val db = bn - b0

        val strideB = size * size * 3
        val strideG = size * 3

        fun at(ri: Int, gi: Int, bi: Int, ch: Int): Float =
            table[bi * strideB + gi * strideG + ri * 3 + ch]

        for (ch in 0 until 3) {
            val c000 = at(r0, g0, b0, ch)
            val c100 = at(r1, g0, b0, ch)
            val c010 = at(r0, g1, b0, ch)
            val c110 = at(r1, g1, b0, ch)
            val c001 = at(r0, g0, b1, ch)
            val c101 = at(r1, g0, b1, ch)
            val c011 = at(r0, g1, b1, ch)
            val c111 = at(r1, g1, b1, ch)

            val c00 = c000 + (c100 - c000) * dr
            val c10 = c010 + (c110 - c010) * dr
            val c01 = c001 + (c101 - c001) * dr
            val c11 = c011 + (c111 - c011) * dr

            val c0 = c00 + (c10 - c00) * dg
            val c1 = c01 + (c11 - c01) * dg

            out[ch] = (c0 + (c1 - c0) * db).coerceIn(0f, 1f)
        }
    }

    /**
     * Packs the 3D LUT into a 2D atlas of width (size * size) and height (size)
     * where each horizontal tile b in [0..size-1] encodes (r, g) at fixed blue slice b.
     */
    fun to2dAtlasBitmap(): Bitmap {
        val w = (size * size).coerceAtLeast(4)
        val h = size.coerceAtLeast(2)
        val pixels = IntArray(w * h)
        val strideB = size * size * 3
        val strideG = size * 3
        for (g in 0 until size) {
            for (b in 0 until size) {
                for (r in 0 until size) {
                    val idx = b * strideB + g * strideG + r * 3
                    val rr = (table.getOrElse(idx) { r.toFloat() / (size - 1) }.coerceIn(0f, 1f) * 255f).roundToInt()
                    val gg = (table.getOrElse(idx + 1) { g.toFloat() / (size - 1) }.coerceIn(0f, 1f) * 255f).roundToInt()
                    val bb = (table.getOrElse(idx + 2) { b.toFloat() / (size - 1) }.coerceIn(0f, 1f) * 255f).roundToInt()
                    val px = b * size + r
                    pixels[g * w + px] = (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
                }
            }
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, w, 0, 0, w, h)
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CubeLutData) return false
        return title == other.title && size == other.size && table.contentEquals(other.table)
    }

    override fun hashCode(): Int {
        var result = title.hashCode()
        result = 31 * result + size
        result = 31 * result + table.contentHashCode()
        return result
    }
}

object CubeLutParser {

    fun parse(inputStream: InputStream, fallbackName: String): Result<CubeLutData> = runCatching {
        var title = fallbackName
        var size = 0
        var domainMin = floatArrayOf(0f, 0f, 0f)
        var domainMax = floatArrayOf(1f, 1f, 1f)
        val entries = mutableListOf<FloatArray>()

        BufferedReader(InputStreamReader(inputStream)).use { reader ->
            reader.lineSequence().forEach { rawLine ->
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#")) return@forEach
                when {
                    line.startsWith("TITLE") -> {
                        title = line.removePrefix("TITLE").trim().trim('"').ifEmpty { fallbackName }
                    }
                    line.startsWith("LUT_3D_SIZE") -> {
                        size = line.removePrefix("LUT_3D_SIZE").trim().toIntOrNull() ?: 0
                    }
                    line.startsWith("DOMAIN_MIN") -> {
                        val parts = line.removePrefix("DOMAIN_MIN").trim().split(Regex("\\s+"))
                        if (parts.size >= 3) {
                            domainMin = floatArrayOf(
                                parts[0].toFloatOrNull() ?: 0f,
                                parts[1].toFloatOrNull() ?: 0f,
                                parts[2].toFloatOrNull() ?: 0f
                            )
                        }
                    }
                    line.startsWith("DOMAIN_MAX") -> {
                        val parts = line.removePrefix("DOMAIN_MAX").trim().split(Regex("\\s+"))
                        if (parts.size >= 3) {
                            domainMax = floatArrayOf(
                                parts[0].toFloatOrNull() ?: 1f,
                                parts[1].toFloatOrNull() ?: 1f,
                                parts[2].toFloatOrNull() ?: 1f
                            )
                        }
                    }
                    line.startsWith("LUT_1D_SIZE") -> Unit
                    else -> {
                        val parts = line.split(Regex("\\s+"))
                        if (parts.size >= 3) {
                            val r = parts[0].toFloatOrNull()
                            val g = parts[1].toFloatOrNull()
                            val b = parts[2].toFloatOrNull()
                            if (r != null && g != null && b != null) {
                                entries.add(floatArrayOf(r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f)))
                            }
                        }
                    }
                }
            }
        }

        require(entries.isNotEmpty()) { "Invalid or empty .cube LUT file." }
        val resolvedSize = if (size > 1) size else 17
        val expectedEntries = resolvedSize * resolvedSize * resolvedSize
        val table = FloatArray(expectedEntries * 3)

        if (entries.size >= expectedEntries) {
            for (i in 0 until expectedEntries) {
                val rgb = entries[i]
                table[i * 3] = rgb[0]
                table[i * 3 + 1] = rgb[1]
                table[i * 3 + 2] = rgb[2]
            }
        } else {
            // Graceful fallback for truncated/partial test LUTs
            for (i in 0 until expectedEntries) {
                val mappedIdx = ((i.toFloat() / (expectedEntries - 1).coerceAtLeast(1)) * (entries.size - 1)).roundToInt()
                    .coerceIn(0, entries.lastIndex)
                val rgb = entries[mappedIdx]
                table[i * 3] = rgb[0]
                table[i * 3 + 1] = rgb[1]
                table[i * 3 + 2] = rgb[2]
            }
        }

        val lowCount = (entries.size * 0.25f).toInt().coerceAtLeast(1)
        val highStart = (entries.size * 0.75f).toInt().coerceAtMost(entries.lastIndex)

        var rSum = 0f
        var gSum = 0f
        var bSum = 0f
        entries.forEach { rgb ->
            rSum += rgb[0]
            gSum += rgb[1]
            bSum += rgb[2]
        }
        val n = entries.size.toFloat()
        val avgGain = floatArrayOf((rSum / n) * 2f, (gSum / n) * 2f, (bSum / n) * 2f)

        val shadowEntry = entries[lowCount / 2]
        val highEntry = entries[(highStart + entries.lastIndex) / 2]

        CubeLutData(
            title = title,
            size = resolvedSize,
            table = table,
            domainMin = domainMin,
            domainMax = domainMax,
            averageGain = avgGain,
            shadowTint = shadowEntry,
            highlightTint = highEntry
        )
    }

    val builtInPresets: List<ColorPresetItem> = listOf(
        ColorPresetItem(
            id = "natural",
            name = "Natural Skin",
            config = ColorGradingConfig(
                activePresetId = "natural",
                contrast = 0.05f,
                vibrance = 0.12f,
                skinToneCorrection = 0.85f
            )
        ),
        ColorPresetItem(
            id = "cinematic_warm",
            name = "Cinematic Warm",
            config = ColorGradingConfig(
                activePresetId = "cinematic_warm",
                contrast = 0.18f,
                shadows = -0.10f,
                highlights = -0.08f,
                temperature = 0.22f,
                tint = 0.05f,
                saturation = 0.08f,
                vignette = 0.28f,
                fade = 0.08f
            )
        ),
        ColorPresetItem(
            id = "teal_orange",
            name = "Teal & Orange",
            config = ColorGradingConfig(
                activePresetId = "teal_orange",
                contrast = 0.24f,
                shadows = -0.15f,
                temperature = 0.26f,
                tint = -0.12f,
                saturation = 0.16f,
                vibrance = 0.22f,
                vignette = 0.25f
            )
        ),
        ColorPresetItem(
            id = "documentary",
            name = "Documentary",
            config = ColorGradingConfig(
                activePresetId = "documentary",
                contrast = 0.12f,
                highlights = -0.12f,
                shadows = 0.10f,
                saturation = -0.12f,
                sharpness = 0.20f,
                grain = 0.10f
            )
        ),
        ColorPresetItem(
            id = "moody",
            name = "Moody",
            config = ColorGradingConfig(
                activePresetId = "moody",
                exposure = -0.12f,
                contrast = 0.25f,
                shadows = -0.22f,
                blacks = -0.14f,
                saturation = -0.18f,
                temperature = -0.10f,
                vignette = 0.42f,
                fade = 0.12f
            )
        ),
        ColorPresetItem(
            id = "bright_studio",
            name = "Bright Studio",
            config = ColorGradingConfig(
                activePresetId = "bright_studio",
                exposure = 0.14f,
                brightness = 0.08f,
                contrast = 0.10f,
                shadows = 0.18f,
                whites = 0.10f,
                vibrance = 0.15f,
                sharpness = 0.15f
            )
        ),
        ColorPresetItem(
            id = "clean_pro",
            name = "Clean Professional",
            config = ColorGradingConfig(
                activePresetId = "clean_pro",
                contrast = 0.08f,
                highlights = -0.05f,
                shadows = 0.08f,
                temperature = 0.04f,
                saturation = 0.05f,
                sharpness = 0.12f,
                skinToneCorrection = 0.9f
            )
        ),
        ColorPresetItem(
            id = "film_look",
            name = "Film Look",
            config = ColorGradingConfig(
                activePresetId = "film_look",
                contrast = 0.16f,
                blacks = 0.08f,
                fade = 0.18f,
                temperature = 0.10f,
                saturation = -0.05f,
                vignette = 0.22f,
                grain = 0.24f
            )
        )
    )
}

package com.example.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.core.model.CaptionAnimationStyle
import com.example.core.model.CaptionSegment
import com.example.core.model.CaptionStyleConfig
import com.example.core.model.CaptionWord
import java.util.Locale

object CaptionRenderer {

    fun containsDevanagari(text: String): Boolean {
        return text.any { ch -> ch in '\u0900'..'\u097F' }
    }

    fun exportSrt(captions: List<CaptionSegment>): String {
        val sb = StringBuilder()
        captions.filter { !it.markedForRemoval }.forEachIndexed { idx, seg ->
            sb.append(idx + 1).append('\n')
            sb.append(formatSrtTime(seg.startMs)).append(" --> ").append(formatSrtTime(seg.endMs)).append('\n')
            sb.append(seg.text.trim()).append("\n\n")
        }
        return sb.toString()
    }

    fun exportVtt(captions: List<CaptionSegment>): String {
        val sb = StringBuilder("WEBVTT\n\n")
        captions.filter { !it.markedForRemoval }.forEach { seg ->
            sb.append(formatVttTime(seg.startMs)).append(" --> ").append(formatVttTime(seg.endMs)).append('\n')
            sb.append(seg.text.trim()).append("\n\n")
        }
        return sb.toString()
    }

    fun renderCaptionOverlayBitmap(
        context: Context,
        width: Int,
        height: Int,
        captions: List<CaptionSegment>,
        style: CaptionStyleConfig,
        timeMs: Long
    ): Bitmap {
        val bmp = Bitmap.createBitmap(width.coerceAtLeast(16), height.coerceAtLeast(16), Bitmap.Config.ARGB_8888)
        val active = captions.firstOrNull { !it.markedForRemoval && timeMs in it.startMs..it.endMs } ?: return bmp
        val canvas = Canvas(bmp)

        val isDevanagari = containsDevanagari(active.text)
        val typeface = if (isDevanagari) {
            // System fallback supports complete Devanagari conjuncts & vowel matras cleanly
            Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        } else {
            val loaded = when (style.fontFamily) {
                "SpaceGrotesk" -> runCatching { ResourcesCompat.getFont(context, R.font.space_grotesk) }.getOrNull()
                "JetBrainsMono" -> runCatching { ResourcesCompat.getFont(context, R.font.jetbrains_mono) }.getOrNull()
                else -> runCatching { ResourcesCompat.getFont(context, R.font.inter) }.getOrNull()
            }
            Typeface.create(loaded ?: Typeface.DEFAULT_BOLD, Typeface.BOLD)
        }

        val scaleFactor = width / 360f
        val textSizePx = (style.fontSizeSp * scaleFactor).coerceIn(22f, 110f)
        val baseColor = parseHexColor(style.textColorHex, Color.WHITE)
        val highlightColor = parseHexColor(style.highlightColorHex, 0xFF22D3EE.toInt())
        val boxColor = parseHexColor(style.backgroundBoxHex, 0xB3090B10.toInt())

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.typeface = typeface
            this.textSize = textSizePx
            this.color = baseColor
            if (style.shadowEnabled) {
                setShadowLayer(6f * scaleFactor, 0f, 3f * scaleFactor, 0xCC000000.toInt())
            }
        }
        val strokePaint = Paint(paint).apply {
            this.style = Paint.Style.STROKE
            this.strokeWidth = 4f * scaleFactor
            this.color = 0xEE000000.toInt()
        }

        val maxLineWidth = width * 0.84f
        val words: List<CaptionWord> = if (active.words.isNotEmpty()) active.words else {
            val tokens = active.text.split(Regex("\\s+")).filter { it.isNotBlank() }
            val count = tokens.size.coerceAtLeast(1)
            val slice = (active.endMs - active.startMs) / count
            tokens.mapIndexed { idx, w ->
                CaptionWord(
                    text = w,
                    startMs = active.startMs + idx * slice,
                    endMs = active.startMs + (idx + 1) * slice,
                    isKeyword = w.length >= 6
                )
            }
        }

        val lines = mutableListOf<List<CaptionWord>>()
        var currentLine = mutableListOf<CaptionWord>()
        var currentWidth = 0f
        val spaceW = paint.measureText(" ")
        for (word in words) {
            val wWidth = paint.measureText(word.text)
            if (currentLine.isNotEmpty() && currentWidth + spaceW + wWidth > maxLineWidth) {
                lines.add(currentLine)
                currentLine = mutableListOf(word)
                currentWidth = wWidth
            } else {
                if (currentLine.isNotEmpty()) currentWidth += spaceW
                currentLine.add(word)
                currentWidth += wWidth
            }
        }
        if (currentLine.isNotEmpty()) lines.add(currentLine)

        // Extra vertical line headroom avoids clipping Devanagari top/bottom matras
        val lineHeight = textSizePx * if (isDevanagari) 1.44f else 1.28f
        val totalHeight = lines.size * lineHeight
        val centerY = height * style.positionYFraction.coerceIn(0.15f, 0.88f)
        val topY = centerY - totalHeight * 0.5f

        val showBox = style.backgroundBoxEnabled ||
            style.style == CaptionAnimationStyle.BOXED_CINEMA ||
            style.style == CaptionAnimationStyle.LOWER_THIRD
        if (showBox && lines.isNotEmpty()) {
            val maxMeasured = lines.maxOfOrNull { line ->
                line.sumOf { paint.measureText(it.text).toDouble() }.toFloat() +
                    (line.size - 1).coerceAtLeast(0) * spaceW
            } ?: 0f
            val padX = 16f * scaleFactor
            val padY = 10f * scaleFactor
            val boxRect = RectF(
                (width - maxMeasured) * 0.5f - padX,
                topY - padY,
                (width + maxMeasured) * 0.5f + padX,
                topY + totalHeight + padY * 0.6f
            )
            val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = boxColor }
            canvas.drawRoundRect(boxRect, 12f * scaleFactor, 12f * scaleFactor, boxPaint)

            if (style.style == CaptionAnimationStyle.LOWER_THIRD) {
                val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = highlightColor }
                val barRect = RectF(
                    boxRect.left + 4f * scaleFactor,
                    boxRect.top + 6f * scaleFactor,
                    boxRect.left + 9f * scaleFactor,
                    boxRect.bottom - 6f * scaleFactor
                )
                canvas.drawRoundRect(barRect, 3f * scaleFactor, 3f * scaleFactor, accentPaint)
            }
        }

        val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(
                76,
                Color.red(highlightColor),
                Color.green(highlightColor),
                Color.blue(highlightColor)
            )
        }

        lines.forEachIndexed { lineIdx, lineWords ->
            val lineTextWidth = lineWords.sumOf { paint.measureText(it.text).toDouble() }.toFloat() +
                (lineWords.size - 1).coerceAtLeast(0) * spaceW
            var xCursor = (width - lineTextWidth) * 0.5f
            val yPos = topY + (lineIdx + 0.80f) * lineHeight

            lineWords.forEach { w ->
                val isActiveWord = timeMs in w.startMs..w.endMs
                val wordW = paint.measureText(w.text)

                if (style.style == CaptionAnimationStyle.KARAOKE && isActiveWord) {
                    val pillPadX = 6f * scaleFactor
                    val pillRect = RectF(
                        xCursor - pillPadX,
                        yPos - textSizePx * 0.92f,
                        xCursor + wordW + pillPadX,
                        yPos + textSizePx * 0.25f
                    )
                    canvas.drawRoundRect(pillRect, 8f * scaleFactor, 8f * scaleFactor, pillPaint)
                }

                val shouldHighlight = when (style.style) {
                    CaptionAnimationStyle.KARAOKE -> isActiveWord
                    CaptionAnimationStyle.BOLD_KEYWORD -> w.isKeyword || isActiveWord
                    else -> false
                }
                val wordScale = if (style.style == CaptionAnimationStyle.BOLD_KEYWORD && w.isKeyword) 1.08f else 1.0f
                paint.textSize = textSizePx * wordScale
                strokePaint.textSize = textSizePx * wordScale
                paint.color = if (shouldHighlight) highlightColor else baseColor

                if (style.strokeEnabled) {
                    canvas.drawText(w.text, xCursor, yPos, strokePaint)
                }
                canvas.drawText(w.text, xCursor, yPos, paint)

                paint.textSize = textSizePx
                strokePaint.textSize = textSizePx
                xCursor += wordW + spaceW
            }
        }
        return bmp
    }

    private fun parseHexColor(hex: String, fallback: Int): Int {
        return runCatching { Color.parseColor(hex) }.getOrDefault(fallback)
    }

    private fun formatSrtTime(ms: Long): String {
        val total = ms.coerceAtLeast(0L)
        val hours = total / 3_600_000
        val mins = (total % 3_600_000) / 60_000
        val secs = (total % 60_000) / 1000
        val millis = total % 1000
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", hours, mins, secs, millis)
    }

    private fun formatVttTime(ms: Long): String {
        val total = ms.coerceAtLeast(0L)
        val hours = total / 3_600_000
        val mins = (total % 3_600_000) / 60_000
        val secs = (total % 60_000) / 1000
        val millis = total % 1000
        return String.format(Locale.US, "%02d:%02d:%02d.%03d", hours, mins, secs, millis)
    }
}

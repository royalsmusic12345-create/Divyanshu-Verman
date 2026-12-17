package com.example.core.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.core.model.BRollItem
import com.example.core.model.BRollStatus
import com.example.core.model.CaptionSegment
import com.example.core.model.CaptionWord
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerationConfig
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.util.UUID

private const val TAG = "GeminiStudioRepo"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val IMAGE_TIMEOUT_MS = 60_000L

private val TRANSIENT_HTTP_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_PHRASES = listOf(
    "unavailable", "overloaded", "high demand", "resource exhausted",
    "resource_exhausted", "quota", "rate limit", "too many requests", "deadline exceeded"
)

data class TranscriptionOutput(
    val detectedLanguage: String,
    val segments: List<CaptionSegment>
)

class GeminiStudioRepository {

    private val captionSchema = Schema.obj(
        properties = mapOf(
            "detectedLanguage" to Schema.string(description = "Detected primary language: English, Hindi, or Hinglish"),
            "segments" to Schema.array(
                description = "Timestamped sentence captions with word-level timing and suspected speech mistake flags",
                items = Schema.obj(
                    properties = mapOf(
                        "startMs" to Schema.integer(description = "Segment start time in milliseconds"),
                        "endMs" to Schema.integer(description = "Segment end time in milliseconds"),
                        "text" to Schema.string(description = "Transcribed sentence text"),
                        "language" to Schema.string(description = "Language code: en, hi, or hi-Latn"),
                        "isSuspectedMistake" to Schema.boolean(description = "True if repeated take, stumble, filler, or long awkward pause"),
                        "mistakeNote" to Schema.string(description = "Brief reason why this might be a retake or stumble", nullable = true),
                        "words" to Schema.array(
                            items = Schema.obj(
                                properties = mapOf(
                                    "word" to Schema.string(),
                                    "startMs" to Schema.integer(),
                                    "endMs" to Schema.integer(),
                                    "isKeyword" to Schema.boolean()
                                )
                            )
                        )
                    ),
                    optionalProperties = listOf("mistakeNote")
                )
            )
        )
    )

    private val scriptConvertSchema = Schema.obj(
        properties = mapOf(
            "targetLanguage" to Schema.string(),
            "convertedSegments" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "index" to Schema.integer(),
                        "text" to Schema.string(),
                        "language" to Schema.string()
                    )
                )
            )
        )
    )

    private val bRollSchema = Schema.obj(
        properties = mapOf(
            "suggestions" to Schema.array(
                description = "Contextually matched B-roll cutaway opportunities",
                items = Schema.obj(
                    properties = mapOf(
                        "startMs" to Schema.integer(description = "Start timestamp in milliseconds matching the spoken sentence"),
                        "durationMs" to Schema.integer(description = "Recommended cutaway duration in milliseconds (1800 to 4500)"),
                        "keyword" to Schema.string(description = "Short display label for the visual concept"),
                        "searchQuery" to Schema.string(description = "Specific descriptive English stock video/photo query matching the full sentence meaning"),
                        "rationale" to Schema.string(description = "Why this visual fits the spoken sentence context")
                    )
                )
            )
        )
    )

    private fun captionConfig(level: ThinkingLevel): GenerationConfig = generationConfig {
        responseMimeType = "application/json"
        responseSchema = captionSchema
        maxOutputTokens = 8192
        thinkingConfig = thinkingConfig { thinkingLevel = level }
    }

    private fun convertConfig(level: ThinkingLevel): GenerationConfig = generationConfig {
        responseMimeType = "application/json"
        responseSchema = scriptConvertSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig { thinkingLevel = level }
    }

    private fun bRollConfig(level: ThinkingLevel): GenerationConfig = generationConfig {
        responseMimeType = "application/json"
        responseSchema = bRollSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig { thinkingLevel = level }
    }

    private val primaryCaptionModel by lazy {
        Firebase.ai.generativeModel("gemini-4-hydrogen", generationConfig = captionConfig(ThinkingLevel.LOW))
    }
    private val fallbackCaptionModel by lazy {
        Firebase.ai.generativeModel("gemini-3.5-flash-lite", generationConfig = captionConfig(ThinkingLevel.MINIMAL))
    }

    private val scriptConvertModel by lazy {
        Firebase.ai.generativeModel("gemini-3.5-flash-lite", generationConfig = convertConfig(ThinkingLevel.MINIMAL))
    }

    private val primaryBRollModel by lazy {
        Firebase.ai.generativeModel("gemini-4-hydrogen", generationConfig = bRollConfig(ThinkingLevel.LOW))
    }
    private val fallbackBRollModel by lazy {
        Firebase.ai.generativeModel("gemini-3.5-flash-lite", generationConfig = bRollConfig(ThinkingLevel.MINIMAL))
    }

    private val imageGenModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-nano-banana-2.1",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
            }
        )
    }

    private fun isTransientFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || NON_TRANSIENT_HTTP_REGEX.containsMatchIn(msg)) return false
            return TRANSIENT_HTTP_REGEX.containsMatchIn(msg) || TRANSIENT_PHRASES.any { it in msg }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out; failing over to flash-lite", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientFailure(e)) throw e
            Log.w(TAG, "Primary model transient failure; failing over to flash-lite", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun transcribeAudioWithTimestamps(
        wavBytes: ByteArray,
        languageMode: String,
        maxDurationMs: Long? = null
    ): Result<TranscriptionOutput> = runCatching {
        val scriptRule = when (languageMode) {
            "Hindi" -> "Write Hindi speech in clean Devanagari script (e.g. 'आज हम वीडियो एडिटिंग सीखेंगे'), keeping English brand names only if spoken."
            "Hinglish" -> "Write speech in natural, readable Indian creator Hinglish (Roman script Hindi + English code-mixing, e.g. 'Aaj hum creator workflow optimize karenge'). Never use Devanagari in Hinglish mode."
            "English" -> "Write accurate English captions with crisp punctuation."
            else -> "Auto-detect the spoken language: use 'en' for English, 'hi' (Devanagari) for pure Hindi, or 'hi-Latn' (Roman script Hinglish) if Hindi and English are mixed naturally."
        }

        val promptText = """
            Transcribe the spoken audio with accurate millisecond timestamps suitable for short-form and YouTube captions.
            Language mode: $languageMode.
            $scriptRule
            Break captions into concise 4-8 word readable subtitle segments.
            Provide word-level startMs/endMs inside each segment and mark impactful nouns, numbers, verbs, or hooks with isKeyword = true.
            Also flag repeated takes, stumbles, false starts, or filler pauses ('umm', 'uhh', 'matlab', restarted lines) with isSuspectedMistake = true and explain briefly in mistakeNote.
        """.trimIndent()

        val inputContent = content {
            inlineData(wavBytes, "audio/wav")
            text(promptText)
        }

        val jsonStr = runWithFallback(primaryCaptionModel, fallbackCaptionModel) { model ->
            val sb = StringBuilder()
            model.generateContentStream(inputContent).collect { chunk ->
                sb.append(chunk.text.orEmpty())
            }
            sb.toString()
        }

        require(jsonStr.isNotBlank()) { "Transcription returned an empty response." }
        parseTranscriptionJson(jsonStr, languageMode, maxDurationMs)
    }

    /**
     * Converts existing captions cleanly between Hindi (Devanagari), Hinglish (Roman), and English
     * while preserving exact segment and word timestamps.
     */
    suspend fun convertCaptionsScript(
        segments: List<CaptionSegment>,
        targetLanguageMode: String
    ): Result<List<CaptionSegment>> = runCatching {
        require(segments.isNotEmpty()) { "No captions available to convert." }
        val lines = segments.mapIndexed { idx, s -> "$idx: ${s.text}" }.joinToString("\n")
        val targetLangCode = when (targetLanguageMode) {
            "Hindi" -> "hi"
            "Hinglish" -> "hi-Latn"
            else -> "en"
        }
        val prompt = """
            Convert each numbered caption line below into natural $targetLanguageMode ($targetLangCode).
            Rules:
            - Hindi: Devanagari script.
            - Hinglish: Natural conversational Roman-script Hindi+English code-mixing for Indian creators.
            - English: Natural idiomatic English translation.
            Preserve the exact meaning and keep length concise for video subtitles.
            Lines:
            $lines
        """.trimIndent()

        val jsonStr = withTimeout(FALLBACK_TIMEOUT_MS) {
            val sb = StringBuilder()
            scriptConvertModel.generateContentStream(prompt).collect { chunk ->
                sb.append(chunk.text.orEmpty())
            }
            sb.toString()
        }
        require(jsonStr.isNotBlank()) { "Script conversion returned an empty response." }
        val root = JSONObject(jsonStr)
        val arr = root.optJSONArray("convertedSegments")
        val mapped = mutableMapOf<Int, Pair<String, String>>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val index = obj.optInt("index", -1)
                val newText = obj.optString("text", "").trim()
                val lang = obj.optString("language", targetLangCode).ifBlank { targetLangCode }
                if (index >= 0 && newText.isNotBlank()) {
                    mapped[index] = newText to lang
                }
            }
        }
        segments.mapIndexed { idx, seg ->
            val converted = mapped[idx] ?: return@mapIndexed seg
            val newWords = synthesizeWordTimings(converted.first, seg.startMs, seg.endMs)
            seg.copy(text = converted.first, language = converted.second, words = newWords)
        }
    }

    suspend fun analyzeBRollOpportunities(captions: List<CaptionSegment>): Result<List<BRollItem>> = runCatching {
        require(captions.isNotEmpty()) { "Generate or add captions/transcript first so AI B-roll can understand the speech context." }
        val transcriptText = captions.filter { !it.markedForRemoval }
            .joinToString("\n") { "[${it.startMs}-${it.endMs}ms] (${it.language}) ${it.text}" }
        val prompt = """
            Analyze this multilingual (English / Hindi / Hinglish) creator video transcript and recommend up to 6 context-aware B-roll cutaway shots.
            Understand the full sentence meaning before choosing visuals—never pick generic single words out of context.
            Always write 'searchQuery' as descriptive English stock-footage search keywords (3-6 words, e.g. 'creator editing video on laptop desk' or 'coffee pouring slow motion cafe') even if the speech is Hindi/Hinglish, so stock APIs find accurate video clips.
            Transcript:
            $transcriptText
        """.trimIndent()

        val jsonStr = runWithFallback(primaryBRollModel, fallbackBRollModel) { model ->
            val sb = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                sb.append(chunk.text.orEmpty())
            }
            sb.toString()
        }
        require(jsonStr.isNotBlank()) { "B-roll analysis returned an empty response." }
        parseBRollJson(jsonStr)
    }

    suspend fun generateStudioBackgroundBitmap(prompt: String): Result<Bitmap> = runCatching {
        val enrichedPrompt = """
            Photorealistic interior photography background plate for a creator video studio: $prompt.
            Natural camera lens shallow depth of field bokeh, eye-level perspective, realistic architectural lighting, no people, no text, no watermarks.
        """.trimIndent()

        val bitmap = withTimeout(IMAGE_TIMEOUT_MS) {
            val response = imageGenModel.generateContent(enrichedPrompt)
            response.candidates.firstOrNull()
                ?.content?.parts?.filterIsInstance<ImagePart>()
                ?.firstOrNull()?.image
        }
        requireNotNull(bitmap) { "Background image model did not return an image." }
        bitmap
    }

    companion object {
        fun parseTranscriptionJson(
            jsonStr: String,
            fallbackLang: String,
            maxDurationMs: Long? = null
        ): TranscriptionOutput {
            val root = JSONObject(jsonStr)
            val detected = root.optString("detectedLanguage", fallbackLang).ifBlank { fallbackLang }
            val arr = root.optJSONArray("segments")
            val segments = mutableListOf<CaptionSegment>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val rawStart = obj.optLong("startMs", 0L).coerceAtLeast(0L)
                    val maxEnd = maxDurationMs?.coerceAtLeast(250L) ?: Long.MAX_VALUE
                    val clampedStart = rawStart.coerceAtMost(maxEnd - 200L).coerceAtLeast(0L)
                    val rawEnd = obj.optLong("endMs", clampedStart + 1500L)
                    val clampedEnd = rawEnd.coerceIn(clampedStart + 200L, maxEnd)
                    val text = obj.optString("text", "").trim()
                    if (text.isEmpty()) continue

                    val wordsArr = obj.optJSONArray("words")
                    val parsedWords = mutableListOf<CaptionWord>()
                    if (wordsArr != null) {
                        var cursor = clampedStart
                        for (j in 0 until wordsArr.length()) {
                            val wObj = wordsArr.getJSONObject(j)
                            val wText = wObj.optString("word", "").trim()
                            if (wText.isNotEmpty()) {
                                val ws = wObj.optLong("startMs", cursor).coerceIn(cursor, clampedEnd - 40L)
                                val we = wObj.optLong("endMs", ws + 180L).coerceIn(ws + 40L, clampedEnd)
                                cursor = we
                                parsedWords.add(
                                    CaptionWord(
                                        text = wText,
                                        startMs = ws,
                                        endMs = we,
                                        isKeyword = wObj.optBoolean("isKeyword", false)
                                    )
                                )
                            }
                        }
                    }
                    val finalWords = if (parsedWords.isNotEmpty()) parsedWords
                    else synthesizeWordTimings(text, clampedStart, clampedEnd)

                    segments.add(
                        CaptionSegment(
                            id = UUID.randomUUID().toString(),
                            startMs = clampedStart,
                            endMs = clampedEnd,
                            text = text,
                            language = obj.optString("language", "en").ifBlank { "en" },
                            words = finalWords,
                            isSuspectedMistake = obj.optBoolean("isSuspectedMistake", false),
                            mistakeNote = obj.optString("mistakeNote", "").takeIf { it.isNotBlank() && it != "null" }
                        )
                    )
                }
            }
            return TranscriptionOutput(
                detectedLanguage = detected,
                segments = segments.sortedBy { it.startMs }
            )
        }

        fun parseBRollJson(jsonStr: String): List<BRollItem> {
            val root = JSONObject(jsonStr)
            val arr = root.optJSONArray("suggestions") ?: return emptyList()
            val items = mutableListOf<BRollItem>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val query = obj.optString("searchQuery", "").trim()
                if (query.isEmpty()) continue
                items.add(
                    BRollItem(
                        keyword = obj.optString("keyword", query).ifBlank { query },
                        searchQuery = query,
                        rationale = obj.optString("rationale", "Matched to spoken context"),
                        startMs = obj.optLong("startMs", 0L).coerceAtLeast(0L),
                        durationMs = obj.optLong("durationMs", 2800L).coerceIn(1500L, 5000L),
                        title = obj.optString("keyword", "B-Roll Cutaway").ifBlank { query },
                        status = BRollStatus.SUGGESTED
                    )
                )
            }
            return items.sortedBy { it.startMs }
        }

        fun synthesizeWordTimings(text: String, startMs: Long, endMs: Long): List<CaptionWord> {
            val tokens = text.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
            if (tokens.isEmpty()) return emptyList()
            val totalDur = (endMs - startMs).coerceAtLeast(tokens.size * 60L)
            val slice = totalDur / tokens.size
            return tokens.mapIndexed { idx, w ->
                val ws = startMs + idx * slice
                val we = if (idx == tokens.lastIndex) endMs.coerceAtLeast(ws + 50L) else (ws + slice)
                CaptionWord(
                    text = w,
                    startMs = ws,
                    endMs = we,
                    isKeyword = w.length >= 6 || w.any { it.isDigit() }
                )
            }
        }
    }
}

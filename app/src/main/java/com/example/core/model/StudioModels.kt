package com.example.core.model

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
enum class AspectRatioOption(val label: String, val widthRatio: Int, val heightRatio: Int) {
    PORTRAIT_9_16("9:16", 9, 16),
    LANDSCAPE_16_9("16:9", 16, 9),
    SQUARE_1_1("1:1", 1, 1),
    CUSTOM("Custom", 4, 5)
}

@Serializable
enum class TransitionType(val label: String) {
    NONE("Cut"),
    FADE("Fade"),
    DISSOLVE("Dissolve"),
    ZOOM_IN("Zoom In")
}

@Serializable
enum class TrackType {
    MAIN_VIDEO,
    OVERLAY_VIDEO,
    B_ROLL,
    IMAGE,
    VOICE_AUDIO,
    MUSIC,
    CAPTION,
    EFFECT
}

@Serializable
data class KeyframePoint(
    val timestampMs: Long,
    val scale: Float = 1f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val opacity: Float = 1f
)

@Serializable
data class ClipItem(
    val id: String = UUID.randomUUID().toString(),
    val uri: String,
    val title: String,
    val trackType: TrackType = TrackType.MAIN_VIDEO,
    val sourceDurationMs: Long = 0L,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = 0L,
    val timelineStartMs: Long = 0L,
    val speed: Float = 1.0f,
    val isReversed: Boolean = false,
    val freezeFrameAtMs: Long? = null,
    val rotationDegrees: Float = 0f,
    val cropLeft: Float = 0f,
    val cropTop: Float = 0f,
    val cropRight: Float = 1f,
    val cropBottom: Float = 1f,
    val scale: Float = 1.0f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val opacity: Float = 1.0f,
    val volume: Float = 1.0f,
    val fadeInMs: Long = 0L,
    val fadeOutMs: Long = 0L,
    val transition: TransitionType = TransitionType.NONE,
    val keyframes: List<KeyframePoint> = emptyList(),
    val isImage: Boolean = false
) {
    val activeDurationMs: Long
        get() {
            val raw = (trimEndMs - trimStartMs).coerceAtLeast(100L)
            return (raw / speed.coerceIn(0.25f, 4.0f)).toLong().coerceAtLeast(100L)
        }
}

@Serializable
enum class BackgroundCategory(val label: String) {
    NONE("Original"),
    OFFICE("Pro Office"),
    CREATOR_STUDIO("Creator Studio"),
    PODCAST_STUDIO("Podcast Studio"),
    LUXURY_INTERIOR("Luxury Interior"),
    NEWSROOM("Newsroom"),
    HOME_STUDIO("Home Studio"),
    OUTDOOR("Outdoor"),
    CINEMATIC("Cinematic"),
    CUSTOM_UPLOAD("Custom Upload"),
    AI_GENERATED("AI Generated")
}

@Serializable
data class BackgroundStudioConfig(
    val enabled: Boolean = false,
    val category: BackgroundCategory = BackgroundCategory.CREATOR_STUDIO,
    val presetId: String = "creator_studio",
    val customImagePath: String? = null,
    val aiPrompt: String = "",
    val backgroundBlur: Float = 0.25f,
    val backgroundBrightness: Float = 0f,
    val subjectBrightness: Float = 0f,
    val shadowIntensity: Float = 0.45f,
    val edgeRefinement: Float = 0.65f,
    val subjectScale: Float = 1.0f,
    val subjectOffsetX: Float = 0f,
    val subjectOffsetY: Float = 0f,
    val backgroundPerspective: Float = 0f,
    val lightingMatch: Float = 0.6f,
    val colorTemperature: Float = 0f,
    val skinTonePreservation: Float = 0.85f,
    val depthAwareBlur: Boolean = true,
    val frameConsistency: Float = 0.72f
)

@Serializable
data class ColorGradingConfig(
    val activePresetId: String = "natural",
    val exposure: Float = 0f,        // -1f..1f
    val contrast: Float = 0f,        // -1f..1f
    val brightness: Float = 0f,      // -1f..1f
    val highlights: Float = 0f,      // -1f..1f
    val shadows: Float = 0f,         // -1f..1f
    val whites: Float = 0f,          // -1f..1f
    val blacks: Float = 0f,          // -1f..1f
    val saturation: Float = 0f,      // -1f..1f
    val temperature: Float = 0f,     // -1f..1f (cool..warm)
    val tint: Float = 0f,            // -1f..1f (green..magenta)
    val gamma: Float = 1.0f,         // 0.5f..2.0f
    val vibrance: Float = 0f,        // -1f..1f
    val hue: Float = 0f,             // -180f..180f
    val sharpness: Float = 0f,       // 0f..1f
    val vignette: Float = 0f,        // 0f..1f
    val fade: Float = 0f,            // 0f..1f
    val grain: Float = 0f,           // 0f..1f
    val customLutPath: String? = null,
    val customLutName: String? = null,
    val lutIntensity: Float = 0.85f,
    val skinToneCorrection: Float = 0.5f,
    val subjectBackgroundSplit: Float = 0f // -1 (bg focus) to +1 (subject boost)
)

@Serializable
data class ColorPresetItem(
    val id: String,
    val name: String,
    val config: ColorGradingConfig,
    val isCustom: Boolean = false
)

@Serializable
data class SilenceSegment(
    val id: String = UUID.randomUUID().toString(),
    val startMs: Long,
    val endMs: Long,
    val avgDb: Float,
    val isBreathOrNoise: Boolean = false,
    val removeSelected: Boolean = true,
    val isSuspectedMistake: Boolean = false,
    val mistakeLabel: String? = null
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

@Serializable
data class SilenceEditorConfig(
    val thresholdDb: Float = -36f,
    val minSilenceMs: Long = 450L,
    val prePadMs: Long = 90L,
    val postPadMs: Long = 110L,
    val preserveNaturalPauses: Boolean = true
)

@Serializable
data class CaptionWord(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val isKeyword: Boolean = false
)

@Serializable
data class CaptionSegment(
    val id: String = UUID.randomUUID().toString(),
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val language: String = "en",
    val words: List<CaptionWord> = emptyList(),
    val isSuspectedMistake: Boolean = false,
    val mistakeNote: String? = null,
    val markedForRemoval: Boolean = false
)

@Serializable
enum class CaptionAnimationStyle(val label: String) {
    CLEAN("Clean Studio"),
    KARAOKE("Karaoke Highlight"),
    BOLD_KEYWORD("Bold Keyword"),
    BOXED_CINEMA("Boxed Cinema"),
    LOWER_THIRD("Lower Third")
}

@Serializable
data class CaptionStyleConfig(
    val style: CaptionAnimationStyle = CaptionAnimationStyle.KARAOKE,
    val fontFamily: String = "SpaceGrotesk",
    val fontSizeSp: Float = 20f,
    val textColorHex: String = "#FFFFFF",
    val highlightColorHex: String = "#22D3EE",
    val backgroundBoxHex: String = "#B3090B10",
    val strokeEnabled: Boolean = true,
    val shadowEnabled: Boolean = true,
    val backgroundBoxEnabled: Boolean = true,
    val positionYFraction: Float = 0.78f,
    val showSafeZoneGuides: Boolean = true
)

@Serializable
enum class BRollStatus {
    SUGGESTED,
    APPROVED,
    REJECTED
}

@Serializable
data class BRollItem(
    val id: String = UUID.randomUUID().toString(),
    val keyword: String,
    val searchQuery: String,
    val rationale: String,
    val startMs: Long,
    val durationMs: Long = 2800L,
    val title: String,
    val mediaUrl: String? = null,
    val thumbnailUrl: String? = null,
    val localPath: String? = null,
    val isVideo: Boolean = false,
    val sourceProvider: String = "Pending Search",
    val licenseText: String = "Verify provider license",
    val attributionUrl: String = "",
    val kenBurnsEnabled: Boolean = true,
    val zoomScale: Float = 1.12f,
    val duckAudioDb: Float = -6f,
    val status: BRollStatus = BRollStatus.SUGGESTED
)

@Serializable
data class AudioStudioConfig(
    val noiseReduction: Float = 0.35f,
    val humRemovalHz: Int = 60, // 0 = off, 50, 60
    val voiceClarity: Float = 0.3f,
    val eqLowDb: Float = 0f,
    val eqMidDb: Float = 1.5f,
    val eqHighDb: Float = 2.0f,
    val compressorAmount: Float = 0.35f,
    val limiterCeilingDb: Float = -1.0f,
    val normalizeEnabled: Boolean = true,
    val deEsserAmount: Float = 0.25f,
    val voiceVolume: Float = 1.0f,
    val musicVolume: Float = 0.22f,
    val musicUri: String? = null,
    val musicTitle: String? = null
)

@Serializable
data class VideoEnhanceConfig(
    val stabilization: Float = 0f,
    val exposureCorrection: Float = 0f,
    val sharpen: Float = 0f,
    val denoise: Float = 0f,
    val contrastCorrection: Float = 0f,
    val targetFps: Int = 30,
    val portraitReframe: Boolean = false,
    val faceAwareFraming: Boolean = true
)

@Serializable
enum class ExportResolution(val label: String, val shortSide: Int, val longSide: Int) {
    P720("720p HD", 720, 1280),
    P1080("1080p Full HD", 1080, 1920)
}

@Serializable
enum class ExportVideoCodec(val label: String) {
    H264("H.264 (AVC)"),
    H265("H.265 (HEVC)")
}

@Serializable
data class ExportConfig(
    val resolution: ExportResolution = ExportResolution.P1080,
    val fps: Int = 30,
    val codec: ExportVideoCodec = ExportVideoCodec.H264,
    val bitrateMbps: Float = 12f,
    val audioBitrateKbps: Int = 192,
    val aspectRatio: AspectRatioOption = AspectRatioOption.PORTRAIT_9_16,
    val burnCaptions: Boolean = true
)

@Serializable
data class StudioProject(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val sourceUri: String,
    val proxyPath: String? = null,
    val thumbnailPath: String? = null,
    val width: Int = 1080,
    val height: Int = 1920,
    val durationMs: Long = 0L,
    val sourceFps: Int = 30,
    val hasAudio: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val aspectRatio: AspectRatioOption = AspectRatioOption.PORTRAIT_9_16,
    val customAspectWidth: Int = 4,
    val customAspectHeight: Int = 5,
    val clips: List<ClipItem> = emptyList(),
    val overlayClips: List<ClipItem> = emptyList(),
    val backgroundConfig: BackgroundStudioConfig = BackgroundStudioConfig(),
    val colorConfig: ColorGradingConfig = ColorGradingConfig(),
    val silenceConfig: SilenceEditorConfig = SilenceEditorConfig(),
    val silenceSegments: List<SilenceSegment> = emptyList(),
    val captions: List<CaptionSegment> = emptyList(),
    val captionStyle: CaptionStyleConfig = CaptionStyleConfig(),
    val detectedLanguage: String = "Auto",
    val bRollItems: List<BRollItem> = emptyList(),
    val audioConfig: AudioStudioConfig = AudioStudioConfig(),
    val enhanceConfig: VideoEnhanceConfig = VideoEnhanceConfig(),
    val exportConfig: ExportConfig = ExportConfig(),
    val lastExportPath: String? = null
)

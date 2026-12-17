package com.example.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.ui.PlayerView
import com.example.core.media.ColorGradingEffects
import com.example.core.media.StudioAudioProcessor
import com.example.core.model.AspectRatioOption
import com.example.core.model.StudioProject
import com.example.ui.navigation.StudioRoute
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioCyan
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import kotlinx.coroutines.delay
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioTopBar(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    canUndo: Boolean = false,
    canRedo: Boolean = false,
    onUndo: (() -> Unit)? = null,
    onRedo: (() -> Unit)? = null,
    onExportClick: (() -> Unit)? = null
) {
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = StudioObsidian,
            titleContentColor = MaterialTheme.colorScheme.onBackground
        ),
        navigationIcon = {
            if (onBack != null) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("nav_back_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            }
        },
        title = {
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = StudioCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        actions = {
            if (onUndo != null) {
                IconButton(
                    onClick = onUndo,
                    enabled = canUndo,
                    modifier = Modifier.testTag("undo_button")
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Undo,
                        contentDescription = "Undo",
                        tint = if (canUndo) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                    )
                }
            }
            if (onRedo != null) {
                IconButton(
                    onClick = onRedo,
                    enabled = canRedo,
                    modifier = Modifier.testTag("redo_button")
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Redo,
                        contentDescription = "Redo",
                        tint = if (canRedo) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                    )
                }
            }
            if (onExportClick != null) {
                Button(
                    onClick = onExportClick,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = StudioCyan,
                        contentColor = StudioObsidian
                    ),
                    modifier = Modifier
                        .padding(end = 8.dp)
                        .testTag("top_export_button")
                ) {
                    Icon(Icons.Default.Upload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Export", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    )
}

@OptIn(UnstableApi::class)
@Composable
fun StudioVideoPreview(
    project: StudioProject,
    audioProcessor: StudioAudioProcessor,
    playheadMs: Long,
    onPlayheadChange: (Long) -> Unit,
    modifier: Modifier = Modifier,
    showCaptions: Boolean = true,
    useProxyIfAvailable: Boolean = true
) {
    val context = LocalContext.current
    val playbackUri = remember(project.id, project.proxyPath, project.sourceUri, useProxyIfAvailable) {
        val proxy = project.proxyPath
        if (useProxyIfAvailable && !proxy.isNullOrBlank() && File(proxy).exists()) {
            android.net.Uri.fromFile(File(proxy)).toString()
        } else {
            project.sourceUri
        }
    }

    val exoPlayer = remember(project.id) {
        val renderersFactory = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                ctx: Context,
                enableFloatOutput: Boolean,
                enableAudioOutputPlaybackParams: Boolean
            ): AudioSink {
                return DefaultAudioSink.Builder(ctx)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioOutputPlaybackParams)
                    .setAudioProcessors(arrayOf(audioProcessor))
                    .build()
            }
        }
        ExoPlayer.Builder(context, renderersFactory).build()
    }

    var isPlaying by remember { mutableStateOf(false) }

    LaunchedEffect(playbackUri, project.clips) {
        val mediaItems = if (project.clips.isEmpty()) {
            listOf(MediaItem.fromUri(playbackUri))
        } else {
            project.clips.map { clip ->
                val itemUri = if (clip.uri == project.sourceUri) playbackUri else clip.uri
                val builder = MediaItem.Builder().setUri(itemUri)
                if (clip.isImage) {
                    builder.setImageDurationMs(clip.activeDurationMs)
                } else if (clip.trimEndMs > clip.trimStartMs) {
                    builder.setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(clip.trimStartMs)
                            .setEndPositionMs(clip.trimEndMs)
                            .build()
                    )
                }
                builder.build()
            }
        }
        exoPlayer.setMediaItems(mediaItems)
        exoPlayer.prepare()
    }

    LaunchedEffect(project.colorConfig, project.enhanceConfig, project.clips.firstOrNull()) {
        val effects = ColorGradingEffects.buildEffects(
            context = context,
            color = project.colorConfig,
            enhance = project.enhanceConfig,
            clip = project.clips.firstOrNull()
        )
        exoPlayer.setVideoEffects(effects)
    }

    LaunchedEffect(playheadMs) {
        val diff = kotlin.math.abs(exoPlayer.currentPosition - playheadMs)
        if (!exoPlayer.isPlaying && diff > 180L) {
            exoPlayer.seekTo(playheadMs)
        }
    }

    LaunchedEffect(exoPlayer) {
        while (true) {
            isPlaying = exoPlayer.isPlaying
            if (exoPlayer.isPlaying) {
                onPlayheadChange(exoPlayer.currentPosition.coerceAtLeast(0L))
            }
            delay(80L)
        }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    val aspect = when (project.aspectRatio) {
        AspectRatioOption.PORTRAIT_9_16 -> 9f / 16f
        AspectRatioOption.LANDSCAPE_16_9 -> 16f / 9f
        AspectRatioOption.SQUARE_1_1 -> 1f
        AspectRatioOption.CUSTOM -> project.customAspectWidth.toFloat() / project.customAspectHeight.coerceAtLeast(1)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(250.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color.Black)
                .border(1.dp, StudioBorder, RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .aspectRatio(aspect.coerceIn(0.45f, 1.9f))
                    .clipToBounds()
            ) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            player = exoPlayer
                            useController = false
                            layoutParams = FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        }
                    },
                    update = { view ->
                        if (view.player !== exoPlayer) view.player = exoPlayer
                    },
                    modifier = Modifier.fillMaxSize()
                )

                // Live Track 2 Overlay / Approved Photo Cutaway preview at playhead
                val activeOverlayImg = project.overlayClips.firstOrNull {
                    it.isImage && playheadMs in it.timelineStartMs..(it.timelineStartMs + it.activeDurationMs)
                }
                if (activeOverlayImg != null) {
                    coil.compose.AsyncImage(
                        model = android.net.Uri.parse(activeOverlayImg.uri),
                        contentDescription = activeOverlayImg.title,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                // Live Caption Preview overlay matching CaptionStyleConfig
                if (showCaptions) {
                    val activeCaption = project.captions.firstOrNull {
                        !it.markedForRemoval && playheadMs in it.startMs..it.endMs
                    }
                    if (activeCaption != null) {
                        val cStyle = project.captionStyle
                        val hiColor = Color(runCatching { android.graphics.Color.parseColor(cStyle.highlightColorHex) }.getOrDefault(0xFF22D3EE.toInt()))
                        val baseTextColor = Color(runCatching { android.graphics.Color.parseColor(cStyle.textColorHex) }.getOrDefault(0xFFFFFFFF.toInt()))
                        val boxBgColor = if (cStyle.backgroundBoxEnabled ||
                            cStyle.style == com.example.core.model.CaptionAnimationStyle.BOXED_CINEMA ||
                            cStyle.style == com.example.core.model.CaptionAnimationStyle.LOWER_THIRD
                        ) {
                            Color(runCatching { android.graphics.Color.parseColor(cStyle.backgroundBoxHex) }.getOrDefault(0xB3090B10.toInt()))
                        } else Color.Transparent

                        val alignment = when {
                            cStyle.positionYFraction < 0.35f -> Alignment.TopCenter
                            cStyle.positionYFraction < 0.62f -> Alignment.Center
                            else -> Alignment.BottomCenter
                        }
                        val annotated = androidx.compose.ui.text.buildAnnotatedString {
                            val words = activeCaption.words
                            if (words.isEmpty()) {
                                append(activeCaption.text)
                            } else {
                                words.forEachIndexed { idx, w ->
                                    if (idx > 0) append(" ")
                                    val isCurrent = playheadMs in w.startMs..w.endMs
                                    val highlight = when (cStyle.style) {
                                        com.example.core.model.CaptionAnimationStyle.KARAOKE -> isCurrent
                                        com.example.core.model.CaptionAnimationStyle.BOLD_KEYWORD -> w.isKeyword || isCurrent
                                        else -> false
                                    }
                                    pushStyle(
                                        androidx.compose.ui.text.SpanStyle(
                                            color = if (highlight) hiColor else baseTextColor,
                                            fontWeight = if (highlight) FontWeight.ExtraBold else FontWeight.Bold,
                                            background = if (cStyle.style == com.example.core.model.CaptionAnimationStyle.KARAOKE && isCurrent) {
                                                hiColor.copy(alpha = 0.22f)
                                            } else Color.Transparent
                                        )
                                    )
                                    append(w.text)
                                    pop()
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .align(alignment)
                                .padding(horizontal = 12.dp, vertical = 18.dp)
                                .background(boxBgColor, RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = annotated,
                                color = baseTextColor,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // Play/Pause floating control
            IconButton(
                onClick = {
                    if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp)
                    .background(StudioObsidian.copy(alpha = 0.78f), CircleShape)
                    .border(1.dp, StudioCyan.copy(alpha = 0.5f), CircleShape)
                    .testTag("video_play_pause_button")
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    tint = StudioCyan
                )
            }

            // Timecode badge
            Surface(
                color = StudioObsidian.copy(alpha = 0.8f),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
            ) {
                Text(
                    text = "${formatTimecode(playheadMs)} / ${formatTimecode(project.durationMs)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = StudioCyan,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }

            if (project.proxyPath != null && useProxyIfAvailable) {
                Surface(
                    color = StudioAmber.copy(alpha = 0.2f),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                ) {
                    Text(
                        text = "PROXY 540p",
                        style = MaterialTheme.typography.labelSmall,
                        color = StudioAmber,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun BeforeAfterSplitPreview(
    beforeBitmap: Bitmap?,
    afterBitmap: Bitmap?,
    modifier: Modifier = Modifier,
    beforeLabel: String = "BEFORE",
    afterLabel: String = "AFTER"
) {
    var splitFraction by remember { mutableFloatStateOf(0.5f) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(260.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.Black)
            .border(1.dp, StudioBorder, RoundedCornerShape(16.dp))
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    splitFraction = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0.05f, 0.95f)
                }
            }
    ) {
        val totalWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val containerMaxWidth = this@BoxWithConstraints.maxWidth
        if (afterBitmap != null) {
            Image(
                bitmap = afterBitmap.asImageBitmap(),
                contentDescription = afterLabel,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        }
        if (beforeBitmap != null) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(splitFraction)
                    .clipToBounds()
            ) {
                Image(
                    bitmap = beforeBitmap.asImageBitmap(),
                    contentDescription = beforeLabel,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(containerMaxWidth)
                )
            }
        }

        // Divider line & handle
        Canvas(modifier = Modifier.fillMaxSize()) {
            val x = size.width * splitFraction
            drawLine(
                color = StudioCyan,
                start = Offset(x, 0f),
                end = Offset(x, size.height),
                strokeWidth = 3f
            )
        }

        Box(
            modifier = Modifier
                .offset { IntOffset((totalWidthPx * splitFraction).roundToInt() - 18, (constraints.maxHeight / 2) - 18) }
                .size(36.dp)
                .background(StudioCyan, CircleShape)
                .border(2.dp, StudioObsidian, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.Compare, contentDescription = "Split preview", tint = StudioObsidian, modifier = Modifier.size(18.dp))
        }

        Surface(
            color = StudioObsidian.copy(alpha = 0.78f),
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier.align(Alignment.TopStart).padding(8.dp)
        ) {
            Text(beforeLabel, style = MaterialTheme.typography.labelSmall, color = Color.White, modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp))
        }
        Surface(
            color = StudioObsidian.copy(alpha = 0.78f),
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)
        ) {
            Text(afterLabel, style = MaterialTheme.typography.labelSmall, color = StudioCyan, modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp))
        }
    }
}

@Composable
fun StudioSlider(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onReset: (() -> Unit)? = null,
    valueFormatter: (Float) -> String = { String.format(Locale.US, "%.2f", it) }
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = valueFormatter(value),
                    style = MaterialTheme.typography.labelMedium,
                    color = StudioCyan
                )
                if (onReset != null) {
                    IconButton(onClick = onReset) {
                        Icon(
                            Icons.Default.Refresh,
                            contentDescription = "Reset $label",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = StudioCyan,
                activeTrackColor = StudioCyan,
                inactiveTrackColor = StudioSurfaceElevated
            )
        )
    }
}

@Composable
fun WorkflowStepperStrip(
    currentRoute: StudioRoute,
    onNavigate: (StudioRoute) -> Unit
) {
    val steps = listOf(
        "Editor" to StudioRoute.MainEditor,
        "BG Studio" to StudioRoute.BackgroundStudio,
        "Color" to StudioRoute.ColorGrading,
        "Silence" to StudioRoute.SilenceRemover,
        "Captions" to StudioRoute.Captions,
        "B-Roll" to StudioRoute.BRoll,
        "Audio" to StudioRoute.AudioStudio,
        "Export" to StudioRoute.Export
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        steps.forEachIndexed { idx, (label, route) ->
            val selected = currentRoute == route
            Surface(
                color = if (selected) StudioCyan.copy(alpha = 0.18f) else StudioSurface,
                shape = RoundedCornerShape(10.dp),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    if (selected) StudioCyan else StudioBorder
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clickable { onNavigate(route) }
                    .testTag("workflow_step_${label.lowercase().replace(" ", "_")}")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${idx + 1}. $label",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) StudioCyan else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

fun formatTimecode(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L) / 1000L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    val tenths = (ms.coerceAtLeast(0L) % 1000L) / 100L
    return String.format(Locale.US, "%02d:%02d.%d", mins, secs, tenths)
}

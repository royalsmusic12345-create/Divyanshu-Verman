package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PauseCircleOutline
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.model.AspectRatioOption
import com.example.core.model.KeyframePoint
import com.example.core.model.TransitionType
import com.example.ui.StudioViewModel
import com.example.ui.components.StudioSlider
import com.example.ui.components.StudioTopBar
import com.example.ui.components.StudioVideoPreview
import com.example.ui.components.WorkflowStepperStrip
import com.example.ui.components.formatTimecode
import com.example.ui.navigation.StudioRoute
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioCrimson
import com.example.ui.theme.StudioCyan
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioViolet

@Composable
fun MainEditorScreen(
    viewModel: StudioViewModel,
    onBack: () -> Unit,
    onNavigate: (StudioRoute) -> Unit
) {
    val project by viewModel.activeProject.collectAsStateWithLifecycle()
    val playheadMs by viewModel.playheadMs.collectAsStateWithLifecycle()
    val selectedClipId by viewModel.selectedClipId.collectAsStateWithLifecycle()
    val filmstrip by viewModel.filmstripFrames.collectAsStateWithLifecycle()
    val audioAnalysis by viewModel.audioAnalysis.collectAsStateWithLifecycle()
    val canUndo by viewModel.canUndo.collectAsStateWithLifecycle()
    val canRedo by viewModel.canRedo.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    var selectedTab by remember { mutableIntStateOf(0) }

    val overlayImagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) viewModel.addOverlayAsset(uri, isImage = true)
    }
    val addVideoClipPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) viewModel.addClipToMainTrack(uri, isImage = false)
    }

    val active = project
    if (active == null) {
        Scaffold(
            containerColor = StudioObsidian,
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = { StudioTopBar(title = "Main Editor", onBack = onBack) }
        ) { pad ->
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                Text("No project open. Import a video from Home.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        return
    }

    val selectedClip = active.clips.firstOrNull { it.id == selectedClipId } ?: active.clips.firstOrNull()
    val totalTimelineMs = active.clips.sumOf { it.activeDurationMs }.coerceAtLeast(active.durationMs).coerceAtLeast(1000L)

    Scaffold(
        containerColor = StudioObsidian,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            StudioTopBar(
                title = active.name,
                subtitle = "${active.aspectRatio.label} • ${active.clips.size} clips",
                onBack = onBack,
                canUndo = canUndo,
                canRedo = canRedo,
                onUndo = viewModel::undo,
                onRedo = viewModel::redo,
                onExportClick = { onNavigate(StudioRoute.Export) }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            WorkflowStepperStrip(currentRoute = StudioRoute.MainEditor, onNavigate = onNavigate)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
            ) {
            StudioVideoPreview(
                project = active,
                audioProcessor = viewModel.liveAudioProcessor,
                playheadMs = playheadMs,
                onPlayheadChange = viewModel::updatePlayhead,
                useProxyIfAvailable = settings.proxyEditingEnabled,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
            )

            // Playhead Scrubber
            Column(modifier = Modifier.padding(horizontal = 14.dp)) {
                Slider(
                    value = playheadMs.toFloat().coerceIn(0f, totalTimelineMs.toFloat()),
                    onValueChange = { viewModel.updatePlayhead(it.toLong()) },
                    valueRange = 0f..totalTimelineMs.toFloat(),
                    colors = SliderDefaults.colors(thumbColor = StudioAmber, activeTrackColor = StudioCyan)
                )
            }

            // Multi-Track Timeline Area
            Surface(
                color = StudioSurface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, StudioBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("MULTI-TRACK TIMELINE", style = MaterialTheme.typography.labelSmall, color = StudioCyan)

                    // Track 1: Main Video + Filmstrip
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        active.clips.forEach { clip ->
                            val isSelected = clip.id == selectedClip?.id
                            val widthDp = ((clip.activeDurationMs / 1000f) * 42f).coerceIn(76f, 280f).dp
                            Box(
                                modifier = Modifier
                                    .width(widthDp)
                                    .height(52.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(StudioSurfaceElevated)
                                    .border(
                                        width = if (isSelected) 2.dp else 1.dp,
                                        color = if (isSelected) StudioCyan else StudioBorder,
                                        shape = RoundedCornerShape(8.dp)
                                    )
                                    .clickable { viewModel.selectClip(clip.id) }
                                    .testTag("timeline_clip_${clip.id}")
                            ) {
                                Row(modifier = Modifier.fillMaxSize()) {
                                    filmstrip.take(4).forEach { bmp ->
                                        Image(
                                            bitmap = bmp.asImageBitmap(),
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.weight(1f).fillMaxHeight()
                                        )
                                    }
                                }
                                Surface(
                                    color = StudioObsidian.copy(alpha = 0.72f),
                                    modifier = Modifier.align(Alignment.BottomStart).padding(3.dp),
                                    shape = RoundedCornerShape(4.dp)
                                ) {
                                    Text(
                                        text = "${clip.title} (${formatTimecode(clip.activeDurationMs)})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White,
                                        maxLines = 1,
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Track 2: B-Roll & Overlay Layer
                    TimelineBadgeTrack(
                        label = "B-ROLL / OVERLAY",
                        color = StudioAmber,
                        items = active.bRollItems.map { "${it.keyword} @ ${formatTimecode(it.startMs)}" } +
                            active.overlayClips.map { it.title }
                    )

                    // Track 3: Voice Audio Waveform
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(34.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(StudioObsidian)
                            .border(1.dp, StudioBorder.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        val bars = audioAnalysis?.waveformNormalized.orEmpty()
                        if (bars.isEmpty()) {
                            Text("AUDIO TRACK • Voice & Music", style = MaterialTheme.typography.labelSmall, color = StudioViolet)
                        } else {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val step = size.width / bars.size.coerceAtLeast(1)
                                bars.forEachIndexed { idx, amp ->
                                    val h = size.height * amp * 0.8f
                                    val x = idx * step + step * 0.5f
                                    drawLine(
                                        color = StudioViolet,
                                        start = Offset(x, (size.height - h) * 0.5f),
                                        end = Offset(x, (size.height + h) * 0.5f),
                                        strokeWidth = (step * 0.65f).coerceAtLeast(2f)
                                    )
                                }
                            }
                        }
                    }

                    // Track 4: Captions & Effects
                    TimelineBadgeTrack(
                        label = "CAPTIONS",
                        color = StudioCyan,
                        items = active.captions.take(6).map { it.text.take(16) }
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // Editing Tabs: Clip Tools | Enhance | Framing & Layers
            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = StudioSurface,
                contentColor = StudioCyan,
                modifier = Modifier.padding(horizontal = 14.dp).clip(RoundedCornerShape(12.dp))
            ) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Timeline") })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("Clip Props") })
                Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text("Enhance") })
            }

            Spacer(Modifier.height(10.dp))

            when (selectedTab) {
                0 -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        EditorActionChip("Split", Icons.Default.ContentCut, StudioCyan) { viewModel.splitSelectedClipAtPlayhead() }
                        EditorActionChip("Duplicate", Icons.Default.ContentCopy, StudioAmber) { viewModel.duplicateSelectedClip() }
                        EditorActionChip("Rotate 90°", Icons.AutoMirrored.Filled.RotateRight, StudioCyan) {
                            viewModel.updateSelectedClip { it.copy(rotationDegrees = (it.rotationDegrees + 90f) % 360f) }
                        }
                        EditorActionChip("Add Clip", Icons.Default.VideoLibrary, StudioViolet) {
                            addVideoClipPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                        }
                        EditorActionChip("Add Image", Icons.Default.AddPhotoAlternate, StudioAmber) {
                            overlayImagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }
                        EditorActionChip("Freeze", Icons.Default.PauseCircleOutline, StudioCyan) {
                            viewModel.freezeSelectedClipAtPlayhead()
                        }
                        EditorActionChip("Delete", Icons.Default.Delete, StudioCrimson) { viewModel.deleteSelectedClip() }
                    }

                    Spacer(Modifier.height(12.dp))
                    Text("Canvas Aspect Ratio", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 14.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AspectRatioOption.entries.forEach { ratio ->
                            FilterChip(
                                selected = active.aspectRatio == ratio,
                                onClick = { viewModel.updateAspectRatio(ratio) },
                                label = { Text(ratio.label) }
                            )
                        }
                    }
                }

                1 -> if (selectedClip != null) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StudioSlider(
                            label = "Trim Start",
                            value = selectedClip.trimStartMs.toFloat(),
                            valueRange = 0f..(selectedClip.trimEndMs - 300L).coerceAtLeast(300L).toFloat(),
                            onValueChange = { v -> viewModel.updateSelectedClip { it.copy(trimStartMs = v.toLong()) } },
                            valueFormatter = { formatTimecode(it.toLong()) }
                        )
                        StudioSlider(
                            label = "Trim End",
                            value = selectedClip.trimEndMs.toFloat(),
                            valueRange = (selectedClip.trimStartMs + 300L).toFloat()..selectedClip.sourceDurationMs.coerceAtLeast(1000L).toFloat(),
                            onValueChange = { v -> viewModel.updateSelectedClip { it.copy(trimEndMs = v.toLong()) } },
                            valueFormatter = { formatTimecode(it.toLong()) }
                        )
                        StudioSlider(
                            label = "Speed",
                            value = selectedClip.speed,
                            valueRange = 0.25f..2.5f,
                            onValueChange = { s -> viewModel.updateSelectedClip { it.copy(speed = s) } },
                            onReset = { viewModel.updateSelectedClip { it.copy(speed = 1.0f) } },
                            valueFormatter = { "${String.format(java.util.Locale.US, "%.2f", it)}x" }
                        )
                        StudioSlider(
                            label = "Scale / Zoom",
                            value = selectedClip.scale,
                            valueRange = 0.5f..2.0f,
                            onValueChange = { sc -> viewModel.updateSelectedClip { it.copy(scale = sc) } },
                            onReset = { viewModel.updateSelectedClip { it.copy(scale = 1.0f) } }
                        )
                        StudioSlider(
                            label = "Clip Volume",
                            value = selectedClip.volume,
                            valueRange = 0f..1.5f,
                            onValueChange = { vol -> viewModel.updateSelectedClip { it.copy(volume = vol) } },
                            onReset = { viewModel.updateSelectedClip { it.copy(volume = 1.0f) } }
                        )
                        Text("Transition", style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TransitionType.entries.forEach { t ->
                                FilterChip(
                                    selected = selectedClip.transition == t,
                                    onClick = { viewModel.updateSelectedClip { it.copy(transition = t) } },
                                    label = { Text(t.label) }
                                )
                            }
                        }
                        EditorActionChip("Add Keyframe @ ${formatTimecode(playheadMs)}", Icons.Default.Speed, StudioAmber) {
                            viewModel.updateSelectedClip { c ->
                                c.copy(keyframes = c.keyframes + KeyframePoint(playheadMs, c.scale, c.offsetX, c.offsetY, c.opacity))
                            }
                        }
                    }
                }

                2 -> {
                    val enh = active.enhanceConfig
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StudioSlider(
                            label = "Auto Exposure Correction",
                            value = enh.exposureCorrection,
                            valueRange = -0.6f..0.6f,
                            onValueChange = { v -> viewModel.updateEnhanceConfig { it.copy(exposureCorrection = v) } },
                            onReset = { viewModel.updateEnhanceConfig { it.copy(exposureCorrection = 0f) } }
                        )
                        StudioSlider(
                            label = "Contrast Correction",
                            value = enh.contrastCorrection,
                            valueRange = -0.5f..0.8f,
                            onValueChange = { v -> viewModel.updateEnhanceConfig { it.copy(contrastCorrection = v) } },
                            onReset = { viewModel.updateEnhanceConfig { it.copy(contrastCorrection = 0f) } }
                        )
                        StudioSlider(
                            label = "Video Stabilization",
                            value = enh.stabilization,
                            valueRange = 0f..1f,
                            onValueChange = { v -> viewModel.updateEnhanceConfig { it.copy(stabilization = v) } }
                        )
                        StudioSlider(
                            label = "Sharpening",
                            value = enh.sharpen,
                            valueRange = 0f..1f,
                            onValueChange = { v -> viewModel.updateEnhanceConfig { it.copy(sharpen = v) } }
                        )
                        StudioSlider(
                            label = "Temporal Denoise",
                            value = enh.denoise,
                            valueRange = 0f..1f,
                            onValueChange = { v -> viewModel.updateEnhanceConfig { it.copy(denoise = v) } }
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Face-Aware Portrait Reframe", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(end = 8.dp))
                            Switch(
                                checked = enh.faceAwareFraming,
                                onCheckedChange = { checked ->
                                    viewModel.updateEnhanceConfig { it.copy(faceAwareFraming = checked, portraitReframe = checked) }
                                }
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(28.dp))
            }
        }
    }
}

@Composable
private fun TimelineBadgeTrack(label: String, color: Color, items: List<String>) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = color, modifier = Modifier.width(106.dp))
        if (items.isEmpty()) {
            Text("Empty track", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            items.forEach { text ->
                Surface(
                    color = color.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, color.copy(alpha = 0.4f))
                ) {
                    Text(
                        text = text,
                        style = MaterialTheme.typography.labelSmall,
                        color = color,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun EditorActionChip(
    label: String,
    icon: ImageVector,
    tint: Color,
    onClick: () -> Unit
) {
    Surface(
        color = StudioSurfaceElevated,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.45f)),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(16.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

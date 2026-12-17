package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.media.ExportState
import com.example.core.media.VideoExportEngine
import com.example.core.model.AspectRatioOption
import com.example.core.model.ExportResolution
import com.example.core.model.ExportVideoCodec
import com.example.ui.StudioViewModel
import com.example.ui.components.StudioSlider
import com.example.ui.components.StudioTopBar
import com.example.ui.components.WorkflowStepperStrip
import com.example.ui.navigation.StudioRoute
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioCrimson
import com.example.ui.theme.StudioCyan
import com.example.ui.theme.StudioEmerald
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioSurface

@Composable
fun ExportScreen(
    viewModel: StudioViewModel,
    onBack: () -> Unit,
    onNavigate: (StudioRoute) -> Unit
) {
    val context = LocalContext.current
    val project by viewModel.activeProject.collectAsStateWithLifecycle()
    val exportState by viewModel.exportState.collectAsStateWithLifecycle()

    val active = project ?: return
    val cfg = active.exportConfig
    val isRunning = exportState is ExportState.Preparing || exportState is ExportState.Rendering

    Scaffold(
        containerColor = StudioObsidian,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            StudioTopBar(
                title = "Export MP4 Studio",
                subtitle = "${cfg.resolution.label} • ${cfg.fps} FPS • ${cfg.codec.label}",
                onBack = onBack
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            WorkflowStepperStrip(currentRoute = StudioRoute.Export, onNavigate = onNavigate)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Resolution", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExportResolution.entries.forEach { res ->
                        FilterChip(
                            selected = cfg.resolution == res,
                            onClick = { viewModel.updateExportConfig { it.copy(resolution = res) } },
                            label = { Text(res.label) }
                        )
                    }
                }

                Text("Frame Rate", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(30, 60).forEach { fps ->
                        FilterChip(
                            selected = cfg.fps == fps,
                            onClick = { viewModel.updateExportConfig { it.copy(fps = fps) } },
                            label = { Text("$fps FPS") }
                        )
                    }
                }

                Text("Video Codec", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExportVideoCodec.entries.forEach { codec ->
                        FilterChip(
                            selected = cfg.codec == codec,
                            onClick = { viewModel.updateExportConfig { it.copy(codec = codec) } },
                            label = { Text(codec.label) }
                        )
                    }
                }

                Text("Export Aspect Ratio", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AspectRatioOption.entries.forEach { ar ->
                        FilterChip(
                            selected = cfg.aspectRatio == ar,
                            onClick = { viewModel.updateExportConfig { it.copy(aspectRatio = ar) } },
                            label = { Text(ar.label) }
                        )
                    }
                }

                StudioSlider(
                    label = "Target Video Bitrate",
                    value = cfg.bitrateMbps,
                    valueRange = 4f..24f,
                    onValueChange = { mb -> viewModel.updateExportConfig { it.copy(bitrateMbps = mb) } },
                    valueFormatter = { "${it.toInt()} Mbps • AAC ${cfg.audioBitrateKbps}k" }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Burn Animated Captions Into MP4", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(end = 8.dp))
                    Switch(
                        checked = cfg.burnCaptions,
                        onCheckedChange = { c -> viewModel.updateExportConfig { it.copy(burnCaptions = c) } }
                    )
                }

                // Render Action Buttons
                if (!isRunning) {
                    Button(
                        onClick = viewModel::startExport,
                        colors = ButtonDefaults.buttonColors(containerColor = StudioCyan, contentColor = StudioObsidian),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().height(54.dp).testTag("start_mp4_export_button")
                    ) {
                        Icon(Icons.Default.Upload, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Render & Save MP4 to Gallery")
                    }
                    OutlinedButton(
                        onClick = viewModel::enqueueBackgroundExportWork,
                        border = BorderStroke(1.dp, StudioAmber),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Schedule, contentDescription = null, tint = StudioAmber, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Queue Background Render (WorkManager)", color = StudioAmber)
                    }
                } else {
                    OutlinedButton(
                        onClick = viewModel::cancelExport,
                        border = BorderStroke(1.dp, StudioCrimson),
                        modifier = Modifier.fillMaxWidth().testTag("cancel_export_button")
                    ) {
                        Icon(Icons.Default.Cancel, contentDescription = null, tint = StudioCrimson)
                        Spacer(Modifier.width(6.dp))
                        Text("Cancel Export", color = StudioCrimson)
                    }
                }

                // Export Status Card
                when (val st = exportState) {
                    is ExportState.Preparing -> {
                        Surface(
                            color = StudioSurface,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, StudioCyan)
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(st.statusLabel, color = StudioCyan, style = MaterialTheme.typography.titleMedium)
                                LinearProgressIndicator(
                                    progress = { st.progress },
                                    color = StudioCyan,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                    is ExportState.Rendering -> {
                        Surface(
                            color = StudioSurface,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, StudioCyan)
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Rendering MP4 (${(st.progress * 100).toInt()}%)", color = StudioCyan, style = MaterialTheme.typography.titleMedium)
                                    if (st.etaSeconds != null) {
                                        Text("~${st.etaSeconds}s left", color = StudioAmber, style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                                LinearProgressIndicator(
                                    progress = { st.progress },
                                    color = StudioCyan,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                    is ExportState.Completed -> {
                        Surface(
                            color = StudioSurface,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, StudioEmerald)
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = StudioEmerald)
                                    Text("MP4 Export Complete!", style = MaterialTheme.typography.titleMedium, color = StudioEmerald)
                                }
                                Text(
                                    text = "Saved (${String.format(java.util.Locale.US, "%.2f", st.fileSizeBytes / (1024f * 1024f))} MB)" +
                                        if (st.galleryUri != null) " • Added to Gallery (Movies/AICreatorStudio)" else "",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Button(
                                    onClick = { VideoExportEngine.shareExportedFile(context, st.outputPath) },
                                    colors = ButtonDefaults.buttonColors(containerColor = StudioAmber, contentColor = StudioObsidian),
                                    modifier = Modifier.fillMaxWidth().testTag("share_exported_mp4_button")
                                ) {
                                    Icon(Icons.Default.Share, contentDescription = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Share to YouTube, Instagram & Apps")
                                }
                            }
                        }
                    }
                    is ExportState.Failed -> {
                        Surface(
                            color = StudioSurface,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, StudioCrimson)
                        ) {
                            Text(
                                text = "Export Error: ${st.message}",
                                color = StudioCrimson,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    }
                    ExportState.Cancelled -> Text("Export cancelled.", color = StudioAmber)
                    ExportState.Idle -> Unit
                }
            }
        }
    }
}

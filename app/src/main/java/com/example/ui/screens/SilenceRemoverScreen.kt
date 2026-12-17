package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.AsyncActionState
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
import com.example.ui.theme.StudioViolet

@Composable
fun SilenceRemoverScreen(
    viewModel: StudioViewModel,
    onBack: () -> Unit,
    onNavigate: (StudioRoute) -> Unit
) {
    val project by viewModel.activeProject.collectAsStateWithLifecycle()
    val audioAnalysis by viewModel.audioAnalysis.collectAsStateWithLifecycle()
    val silenceState by viewModel.silenceState.collectAsStateWithLifecycle()
    val playheadMs by viewModel.playheadMs.collectAsStateWithLifecycle()
    val canUndo by viewModel.canUndo.collectAsStateWithLifecycle()
    val canRedo by viewModel.canRedo.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    val active = project ?: return
    val cfg = active.silenceConfig

    LaunchedEffect(active.id) {
        if (active.silenceSegments.isEmpty()) {
            viewModel.rescanSilenceSegments()
        }
    }

    Scaffold(
        containerColor = StudioObsidian,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            StudioTopBar(
                title = "AI Silence & Mistake Editor",
                subtitle = "VAD Energy Analysis • Safe Cut Padding",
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
            WorkflowStepperStrip(currentRoute = StudioRoute.SilenceRemover, onNavigate = onNavigate)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                StudioVideoPreview(
                    project = active,
                    audioProcessor = viewModel.liveAudioProcessor,
                    playheadMs = playheadMs,
                    onPlayheadChange = viewModel::updatePlayhead,
                    useProxyIfAvailable = settings.proxyEditingEnabled
                )

                // Real Audio Waveform with highlighted silence regions
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(82.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(StudioSurface)
                        .border(1.dp, StudioBorder, RoundedCornerShape(12.dp))
                        .padding(8.dp)
                ) {
                    val bars = audioAnalysis?.waveformNormalized.orEmpty()
                    val totalDur = active.durationMs.coerceAtLeast(1L).toFloat()
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        // Draw silence overlays
                        active.silenceSegments.forEach { seg ->
                            val x0 = (seg.startMs / totalDur) * size.width
                            val x1 = (seg.endMs / totalDur) * size.width
                            val col = when {
                                seg.isSuspectedMistake -> StudioAmber.copy(alpha = 0.28f)
                                seg.removeSelected -> StudioCrimson.copy(alpha = 0.28f)
                                else -> Color.Transparent
                            }
                            drawRect(col, topLeft = Offset(x0, 0f), size = Size((x1 - x0).coerceAtLeast(2f), size.height))
                        }
                        if (bars.isNotEmpty()) {
                            val step = size.width / bars.size
                            bars.forEachIndexed { i, amp ->
                                val h = size.height * amp * 0.85f
                                val x = i * step + step * 0.5f
                                drawLine(
                                    color = StudioViolet,
                                    start = Offset(x, (size.height - h) * 0.5f),
                                    end = Offset(x, (size.height + h) * 0.5f),
                                    strokeWidth = (step * 0.6f).coerceAtLeast(2f)
                                )
                            }
                        }
                    }
                }

                val selectedSilenceCount = active.silenceSegments.count { it.removeSelected }
                val markedMistakeCount = active.captions.count { it.markedForRemoval }
                val totalSelectedMs = active.silenceSegments.filter { it.removeSelected }.sumOf { it.durationMs } +
                    active.captions.filter { it.markedForRemoval }.sumOf { (it.endMs - it.startMs).coerceAtLeast(0L) }

                Surface(
                    color = StudioSurface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, StudioBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Selected Cut Savings: ${String.format(java.util.Locale.US, "%.1f", totalSelectedMs / 1000f)}s",
                                style = MaterialTheme.typography.labelLarge,
                                color = StudioCyan
                            )
                            Text(
                                text = "$selectedSilenceCount pauses • $markedMistakeCount caption retakes queued",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedButton(
                            onClick = viewModel::autoCalibrateSilenceThreshold,
                            border = BorderStroke(1.dp, StudioAmber),
                            modifier = Modifier.testTag("auto_calibrate_silence_button")
                        ) {
                            Text("Auto-Calibrate", color = StudioAmber)
                        }
                    }
                }

                // Controls
                StudioSlider(
                    label = "Silence Threshold",
                    value = cfg.thresholdDb,
                    valueRange = -58f..-18f,
                    onValueChange = { v -> viewModel.updateSilenceConfig { it.copy(thresholdDb = v) } },
                    valueFormatter = { "${it.toInt()} dB" }
                )
                StudioSlider(
                    label = "Minimum Silence Duration",
                    value = cfg.minSilenceMs.toFloat(),
                    valueRange = 200f..2000f,
                    onValueChange = { v -> viewModel.updateSilenceConfig { it.copy(minSilenceMs = v.toLong()) } },
                    valueFormatter = { "${it.toInt()} ms" }
                )
                StudioSlider(
                    label = "Pre-Cut Speech Padding",
                    value = cfg.prePadMs.toFloat(),
                    valueRange = 0f..250f,
                    onValueChange = { v -> viewModel.updateSilenceConfig { it.copy(prePadMs = v.toLong()) } },
                    valueFormatter = { "${it.toInt()} ms" }
                )
                StudioSlider(
                    label = "Post-Cut Speech Padding",
                    value = cfg.postPadMs.toFloat(),
                    valueRange = 0f..250f,
                    onValueChange = { v -> viewModel.updateSilenceConfig { it.copy(postPadMs = v.toLong()) } },
                    valueFormatter = { "${it.toInt()} ms" }
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Preserve Natural Sentence Pauses", style = MaterialTheme.typography.bodyLarge)
                    Switch(
                        checked = cfg.preserveNaturalPauses,
                        onCheckedChange = { checked -> viewModel.updateSilenceConfig { it.copy(preserveNaturalPauses = checked) } }
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = viewModel::rescanSilenceSegments,
                        border = BorderStroke(1.dp, StudioCyan),
                        modifier = Modifier.weight(1f).testTag("rescan_audio_button")
                    ) {
                        Icon(Icons.Default.GraphicEq, contentDescription = null, tint = StudioCyan, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Rescan Audio", color = StudioCyan)
                    }
                    Button(
                        onClick = viewModel::applySelectedSilenceCuts,
                        enabled = selectedSilenceCount > 0 || markedMistakeCount > 0,
                        colors = ButtonDefaults.buttonColors(containerColor = StudioCyan, contentColor = StudioObsidian),
                        modifier = Modifier.weight(1f).testTag("apply_silence_cuts_button")
                    ) {
                        Icon(Icons.Default.ContentCut, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Apply Selected Cuts")
                    }
                }

                when (val st = silenceState) {
                    is AsyncActionState.Loading -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = StudioCyan, strokeWidth = 2.dp)
                        Text(st.label, color = StudioCyan)
                    }
                    is AsyncActionState.Success -> Text(st.message, color = StudioCyan, style = MaterialTheme.typography.bodyMedium)
                    is AsyncActionState.Error -> Text(st.message, color = StudioCrimson, style = MaterialTheme.typography.bodyMedium)
                    else -> Unit
                }

                Text(
                    "Detected Pauses & Suspected Mistakes (${active.silenceSegments.size})",
                    style = MaterialTheme.typography.titleMedium
                )

                active.silenceSegments.forEach { seg ->
                    Surface(
                        color = StudioSurface,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, if (seg.isSuspectedMistake) StudioAmber else StudioBorder),
                        modifier = Modifier.fillMaxWidth().clickable { viewModel.updatePlayhead(seg.startMs) }
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = seg.removeSelected,
                                onCheckedChange = { viewModel.toggleSilenceSegmentRemoval(seg.id) }
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = "${formatTimecode(seg.startMs)} → ${formatTimecode(seg.endMs)} (${seg.durationMs}ms)",
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                    if (seg.isSuspectedMistake) {
                                        Icon(Icons.Default.WarningAmber, contentDescription = "Confirm", tint = StudioAmber, modifier = Modifier.size(16.dp))
                                    }
                                }
                                Text(
                                    text = seg.mistakeLabel ?: if (seg.isBreathOrNoise) "Breath / room noise (${seg.avgDb.toInt()} dB)" else "Silence (${seg.avgDb.toInt()} dB)",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (seg.isSuspectedMistake) StudioAmber else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { viewModel.updatePlayhead((seg.startMs - 300L).coerceAtLeast(0L)) }) {
                                Icon(Icons.Default.PlayArrow, contentDescription = "Preview cut", tint = StudioCyan)
                            }
                        }
                    }
                }
            }
        }
    }
}

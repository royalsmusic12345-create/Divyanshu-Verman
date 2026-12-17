package com.example.ui.screens

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.media.ColorGradingEffects
import com.example.core.media.CubeLutParser
import com.example.core.model.ColorGradingConfig
import com.example.ui.StudioViewModel
import com.example.ui.components.BeforeAfterSplitPreview
import com.example.ui.components.StudioSlider
import com.example.ui.components.StudioTopBar
import com.example.ui.components.StudioVideoPreview
import com.example.ui.components.WorkflowStepperStrip
import com.example.ui.navigation.StudioRoute
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioCyan
import com.example.ui.theme.StudioObsidian

@Composable
fun ColorGradingScreen(
    viewModel: StudioViewModel,
    onBack: () -> Unit,
    onNavigate: (StudioRoute) -> Unit
) {
    val project by viewModel.activeProject.collectAsStateWithLifecycle()
    val customPresets by viewModel.customColorPresets.collectAsStateWithLifecycle()
    val playheadMs by viewModel.playheadMs.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    val active = project ?: return
    val color = active.colorConfig

    var showSplitPreview by remember { mutableStateOf(false) }
    var rawFrame by remember { mutableStateOf<Bitmap?>(null) }
    var gradedFrame by remember { mutableStateOf<Bitmap?>(null) }
    var showSavePresetDialog by remember { mutableStateOf(false) }
    var presetName by remember { mutableStateOf("") }

    val lutPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importCubeLut(uri)
    }

    LaunchedEffect(showSplitPreview, active.id, playheadMs) {
        if (showSplitPreview) {
            rawFrame = viewModel.mediaImporter.extractFrameAt(active.sourceUri, playheadMs, 640)
        }
    }

    LaunchedEffect(showSplitPreview, rawFrame, color) {
        val base = rawFrame
        if (showSplitPreview && base != null && !base.isRecycled) {
            gradedFrame = ColorGradingEffects.applyColorGradingToBitmap(base, color)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            rawFrame?.let { if (!it.isRecycled) it.recycle() }
            gradedFrame?.let { if (!it.isRecycled) it.recycle() }
            rawFrame = null
            gradedFrame = null
        }
    }

    Scaffold(
        containerColor = StudioObsidian,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            StudioTopBar(
                title = "Color Grading Studio",
                subtitle = color.customLutName ?: "17 Pro Controls + 3D LUT",
                onBack = onBack,
                onExportClick = { onNavigate(StudioRoute.Export) }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            WorkflowStepperStrip(currentRoute = StudioRoute.ColorGrading, onNavigate = onNavigate)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (showSplitPreview) {
                    BeforeAfterSplitPreview(
                        beforeBitmap = rawFrame,
                        afterBitmap = gradedFrame,
                        beforeLabel = "RAW LOG",
                        afterLabel = "GRADED"
                    )
                } else {
                    StudioVideoPreview(
                        project = active,
                        audioProcessor = viewModel.liveAudioProcessor,
                        playheadMs = playheadMs,
                        onPlayheadChange = viewModel::updatePlayhead,
                        useProxyIfAvailable = settings.proxyEditingEnabled
                    )
                }

                // Actions: Split Compare, Import .cube LUT, Save Preset, Reset All
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = showSplitPreview,
                        onClick = { showSplitPreview = !showSplitPreview },
                        label = { Text("Split Before/After") },
                        leadingIcon = { Icon(Icons.Default.Compare, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    )
                    OutlinedButton(
                        onClick = { lutPicker.launch(arrayOf("*/*")) },
                        border = BorderStroke(1.dp, StudioAmber)
                    ) {
                        Icon(Icons.Default.FileOpen, contentDescription = null, tint = StudioAmber, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(color.customLutName ?: "Import .cube LUT", color = StudioAmber)
                    }
                    OutlinedButton(
                        onClick = { showSavePresetDialog = true },
                        border = BorderStroke(1.dp, StudioCyan)
                    ) {
                        Icon(Icons.Default.BookmarkAdd, contentDescription = null, tint = StudioCyan, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Save Preset", color = StudioCyan)
                    }
                    OutlinedButton(
                        onClick = { viewModel.updateColorConfig { ColorGradingConfig() } }
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Reset All")
                    }
                }

                // Presets Strip
                Text("Cinematic & Studio Presets", style = MaterialTheme.typography.titleMedium)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    (CubeLutParser.builtInPresets + customPresets).forEach { preset ->
                        FilterChip(
                            selected = color.activePresetId == preset.id,
                            onClick = { viewModel.applyColorPreset(preset) },
                            label = { Text(preset.name) }
                        )
                    }
                }

                if (color.customLutPath != null) {
                    StudioSlider(
                        label = "3D LUT Intensity (${color.customLutName ?: "LUT"})",
                        value = color.lutIntensity,
                        valueRange = 0f..1f,
                        onValueChange = { v -> viewModel.updateColorConfig { it.copy(lutIntensity = v) } },
                        onReset = { viewModel.updateColorConfig { it.copy(customLutPath = null, customLutName = null) } }
                    )
                }

                // All 17 Color Grading Controls
                StudioSlider("Exposure", color.exposure, -1f..1f,
                    { v -> viewModel.updateColorConfig { it.copy(exposure = v) } },
                    { viewModel.updateColorConfig { it.copy(exposure = 0f) } })
                StudioSlider("Contrast", color.contrast, -1f..1f,
                    { v -> viewModel.updateColorConfig { it.copy(contrast = v) } },
                    { viewModel.updateColorConfig { it.copy(contrast = 0f) } })
                StudioSlider("Brightness", color.brightness, -1f..1f,
                    { v -> viewModel.updateColorConfig { it.copy(brightness = v) } },
                    { viewModel.updateColorConfig { it.copy(brightness = 0f) } })
                StudioSlider("Highlights", color.highlights, -1f..1f,
                    { v -> viewModel.updateColorConfig { it.copy(highlights = v) } },
                    { viewModel.updateColorConfig { it.copy(highlights = 0f) } })
                StudioSlider("Shadows", color.shadows, -1f..1f,
                    { v -> viewModel.updateColorConfig { it.copy(shadows = v) } },
                    { viewModel.updateColorConfig { it.copy(shadows = 0f) } })
                StudioSlider("Whites", color.whites, -1f..1f,
                    { v -> viewModel.updateColorConfig { it.copy(whites = v) } },
                    { viewModel.updateColorConfig { it.copy(whites = 0f) } })
                StudioSlider("Blacks", color.blacks, -1f..1f,
                    { v -> viewModel.updateColorConfig { it.copy(blacks = v) } },
                    { viewModel.updateColorConfig { it.copy(blacks = 0f) } })
                StudioSlider("Saturation", color.saturation, -1f..1f,
                    { v -> viewModel.updateColorConfig { it.copy(saturation = v) } },
                    { viewModel.updateColorConfig { it.copy(saturation = 0f) } })
                StudioSlider("Temperature (Cool ↔ Warm)", color.temperature, -1f..1f,
                    { v -> viewModel.updateColorConfig { it.copy(temperature = v) } },
                    { viewModel.updateColorConfig { it.copy(temperature = 0f) } })
                StudioSlider("Tint (Green ↔ Magenta)", color.tint, -1f..1f,
                    { v -> viewModel.updateColorConfig { it.copy(tint = v) } },
                    { viewModel.updateColorConfig { it.copy(tint = 0f) } })
                StudioSlider("Gamma", color.gamma, 0.5f..2.0f,
                    { v -> viewModel.updateColorConfig { it.copy(gamma = v) } },
                    { viewModel.updateColorConfig { it.copy(gamma = 1.0f) } })
                StudioSlider("Vibrance", color.vibrance, -1f..1f,
                    { v -> viewModel.updateColorConfig { it.copy(vibrance = v) } },
                    { viewModel.updateColorConfig { it.copy(vibrance = 0f) } })
                StudioSlider("Hue Shift", color.hue, -180f..180f,
                    { v -> viewModel.updateColorConfig { it.copy(hue = v) } },
                    { viewModel.updateColorConfig { it.copy(hue = 0f) } },
                    valueFormatter = { "${it.toInt()}°" })
                StudioSlider("Sharpness", color.sharpness, 0f..1f,
                    { v -> viewModel.updateColorConfig { it.copy(sharpness = v) } },
                    { viewModel.updateColorConfig { it.copy(sharpness = 0f) } })
                StudioSlider("Vignette", color.vignette, 0f..1f,
                    { v -> viewModel.updateColorConfig { it.copy(vignette = v) } },
                    { viewModel.updateColorConfig { it.copy(vignette = 0f) } })
                StudioSlider("Fade (Matte Blacks)", color.fade, 0f..1f,
                    { v -> viewModel.updateColorConfig { it.copy(fade = v) } },
                    { viewModel.updateColorConfig { it.copy(fade = 0f) } })
                StudioSlider("Film Grain", color.grain, 0f..1f,
                    { v -> viewModel.updateColorConfig { it.copy(grain = v) } },
                    { viewModel.updateColorConfig { it.copy(grain = 0f) } })
                StudioSlider("Natural Skin Tone Protection", color.skinToneCorrection, 0f..1f,
                    { v -> viewModel.updateColorConfig { it.copy(skinToneCorrection = v) } },
                    { viewModel.updateColorConfig { it.copy(skinToneCorrection = 0.5f) } })
                StudioSlider("Subject / Background Balance", color.subjectBackgroundSplit, -1f..1f,
                    { v -> viewModel.updateColorConfig { it.copy(subjectBackgroundSplit = v) } },
                    { viewModel.updateColorConfig { it.copy(subjectBackgroundSplit = 0f) } })
            }
        }
    }

    if (showSavePresetDialog) {
        AlertDialog(
            onDismissRequest = { showSavePresetDialog = false },
            title = { Text("Save Custom Grade Preset") },
            text = {
                OutlinedTextField(
                    value = presetName,
                    onValueChange = { presetName = it },
                    label = { Text("Preset Name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.saveCurrentAsColorPreset(presetName)
                    presetName = ""
                    showSavePresetDialog = false
                }) { Text("Save", color = StudioCyan) }
            },
            dismissButton = {
                TextButton(onClick = { showSavePresetDialog = false }) { Text("Cancel") }
            }
        )
    }
}

package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.model.BackgroundCategory
import com.example.ui.AsyncActionState
import com.example.ui.StudioViewModel
import com.example.ui.components.BeforeAfterSplitPreview
import com.example.ui.components.StudioSlider
import com.example.ui.components.StudioTopBar
import com.example.ui.components.WorkflowStepperStrip
import com.example.ui.navigation.StudioRoute
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioCrimson
import com.example.ui.theme.StudioCyan
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioSurface

@Composable
fun BackgroundStudioScreen(
    viewModel: StudioViewModel,
    onBack: () -> Unit,
    onNavigate: (StudioRoute) -> Unit
) {
    val project by viewModel.activeProject.collectAsStateWithLifecycle()
    val preview by viewModel.bgPreview.collectAsStateWithLifecycle()
    val aiBgState by viewModel.aiBgGenState.collectAsStateWithLifecycle()

    val active = project ?: return
    val bgCfg = active.backgroundConfig

    var selectedTab by remember { mutableIntStateOf(0) }
    var aiPrompt by remember { mutableStateOf(bgCfg.aiPrompt.ifEmpty { "Modern minimalist YouTube desk with warm key light and subtle depth bokeh" }) }

    val customBgPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) viewModel.importCustomBackground(uri)
    }

    LaunchedEffect(active.id) {
        viewModel.refreshBackgroundPreview()
    }

    Scaffold(
        containerColor = StudioObsidian,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            StudioTopBar(
                title = "AI Background Studio",
                subtitle = "ML Kit Segmentation + Relighting",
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
            WorkflowStepperStrip(currentRoute = StudioRoute.BackgroundStudio, onNavigate = onNavigate)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text("AI Background Replacement", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Segments subject, refines hair/edges & matches studio light",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = bgCfg.enabled,
                        onCheckedChange = { enabled ->
                            viewModel.updateBackgroundConfig { it.copy(enabled = enabled) }
                        },
                        modifier = Modifier.testTag("bg_replacement_switch")
                    )
                }

                Box(modifier = Modifier.fillMaxWidth()) {
                    BeforeAfterSplitPreview(
                        beforeBitmap = preview.original,
                        afterBitmap = preview.composited,
                        beforeLabel = "ORIGINAL",
                        afterLabel = if (bgCfg.enabled) bgCfg.category.label.uppercase() else "OFF"
                    )
                    if (preview.isProcessing) {
                        Surface(
                            color = StudioObsidian.copy(alpha = 0.78f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.align(Alignment.Center)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), color = StudioCyan, strokeWidth = 2.dp)
                                Text("Segmenting & relighting...", color = StudioCyan, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
                if (preview.error != null) {
                    Text(preview.error!!, color = StudioCrimson, style = MaterialTheme.typography.bodyMedium)
                }

                // Category Presets Row
                Text("Environment Categories", style = MaterialTheme.typography.titleMedium)
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(vertical = 4.dp)
                ) {
                    items(viewModel.backgroundPresets) { preset ->
                        val isSelected = bgCfg.enabled && bgCfg.presetId == preset.id &&
                            bgCfg.category != BackgroundCategory.CUSTOM_UPLOAD &&
                            bgCfg.category != BackgroundCategory.AI_GENERATED
                        Surface(
                            color = StudioSurface,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.5.dp, if (isSelected) StudioCyan else StudioBorder),
                            modifier = Modifier
                                .width(116.dp)
                                .clickable {
                                    viewModel.updateBackgroundConfig {
                                        it.copy(
                                            enabled = true,
                                            category = preset.category,
                                            presetId = preset.id
                                        )
                                    }
                                }
                        ) {
                            Column {
                                if (preset.drawableResId != null) {
                                    Image(
                                        painter = painterResource(id = preset.drawableResId),
                                        contentDescription = preset.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxWidth().height(72.dp).clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                                    )
                                }
                                Text(
                                    text = preset.title,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 2,
                                    modifier = Modifier.padding(8.dp)
                                )
                            }
                        }
                    }
                }

                // Custom Upload & AI Generated Studio Backdrop
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            customBgPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        border = BorderStroke(1.dp, StudioCyan),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Image, contentDescription = null, tint = StudioCyan, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Upload Backdrop", color = StudioCyan, maxLines = 1)
                    }
                    FilterChip(
                        selected = !bgCfg.enabled || bgCfg.category == BackgroundCategory.NONE,
                        onClick = { viewModel.updateBackgroundConfig { it.copy(enabled = false, category = BackgroundCategory.NONE) } },
                        label = { Text("Original BG") }
                    )
                }

                // Gemini AI Studio Background Generator
                Surface(
                    color = StudioSurface,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, StudioBorder)
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("AI Custom Studio Backdrop (Gemini Image)", style = MaterialTheme.typography.titleMedium, color = StudioAmber)
                        OutlinedTextField(
                            value = aiPrompt,
                            onValueChange = { aiPrompt = it },
                            label = { Text("Describe realistic environment") },
                            modifier = Modifier.fillMaxWidth(),
                            maxLines = 2
                        )
                        Button(
                            onClick = { viewModel.generateAiBackground(aiPrompt) },
                            enabled = aiBgState !is AsyncActionState.Loading,
                            colors = ButtonDefaults.buttonColors(containerColor = StudioAmber, contentColor = StudioObsidian),
                            modifier = Modifier.fillMaxWidth().testTag("generate_ai_bg_button")
                        ) {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Generate Photorealistic Background")
                        }
                        when (val st = aiBgState) {
                            is AsyncActionState.Loading -> {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), color = StudioAmber, strokeWidth = 2.dp)
                                    Text(st.label, color = StudioAmber, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                            is AsyncActionState.Success -> Text(st.message, color = StudioCyan, style = MaterialTheme.typography.bodyMedium)
                            is AsyncActionState.Error -> Text(st.message, color = StudioCrimson, style = MaterialTheme.typography.bodyMedium)
                            else -> Unit
                        }
                    }
                }

                // Split Tabs: Studio Compositing vs AI Relighting Engine
                TabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = StudioSurface,
                    contentColor = StudioCyan,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp))
                ) {
                    Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Backdrop & Fit") })
                    Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("Relighting Engine") })
                }

                if (selectedTab == 0) {
                    StudioSlider(
                        label = "Background Depth Blur",
                        value = bgCfg.backgroundBlur,
                        valueRange = 0f..1f,
                        onValueChange = { v -> viewModel.updateBackgroundConfig { it.copy(backgroundBlur = v) } },
                        onReset = { viewModel.updateBackgroundConfig { it.copy(backgroundBlur = 0.25f) } }
                    )
                    StudioSlider(
                        label = "Background Brightness",
                        value = bgCfg.backgroundBrightness,
                        valueRange = -0.6f..0.6f,
                        onValueChange = { v -> viewModel.updateBackgroundConfig { it.copy(backgroundBrightness = v) } },
                        onReset = { viewModel.updateBackgroundConfig { it.copy(backgroundBrightness = 0f) } }
                    )
                    StudioSlider(
                        label = "Subject Scale",
                        value = bgCfg.subjectScale,
                        valueRange = 0.7f..1.4f,
                        onValueChange = { v -> viewModel.updateBackgroundConfig { it.copy(subjectScale = v) } },
                        onReset = { viewModel.updateBackgroundConfig { it.copy(subjectScale = 1.0f) } }
                    )
                    StudioSlider(
                        label = "Subject Position X",
                        value = bgCfg.subjectOffsetX,
                        valueRange = -0.5f..0.5f,
                        onValueChange = { v -> viewModel.updateBackgroundConfig { it.copy(subjectOffsetX = v) } },
                        onReset = { viewModel.updateBackgroundConfig { it.copy(subjectOffsetX = 0f) } }
                    )
                    StudioSlider(
                        label = "Subject Position Y",
                        value = bgCfg.subjectOffsetY,
                        valueRange = -0.5f..0.5f,
                        onValueChange = { v -> viewModel.updateBackgroundConfig { it.copy(subjectOffsetY = v) } },
                        onReset = { viewModel.updateBackgroundConfig { it.copy(subjectOffsetY = 0f) } }
                    )
                    StudioSlider(
                        label = "Background Perspective",
                        value = bgCfg.backgroundPerspective,
                        valueRange = -0.8f..0.8f,
                        onValueChange = { v -> viewModel.updateBackgroundConfig { it.copy(backgroundPerspective = v) } },
                        onReset = { viewModel.updateBackgroundConfig { it.copy(backgroundPerspective = 0f) } }
                    )
                } else {
                    StudioSlider(
                        label = "Subject Brightness",
                        value = bgCfg.subjectBrightness,
                        valueRange = -0.6f..0.6f,
                        onValueChange = { v -> viewModel.updateBackgroundConfig { it.copy(subjectBrightness = v) } },
                        onReset = { viewModel.updateBackgroundConfig { it.copy(subjectBrightness = 0f) } }
                    )
                    StudioSlider(
                        label = "Ambient Lighting Match",
                        value = bgCfg.lightingMatch,
                        valueRange = 0f..1f,
                        onValueChange = { v -> viewModel.updateBackgroundConfig { it.copy(lightingMatch = v) } },
                        onReset = { viewModel.updateBackgroundConfig { it.copy(lightingMatch = 0.6f) } }
                    )
                    StudioSlider(
                        label = "Shadow Intensity",
                        value = bgCfg.shadowIntensity,
                        valueRange = 0f..1f,
                        onValueChange = { v -> viewModel.updateBackgroundConfig { it.copy(shadowIntensity = v) } },
                        onReset = { viewModel.updateBackgroundConfig { it.copy(shadowIntensity = 0.45f) } }
                    )
                    StudioSlider(
                        label = "Edge Refinement (Halo Guard)",
                        value = bgCfg.edgeRefinement,
                        valueRange = 0f..1f,
                        onValueChange = { v -> viewModel.updateBackgroundConfig { it.copy(edgeRefinement = v) } },
                        onReset = { viewModel.updateBackgroundConfig { it.copy(edgeRefinement = 0.65f) } }
                    )
                    StudioSlider(
                        label = "Color Temperature Match",
                        value = bgCfg.colorTemperature,
                        valueRange = -0.8f..0.8f,
                        onValueChange = { v -> viewModel.updateBackgroundConfig { it.copy(colorTemperature = v) } },
                        onReset = { viewModel.updateBackgroundConfig { it.copy(colorTemperature = 0f) } }
                    )
                    StudioSlider(
                        label = "Skin Tone Preservation",
                        value = bgCfg.skinTonePreservation,
                        valueRange = 0f..1f,
                        onValueChange = { v -> viewModel.updateBackgroundConfig { it.copy(skinTonePreservation = v) } },
                        onReset = { viewModel.updateBackgroundConfig { it.copy(skinTonePreservation = 0.85f) } }
                    )
                    StudioSlider(
                        label = "Temporal Frame Consistency",
                        value = bgCfg.frameConsistency,
                        valueRange = 0f..0.85f,
                        onValueChange = { v -> viewModel.updateBackgroundConfig { it.copy(frameConsistency = v) } },
                        onReset = { viewModel.updateBackgroundConfig { it.copy(frameConsistency = 0.72f) } }
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Depth-Aware Optical Bokeh", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(end = 8.dp))
                        Switch(
                            checked = bgCfg.depthAwareBlur,
                            onCheckedChange = { checked -> viewModel.updateBackgroundConfig { it.copy(depthAwareBlur = checked) } }
                        )
                    }
                }
            }
        }
    }
}

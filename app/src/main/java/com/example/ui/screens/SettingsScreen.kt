package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.StudioViewModel
import com.example.ui.components.StudioTopBar
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioCyan
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioSurface

@Composable
fun SettingsScreen(
    viewModel: StudioViewModel,
    onBack: () -> Unit
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    Scaffold(
        containerColor = StudioObsidian,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = { StudioTopBar(title = "Studio Settings", subtitle = "Performance & API Providers", onBack = onBack) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("Mobile Performance Optimization", style = MaterialTheme.typography.titleLarge, color = StudioCyan)

            SettingSwitchRow(
                title = "Proxy Video Editing (540p)",
                subtitle = "Scrubs lightweight proxy clips while preserving original high-res source for export.",
                checked = settings.proxyEditingEnabled,
                onCheckedChange = { c -> viewModel.updateSettings { it.copy(proxyEditingEnabled = c) } }
            )
            SettingSwitchRow(
                title = "Hardware MediaCodec Acceleration",
                subtitle = "Uses device GPU & hardware H.264/H.265 codecs where supported.",
                checked = settings.hardwareAccelerationEnabled,
                onCheckedChange = { c -> viewModel.updateSettings { it.copy(hardwareAccelerationEnabled = c) } }
            )
            SettingSwitchRow(
                title = "Adaptive Preview Resolution",
                subtitle = "Scales frame analysis resolution dynamically to stay responsive on mid-range phones.",
                checked = settings.adaptivePreviewResolution,
                onCheckedChange = { c -> viewModel.updateSettings { it.copy(adaptivePreviewResolution = c) } }
            )
            SettingSwitchRow(
                title = "Battery & Thermal Guard",
                subtitle = "Paces frame batching to prevent overheating during long segmentation exports.",
                checked = settings.batteryThermalGuardEnabled,
                onCheckedChange = { c -> viewModel.updateSettings { it.copy(batteryThermalGuardEnabled = c) } }
            )
            SettingSwitchRow(
                title = "Low-Memory Fallback Mode",
                subtitle = "Uses smaller frame batch caches on memory-constrained devices.",
                checked = settings.lowMemoryFallbackEnabled,
                onCheckedChange = { c -> viewModel.updateSettings { it.copy(lowMemoryFallbackEnabled = c) } }
            )

            Text("AI Processing Quality", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Fast", "Balanced", "High").forEach { q ->
                    FilterChip(
                        selected = settings.aiProcessingQuality == q,
                        onClick = { viewModel.updateSettings { it.copy(aiProcessingQuality = q) } },
                        label = { Text(q) }
                    )
                }
            }

            Text("Cloud AI & Stock API Configuration", style = MaterialTheme.typography.titleLarge, color = StudioAmber)
            Surface(
                color = StudioSurface,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, StudioBorder)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Cloud AI Engine: Firebase AI Logic (Gemini 4 Hydrogen + Nano Banana 2.1) secured via App Check.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = StudioCyan
                    )
                    OutlinedTextField(
                        value = settings.pexelsApiKey,
                        onValueChange = { k -> viewModel.updateSettings { it.copy(pexelsApiKey = k) } },
                        label = { Text("Pexels API Key (Optional for Stock Video)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = settings.pixabayApiKey,
                        onValueChange = { k -> viewModel.updateSettings { it.copy(pixabayApiKey = k) } },
                        label = { Text("Pixabay API Key (Optional for Stock Video)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = settings.unsplashAccessKey,
                        onValueChange = { k -> viewModel.updateSettings { it.copy(unsplashAccessKey = k) } },
                        label = { Text("Unsplash Access Key (Optional for Photos)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = settings.customCloudEndpoint,
                        onValueChange = { u -> viewModel.updateSettings { it.copy(customCloudEndpoint = u) } },
                        label = { Text("Custom Cloud Worker Endpoint (Optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Surface(
        color = StudioSurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, StudioBorder)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }
}

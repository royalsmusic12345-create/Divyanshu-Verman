package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.StudioViewModel
import com.example.ui.components.StudioSlider
import com.example.ui.components.StudioTopBar
import com.example.ui.components.StudioVideoPreview
import com.example.ui.components.WorkflowStepperStrip
import com.example.ui.navigation.StudioRoute
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioObsidian

@Composable
fun AudioStudioScreen(
    viewModel: StudioViewModel,
    onBack: () -> Unit,
    onNavigate: (StudioRoute) -> Unit
) {
    val project by viewModel.activeProject.collectAsStateWithLifecycle()
    val playheadMs by viewModel.playheadMs.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    val active = project ?: return
    val audio = active.audioConfig

    val musicPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importBackgroundMusic(uri)
    }

    Scaffold(
        containerColor = StudioObsidian,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            StudioTopBar(
                title = "Audio Enhancement Studio",
                subtitle = "Real-Time DSP • Natural Voice Preserved",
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
            WorkflowStepperStrip(currentRoute = StudioRoute.AudioStudio, onNavigate = onNavigate)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StudioVideoPreview(
                    project = active,
                    audioProcessor = viewModel.liveAudioProcessor,
                    playheadMs = playheadMs,
                    onPlayheadChange = viewModel::updatePlayhead,
                    useProxyIfAvailable = settings.proxyEditingEnabled
                )

                StudioSlider("Noise Reduction (Soft Gate)", audio.noiseReduction, 0f..1f,
                    { v -> viewModel.updateAudioConfig { it.copy(noiseReduction = v) } },
                    { viewModel.updateAudioConfig { it.copy(noiseReduction = 0.35f) } })

                Text("AC Hum Notch Removal", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0 to "Off", 50 to "50 Hz", 60 to "60 Hz").forEach { (hz, label) ->
                        FilterChip(
                            selected = audio.humRemovalHz == hz,
                            onClick = { viewModel.updateAudioConfig { it.copy(humRemovalHz = hz) } },
                            label = { Text(label) }
                        )
                    }
                }

                StudioSlider("Voice Clarity", audio.voiceClarity, 0f..1f,
                    { v -> viewModel.updateAudioConfig { it.copy(voiceClarity = v) } },
                    { viewModel.updateAudioConfig { it.copy(voiceClarity = 0.3f) } })
                StudioSlider("EQ Low (140 Hz)", audio.eqLowDb, -10f..10f,
                    { v -> viewModel.updateAudioConfig { it.copy(eqLowDb = v) } },
                    { viewModel.updateAudioConfig { it.copy(eqLowDb = 0f) } },
                    valueFormatter = { "${it.toInt()} dB" })
                StudioSlider("EQ Mid (Presence)", audio.eqMidDb, -10f..10f,
                    { v -> viewModel.updateAudioConfig { it.copy(eqMidDb = v) } },
                    { viewModel.updateAudioConfig { it.copy(eqMidDb = 1.5f) } },
                    valueFormatter = { "${it.toInt()} dB" })
                StudioSlider("EQ High (Air)", audio.eqHighDb, -10f..10f,
                    { v -> viewModel.updateAudioConfig { it.copy(eqHighDb = v) } },
                    { viewModel.updateAudioConfig { it.copy(eqHighDb = 2.0f) } },
                    valueFormatter = { "${it.toInt()} dB" })
                StudioSlider("Dynamic Compressor", audio.compressorAmount, 0f..1f,
                    { v -> viewModel.updateAudioConfig { it.copy(compressorAmount = v) } },
                    { viewModel.updateAudioConfig { it.copy(compressorAmount = 0.35f) } })
                StudioSlider("De-Esser", audio.deEsserAmount, 0f..1f,
                    { v -> viewModel.updateAudioConfig { it.copy(deEsserAmount = v) } },
                    { viewModel.updateAudioConfig { it.copy(deEsserAmount = 0.25f) } })
                StudioSlider("Brickwall Limiter Ceiling", audio.limiterCeilingDb, -6f..-0.2f,
                    { v -> viewModel.updateAudioConfig { it.copy(limiterCeilingDb = v) } },
                    { viewModel.updateAudioConfig { it.copy(limiterCeilingDb = -1.0f) } },
                    valueFormatter = { "${String.format(java.util.Locale.US, "%.1f", it)} dBFS" })

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Loudness Normalization", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(end = 8.dp))
                    Switch(
                        checked = audio.normalizeEnabled,
                        onCheckedChange = { c -> viewModel.updateAudioConfig { it.copy(normalizeEnabled = c) } }
                    )
                }

                StudioSlider("Master Voice Gain", audio.voiceVolume, 0f..1.8f,
                    { v -> viewModel.updateAudioConfig { it.copy(voiceVolume = v) } },
                    { viewModel.updateAudioConfig { it.copy(voiceVolume = 1.0f) } })

                OutlinedButton(
                    onClick = { musicPicker.launch(arrayOf("audio/*")) },
                    border = BorderStroke(1.dp, StudioAmber),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.MusicNote, contentDescription = null, tint = StudioAmber, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(audio.musicTitle ?: "Add Background Music Track", color = StudioAmber)
                }

                if (audio.musicUri != null) {
                    StudioSlider("Background Music Volume", audio.musicVolume, 0f..1.0f,
                        { v -> viewModel.updateAudioConfig { it.copy(musicVolume = v) } },
                        { viewModel.updateAudioConfig { it.copy(musicVolume = 0.22f) } })
                }
            }
        }
    }
}

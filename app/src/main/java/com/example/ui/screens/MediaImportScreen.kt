package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.model.AspectRatioOption
import com.example.ui.AsyncActionState
import com.example.ui.StudioViewModel
import com.example.ui.components.StudioTopBar
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioCrimson
import com.example.ui.theme.StudioCyan
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioSurface

@Composable
fun MediaImportScreen(
    viewModel: StudioViewModel,
    onBack: () -> Unit,
    onProjectOpened: () -> Unit
) {
    val importState by viewModel.importState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    var projectName by remember { mutableStateOf("") }
    var selectedAspect by remember { mutableStateOf(AspectRatioOption.PORTRAIT_9_16) }

    val galleryPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.importNewVideo(uri, projectName.ifBlank { null }) {
                viewModel.updateAspectRatio(selectedAspect)
                onProjectOpened()
            }
        }
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importNewVideo(uri, projectName.ifBlank { null }) {
                viewModel.updateAspectRatio(selectedAspect)
                onProjectOpened()
            }
        }
    }

    Scaffold(
        containerColor = StudioObsidian,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            StudioTopBar(
                title = "Import Video",
                subtitle = "Step 1 • Scoped Storage Safe",
                onBack = onBack
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            OutlinedTextField(
                value = projectName,
                onValueChange = { projectName = it },
                label = { Text("Project Name (Optional)") },
                placeholder = { Text("Auto-detected from filename if blank") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("import_project_name_input")
            )

            Text("Target Aspect Ratio", style = MaterialTheme.typography.titleMedium)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AspectRatioOption.entries.forEach { ratio ->
                    FilterChip(
                        selected = selectedAspect == ratio,
                        onClick = { selectedAspect = ratio },
                        label = { Text(ratio.label) }
                    )
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = StudioSurface),
                border = BorderStroke(1.dp, StudioBorder)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("540p Proxy Editing", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Generates a lightweight proxy for smooth timeline scrubbing while preserving the original file for full-resolution export.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.proxyEditingEnabled,
                        onCheckedChange = { enabled ->
                            viewModel.updateSettings { it.copy(proxyEditingEnabled = enabled) }
                        }
                    )
                }
            }

            Button(
                onClick = {
                    galleryPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                },
                colors = ButtonDefaults.buttonColors(containerColor = StudioCyan, contentColor = StudioObsidian),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().height(54.dp).testTag("pick_gallery_video_button")
            ) {
                Icon(Icons.Default.VideoLibrary, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Import from Android Gallery (MP4 / MOV)")
            }

            OutlinedButton(
                onClick = {
                    filePicker.launch(arrayOf("video/mp4", "video/quicktime", "video/*"))
                },
                border = BorderStroke(1.dp, StudioCyan),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().height(54.dp).testTag("pick_file_manager_video_button")
            ) {
                Icon(Icons.Default.FolderOpen, contentDescription = null, tint = StudioCyan)
                Spacer(Modifier.width(8.dp))
                Text("Browse Device File Manager", color = StudioCyan)
            }

            when (val st = importState) {
                is AsyncActionState.Loading -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), color = StudioCyan)
                        Text(st.label, color = StudioCyan)
                    }
                }
                is AsyncActionState.Error -> {
                    Text(st.message, color = StudioCrimson, style = MaterialTheme.typography.bodyMedium)
                }
                else -> Unit
            }
        }
    }
}

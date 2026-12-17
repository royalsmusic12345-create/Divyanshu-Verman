package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MovieFilter
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PersonOutline
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.VoiceOverOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.R
import com.example.core.model.StudioProject
import com.example.ui.AsyncActionState
import com.example.ui.StudioViewModel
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
import java.io.File

private data class StudioToolTile(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val accent: Color,
    val route: StudioRoute,
    val requiresProject: Boolean = true
)

@Composable
fun HomeScreen(
    viewModel: StudioViewModel,
    onNavigate: (StudioRoute) -> Unit
) {
    val projects by viewModel.projects.collectAsStateWithLifecycle()
    val activeProject by viewModel.activeProject.collectAsStateWithLifecycle()
    val importState by viewModel.importState.collectAsStateWithLifecycle()

    var renameTarget by remember { mutableStateOf<StudioProject?>(null) }
    var renameText by remember { mutableStateOf("") }
    var showSelectProjectNotice by remember { mutableStateOf(false) }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.importNewVideo(uri) {
                onNavigate(StudioRoute.MainEditor)
            }
        }
    }

    val toolTiles = remember {
        listOf(
            StudioToolTile("AI Background", "Relight & segment subject", Icons.Default.PersonOutline, StudioCyan, StudioRoute.BackgroundStudio),
            StudioToolTile("Auto Captions", "Hindi, English & Hinglish", Icons.Default.ClosedCaption, StudioAmber, StudioRoute.Captions),
            StudioToolTile("Silence Remover", "VAD & speech mistakes", Icons.Default.VoiceOverOff, StudioViolet, StudioRoute.SilenceRemover),
            StudioToolTile("AI B-Roll", "Context-aware cutaways", Icons.Default.MovieFilter, StudioCyan, StudioRoute.BRoll),
            StudioToolTile("Color Grading", "17 controls & .cube LUTs", Icons.Default.Palette, StudioAmber, StudioRoute.ColorGrading),
            StudioToolTile("Audio Studio", "EQ, de-ess & clean voice", Icons.Default.GraphicEq, StudioViolet, StudioRoute.AudioStudio),
            StudioToolTile("Export Manager", "Rendered MP4 history", Icons.Default.UploadFile, StudioCyan, StudioRoute.ExportManager, requiresProject = false),
            StudioToolTile("Settings", "Proxy, AI & stock keys", Icons.Default.Settings, StudioAmber, StudioRoute.Settings, requiresProject = false)
        )
    }

    Scaffold(
        containerColor = StudioObsidian,
        contentWindowInsets = WindowInsets.safeDrawing
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .testTag("home_lazy_column"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // Studio Header & Hero Launch Card
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "AI CREATOR STUDIO",
                            style = MaterialTheme.typography.labelMedium,
                            color = StudioCyan
                        )
                        Text(
                            text = "Production Suite",
                            style = MaterialTheme.typography.displaySmall,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    IconButton(
                        onClick = { onNavigate(StudioRoute.Settings) },
                        modifier = Modifier
                            .background(StudioSurfaceElevated, RoundedCornerShape(12.dp))
                            .border(1.dp, StudioBorder, RoundedCornerShape(12.dp))
                            .testTag("home_settings_button")
                    ) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings", tint = MaterialTheme.colorScheme.onSurface)
                    }
                }
            }

            // Hero Creator Banner
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF132238), Color(0xFF101521), Color(0xFF211811))
                            )
                        )
                        .border(1.dp, StudioBorder, RoundedCornerShape(20.dp))
                        .padding(18.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Image(
                                painter = painterResource(id = R.drawable.ic_studio_logo_raw),
                                contentDescription = "AI Creator Studio",
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(12.dp)),
                                contentScale = ContentScale.Crop
                            )
                            Column {
                                Text(
                                    text = "Studio-Grade Video Pipeline",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = Color.White
                                )
                                Text(
                                    text = "Real Media3 rendering • ML Kit segmentation • Gemini AI",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = { onNavigate(StudioRoute.MediaImport) },
                                colors = ButtonDefaults.buttonColors(containerColor = StudioCyan, contentColor = StudioObsidian),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f).testTag("new_project_button")
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("New Project", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = {
                                    videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                                },
                                border = androidx.compose.foundation.BorderStroke(1.dp, StudioCyan.copy(alpha = 0.6f)),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f).testTag("quick_import_button")
                            ) {
                                Icon(Icons.Default.FileOpen, contentDescription = null, tint = StudioCyan, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Import Video", color = StudioCyan, maxLines = 1)
                            }
                        }

                        if (importState is AsyncActionState.Loading) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), color = StudioCyan, strokeWidth = 2.dp)
                                Text(
                                    text = (importState as AsyncActionState.Loading).label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = StudioCyan
                                )
                            }
                        } else if (importState is AsyncActionState.Error) {
                            Text(
                                text = (importState as AsyncActionState.Error).message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = StudioCrimson
                            )
                        }
                    }
                }
            }

            // Recent Projects Section
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Recent Projects (${projects.size})", style = MaterialTheme.typography.titleLarge)
                    if (activeProject != null) {
                        TextButton(onClick = { onNavigate(StudioRoute.MainEditor) }) {
                            Text("Resume Active", color = StudioCyan)
                        }
                    }
                }
            }

            if (projects.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = StudioSurface),
                        border = androidx.compose.foundation.BorderStroke(1.dp, StudioBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp).fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Default.VideoLibrary,
                                contentDescription = null,
                                tint = StudioCyan,
                                modifier = Modifier.size(36.dp)
                            )
                            Text("No Studio Projects Yet", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Import a clip from Gallery or Files to start editing, relighting, grading, and exporting MP4s.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(projects, key = { it.id }) { proj ->
                            ProjectCard(
                                project = proj,
                                isActive = activeProject?.id == proj.id,
                                onOpen = {
                                    viewModel.openProject(proj.id)
                                    onNavigate(StudioRoute.MainEditor)
                                },
                                onRename = {
                                    renameTarget = proj
                                    renameText = proj.name
                                },
                                onDuplicate = { viewModel.duplicateProject(proj.id) },
                                onDelete = { viewModel.deleteProject(proj.id) }
                            )
                        }
                    }
                }
            }

            // Studio Modules Grid
            item {
                Text("Studio Modules", style = MaterialTheme.typography.titleLarge)
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    toolTiles.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            pair.forEach { tile ->
                                Surface(
                                    color = StudioSurface,
                                    shape = RoundedCornerShape(14.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, StudioBorder),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable {
                                            if (tile.requiresProject && activeProject == null) {
                                                val first = projects.firstOrNull()
                                                if (first != null) {
                                                    viewModel.openProject(first.id)
                                                    onNavigate(tile.route)
                                                } else {
                                                    showSelectProjectNotice = true
                                                }
                                            } else {
                                                onNavigate(tile.route)
                                            }
                                        }
                                        .testTag("tile_${tile.title.lowercase().replace(" ", "_")}")
                                ) {
                                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Box(
                                            modifier = Modifier
                                                .size(36.dp)
                                                .background(tile.accent.copy(alpha = 0.15f), RoundedCornerShape(10.dp)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(tile.icon, contentDescription = null, tint = tile.accent, modifier = Modifier.size(20.dp))
                                        }
                                        Text(tile.title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                                        Text(
                                            tile.subtitle,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (renameTarget != null) {
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename Project") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("Project Name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    renameTarget?.let { viewModel.renameProject(it.id, renameText) }
                    renameTarget = null
                }) { Text("Save", color = StudioCyan) }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            }
        )
    }

    if (showSelectProjectNotice) {
        AlertDialog(
            onDismissRequest = { showSelectProjectNotice = false },
            icon = { Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = StudioCyan) },
            title = { Text("Import a Video First") },
            text = { Text("Create or import a video project before launching an editing studio module.") },
            confirmButton = {
                TextButton(onClick = {
                    showSelectProjectNotice = false
                    onNavigate(StudioRoute.MediaImport)
                }) { Text("Import Video", color = StudioCyan) }
            },
            dismissButton = {
                TextButton(onClick = { showSelectProjectNotice = false }) { Text("Close") }
            }
        )
    }
}

@Composable
private fun ProjectCard(
    project: StudioProject,
    isActive: Boolean,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        color = StudioSurfaceElevated,
        shape = RoundedCornerShape(16.dp),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (isActive) StudioCyan else StudioBorder
        ),
        modifier = Modifier
            .width(220.dp)
            .clickable(onClick = onOpen)
            .testTag("project_card_${project.id}")
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(112.dp)
                    .background(Color.Black)
            ) {
                val thumbFile = project.thumbnailPath?.let { File(it) }
                if (thumbFile != null && thumbFile.exists()) {
                    AsyncImage(
                        model = thumbFile,
                        contentDescription = project.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        Icons.Default.VideoLibrary,
                        contentDescription = null,
                        tint = StudioCyan.copy(alpha = 0.6f),
                        modifier = Modifier.align(Alignment.Center).size(32.dp)
                    )
                }
                Surface(
                    color = StudioObsidian.copy(alpha = 0.8f),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
                ) {
                    Text(
                        text = "${formatTimecode(project.durationMs)} • ${project.aspectRatio.label}",
                        style = MaterialTheme.typography.labelSmall,
                        color = StudioCyan,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
            Column(modifier = Modifier.padding(10.dp)) {
                Text(
                    text = project.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${project.width}x${project.height} • ${project.sourceFps}fps",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    IconButton(onClick = onRename) {
                        Icon(Icons.Default.Edit, contentDescription = "Rename", modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = onDuplicate) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "Duplicate", modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = StudioCrimson, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

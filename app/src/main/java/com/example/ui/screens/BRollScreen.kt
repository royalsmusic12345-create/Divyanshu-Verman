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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.core.model.BRollItem
import com.example.core.model.BRollStatus
import com.example.ui.AsyncActionState
import com.example.ui.StudioViewModel
import com.example.ui.components.StudioSlider
import com.example.ui.components.StudioTopBar
import com.example.ui.components.WorkflowStepperStrip
import com.example.ui.components.formatTimecode
import com.example.ui.navigation.StudioRoute
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioCrimson
import com.example.ui.theme.StudioCyan
import com.example.ui.theme.StudioEmerald
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioSurface

@Composable
fun BRollScreen(
    viewModel: StudioViewModel,
    onBack: () -> Unit,
    onNavigate: (StudioRoute) -> Unit
) {
    val project by viewModel.activeProject.collectAsStateWithLifecycle()
    val bRollState by viewModel.bRollState.collectAsStateWithLifecycle()
    val candidates by viewModel.stockCandidates.collectAsStateWithLifecycle()
    val playheadMs by viewModel.playheadMs.collectAsStateWithLifecycle()

    val active = project ?: return
    var activeBRollIdForSearch by remember { mutableStateOf<String?>(null) }
    var customQuery by remember { mutableStateOf("") }
    var mediaTypeFilter by remember { mutableStateOf("All") } // All, Video, Photo

    var showAddSlotDialog by remember { mutableStateOf(false) }
    var newSlotKeyword by remember { mutableStateOf("") }
    var newSlotQuery by remember { mutableStateOf("") }

    var editingQuerySlot by remember { mutableStateOf<BRollItem?>(null) }
    var editQueryText by remember { mutableStateOf("") }

    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        val id = activeBRollIdForSearch
        if (uri != null && id != null) {
            viewModel.assignLocalMediaToBRoll(id, uri)
        }
    }

    val filteredCandidates = remember(candidates, mediaTypeFilter) {
        when (mediaTypeFilter) {
            "Video" -> candidates.filter { it.isVideo }
            "Photo" -> candidates.filter { !it.isVideo }
            else -> candidates
        }
    }

    Scaffold(
        containerColor = StudioObsidian,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            StudioTopBar(
                title = "AI B-Roll & Stock Studio",
                subtitle = "Context-Aware Matching • Pexels/Pixabay/Unsplash/Commons",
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
            WorkflowStepperStrip(currentRoute = StudioRoute.BRoll, onNavigate = onNavigate)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = viewModel::analyzeAndSuggestBRoll,
                    enabled = bRollState !is AsyncActionState.Loading,
                    colors = ButtonDefaults.buttonColors(containerColor = StudioCyan, contentColor = StudioObsidian),
                    modifier = Modifier.fillMaxWidth().testTag("analyze_broll_button")
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Analyze Speech & Plan Contextual B-Roll")
                }

                // Custom Search & Manual Cutaway Slot Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = customQuery,
                        onValueChange = { customQuery = it },
                        label = { Text("Search Stock Video / Photo") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("custom_broll_query_input")
                    )
                    Button(
                        onClick = {
                            if (activeBRollIdForSearch == null) {
                                activeBRollIdForSearch = active.bRollItems.firstOrNull()?.id
                            }
                            if (customQuery.isNotBlank()) {
                                viewModel.searchStockForQuery(customQuery)
                            }
                        },
                        enabled = customQuery.isNotBlank() && bRollState !is AsyncActionState.Loading,
                        colors = ButtonDefaults.buttonColors(containerColor = StudioCyan, contentColor = StudioObsidian),
                        modifier = Modifier.testTag("custom_broll_search_button")
                    ) {
                        Icon(Icons.Default.Search, contentDescription = "Search stock", modifier = Modifier.size(18.dp))
                    }
                }

                OutlinedButton(
                    onClick = {
                        newSlotKeyword = ""
                        newSlotQuery = ""
                        showAddSlotDialog = true
                    },
                    modifier = Modifier.fillMaxWidth().testTag("add_manual_broll_button")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add Manual Cutaway at ${formatTimecode(playheadMs)}")
                }

                when (val st = bRollState) {
                    is AsyncActionState.Loading -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = StudioCyan, strokeWidth = 2.dp)
                        Text(st.label, color = StudioCyan)
                    }
                    is AsyncActionState.Success -> Text(st.message, color = StudioCyan, style = MaterialTheme.typography.bodyMedium)
                    is AsyncActionState.Error -> Text(st.message, color = StudioCrimson, style = MaterialTheme.typography.bodyMedium)
                    else -> Unit
                }

                if (candidates.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Licensed Stock Candidates (${filteredCandidates.size})", style = MaterialTheme.typography.titleMedium, color = StudioAmber)
                        TextButton(onClick = viewModel::clearBRollSearchResults) {
                            Text("Clear", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("All", "Video", "Photo").forEach { kind ->
                            FilterChip(
                                selected = mediaTypeFilter == kind,
                                onClick = { mediaTypeFilter = kind },
                                label = { Text(kind) }
                            )
                        }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(filteredCandidates, key = { it.id }) { cand ->
                            Surface(
                                color = StudioSurface,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, StudioAmber),
                                modifier = Modifier.width(205.dp)
                            ) {
                                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    AsyncImage(
                                        model = cand.thumbnailUrl,
                                        contentDescription = cand.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxWidth().height(98.dp).clip(RoundedCornerShape(8.dp))
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(cand.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, modifier = Modifier.weight(1f))
                                        if (cand.isVideo) {
                                            Icon(Icons.Default.Videocam, contentDescription = "Video", tint = StudioCyan, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                    Text(
                                        "${cand.provider} • ${if (cand.isVideo) "Video" else "Photo"} • ${cand.licenseText}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2
                                    )
                                    val targetId = activeBRollIdForSearch
                                    Button(
                                        onClick = {
                                            if (targetId != null) {
                                                viewModel.assignStockToBRoll(targetId, cand)
                                            } else {
                                                viewModel.addStockAsNewBRoll(playheadMs, cand)
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = StudioCyan, contentColor = StudioObsidian),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(if (targetId != null) "Download & Use" else "Add @ ${formatTimecode(playheadMs)}")
                                    }
                                }
                            }
                        }
                    }
                }

                Text("Timeline Cutaway Slots (${active.bRollItems.size})", style = MaterialTheme.typography.titleMedium)

                if (active.bRollItems.isEmpty()) {
                    Surface(
                        color = StudioSurface,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, StudioBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Generate captions first, then tap Analyze Speech to get contextually matched B-roll timestamps and search queries, or add a manual cutaway slot.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }

                val maxStartMs = active.durationMs.coerceAtLeast(3000L).toFloat()
                active.bRollItems.forEach { item ->
                    val statusColor = when (item.status) {
                        BRollStatus.APPROVED -> StudioEmerald
                        BRollStatus.REJECTED -> StudioCrimson
                        BRollStatus.SUGGESTED -> StudioAmber
                    }
                    val isCached = !item.localPath.isNullOrBlank()
                    Surface(
                        color = StudioSurface,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.65f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${formatTimecode(item.startMs)} • ${item.keyword}",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = StudioCyan,
                                    modifier = Modifier.weight(1f)
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(item.status.name, style = MaterialTheme.typography.labelSmall, color = statusColor)
                                    IconButton(onClick = { viewModel.deleteBRollSlot(item.id) }) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "Delete slot", tint = StudioCrimson, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    "Query: \"${item.searchQuery}\"",
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = {
                                    editingQuerySlot = item
                                    editQueryText = item.searchQuery
                                }) {
                                    Icon(Icons.Default.Edit, contentDescription = "Edit search query", modifier = Modifier.size(18.dp))
                                }
                            }
                            Text(item.rationale, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                text = "Source: ${item.sourceProvider} • ${if (item.isVideo) "Video" else "Photo"} • " +
                                    "${if (isCached) "Cached locally ✓" else item.licenseText}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isCached) StudioEmerald else StudioAmber
                            )

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        activeBRollIdForSearch = item.id
                                        customQuery = item.searchQuery
                                        viewModel.searchStockForQuery(item.searchQuery)
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Search Stock")
                                }
                                OutlinedButton(
                                    onClick = {
                                        activeBRollIdForSearch = item.id
                                        mediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Upload")
                                }
                            }

                            StudioSlider(
                                label = "Cutaway Start",
                                value = item.startMs.toFloat().coerceIn(0f, maxStartMs),
                                valueRange = 0f..maxStartMs,
                                onValueChange = { s -> viewModel.updateBRollItem(item.id) { it.copy(startMs = s.toLong()) } },
                                valueFormatter = { formatTimecode(it.toLong()) }
                            )
                            StudioSlider(
                                label = "Cutaway Duration",
                                value = item.durationMs.toFloat(),
                                valueRange = 1200f..5500f,
                                onValueChange = { d -> viewModel.updateBRollItem(item.id) { it.copy(durationMs = d.toLong()) } },
                                valueFormatter = { "${String.format(java.util.Locale.US, "%.1f", it / 1000f)}s" }
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Ken Burns Motion", style = MaterialTheme.typography.bodyMedium)
                                Switch(
                                    checked = item.kenBurnsEnabled,
                                    onCheckedChange = { c -> viewModel.updateBRollItem(item.id) { it.copy(kenBurnsEnabled = c) } }
                                )
                            }
                            if (item.kenBurnsEnabled) {
                                StudioSlider(
                                    label = "Motion Zoom Scale",
                                    value = item.zoomScale,
                                    valueRange = 1.0f..1.35f,
                                    onValueChange = { z -> viewModel.updateBRollItem(item.id) { it.copy(zoomScale = z) } },
                                    valueFormatter = { "${String.format(java.util.Locale.US, "%.2f", it)}x" }
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { viewModel.updateBRollStatus(item.id, BRollStatus.APPROVED) },
                                    colors = ButtonDefaults.buttonColors(containerColor = StudioEmerald, contentColor = StudioObsidian),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Approve")
                                }
                                OutlinedButton(
                                    onClick = { viewModel.updateBRollStatus(item.id, BRollStatus.REJECTED) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = null, tint = StudioCrimson, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Reject", color = StudioCrimson)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddSlotDialog) {
        AlertDialog(
            onDismissRequest = { showAddSlotDialog = false },
            title = { Text("Add Manual B-Roll Slot") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = newSlotKeyword,
                        onValueChange = { newSlotKeyword = it },
                        label = { Text("Visual Label (e.g. Creator Desk)") }
                    )
                    OutlinedTextField(
                        value = newSlotQuery,
                        onValueChange = { newSlotQuery = it },
                        label = { Text("English Stock Search Query") }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.addManualBRollSlot(playheadMs, newSlotKeyword, newSlotQuery)
                    showAddSlotDialog = false
                }) { Text("Add", color = StudioCyan) }
            },
            dismissButton = { TextButton(onClick = { showAddSlotDialog = false }) { Text("Cancel") } }
        )
    }

    if (editingQuerySlot != null) {
        AlertDialog(
            onDismissRequest = { editingQuerySlot = null },
            title = { Text("Edit Stock Search Query") },
            text = {
                OutlinedTextField(
                    value = editQueryText,
                    onValueChange = { editQueryText = it },
                    label = { Text("Search Query") }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val slot = editingQuerySlot!!
                    val clean = editQueryText.trim()
                    if (clean.isNotEmpty()) {
                        viewModel.updateBRollItem(slot.id) { it.copy(searchQuery = clean) }
                        activeBRollIdForSearch = slot.id
                        customQuery = clean
                        viewModel.searchStockForQuery(clean)
                    }
                    editingQuerySlot = null
                }) { Text("Save & Search", color = StudioCyan) }
            },
            dismissButton = { TextButton(onClick = { editingQuerySlot = null }) { Text("Cancel") } }
        )
    }
}


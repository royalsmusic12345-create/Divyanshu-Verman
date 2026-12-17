package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.WarningAmber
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
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.media.VideoExportEngine
import com.example.core.model.CaptionAnimationStyle
import com.example.core.model.CaptionSegment
import com.example.core.model.CaptionWord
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

@Composable
fun CaptionsScreen(
    viewModel: StudioViewModel,
    onBack: () -> Unit,
    onNavigate: (StudioRoute) -> Unit
) {
    val context = LocalContext.current
    val project by viewModel.activeProject.collectAsStateWithLifecycle()
    val captionState by viewModel.captionGenState.collectAsStateWithLifecycle()
    val playheadMs by viewModel.playheadMs.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    val active = project ?: return
    val style = active.captionStyle

    var selectedLang by remember { mutableStateOf("Auto") }
    var editingSegment by remember { mutableStateOf<CaptionSegment?>(null) }
    var editSegText by remember { mutableStateOf("") }
    var editSegStart by remember { mutableStateOf("") }
    var editSegEnd by remember { mutableStateOf("") }

    var editingWordPair by remember { mutableStateOf<Pair<CaptionSegment, CaptionWord>?>(null) }
    var editWordText by remember { mutableStateOf("") }
    var editWordStart by remember { mutableStateOf("") }
    var editWordEnd by remember { mutableStateOf("") }
    var showAddLineDialog by remember { mutableStateOf(false) }
    var newLineText by remember { mutableStateOf("") }
    var newLineLang by remember { mutableStateOf("hi-Latn") }
    var newLineStart by remember { mutableStateOf("0") }
    var newLineEnd by remember { mutableStateOf("2500") }
    var exportNotice by remember { mutableStateOf<String?>(null) }

    Scaffold(
        containerColor = StudioObsidian,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            StudioTopBar(
                title = "Auto Captions Studio",
                subtitle = "Hindi • English • Hinglish • SRT/VTT",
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
            WorkflowStepperStrip(currentRoute = StudioRoute.Captions, onNavigate = onNavigate)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    StudioVideoPreview(
                        project = active,
                        audioProcessor = viewModel.liveAudioProcessor,
                        playheadMs = playheadMs,
                        onPlayheadChange = viewModel::updatePlayhead,
                        showCaptions = true,
                        useProxyIfAvailable = settings.proxyEditingEnabled
                    )
                    if (style.showSafeZoneGuides) {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .padding(horizontal = 24.dp, vertical = 22.dp)
                                .border(1.dp, StudioAmber.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                        )
                    }
                }

                // Language Selection & Gemini Transcription Trigger
                Text("Transcription Language", style = MaterialTheme.typography.titleMedium)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("Auto", "English", "Hindi", "Hinglish").forEach { lang ->
                        FilterChip(
                            selected = selectedLang == lang,
                            onClick = { selectedLang = lang },
                            label = { Text(lang) }
                        )
                    }
                }

                Button(
                    onClick = { viewModel.generateAutoCaptions(selectedLang) },
                    enabled = captionState !is AsyncActionState.Loading,
                    colors = ButtonDefaults.buttonColors(containerColor = StudioCyan, contentColor = StudioObsidian),
                    modifier = Modifier.fillMaxWidth().testTag("generate_captions_button")
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Generate AI Captions ($selectedLang)")
                }

                if (active.captions.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Translate, contentDescription = null, tint = StudioAmber, modifier = Modifier.size(18.dp))
                        Text("Convert Script:", style = MaterialTheme.typography.labelLarge, color = StudioAmber)
                        listOf("Hindi", "Hinglish", "English").forEach { target ->
                            OutlinedButton(
                                onClick = { viewModel.convertCaptionsScript(target) },
                                enabled = captionState !is AsyncActionState.Loading,
                                border = BorderStroke(1.dp, StudioBorder),
                                modifier = Modifier.testTag("convert_script_${target.lowercase()}")
                            ) {
                                Text(target)
                            }
                        }
                    }
                }

                when (val st = captionState) {
                    is AsyncActionState.Loading -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = StudioCyan, strokeWidth = 2.dp)
                        Text(st.label, color = StudioCyan)
                    }
                    is AsyncActionState.Success -> Text(st.message, color = StudioCyan, style = MaterialTheme.typography.bodyMedium)
                    is AsyncActionState.Error -> Text(st.message, color = StudioCrimson, style = MaterialTheme.typography.bodyMedium)
                    else -> Unit
                }

                // SRT & VTT Export
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            viewModel.exportSubtitlesToFile(asVtt = false)
                                .onSuccess { file ->
                                    exportNotice = "Exported SRT: ${file.name}"
                                    VideoExportEngine.shareExportedFile(context, file.absolutePath, "application/x-subrip")
                                }
                                .onFailure { exportNotice = it.localizedMessage }
                        },
                        enabled = active.captions.isNotEmpty(),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Export .SRT")
                    }
                    OutlinedButton(
                        onClick = {
                            viewModel.exportSubtitlesToFile(asVtt = true)
                                .onSuccess { file ->
                                    exportNotice = "Exported VTT: ${file.name}"
                                    VideoExportEngine.shareExportedFile(context, file.absolutePath, "text/vtt")
                                }
                                .onFailure { exportNotice = it.localizedMessage }
                        },
                        enabled = active.captions.isNotEmpty(),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Export .VTT")
                    }
                }
                if (exportNotice != null) {
                    Text(exportNotice!!, color = StudioAmber, style = MaterialTheme.typography.bodyMedium)
                }

                // Caption Design Controls
                Text("Animated Caption Style", style = MaterialTheme.typography.titleMedium)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CaptionAnimationStyle.entries.forEach { anim ->
                        FilterChip(
                            selected = style.style == anim,
                            onClick = { viewModel.updateCaptionStyle { it.copy(style = anim) } },
                            label = { Text(anim.label) }
                        )
                    }
                }

                Text("Typography & Colors", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("SpaceGrotesk", "Inter", "JetBrainsMono").forEach { f ->
                        FilterChip(
                            selected = style.fontFamily == f,
                            onClick = { viewModel.updateCaptionStyle { it.copy(fontFamily = f) } },
                            label = { Text(f) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("#22D3EE" to "Cyan", "#F59E0B" to "Amber", "#10B981" to "Emerald", "#FFFFFF" to "White").forEach { (hex, label) ->
                        FilterChip(
                            selected = style.highlightColorHex == hex,
                            onClick = { viewModel.updateCaptionStyle { it.copy(highlightColorHex = hex) } },
                            label = { Text(label) }
                        )
                    }
                }

                StudioSlider(
                    label = "Font Size",
                    value = style.fontSizeSp,
                    valueRange = 14f..34f,
                    onValueChange = { v -> viewModel.updateCaptionStyle { it.copy(fontSizeSp = v) } },
                    valueFormatter = { "${it.toInt()} sp" }
                )
                StudioSlider(
                    label = "Vertical Position",
                    value = style.positionYFraction,
                    valueRange = 0.2f..0.88f,
                    onValueChange = { v -> viewModel.updateCaptionStyle { it.copy(positionYFraction = v) } }
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Safe-Zone Guides", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(end = 8.dp))
                    Switch(
                        checked = style.showSafeZoneGuides,
                        onCheckedChange = { c -> viewModel.updateCaptionStyle { it.copy(showSafeZoneGuides = c) } }
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Background Box & Stroke", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(end = 8.dp))
                    Switch(
                        checked = style.backgroundBoxEnabled,
                        onCheckedChange = { c -> viewModel.updateCaptionStyle { it.copy(backgroundBoxEnabled = c, strokeEnabled = c) } }
                    )
                }

                // Editable Segments & Word Chips
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Transcript & Word Timing (${active.captions.size})", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(end = 8.dp))
                    OutlinedButton(
                        onClick = {
                            newLineText = ""
                            newLineStart = playheadMs.toString()
                            newLineEnd = (playheadMs + 2500L).toString()
                            showAddLineDialog = true
                        },
                        modifier = Modifier.testTag("add_manual_caption_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add Line")
                    }
                }
                active.captions.forEach { seg ->
                    Surface(
                        color = StudioSurface,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, if (seg.isSuspectedMistake) StudioAmber else StudioBorder),
                        modifier = Modifier.fillMaxWidth().clickable { viewModel.updatePlayhead(seg.startMs) }
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${formatTimecode(seg.startMs)} – ${formatTimecode(seg.endMs)} [${seg.language}]",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = StudioCyan
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(onClick = {
                                        editingSegment = seg
                                        editSegText = seg.text
                                        editSegStart = seg.startMs.toString()
                                        editSegEnd = seg.endMs.toString()
                                    }) {
                                        Icon(Icons.Default.Edit, contentDescription = "Edit caption", modifier = Modifier.size(18.dp))
                                    }
                                    IconButton(onClick = { viewModel.deleteCaptionSegment(seg.id) }) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "Delete caption", tint = StudioCrimson, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                            Text(seg.text, style = MaterialTheme.typography.bodyLarge)
                            if (seg.words.isNotEmpty()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    seg.words.forEach { word ->
                                        Surface(
                                            color = if (word.isKeyword) StudioCyan.copy(alpha = 0.2f) else StudioObsidian,
                                            shape = RoundedCornerShape(6.dp),
                                            border = BorderStroke(1.dp, StudioBorder),
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .clickable {
                                                    editingWordPair = seg to word
                                                    editWordText = word.text
                                                    editWordStart = word.startMs.toString()
                                                    editWordEnd = word.endMs.toString()
                                                }
                                        ) {
                                            Text(
                                                text = word.text,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (word.isKeyword) StudioCyan else Color.White,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                            )
                                        }
                                    }
                                }
                            }
                            if (seg.isSuspectedMistake) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                        Icon(Icons.Default.WarningAmber, contentDescription = null, tint = StudioAmber, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = seg.mistakeNote ?: "Suspected retake — confirm to exclude",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = StudioAmber
                                        )
                                    }
                                    TextButton(onClick = { viewModel.toggleCaptionMistakeRemoval(seg.id) }) {
                                        Text(if (seg.markedForRemoval) "Restore" else "Exclude Take", color = StudioCrimson)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (editingSegment != null) {
        AlertDialog(
            onDismissRequest = { editingSegment = null },
            title = { Text("Edit Caption Segment") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = editSegText, onValueChange = { editSegText = it }, label = { Text("Caption Text") })
                    OutlinedTextField(value = editSegStart, onValueChange = { editSegStart = it }, label = { Text("Start (ms)") })
                    OutlinedTextField(value = editSegEnd, onValueChange = { editSegEnd = it }, label = { Text("End (ms)") })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val seg = editingSegment!!
                    viewModel.updateCaptionSegment(
                        seg.id,
                        editSegText,
                        editSegStart.toLongOrNull() ?: seg.startMs,
                        editSegEnd.toLongOrNull() ?: seg.endMs
                    )
                    editingSegment = null
                }) { Text("Save", color = StudioCyan) }
            },
            dismissButton = { TextButton(onClick = { editingSegment = null }) { Text("Cancel") } }
        )
    }

    if (editingWordPair != null) {
        AlertDialog(
            onDismissRequest = { editingWordPair = null },
            title = { Text("Edit Word & Timing") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = editWordText, onValueChange = { editWordText = it }, label = { Text("Word") })
                    OutlinedTextField(value = editWordStart, onValueChange = { editWordStart = it }, label = { Text("Start (ms)") })
                    OutlinedTextField(value = editWordEnd, onValueChange = { editWordEnd = it }, label = { Text("End (ms)") })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val (seg, w) = editingWordPair!!
                    viewModel.updateCaptionWord(
                        seg.id,
                        w.id,
                        editWordText,
                        editWordStart.toLongOrNull() ?: w.startMs,
                        editWordEnd.toLongOrNull() ?: w.endMs
                    )
                    editingWordPair = null
                }) { Text("Save", color = StudioCyan) }
            },
            dismissButton = { TextButton(onClick = { editingWordPair = null }) { Text("Cancel") } }
        )
    }

    if (showAddLineDialog) {
        AlertDialog(
            onDismissRequest = { showAddLineDialog = false },
            title = { Text("Add Manual Caption Line") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("hi" to "Hindi", "hi-Latn" to "Hinglish", "en" to "English").forEach { (code, label) ->
                            FilterChip(
                                selected = newLineLang == code,
                                onClick = { newLineLang = code },
                                label = { Text(label) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = newLineText,
                        onValueChange = { newLineText = it },
                        label = { Text("Caption Text (Hindi / Hinglish / English)") }
                    )
                    OutlinedTextField(value = newLineStart, onValueChange = { newLineStart = it }, label = { Text("Start (ms)") })
                    OutlinedTextField(value = newLineEnd, onValueChange = { newLineEnd = it }, label = { Text("End (ms)") })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val s = newLineStart.toLongOrNull() ?: 0L
                    val e = newLineEnd.toLongOrNull() ?: (s + 2000L)
                    viewModel.addManualCaptionSegment(s, e, newLineText, newLineLang)
                    showAddLineDialog = false
                }) { Text("Add", color = StudioCyan) }
            },
            dismissButton = { TextButton(onClick = { showAddLineDialog = false }) { Text("Cancel") } }
        )
    }
}

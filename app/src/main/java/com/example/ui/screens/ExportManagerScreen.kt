package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.media.VideoExportEngine
import com.example.ui.StudioViewModel
import com.example.ui.components.StudioTopBar
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioCrimson
import com.example.ui.theme.StudioCyan
import com.example.ui.theme.StudioEmerald
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioSurface
import java.io.File

@Composable
fun ExportManagerScreen(
    viewModel: StudioViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val history by viewModel.exportHistory.collectAsStateWithLifecycle()

    Scaffold(
        containerColor = StudioObsidian,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = { StudioTopBar(title = "Export Manager", subtitle = "Rendered MP4 History", onBack = onBack) }
    ) { padding ->
        if (history.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text("No exported MP4 files yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(history, key = { it.id }) { item ->
                    val ok = item.status == "COMPLETED" && File(item.outputPath).exists()
                    Surface(
                        color = StudioSurface,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, if (ok) StudioBorder else StudioCrimson.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.projectName, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = "${item.resolutionLabel} • ${item.codecLabel}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = StudioCyan
                                )
                                if (ok) {
                                    Text(
                                        text = "${String.format(java.util.Locale.US, "%.2f", item.fileSizeBytes / (1024f * 1024f))} MB",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = StudioEmerald
                                    )
                                } else {
                                    Text(
                                        text = item.errorMessage ?: item.status,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = StudioCrimson
                                    )
                                }
                            }
                            if (ok) {
                                IconButton(onClick = { VideoExportEngine.shareExportedFile(context, item.outputPath) }) {
                                    Icon(Icons.Default.Share, contentDescription = "Share MP4", tint = StudioCyan)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

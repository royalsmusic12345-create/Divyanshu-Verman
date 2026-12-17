package com.example.core.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.example.core.model.AspectRatioOption
import com.example.core.model.ClipItem
import com.example.core.model.StudioProject
import com.example.core.model.TrackType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

private const val TAG = "MediaImportManager"

data class ImportedMediaMetadata(
    val title: String,
    val localFilePath: String,
    val thumbnailPath: String?,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val fps: Int,
    val hasAudio: Boolean,
    val isImage: Boolean
)

class MediaImportManager(private val context: Context) {

    private fun projectDir(projectId: String): File {
        return File(context.filesDir, "projects/$projectId").apply { mkdirs() }
    }

    suspend fun importVideoToNewProject(
        sourceUri: Uri,
        customName: String? = null
    ): Result<StudioProject> = withContext(Dispatchers.IO) {
        runCatching {
            val projectId = UUID.randomUUID().toString()
            val dir = projectDir(projectId)
            val displayName = customName?.takeIf { it.isNotBlank() }
                ?: queryDisplayName(sourceUri)?.substringBeforeLast('.')
                ?: "Studio Project"

            val ext = queryDisplayName(sourceUri)?.substringAfterLast('.', "mp4")?.lowercase() ?: "mp4"
            val preservedSource = File(dir, "source.$ext")
            copyUriToFile(sourceUri, preservedSource)

            val meta = inspectVideoFile(preservedSource, dir, displayName)
            val detectedAspect = when {
                meta.height > meta.width -> AspectRatioOption.PORTRAIT_9_16
                meta.width > meta.height -> AspectRatioOption.LANDSCAPE_16_9
                else -> AspectRatioOption.SQUARE_1_1
            }

            val mainClip = ClipItem(
                uri = Uri.fromFile(preservedSource).toString(),
                title = meta.title,
                trackType = TrackType.MAIN_VIDEO,
                sourceDurationMs = meta.durationMs,
                trimStartMs = 0L,
                trimEndMs = meta.durationMs.coerceAtLeast(1000L),
                timelineStartMs = 0L
            )

            StudioProject(
                id = projectId,
                name = displayName,
                sourceUri = Uri.fromFile(preservedSource).toString(),
                thumbnailPath = meta.thumbnailPath,
                width = meta.width,
                height = meta.height,
                durationMs = meta.durationMs,
                sourceFps = meta.fps,
                hasAudio = meta.hasAudio,
                aspectRatio = detectedAspect,
                clips = listOf(mainClip)
            )
        }
    }

    suspend fun importOverlayOrClip(
        projectId: String,
        sourceUri: Uri,
        isImage: Boolean
    ): Result<ClipItem> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = projectDir(projectId)
            val name = queryDisplayName(sourceUri) ?: if (isImage) "overlay.jpg" else "clip.mp4"
            val ext = name.substringAfterLast('.', if (isImage) "jpg" else "mp4")
            val dest = File(dir, "asset_${System.currentTimeMillis()}.$ext")
            copyUriToFile(sourceUri, dest)

            if (isImage) {
                ClipItem(
                    uri = Uri.fromFile(dest).toString(),
                    title = name.substringBeforeLast('.'),
                    trackType = TrackType.IMAGE,
                    sourceDurationMs = 4000L,
                    trimStartMs = 0L,
                    trimEndMs = 4000L,
                    isImage = true
                )
            } else {
                val meta = inspectVideoFile(dest, dir, name.substringBeforeLast('.'))
                ClipItem(
                    uri = Uri.fromFile(dest).toString(),
                    title = meta.title,
                    trackType = TrackType.OVERLAY_VIDEO,
                    sourceDurationMs = meta.durationMs,
                    trimStartMs = 0L,
                    trimEndMs = meta.durationMs.coerceAtLeast(1000L),
                    isImage = false
                )
            }
        }
    }

    suspend fun importCustomMediaFile(
        projectId: String,
        sourceUri: Uri,
        prefix: String
    ): Result<Pair<String, Boolean>> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = projectDir(projectId)
            val mime = context.contentResolver.getType(sourceUri).orEmpty().lowercase()
            val displayName = queryDisplayName(sourceUri).orEmpty().lowercase()
            val isVideo = mime.startsWith("video/") ||
                displayName.endsWith(".mp4") ||
                displayName.endsWith(".mov") ||
                displayName.endsWith(".webm") ||
                displayName.endsWith(".mkv")
            val ext = displayName.substringAfterLast('.', "").takeIf { it.isNotBlank() && it.length <= 5 }
                ?: if (isVideo) "mp4" else "jpg"
            val dest = File(dir, "${prefix}_${System.currentTimeMillis()}.$ext")
            copyUriToFile(sourceUri, dest)
            dest.absolutePath to isVideo
        }
    }

    suspend fun importCustomImageFile(projectId: String, sourceUri: Uri, prefix: String): Result<String> =
        importCustomMediaFile(projectId, sourceUri, prefix).map { it.first }

    suspend fun importAudioFile(projectId: String, sourceUri: Uri): Result<Pair<String, String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val dir = projectDir(projectId)
                val title = queryDisplayName(sourceUri) ?: "Audio Track.mp3"
                val ext = title.substringAfterLast('.', "mp3")
                val dest = File(dir, "music_${System.currentTimeMillis()}.$ext")
                copyUriToFile(sourceUri, dest)
                Uri.fromFile(dest).toString() to title.substringBeforeLast('.')
            }
        }

    suspend fun extractFilmstrip(
        videoUriString: String,
        durationMs: Long,
        count: Int = 8
    ): List<Bitmap> = withContext(Dispatchers.IO) {
        if (durationMs <= 0L) return@withContext emptyList()
        val retriever = MediaMetadataRetriever()
        val frames = mutableListOf<Bitmap>()
        try {
            val uri = Uri.parse(videoUriString)
            if (uri.scheme == "file") {
                retriever.setDataSource(uri.path)
            } else {
                retriever.setDataSource(context, uri)
            }
            for (i in 0 until count) {
                val timeUs = ((durationMs * 1000L) * i) / count.coerceAtLeast(1)
                val frame = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
                    retriever.getScaledFrameAtTime(
                        timeUs,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        160,
                        160
                    )
                } else {
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }
                if (frame != null) {
                    frames.add(frame)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Filmstrip extraction failed", e)
        } finally {
            runCatching { retriever.release() }
        }
        frames
    }

    suspend fun extractFrameAt(
        videoUriString: String,
        timeMs: Long,
        maxDim: Int = 720
    ): Bitmap? = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            val uri = Uri.parse(videoUriString)
            if (uri.scheme == "file") {
                retriever.setDataSource(uri.path)
            } else {
                retriever.setDataSource(context, uri)
            }
            val timeUs = timeMs.coerceAtLeast(0L) * 1000L
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    maxDim,
                    maxDim
                )
            } else {
                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Frame extraction failed at ${timeMs}ms", e)
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    @OptIn(UnstableApi::class)
    fun generateProxyAsync(
        project: StudioProject,
        onComplete: (String?) -> Unit
    ) {
        if (project.height <= 720 && project.width <= 720) {
            onComplete(null)
            return
        }
        val dir = projectDir(project.id)
        val proxyFile = File(dir, "proxy_540p.mp4")
        if (proxyFile.exists() && proxyFile.length() > 0L) {
            onComplete(proxyFile.absolutePath)
            return
        }
        try {
            val mediaItem = MediaItem.fromUri(project.sourceUri)
            val edited = EditedMediaItem.Builder(mediaItem)
                .setEffects(Effects(emptyList(), listOf(Presentation.createForHeight(540))))
                .build()
            val transformer = Transformer.Builder(context)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        onComplete(proxyFile.absolutePath)
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException
                    ) {
                        Log.w(TAG, "Proxy generation skipped: ${exportException.message}")
                        proxyFile.delete()
                        onComplete(null)
                    }
                })
                .build()
            transformer.start(edited, proxyFile.absolutePath)
        } catch (e: Exception) {
            Log.w(TAG, "Proxy generation init failed", e)
            onComplete(null)
        }
    }

    private fun inspectVideoFile(file: File, dir: File, title: String): ImportedMediaMetadata {
        val retriever = MediaMetadataRetriever()
        var width = 1080
        var height = 1920
        var durationMs = 0L
        var fps = 30
        var hasAudio = false
        var thumbPath: String? = null

        try {
            retriever.setDataSource(file.absolutePath)
            val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 1080
            val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 1920
            val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) {
                width = rawH
                height = rawW
            } else {
                width = rawW
                height = rawH
            }
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != null

            val thumb = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    (durationMs.coerceAtLeast(1000L) * 200L),
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    480,
                    480
                )
            } else {
                retriever.getFrameAtTime(0L)
            }
            if (thumb != null) {
                val thumbFile = File(dir, "thumb.jpg")
                FileOutputStream(thumbFile).use { out ->
                    thumb.compress(Bitmap.CompressFormat.JPEG, 85, out)
                }
                thumb.recycle()
                thumbPath = thumbFile.absolutePath
            }
        } catch (e: Exception) {
            Log.e(TAG, "Metadata retrieval failed", e)
        } finally {
            runCatching { retriever.release() }
        }

        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/") && format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                    fps = format.getInteger(MediaFormat.KEY_FRAME_RATE).coerceIn(15, 120)
                }
                if (mime.startsWith("audio/")) {
                    hasAudio = true
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "MediaExtractor inspection failed", e)
        } finally {
            runCatching { extractor.release() }
        }

        return ImportedMediaMetadata(
            title = title,
            localFilePath = file.absolutePath,
            thumbnailPath = thumbPath,
            width = width,
            height = height,
            durationMs = durationMs,
            fps = fps,
            hasAudio = hasAudio,
            isImage = false
        )
    }

    private fun copyUriToFile(uri: Uri, dest: File) {
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(dest).use { output ->
                input.copyTo(output, bufferSize = 64 * 1024)
            }
        } ?: error("Unable to open media stream for $uri")
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) cursor.getString(idx) else null
                    } else null
                }
        }.getOrNull()
    }
}

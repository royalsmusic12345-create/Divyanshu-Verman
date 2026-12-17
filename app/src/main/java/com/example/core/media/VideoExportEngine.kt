package com.example.core.media

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.content.FileProvider
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.core.model.AspectRatioOption
import com.example.core.model.BRollItem
import com.example.core.model.BRollStatus
import com.example.core.model.BackgroundCategory
import com.example.core.model.CaptionSegment
import com.example.core.model.CaptionStyleConfig
import com.example.core.model.ExportVideoCodec
import com.example.core.model.StudioProject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.resume
import kotlin.math.max

private const val TAG = "VideoExportEngine"

sealed interface ExportState {
    data object Idle : ExportState
    data class Preparing(val statusLabel: String, val progress: Float) : ExportState
    data class Rendering(val progress: Float, val etaSeconds: Int?) : ExportState
    data class Completed(
        val outputPath: String,
        val fileSizeBytes: Long,
        val galleryUri: Uri?
    ) : ExportState
    data class Failed(val message: String) : ExportState
    data object Cancelled : ExportState
}

@OptIn(UnstableApi::class)
class VideoExportEngine(
    private val context: Context,
    private val segmentationEngine: BackgroundSegmentationEngine
) {
    private var activeTransformer: Transformer? = null
    @Volatile
    private var cancelled = false

    fun cancelExport() {
        cancelled = true
        Handler(Looper.getMainLooper()).post {
            runCatching { activeTransformer?.cancel() }
            activeTransformer = null
        }
    }

    suspend fun exportProjectToMp4(
        project: StudioProject,
        onState: (ExportState) -> Unit
    ): ExportState {
        cancelled = false
        val exportCfg = project.exportConfig
        val exportDir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir, "AICreatorStudio").apply {
            mkdirs()
        }
        val safeName = project.name.replace(Regex("[^A-Za-z0-9_-]"), "_").ifEmpty { "studio_export" }
        val outputFile = File(exportDir, "${safeName}_${System.currentTimeMillis()}.mp4")
        if (outputFile.exists()) outputFile.delete()

        val tempFiles = mutableListOf<File>()
        var bRollResources: PreparedBRollResources? = null
        try {
            // 1. Optional AI Background Replacement pre-pass
            var videoOverridePath: String? = null
            if (project.backgroundConfig.enabled && project.backgroundConfig.category != BackgroundCategory.NONE) {
                onState(ExportState.Preparing("Segmenting & relighting subject frames...", 0.05f))
                val bgFile = File(context.cacheDir, "bg_pass_${project.id}.mp4")
                tempFiles.add(bgFile)
                val bgResult = renderBackgroundReplacementPrepass(project, bgFile) { frac ->
                    onState(ExportState.Preparing("AI Background compositing ${(frac * 100).toInt()}%", 0.05f + frac * 0.45f))
                }
                if (cancelled) {
                    onState(ExportState.Cancelled)
                    return ExportState.Cancelled
                }
                if (bgResult.isSuccess) {
                    videoOverridePath = bgFile.absolutePath
                } else {
                    Log.w(TAG, "Background prepass failed, falling back to source video: ${bgResult.exceptionOrNull()?.message}")
                }
            }

            // 2. Build target frame dimensions (aligned to even pixels for hardware H.264/H.265 codecs)
            val shortSide = exportCfg.resolution.shortSide
            val (outW, outH) = ColorGradingEffects.resolveDimensions(
                aspectRatio = exportCfg.aspectRatio,
                shortSidePx = shortSide,
                customAspectWidth = project.customAspectWidth,
                customAspectHeight = project.customAspectHeight
            )

            // 3. Cache approved B-roll + Track 2 user overlay clips locally with bounded resolution
            val cutawayItems = buildCutawayOverlayItems(project)
            bRollResources = withContext(Dispatchers.IO) {
                prepareBRollResources(cutawayItems, outW, outH, tempFiles)
            }
            val preparedBRoll = bRollResources
            val hasCutaways = preparedBRoll.hasAnyMedia()
            val hasBurnedCaptions = exportCfg.burnCaptions && project.captions.any { !it.markedForRemoval }

            // 4. Normalize clip timeline offsets sequentially across active main-track clips
            val activeClips = normalizeClipTimeline(
                project.clips.ifEmpty {
                    listOf(
                        com.example.core.model.ClipItem(
                            uri = project.sourceUri,
                            title = project.name,
                            sourceDurationMs = project.durationMs,
                            trimStartMs = 0L,
                            trimEndMs = project.durationMs.coerceAtLeast(1000L)
                        )
                    )
                }
            )

            val editedVideoItems = activeClips.map { clip ->
                val clipUri = if (!clip.isImage && videoOverridePath != null && clip.uri == project.sourceUri) {
                    Uri.fromFile(File(videoOverridePath)).toString()
                } else {
                    clip.uri
                }
                val builder = MediaItem.Builder().setUri(clipUri)
                if (clip.trimEndMs > clip.trimStartMs) {
                    builder.setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(clip.trimStartMs)
                            .setEndPositionMs(clip.trimEndMs)
                            .build()
                    )
                }
                if (clip.isImage) {
                    builder.setImageDurationMs(clip.activeDurationMs)
                }

                val videoEffects = mutableListOf<Effect>()
                videoEffects += ColorGradingEffects.buildEffects(
                    context = context,
                    color = project.colorConfig,
                    enhance = project.enhanceConfig,
                    clip = clip,
                    aspectRatio = exportCfg.aspectRatio,
                    targetShortSidePx = shortSide,
                    customAspectWidth = project.customAspectWidth,
                    customAspectHeight = project.customAspectHeight
                )

                // Per-clip unshared overlays offset by clip.timelineStartMs so multi-clip & silence-cut exports stay locked to timeline time
                val clipOverlays = mutableListOf<TextureOverlay>()
                val offsetUs = clip.timelineStartMs * 1000L
                if (hasCutaways) {
                    clipOverlays.add(BRollBitmapOverlay(cutawayItems, preparedBRoll, outW, outH, offsetUs))
                }
                if (hasBurnedCaptions) {
                    clipOverlays.add(CaptionBitmapOverlay(context, outW, outH, project.captions, project.captionStyle, offsetUs))
                }
                if (clipOverlays.isNotEmpty()) {
                    videoEffects.add(OverlayEffect(clipOverlays))
                }

                val itemBuilder = EditedMediaItem.Builder(builder.build())
                if (videoOverridePath != null) {
                    // Dialogue audio is preserved in a dedicated parallel audio sequence so replaced-background clips stay synced
                    itemBuilder.setRemoveAudio(true)
                        .setEffects(Effects(emptyList(), videoEffects))
                } else {
                    val audioProcessors = buildClipAudioProcessors(StudioAudioProcessor(project.audioConfig), clip.volume)
                    itemBuilder.setEffects(Effects(audioProcessors, videoEffects))
                }
                if (clip.isImage) {
                    itemBuilder.setFrameRate(exportCfg.fps)
                }
                itemBuilder.build()
            }

            val sequences = mutableListOf<EditedMediaItemSequence>()
            sequences.add(EditedMediaItemSequence.Builder(editedVideoItems).build())

            // When AI Background Replacement replaced the video stream, preserve original dialogue + silence cuts
            if (videoOverridePath != null && project.hasAudio) {
                val dialogueAudioItems = activeClips.mapNotNull { clip ->
                    if (clip.isImage) return@mapNotNull null
                    val builder = MediaItem.Builder().setUri(clip.uri)
                    if (clip.trimEndMs > clip.trimStartMs) {
                        builder.setClippingConfiguration(
                            MediaItem.ClippingConfiguration.Builder()
                                .setStartPositionMs(clip.trimStartMs)
                                .setEndPositionMs(clip.trimEndMs)
                                .build()
                        )
                    }
                    val audioProcessors = buildClipAudioProcessors(StudioAudioProcessor(project.audioConfig), clip.volume)
                    EditedMediaItem.Builder(builder.build())
                        .setRemoveVideo(true)
                        .setEffects(Effects(audioProcessors, emptyList()))
                        .build()
                }
                if (dialogueAudioItems.isNotEmpty()) {
                    sequences.add(EditedMediaItemSequence.Builder(dialogueAudioItems).build())
                }
            }

            // Optional background music track mixed into composition
            val musicUri = project.audioConfig.musicUri
            if (!musicUri.isNullOrBlank()) {
                val vol = project.audioConfig.musicVolume.coerceIn(0f, 1.5f)
                val musicGain = ChannelMixingAudioProcessor().apply {
                    putChannelMixingMatrix(
                        ChannelMixingMatrix(2, 2, floatArrayOf(vol, 0f, 0f, vol))
                    )
                }
                val musicItem = EditedMediaItem.Builder(MediaItem.fromUri(musicUri))
                    .setRemoveVideo(true)
                    .setEffects(Effects(listOf(musicGain), emptyList()))
                    .build()
                val musicSeq = EditedMediaItemSequence.Builder(listOf(musicItem))
                    .setIsLooping(true)
                    .build()
                sequences.add(musicSeq)
            }

            val composition = Composition.Builder(sequences).build()
            val startMs = System.currentTimeMillis()
            val videoMime = if (exportCfg.codec == ExportVideoCodec.H265) MimeTypes.VIDEO_H265 else MimeTypes.VIDEO_H264
            val targetBitrate = (exportCfg.bitrateMbps * 1_000_000f).toInt().coerceIn(2_000_000, 30_000_000)

            val resultState = runTransformerOnMain(
                composition = composition,
                outputPath = outputFile.absolutePath,
                videoMimeType = videoMime,
                targetBitrate = targetBitrate,
                onProgress = { pct ->
                    val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000f).coerceAtLeast(0.5f)
                    val eta = if (pct > 0.05f) ((elapsedSec / pct) * (1f - pct)).toInt().coerceAtLeast(1) else null
                    val scaledPct = if (videoOverridePath != null) 0.5f + pct * 0.5f else pct
                    onState(ExportState.Rendering(scaledPct.coerceIn(0f, 0.99f), eta))
                }
            )

            if (resultState is ExportState.Completed) {
                val galleryUri = withContext(Dispatchers.IO) {
                    saveMp4ToGallery(outputFile, "${safeName}_studio.mp4")
                }
                val finalState = resultState.copy(galleryUri = galleryUri)
                onState(finalState)
                return finalState
            }

            onState(resultState)
            return resultState
        } catch (e: Exception) {
            Log.e(TAG, "Export failed", e)
            val err = ExportState.Failed(e.localizedMessage ?: "Export failed.")
            onState(err)
            return err
        } finally {
            runCatching { bRollResources?.release() }
            tempFiles.forEach { runCatching { it.delete() } }
        }
    }

    private fun buildClipAudioProcessors(
        studioProcessor: StudioAudioProcessor,
        clipVolume: Float
    ): List<AudioProcessor> {
        val audioProcessors = mutableListOf<AudioProcessor>(studioProcessor)
        if (kotlin.math.abs(clipVolume - 1f) > 0.03f) {
            val gain = clipVolume.coerceIn(0f, 2f)
            val gainProc = ChannelMixingAudioProcessor()
            gainProc.putChannelMixingMatrix(
                ChannelMixingMatrix(2, 2, floatArrayOf(gain, 0f, 0f, gain))
            )
            audioProcessors.add(gainProc)
        }
        return audioProcessors
    }

    private suspend fun runTransformerOnMain(
        composition: Composition,
        outputPath: String,
        videoMimeType: String,
        targetBitrate: Int,
        onProgress: (Float) -> Unit
    ): ExportState = suspendCancellableCoroutine { cont ->
        val mainHandler = Handler(Looper.getMainLooper())
        mainHandler.post {
            if (cancelled) {
                if (cont.isActive) cont.resume(ExportState.Cancelled)
                return@post
            }
            try {
                val encoderFactory = DefaultEncoderFactory.Builder(context)
                    .setRequestedVideoEncoderSettings(
                        VideoEncoderSettings.Builder()
                            .setBitrate(targetBitrate)
                            .build()
                    )
                    .build()

                val progressHolder = ProgressHolder()
                var finished = false

                val transformer = Transformer.Builder(context)
                    .setVideoMimeType(videoMimeType)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .setEncoderFactory(encoderFactory)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(comp: Composition, result: ExportResult) {
                            finished = true
                            activeTransformer = null
                            val size = File(outputPath).length()
                            if (cont.isActive) {
                                cont.resume(ExportState.Completed(outputPath, size, null))
                            }
                        }

                        override fun onError(comp: Composition, result: ExportResult, exception: ExportException) {
                            finished = true
                            activeTransformer = null
                            Log.e(TAG, "Transformer error", exception)
                            if (cont.isActive) {
                                val state = if (cancelled) ExportState.Cancelled
                                else ExportState.Failed(exception.localizedMessage ?: "Media3 Transformer failed (${exception.errorCodeName})")
                                cont.resume(state)
                            }
                        }
                    })
                    .build()

                activeTransformer = transformer
                transformer.start(composition, outputPath)

                val poller = object : Runnable {
                    override fun run() {
                        if (finished || cancelled) return
                        val state = transformer.getProgress(progressHolder)
                        if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                            onProgress((progressHolder.progress / 100f).coerceIn(0f, 0.99f))
                        }
                        if (!finished) {
                            mainHandler.postDelayed(this, 250L)
                        }
                    }
                }
                mainHandler.postDelayed(poller, 250L)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start Transformer", e)
                if (cont.isActive) {
                    cont.resume(ExportState.Failed(e.localizedMessage ?: "Could not start video exporter."))
                }
            }
        }
    }

    private suspend fun renderBackgroundReplacementPrepass(
        project: StudioProject,
        outputFile: File,
        onProgress: (Float) -> Unit
    ): Result<File> = withContext(Dispatchers.Default) {
        runCatching {
            segmentationEngine.resetTemporalState()
            val retriever = MediaMetadataRetriever()
            var encoder: MediaCodec? = null
            var muxer: MediaMuxer? = null

            try {
                val uri = Uri.parse(project.sourceUri)
                if (uri.scheme == "file") retriever.setDataSource(uri.path!!) else retriever.setDataSource(context, uri)

                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
                val maxWidthCap = if (am?.isLowRamDevice == true) 544 else 720
                val encW = ((project.width.coerceAtMost(maxWidthCap) / 16) * 16).coerceAtLeast(320)
                val aspect = project.height.toFloat() / project.width.coerceAtLeast(1).toFloat()
                val encH = (((encW * aspect).toInt() / 16) * 16).coerceAtLeast(320)
                val fps = 18
                val totalMs = project.durationMs.coerceAtLeast(1000L)
                val frameDurationUs = 1_000_000L / fps
                val bgPlate = segmentationEngine.loadBackgroundBitmap(project.backgroundConfig, encW, encH)

                val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, encW, encH).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, 4_500_000)
                    setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                }

                encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
                    configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                }
                val inputSurface = encoder.createInputSurface()
                encoder.start()

                muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                var videoTrackIdx = -1
                var muxerStarted = false
                val bufferInfo = MediaCodec.BufferInfo()
                var encodedFrameIdx = 0L
                var lastCapturedTimeMs = 0L
                var lastMuxedPtsUs = -1L

                fun drainEncoder(endOfStream: Boolean) {
                    if (endOfStream) encoder.signalEndOfInputStream()
                    while (true) {
                        val outIdx = encoder.dequeueOutputBuffer(bufferInfo, 10_000L)
                        if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                            if (!endOfStream) break
                        } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            videoTrackIdx = muxer.addTrack(encoder.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        } else if (outIdx >= 0) {
                            val encoded = encoder.getOutputBuffer(outIdx)
                            if (encoded != null &&
                                (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                                bufferInfo.size > 0 &&
                                muxerStarted
                            ) {
                                // Tie PTS deterministically to captured source timestamp so skipped frames never cause A/V drift
                                val candidatePtsUs = (lastCapturedTimeMs * 1000L).coerceAtLeast(encodedFrameIdx * frameDurationUs)
                                val ptsUs = if (lastMuxedPtsUs >= 0L) {
                                    candidatePtsUs.coerceAtLeast(lastMuxedPtsUs + 1000L)
                                } else {
                                    candidatePtsUs
                                }
                                val alignedInfo = MediaCodec.BufferInfo().apply {
                                    set(bufferInfo.offset, bufferInfo.size, ptsUs, bufferInfo.flags)
                                }
                                lastMuxedPtsUs = ptsUs
                                encodedFrameIdx++
                                encoded.position(alignedInfo.offset)
                                encoded.limit(alignedInfo.offset + alignedInfo.size)
                                muxer.writeSampleData(videoTrackIdx, encoded, alignedInfo)
                            }
                            encoder.releaseOutputBuffer(outIdx, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                        }
                    }
                }

                var stepIdx = 0L
                val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                while (!cancelled) {
                    val tMs = (stepIdx * 1000L) / fps
                    if (tMs > totalMs) break
                    val rawFrame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                        retriever.getScaledFrameAtTime(tMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST, encW, encH)
                    } else {
                        retriever.getFrameAtTime(tMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                    }
                    if (rawFrame != null) {
                        lastCapturedTimeMs = tMs
                        val sized = if (rawFrame.width == encW && rawFrame.height == encH) rawFrame
                        else Bitmap.createScaledBitmap(rawFrame, encW, encH, true)
                        val composited = segmentationEngine.compositeFrame(
                            foregroundFrame = sized,
                            backgroundPlate = bgPlate,
                            config = project.backgroundConfig,
                            streamMode = true,
                            colorConfig = project.colorConfig
                        )
                        if (sized !== rawFrame) sized.recycle()
                        rawFrame.recycle()

                        val canvas = inputSurface.lockCanvas(null)
                        try {
                            canvas.drawBitmap(composited, 0f, 0f, paint)
                        } finally {
                            inputSurface.unlockCanvasAndPost(canvas)
                        }
                        composited.recycle()
                        drainEncoder(false)
                    }
                    onProgress((tMs.toFloat() / totalMs).coerceIn(0f, 1f))
                    stepIdx++
                }
                drainEncoder(true)
                bgPlate.recycle()
                require(muxerStarted && outputFile.exists() && outputFile.length() > 1024L) {
                    "Background replacement prepass produced an invalid or empty MP4."
                }
                outputFile
            } finally {
                runCatching { encoder?.stop(); encoder?.release() }
                runCatching { muxer?.stop(); muxer?.release() }
                runCatching { retriever.release() }
            }
        }
    }

    private fun prepareBRollResources(
        items: List<BRollItem>,
        targetW: Int,
        targetH: Int,
        tempFiles: MutableList<File>
    ): PreparedBRollResources {
        val bitmaps = mutableMapOf<String, Bitmap>()
        val videoFiles = mutableMapOf<String, File>()
        val maxImageSide = max(targetW, targetH).coerceAtLeast(1080)
        for (item in items) {
            val localPath = item.localPath
            val localFile = localPath?.let { path ->
                val clean = if (path.startsWith("file://")) Uri.parse(path).path else path
                clean?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
            }
            if (item.isVideo) {
                val vidFile = localFile ?: runCatching {
                    val url = item.mediaUrl?.takeIf { it.isNotBlank() } ?: return@runCatching null
                    val dest = File(context.cacheDir, "broll_dl_${item.id}.mp4")
                    if (url.startsWith("content://")) {
                        context.contentResolver.openInputStream(Uri.parse(url))?.use { input ->
                            dest.outputStream().use { output -> input.copyTo(output, bufferSize = 64 * 1024) }
                        }
                    } else if (url.startsWith("file://")) {
                        Uri.parse(url).path?.let { File(it) }?.takeIf { it.exists() }?.copyTo(dest, overwrite = true)
                    } else {
                        downloadUrlToBytes(url)?.let { bytes -> dest.writeBytes(bytes) }
                    }
                    if (dest.exists() && dest.length() > 0L) {
                        tempFiles.add(dest)
                        dest
                    } else null
                }.getOrNull()
                if (vidFile != null && vidFile.exists()) {
                    videoFiles[item.id] = vidFile
                    continue
                }
            }

            val bmp = runCatching {
                when {
                    localFile != null && !item.isVideo ->
                        decodeSampledBitmapFromFile(localFile.absolutePath, maxImageSide)
                    !localPath.isNullOrBlank() && localPath.startsWith("content://") && !item.isVideo ->
                        decodeSampledBitmapFromUri(Uri.parse(localPath), maxImageSide)
                    !item.mediaUrl.isNullOrBlank() && !item.isVideo ->
                        decodeSampledBitmapFromUrlOrUri(item.mediaUrl, maxImageSide)
                    !item.thumbnailUrl.isNullOrBlank() ->
                        decodeSampledBitmapFromUrlOrUri(item.thumbnailUrl, maxImageSide)
                    else -> null
                }
            }.getOrNull()
            if (bmp != null) {
                bitmaps[item.id] = bmp
            }
        }
        return PreparedBRollResources(bitmaps, videoFiles)
    }

    private fun downloadUrlToBytes(urlStr: String): ByteArray? {
        val conn = (URL(urlStr).openConnection() as? HttpURLConnection) ?: return null
        return try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "AICreatorStudio/1.0 (Android)")
            conn.setRequestProperty("Accept", "*/*")
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                input.copyTo(out, bufferSize = 32 * 1024)
                out.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun decodeSampledBitmapFromUrlOrUri(source: String, maxSide: Int): Bitmap? {
        return when {
            source.startsWith("content://") -> decodeSampledBitmapFromUri(Uri.parse(source), maxSide)
            source.startsWith("file://") -> Uri.parse(source).path?.let { decodeSampledBitmapFromFile(it, maxSide) }
            else -> {
                val bytes = downloadUrlToBytes(source) ?: return null
                decodeSampledBitmapFromBytes(bytes, maxSide)
            }
        }
    }

    private fun decodeSampledBitmapFromUri(uri: Uri, maxSide: Int): Bitmap? {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        return decodeSampledBitmapFromBytes(bytes, maxSide)
    }

    private fun decodeSampledBitmapFromFile(path: String, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, maxSide)
        }
        return BitmapFactory.decodeFile(path, opts)
    }

    private fun decodeSampledBitmapFromBytes(bytes: ByteArray, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, maxSide)
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun computeSampleSize(width: Int, height: Int, maxSide: Int): Int {
        var sample = 1
        while (max(width / sample, height / sample) > maxSide * 2) {
            sample *= 2
        }
        return sample
    }

    private fun saveMp4ToGallery(sourceFile: File, displayName: String): Uri? {
        if (!sourceFile.exists() || sourceFile.length() == 0L) return null
        return runCatching {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/AICreatorStudio")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
            }
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            uri
        }.getOrNull()
    }

    companion object {
        internal fun buildCutawayOverlayItems(project: StudioProject): List<BRollItem> {
            val approvedBRoll = project.bRollItems.filter { it.status == BRollStatus.APPROVED }
            val userOverlays = project.overlayClips.map { clip ->
                val cleanLocal = clip.uri.takeIf { it.startsWith("/") || it.startsWith("file://") || it.startsWith("content://") }
                BRollItem(
                    id = "overlay_${clip.id}",
                    keyword = clip.title,
                    searchQuery = clip.title,
                    rationale = "Track 2 Overlay",
                    startMs = clip.timelineStartMs.coerceAtLeast(0L),
                    durationMs = clip.activeDurationMs.coerceAtLeast(500L),
                    title = clip.title,
                    mediaUrl = clip.uri,
                    localPath = cleanLocal,
                    isVideo = !clip.isImage,
                    sourceProvider = "Timeline Overlay",
                    kenBurnsEnabled = false,
                    zoomScale = 1.0f,
                    status = BRollStatus.APPROVED
                )
            }
            return (approvedBRoll + userOverlays).sortedBy { it.startMs }
        }

        internal fun normalizeClipTimeline(clips: List<com.example.core.model.ClipItem>): List<com.example.core.model.ClipItem> {
            var cursorMs = 0L
            return clips.map { c ->
                val updated = c.copy(timelineStartMs = cursorMs)
                cursorMs += updated.activeDurationMs
                updated
            }
        }

        fun shareExportedFile(context: Context, filePath: String, mimeType: String = "video/mp4") {
            val file = File(filePath)
            if (!file.exists()) return
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "Share from AI Creator Studio"))
        }

        fun enqueueBackgroundExport(context: Context, projectId: String) {
            val input = Data.Builder().putString("project_id", projectId).build()
            val req = OneTimeWorkRequestBuilder<BackgroundExportWorker>()
                .setInputData(input)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                "studio_export_$projectId",
                ExistingWorkPolicy.REPLACE,
                req
            )
        }
    }
}

@OptIn(UnstableApi::class)
internal class CaptionBitmapOverlay(
    private val context: Context,
    private val frameW: Int,
    private val frameH: Int,
    private val captions: List<CaptionSegment>,
    private val style: CaptionStyleConfig,
    private val timelineOffsetUs: Long = 0L
) : BitmapOverlay() {

    private val emptyBitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
    private var lastKey: String? = null
    private var lastBitmap: Bitmap = emptyBitmap
    private var previousBitmap: Bitmap? = null

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val timeMs = (presentationTimeUs + timelineOffsetUs) / 1000L
        val seg = captions.firstOrNull { !it.markedForRemoval && timeMs in it.startMs..it.endMs }
            ?: return emptyBitmap
        val wordIdx = seg.words.indexOfFirst { timeMs in it.startMs..it.endMs }
        val key = "${seg.id}_$wordIdx"
        if (key != lastKey) {
            lastKey = key
            val rendered = CaptionRenderer.renderCaptionOverlayBitmap(context, frameW, frameH, captions, style, timeMs)
            val oldPrev = previousBitmap
            if (oldPrev != null && oldPrev !== emptyBitmap && oldPrev !== lastBitmap && !oldPrev.isRecycled) {
                oldPrev.recycle()
            }
            previousBitmap = if (lastBitmap !== emptyBitmap) lastBitmap else null
            lastBitmap = rendered
        }
        return lastBitmap
    }

    override fun getOverlaySettings(presentationTimeUs: Long): StaticOverlaySettings {
        return StaticOverlaySettings.Builder().build()
    }

    override fun release() {
        super.release()
        if (previousBitmap != null && previousBitmap !== emptyBitmap && !previousBitmap!!.isRecycled) {
            previousBitmap!!.recycle()
        }
        if (lastBitmap !== emptyBitmap && !lastBitmap.isRecycled) {
            lastBitmap.recycle()
        }
        if (!emptyBitmap.isRecycled) {
            emptyBitmap.recycle()
        }
        previousBitmap = null
        lastBitmap = emptyBitmap
    }
}

internal class PreparedBRollResources(
    val staticBitmaps: Map<String, Bitmap>,
    val videoFiles: Map<String, File>
) {
    private val retrievers = mutableMapOf<String, MediaMetadataRetriever>()
    private val durationsMs = mutableMapOf<String, Long>()

    fun hasAnyMedia(): Boolean = staticBitmaps.isNotEmpty() || videoFiles.isNotEmpty()

    @Synchronized
    fun getVideoFrame(itemId: String, localOffsetMs: Long, targetW: Int, targetH: Int): Bitmap? {
        val file = videoFiles[itemId] ?: return null
        val retriever = retrievers.getOrPut(itemId) {
            MediaMetadataRetriever().apply {
                setDataSource(file.absolutePath)
                durationsMs[itemId] = extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()?.coerceAtLeast(500L) ?: 3000L
            }
        }
        val dur = durationsMs[itemId] ?: 3000L
        val loopMs = (localOffsetMs.coerceAtLeast(0L)) % dur
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(loopMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, targetW, targetH)
                    ?: retriever.getScaledFrameAtTime(loopMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST, targetW, targetH)
            } else {
                retriever.getFrameAtTime(loopMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
            }
        }.getOrNull()
    }

    @Synchronized
    fun release() {
        retrievers.values.forEach { runCatching { it.release() } }
        retrievers.clear()
        staticBitmaps.values.forEach { runCatching { if (!it.isRecycled) it.recycle() } }
    }
}

@OptIn(UnstableApi::class)
internal class BRollBitmapOverlay(
    private val items: List<BRollItem>,
    private val resources: PreparedBRollResources,
    private val frameW: Int,
    private val frameH: Int,
    private val timelineOffsetUs: Long = 0L
) : BitmapOverlay() {

    private val emptyBitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
    private var lastCacheKey: String? = null
    private var lastFitted: Bitmap = emptyBitmap
    private var previousFitted: Bitmap? = null

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val timeMs = (presentationTimeUs + timelineOffsetUs) / 1000L
        val active = items.firstOrNull { timeMs in it.startMs..(it.startMs + it.durationMs) }
            ?: return emptyBitmap

        // Sample video B-roll at ~20fps (50ms quantization) or static image once
        val offsetMs = (timeMs - active.startMs).coerceAtLeast(0L)
        val bucket = if (active.isVideo && resources.videoFiles.containsKey(active.id)) offsetMs / 50L else 0L
        val key = "${active.id}_$bucket"

        if (key != lastCacheKey) {
            val raw: Bitmap? = if (active.isVideo && resources.videoFiles.containsKey(active.id)) {
                resources.getVideoFrame(active.id, offsetMs, frameW, frameH)
            } else {
                resources.staticBitmaps[active.id]
            }
            if (raw != null && !raw.isRecycled) {
                lastCacheKey = key
                val canvasBmp = Bitmap.createBitmap(frameW, frameH, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(canvasBmp)
                val srcRatio = raw.width.toFloat() / raw.height.coerceAtLeast(1)
                val dstRatio = frameW.toFloat() / frameH.coerceAtLeast(1)
                val scale = if (srcRatio > dstRatio) frameH.toFloat() / raw.height else frameW.toFloat() / raw.width
                val dx = (frameW - raw.width * scale) * 0.5f
                val dy = (frameH - raw.height * scale) * 0.5f
                val matrix = android.graphics.Matrix().apply {
                    postScale(scale, scale)
                    postTranslate(dx, dy)
                }
                canvas.drawBitmap(raw, matrix, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                if (active.isVideo && resources.videoFiles.containsKey(active.id)) {
                    raw.recycle()
                }
                // Safe N-2 recycling keeps memory bounded across 1080p exports without recycling the active GPU upload bitmap
                val oldPrev = previousFitted
                if (oldPrev != null && oldPrev !== emptyBitmap && oldPrev !== lastFitted && !oldPrev.isRecycled) {
                    oldPrev.recycle()
                }
                previousFitted = if (lastFitted !== emptyBitmap) lastFitted else null
                lastFitted = canvasBmp
            }
        }
        return lastFitted
    }

    override fun getOverlaySettings(presentationTimeUs: Long): StaticOverlaySettings {
        val timeMs = (presentationTimeUs + timelineOffsetUs) / 1000L
        val active = items.firstOrNull { timeMs in it.startMs..(it.startMs + it.durationMs) }
            ?: return StaticOverlaySettings.Builder().setAlphaScale(0f).build()
        val elapsed = (timeMs - active.startMs).coerceAtLeast(0L)
        val remaining = ((active.startMs + active.durationMs) - timeMs).coerceAtLeast(0L)
        val fadeMs = 220f
        val fadeAlpha = minOf(
            (elapsed / fadeMs).coerceIn(0f, 1f),
            (remaining / fadeMs).coerceIn(0f, 1f)
        )
        val progress = (elapsed.toFloat() / active.durationMs.coerceAtLeast(1)).coerceIn(0f, 1f)
        val zoom = if (active.kenBurnsEnabled) 1f + (active.zoomScale - 1f) * progress else 1f
        return StaticOverlaySettings.Builder()
            .setScale(zoom, zoom)
            .setAlphaScale(fadeAlpha)
            .build()
    }

    override fun release() {
        super.release()
        if (previousFitted != null && previousFitted !== emptyBitmap && !previousFitted!!.isRecycled) {
            previousFitted!!.recycle()
        }
        if (lastFitted !== emptyBitmap && !lastFitted.isRecycled) {
            lastFitted.recycle()
        }
        if (!emptyBitmap.isRecycled) {
            emptyBitmap.recycle()
        }
        previousFitted = null
        lastFitted = emptyBitmap
    }
}

class BackgroundExportWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val projectId = inputData.getString("project_id") ?: return Result.failure()
        val db = com.example.core.data.StudioDatabase.getInstance(applicationContext)
        val repo = com.example.core.data.ProjectRepository(db.projectDao(), db.colorPresetDao(), db.exportHistoryDao())
        val project = repo.getProject(projectId) ?: return Result.failure()
        val engine = VideoExportEngine(applicationContext, BackgroundSegmentationEngine(applicationContext))
        val state = engine.exportProjectToMp4(project) { }
        return if (state is ExportState.Completed) {
            repo.saveProject(project.copy(lastExportPath = state.outputPath))
            Result.success()
        } else {
            Result.retry()
        }
    }
}

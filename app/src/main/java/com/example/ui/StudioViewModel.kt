package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import com.example.core.ai.GeminiStudioRepository
import com.example.core.ai.StockMediaCandidate
import com.example.core.ai.StockMediaRepository
import com.example.core.data.ExportHistoryEntity
import com.example.core.data.ProjectRepository
import com.example.core.data.StudioDatabase
import com.example.core.data.StudioPreferences
import com.example.core.data.StudioSettings
import com.example.core.media.AudioAnalysisResult
import com.example.core.media.AudioAnalyzer
import com.example.core.media.BackgroundSegmentationEngine
import com.example.core.media.CaptionRenderer
import com.example.core.media.CubeLutParser
import com.example.core.media.ExportState
import com.example.core.media.MediaImportManager
import com.example.core.media.StudioAudioProcessor
import com.example.core.media.StudioBackgroundPreset
import com.example.core.media.VideoExportEngine
import com.example.core.model.AspectRatioOption
import com.example.core.model.AudioStudioConfig
import com.example.core.model.BRollItem
import com.example.core.model.BRollStatus
import com.example.core.model.BackgroundCategory
import com.example.core.model.BackgroundStudioConfig
import com.example.core.model.CaptionSegment
import com.example.core.model.CaptionStyleConfig
import com.example.core.model.ClipItem
import com.example.core.model.ColorGradingConfig
import com.example.core.model.ColorPresetItem
import com.example.core.model.ExportConfig
import com.example.core.model.SilenceEditorConfig
import com.example.core.model.SilenceSegment
import com.example.core.model.StudioProject
import com.example.core.model.VideoEnhanceConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

private const val TAG = "StudioViewModel"

sealed interface AsyncActionState {
    data object Idle : AsyncActionState
    data class Loading(val label: String) : AsyncActionState
    data class Success(val message: String) : AsyncActionState
    data class Error(val message: String) : AsyncActionState
}

data class BackgroundPreviewFrames(
    val original: Bitmap? = null,
    val composited: Bitmap? = null,
    val isProcessing: Boolean = false,
    val error: String? = null
)

@OptIn(UnstableApi::class)
class StudioViewModel(application: Application) : AndroidViewModel(application) {

    private val db = StudioDatabase.getInstance(application)
    private val repository = ProjectRepository(db.projectDao(), db.colorPresetDao(), db.exportHistoryDao())
    private val preferences = StudioPreferences(application)
    val mediaImporter = MediaImportManager(application)
    val segmentationEngine = BackgroundSegmentationEngine(application)
    private val geminiRepo = GeminiStudioRepository()
    private val stockRepo = StockMediaRepository()
    private val exportEngine = VideoExportEngine(application, segmentationEngine)
    val liveAudioProcessor = StudioAudioProcessor()

    val projects: StateFlow<List<StudioProject>> = repository.projectsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val settings: StateFlow<StudioSettings> = preferences.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), StudioSettings())

    val customColorPresets: StateFlow<List<ColorPresetItem>> = repository.customColorPresetsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val exportHistory: StateFlow<List<ExportHistoryEntity>> = repository.exportHistoryFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _activeProject = MutableStateFlow<StudioProject?>(null)
    val activeProject: StateFlow<StudioProject?> = _activeProject.asStateFlow()

    private val _playheadMs = MutableStateFlow(0L)
    val playheadMs: StateFlow<Long> = _playheadMs.asStateFlow()

    private val _selectedClipId = MutableStateFlow<String?>(null)
    val selectedClipId: StateFlow<String?> = _selectedClipId.asStateFlow()

    private val _filmstripFrames = MutableStateFlow<List<Bitmap>>(emptyList())
    val filmstripFrames: StateFlow<List<Bitmap>> = _filmstripFrames.asStateFlow()

    private val _audioAnalysis = MutableStateFlow<AudioAnalysisResult?>(null)
    val audioAnalysis: StateFlow<AudioAnalysisResult?> = _audioAnalysis.asStateFlow()

    private val _bgPreview = MutableStateFlow(BackgroundPreviewFrames())
    val bgPreview: StateFlow<BackgroundPreviewFrames> = _bgPreview.asStateFlow()

    private val _importState = MutableStateFlow<AsyncActionState>(AsyncActionState.Idle)
    val importState: StateFlow<AsyncActionState> = _importState.asStateFlow()

    private val _aiBgGenState = MutableStateFlow<AsyncActionState>(AsyncActionState.Idle)
    val aiBgGenState: StateFlow<AsyncActionState> = _aiBgGenState.asStateFlow()

    private val _captionGenState = MutableStateFlow<AsyncActionState>(AsyncActionState.Idle)
    val captionGenState: StateFlow<AsyncActionState> = _captionGenState.asStateFlow()

    private val _silenceState = MutableStateFlow<AsyncActionState>(AsyncActionState.Idle)
    val silenceState: StateFlow<AsyncActionState> = _silenceState.asStateFlow()

    private val _bRollState = MutableStateFlow<AsyncActionState>(AsyncActionState.Idle)
    val bRollState: StateFlow<AsyncActionState> = _bRollState.asStateFlow()

    private val _stockCandidates = MutableStateFlow<List<StockMediaCandidate>>(emptyList())
    val stockCandidates: StateFlow<List<StockMediaCandidate>> = _stockCandidates.asStateFlow()

    private val _exportState = MutableStateFlow<ExportState>(ExportState.Idle)
    val exportState: StateFlow<ExportState> = _exportState.asStateFlow()

    private val undoStack = ArrayDeque<StudioProject>()
    private val redoStack = ArrayDeque<StudioProject>()
    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()
    private val _canRedo = MutableStateFlow(false)
    val canRedo: StateFlow<Boolean> = _canRedo.asStateFlow()

    private var exportJob: Job? = null
    private var bgPreviewJob: Job? = null

    val backgroundPresets: List<StudioBackgroundPreset> = segmentationEngine.availablePresets()

    fun updatePlayhead(ms: Long) {
        _playheadMs.value = ms.coerceAtLeast(0L)
    }

    fun selectClip(clipId: String?) {
        _selectedClipId.value = clipId
    }

    fun openProject(projectId: String) {
        viewModelScope.launch {
            val proj = repository.getProject(projectId) ?: return@launch
            undoStack.clear()
            redoStack.clear()
            _canUndo.value = false
            _canRedo.value = false
            _activeProject.value = proj
            _selectedClipId.value = proj.clips.firstOrNull()?.id
            _playheadMs.value = 0L
            liveAudioProcessor.config = proj.audioConfig
            loadProjectMediaCaches(proj)
        }
    }

    fun importNewVideo(uri: Uri, name: String? = null, onOpened: (String) -> Unit) {
        viewModelScope.launch {
            _importState.value = AsyncActionState.Loading("Importing video & extracting metadata...")
            val result = mediaImporter.importVideoToNewProject(uri, name)
            result.onSuccess { project ->
                repository.saveProject(project)
                undoStack.clear()
                redoStack.clear()
                _canUndo.value = false
                _canRedo.value = false
                _activeProject.value = project
                _selectedClipId.value = project.clips.firstOrNull()?.id
                _playheadMs.value = 0L
                liveAudioProcessor.config = project.audioConfig
                _importState.value = AsyncActionState.Success("Imported ${project.name}")
                loadProjectMediaCaches(project)
                if (settings.value.proxyEditingEnabled) {
                    mediaImporter.generateProxyAsync(project) { proxyPath ->
                        if (proxyPath != null) {
                            viewModelScope.launch {
                                val latest = _activeProject.value ?: return@launch
                                if (latest.id == project.id) {
                                    val updated = latest.copy(proxyPath = proxyPath)
                                    _activeProject.value = updated
                                    repository.saveProject(updated)
                                }
                            }
                        }
                    }
                }
                onOpened(project.id)
            }.onFailure { err ->
                Log.e(TAG, "Import failed", err)
                _importState.value = AsyncActionState.Error(err.localizedMessage ?: "Video import failed.")
            }
        }
    }

    private fun loadProjectMediaCaches(project: StudioProject) {
        viewModelScope.launch {
            _filmstripFrames.value = mediaImporter.extractFilmstrip(project.sourceUri, project.durationMs, 10)
        }
        viewModelScope.launch {
            AudioAnalyzer.analyzeAudioEnvelope(getApplication(), project.sourceUri)
                .onSuccess { _audioAnalysis.value = it }
                .onFailure { Log.w(TAG, "Waveform scan skipped: ${it.message}") }
        }
        refreshBackgroundPreview(project.backgroundConfig, 0L)
    }

    private fun mutateProject(recordUndo: Boolean = true, transform: (StudioProject) -> StudioProject) {
        val current = _activeProject.value ?: return
        val next = transform(current).copy(updatedAt = System.currentTimeMillis())
        if (next == current) return
        if (recordUndo) {
            undoStack.addLast(current)
            if (undoStack.size > 30) undoStack.removeFirst()
            redoStack.clear()
            _canUndo.value = undoStack.isNotEmpty()
            _canRedo.value = false
        }
        _activeProject.value = next
        liveAudioProcessor.config = next.audioConfig
        viewModelScope.launch { repository.saveProject(next) }
    }

    fun undo() {
        val prev = undoStack.removeLastOrNull() ?: return
        _activeProject.value?.let { redoStack.addLast(it) }
        _activeProject.value = prev
        _canUndo.value = undoStack.isNotEmpty()
        _canRedo.value = redoStack.isNotEmpty()
        liveAudioProcessor.config = prev.audioConfig
        viewModelScope.launch { repository.saveProject(prev) }
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        _activeProject.value?.let { undoStack.addLast(it) }
        _activeProject.value = next
        _canUndo.value = undoStack.isNotEmpty()
        _canRedo.value = redoStack.isNotEmpty()
        liveAudioProcessor.config = next.audioConfig
        viewModelScope.launch { repository.saveProject(next) }
    }

    fun renameProject(id: String, name: String) {
        viewModelScope.launch {
            repository.renameProject(id, name)
            if (_activeProject.value?.id == id && name.isNotBlank()) {
                _activeProject.value = _activeProject.value?.copy(name = name.trim())
            }
        }
    }

    fun duplicateProject(id: String) {
        viewModelScope.launch { repository.duplicateProject(id) }
    }

    fun deleteProject(id: String) {
        viewModelScope.launch {
            repository.deleteProject(id)
            if (_activeProject.value?.id == id) {
                _activeProject.value = null
                _filmstripFrames.value = emptyList()
                _bgPreview.value = BackgroundPreviewFrames()
                _audioAnalysis.value = null
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        exportJob?.cancel()
        bgPreviewJob?.cancel()
        exportEngine.cancelExport()
        val oldStrip = _filmstripFrames.value
        _filmstripFrames.value = emptyList()
        oldStrip.forEach { runCatching { if (!it.isRecycled) it.recycle() } }
        val oldBg = _bgPreview.value
        _bgPreview.value = BackgroundPreviewFrames()
        runCatching { oldBg.original?.let { if (!it.isRecycled) it.recycle() } }
        runCatching { oldBg.composited?.let { if (!it.isRecycled) it.recycle() } }
    }

    // --- Timeline & Multi-Track Editing ---

    fun updateAspectRatio(option: AspectRatioOption) = mutateProject { proj ->
        proj.copy(aspectRatio = option, exportConfig = proj.exportConfig.copy(aspectRatio = option))
    }

    fun splitSelectedClipAtPlayhead() {
        val proj = _activeProject.value ?: return
        val targetId = _selectedClipId.value ?: proj.clips.firstOrNull()?.id ?: return
        val clipIdx = proj.clips.indexOfFirst { it.id == targetId }
        if (clipIdx < 0) return
        val clip = proj.clips[clipIdx]
        val localOffsetMs = ((_playheadMs.value - clip.timelineStartMs) * clip.speed).toLong()
        val splitSourceMs = clip.trimStartMs + localOffsetMs
        if (splitSourceMs <= clip.trimStartMs + 250L || splitSourceMs >= clip.trimEndMs - 250L) return

        val firstHalf = clip.copy(trimEndMs = splitSourceMs)
        val secondHalf = clip.copy(
            id = UUID.randomUUID().toString(),
            title = "${clip.title} (Split)",
            trimStartMs = splitSourceMs,
            timelineStartMs = clip.timelineStartMs + firstHalf.activeDurationMs
        )
        val updatedClips = proj.clips.toMutableList().apply {
            set(clipIdx, firstHalf)
            add(clipIdx + 1, secondHalf)
        }
        mutateProject { it.copy(clips = recomputeClipTimeline(updatedClips)) }
        _selectedClipId.value = secondHalf.id
    }

    fun freezeSelectedClipAtPlayhead(freezeDurationMs: Long = 2000L) {
        val proj = _activeProject.value ?: return
        val targetId = _selectedClipId.value ?: proj.clips.firstOrNull()?.id ?: return
        val clipIdx = proj.clips.indexOfFirst { it.id == targetId }
        if (clipIdx < 0) return
        val clip = proj.clips[clipIdx]
        if (clip.isImage) return

        viewModelScope.launch {
            val dir = File(getApplication<Application>().filesDir, "projects/${proj.id}").apply { mkdirs() }
            val freezeFile = File(dir, "freeze_${System.currentTimeMillis()}.jpg")
            val localOffsetMs = ((_playheadMs.value - clip.timelineStartMs) * clip.speed).toLong()
            val sampleSourceMs = (clip.trimStartMs + localOffsetMs).coerceIn(clip.trimStartMs, clip.trimEndMs)

            val frame = withContext(Dispatchers.IO) {
                mediaImporter.extractFrameAt(clip.uri, sampleSourceMs, maxDim = 1080)
                    ?: Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            }
            withContext(Dispatchers.IO) {
                FileOutputStream(freezeFile).use { out ->
                    frame.compress(Bitmap.CompressFormat.JPEG, 92, out)
                }
                if (!frame.isRecycled) frame.recycle()
            }

            val freezeClip = ClipItem(
                uri = Uri.fromFile(freezeFile).toString(),
                title = "Freeze ${sampleSourceMs / 1000f}s",
                trackType = com.example.core.model.TrackType.IMAGE,
                sourceDurationMs = freezeDurationMs,
                trimStartMs = 0L,
                trimEndMs = freezeDurationMs,
                isImage = true
            )

            val updatedClips = proj.clips.toMutableList()
            if (sampleSourceMs > clip.trimStartMs + 250L && sampleSourceMs < clip.trimEndMs - 250L) {
                val firstHalf = clip.copy(trimEndMs = sampleSourceMs, freezeFrameAtMs = sampleSourceMs)
                val secondHalf = clip.copy(
                    id = UUID.randomUUID().toString(),
                    title = "${clip.title} (Resume)",
                    trimStartMs = sampleSourceMs
                )
                updatedClips[clipIdx] = firstHalf
                updatedClips.add(clipIdx + 1, freezeClip)
                updatedClips.add(clipIdx + 2, secondHalf)
            } else {
                updatedClips[clipIdx] = clip.copy(freezeFrameAtMs = sampleSourceMs)
                updatedClips.add(clipIdx + 1, freezeClip)
            }
            mutateProject { it.copy(clips = recomputeClipTimeline(updatedClips)) }
            _selectedClipId.value = freezeClip.id
        }
    }

    fun updateSelectedClip(transform: (ClipItem) -> ClipItem) {
        val targetId = _selectedClipId.value ?: return
        mutateProject { proj ->
            val updated = proj.clips.map { if (it.id == targetId) transform(it) else it }
            proj.copy(clips = recomputeClipTimeline(updated))
        }
    }

    fun duplicateSelectedClip() {
        val proj = _activeProject.value ?: return
        val targetId = _selectedClipId.value ?: return
        val idx = proj.clips.indexOfFirst { it.id == targetId }
        if (idx < 0) return
        val copy = proj.clips[idx].copy(id = UUID.randomUUID().toString(), title = "${proj.clips[idx].title} Copy")
        val updated = proj.clips.toMutableList().apply { add(idx + 1, copy) }
        mutateProject { it.copy(clips = recomputeClipTimeline(updated)) }
        _selectedClipId.value = copy.id
    }

    fun deleteSelectedClip() {
        val proj = _activeProject.value ?: return
        val targetId = _selectedClipId.value ?: return
        if (proj.clips.size <= 1) return
        val updated = proj.clips.filterNot { it.id == targetId }
        mutateProject { it.copy(clips = recomputeClipTimeline(updated)) }
        _selectedClipId.value = updated.firstOrNull()?.id
    }

    fun addOverlayAsset(uri: Uri, isImage: Boolean) {
        val proj = _activeProject.value ?: return
        viewModelScope.launch {
            mediaImporter.importOverlayOrClip(proj.id, uri, isImage).onSuccess { clip ->
                val placed = clip.copy(timelineStartMs = _playheadMs.value)
                mutateProject { it.copy(overlayClips = it.overlayClips + placed) }
            }
        }
    }

    fun addClipToMainTrack(uri: Uri, isImage: Boolean) {
        val proj = _activeProject.value ?: return
        viewModelScope.launch {
            mediaImporter.importOverlayOrClip(proj.id, uri, isImage).onSuccess { clip ->
                mutateProject { it.copy(clips = recomputeClipTimeline(it.clips + clip)) }
            }
        }
    }

    private fun recomputeClipTimeline(clips: List<ClipItem>): List<ClipItem> {
        var cursor = 0L
        return clips.map { c ->
            val updated = c.copy(timelineStartMs = cursor)
            cursor += updated.activeDurationMs
            updated
        }
    }

    // --- AI Background Replacement & Relighting ---

    fun updateBackgroundConfig(transform: (BackgroundStudioConfig) -> BackgroundStudioConfig) {
        val current = _activeProject.value ?: return
        val nextCfg = transform(current.backgroundConfig)
        mutateProject(recordUndo = false) { it.copy(backgroundConfig = nextCfg) }
        refreshBackgroundPreview(nextCfg, _playheadMs.value)
    }

    fun refreshBackgroundPreview(config: BackgroundStudioConfig? = null, frameTimeMs: Long = _playheadMs.value) {
        val proj = _activeProject.value ?: return
        val cfg = config ?: proj.backgroundConfig
        bgPreviewJob?.cancel()
        bgPreviewJob = viewModelScope.launch {
            _bgPreview.value = _bgPreview.value.copy(isProcessing = true, error = null)
            try {
                val frame = mediaImporter.extractFrameAt(proj.sourceUri, frameTimeMs, maxDim = 640)
                if (frame == null) {
                    _bgPreview.value = _bgPreview.value.copy(isProcessing = false, error = "Unable to decode video frame.")
                    return@launch
                }
                if (!cfg.enabled || cfg.category == BackgroundCategory.NONE) {
                    _bgPreview.value = BackgroundPreviewFrames(original = frame, composited = frame, isProcessing = false)
                    return@launch
                }
                val bgPlate = withContext(Dispatchers.IO) {
                    segmentationEngine.loadBackgroundBitmap(cfg, frame.width, frame.height)
                }
                val composited = segmentationEngine.compositeFrame(
                    foregroundFrame = frame,
                    backgroundPlate = bgPlate,
                    config = cfg,
                    streamMode = false,
                    colorConfig = proj.colorConfig
                )
                bgPlate.recycle()
                _bgPreview.value = BackgroundPreviewFrames(
                    original = frame,
                    composited = composited,
                    isProcessing = false,
                    error = null
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Background preview failed", e)
                _bgPreview.value = _bgPreview.value.copy(
                    isProcessing = false,
                    error = e.localizedMessage ?: "Segmentation failed."
                )
            }
        }
    }

    fun importCustomBackground(uri: Uri) {
        val proj = _activeProject.value ?: return
        viewModelScope.launch {
            mediaImporter.importCustomImageFile(proj.id, uri, "custom_bg").onSuccess { path ->
                updateBackgroundConfig {
                    it.copy(
                        enabled = true,
                        category = BackgroundCategory.CUSTOM_UPLOAD,
                        customImagePath = path
                    )
                }
            }
        }
    }

    fun generateAiBackground(prompt: String) {
        val proj = _activeProject.value ?: return
        if (prompt.isBlank()) return
        viewModelScope.launch {
            _aiBgGenState.value = AsyncActionState.Loading("Generating realistic studio background (30–60s)...")
            geminiRepo.generateStudioBackgroundBitmap(prompt)
                .onSuccess { bmp ->
                    val dest = File(File(getApplication<Application>().filesDir, "projects/${proj.id}").apply { mkdirs() }, "ai_bg_${System.currentTimeMillis()}.jpg")
                    withContext(Dispatchers.IO) {
                        FileOutputStream(dest).use { out -> bmp.compress(Bitmap.CompressFormat.JPEG, 92, out) }
                    }
                    _aiBgGenState.value = AsyncActionState.Success("AI studio background generated!")
                    updateBackgroundConfig {
                        it.copy(
                            enabled = true,
                            category = BackgroundCategory.AI_GENERATED,
                            aiPrompt = prompt,
                            customImagePath = dest.absolutePath
                        )
                    }
                }
                .onFailure { err ->
                    Log.e(TAG, "AI background generation failed", err)
                    _aiBgGenState.value = AsyncActionState.Error(err.localizedMessage ?: "AI background generation failed.")
                }
        }
    }

    // --- Color Grading & Video Enhancement ---

    fun updateColorConfig(transform: (ColorGradingConfig) -> ColorGradingConfig) {
        mutateProject(recordUndo = false) { it.copy(colorConfig = transform(it.colorConfig)) }
    }

    fun applyColorPreset(preset: ColorPresetItem) {
        mutateProject { it.copy(colorConfig = preset.config) }
    }

    fun saveCurrentAsColorPreset(name: String) {
        val cfg = _activeProject.value?.colorConfig ?: return
        viewModelScope.launch { repository.saveCustomColorPreset(name, cfg) }
    }

    fun importCubeLut(uri: Uri) {
        val proj = _activeProject.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val resolver = getApplication<Application>().contentResolver
            val dir = File(getApplication<Application>().filesDir, "projects/${proj.id}").apply { mkdirs() }
            val lutFile = File(dir, "custom_${System.currentTimeMillis()}.cube")
            runCatching {
                resolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(lutFile).use { out -> input.copyTo(out) }
                } ?: error("Cannot read .cube file")
                lutFile.inputStream().use { CubeLutParser.parse(it, "Custom LUT").getOrThrow() }
            }.onSuccess { parsed ->
                withContext(Dispatchers.Main) {
                    updateColorConfig {
                        it.copy(customLutPath = lutFile.absolutePath, customLutName = parsed.title)
                    }
                }
            }.onFailure { err ->
                Log.e(TAG, "LUT parse error", err)
            }
        }
    }

    fun updateEnhanceConfig(transform: (VideoEnhanceConfig) -> VideoEnhanceConfig) {
        mutateProject(recordUndo = false) { it.copy(enhanceConfig = transform(it.enhanceConfig)) }
    }

    // --- Silence Remover & Speech Mistake Editor ---

    fun updateSilenceConfig(transform: (SilenceEditorConfig) -> SilenceEditorConfig) {
        mutateProject(recordUndo = false) { it.copy(silenceConfig = transform(it.silenceConfig)) }
        rescanSilenceSegments()
    }

    fun rescanSilenceSegments() {
        val proj = _activeProject.value ?: return
        viewModelScope.launch {
            _silenceState.value = AsyncActionState.Loading("Analyzing speech & silence energy...")
            val analysis = _audioAnalysis.value ?: AudioAnalyzer.analyzeAudioEnvelope(getApplication(), proj.sourceUri).getOrNull()
            if (analysis == null || analysis.windowDbValues.isEmpty()) {
                _silenceState.value = AsyncActionState.Error("No audio stream found to analyze.")
                return@launch
            }
            _audioAnalysis.value = analysis
            val detected = AudioAnalyzer.detectSilenceSegments(analysis, proj.silenceConfig)
            mutateProject(recordUndo = false) { it.copy(silenceSegments = detected) }
            _silenceState.value = AsyncActionState.Success("Detected ${detected.size} silent/pause segments.")
        }
    }

    fun autoCalibrateSilenceThreshold() {
        val proj = _activeProject.value ?: return
        viewModelScope.launch {
            _silenceState.value = AsyncActionState.Loading("Calibrating noise floor...")
            val analysis = _audioAnalysis.value
                ?: AudioAnalyzer.analyzeAudioEnvelope(getApplication(), proj.sourceUri).getOrNull()
            if (analysis == null || analysis.windowDbValues.isEmpty()) {
                _silenceState.value = AsyncActionState.Error("No audio stream found to calibrate.")
                return@launch
            }
            _audioAnalysis.value = analysis
            val suggestedDb = AudioAnalyzer.estimateSuggestedThresholdDb(analysis)
            val newCfg = proj.silenceConfig.copy(thresholdDb = suggestedDb)
            val detected = AudioAnalyzer.detectSilenceSegments(analysis, newCfg)
            mutateProject(recordUndo = false) { it.copy(silenceConfig = newCfg, silenceSegments = detected) }
            _silenceState.value = AsyncActionState.Success(
                "Calibrated to ${suggestedDb.toInt()} dB • Found ${detected.size} segments."
            )
        }
    }

    fun toggleSilenceSegmentRemoval(segmentId: String) {
        mutateProject { proj ->
            proj.copy(
                silenceSegments = proj.silenceSegments.map {
                    if (it.id == segmentId) it.copy(removeSelected = !it.removeSelected) else it
                }
            )
        }
    }

    fun applySelectedSilenceCuts() {
        val proj = _activeProject.value ?: return
        val removedMistakes = proj.captions.filter { it.markedForRemoval }
        val mergedIntervals = AudioAnalyzer.buildMergedRemovalIntervals(proj.silenceSegments, removedMistakes)
        val removedMs = mergedIntervals.sumOf { (s, e) -> (e - s).coerceAtLeast(0L) }
        val newClips = AudioAnalyzer.applySilenceCutsToClips(
            sourceUri = proj.sourceUri,
            title = proj.name,
            totalDurationMs = proj.durationMs.coerceAtLeast(1000L),
            silenceSegments = proj.silenceSegments,
            removedMistakeCaptions = removedMistakes
        )
        val recalculatedCaptions = AudioAnalyzer.recalculateCaptionsAfterCuts(
            captions = proj.captions,
            removedSilences = proj.silenceSegments,
            removedMistakeCaptions = removedMistakes
        )
        val recalculatedBRoll = AudioAnalyzer.recalculateBRollAfterCuts(
            bRollItems = proj.bRollItems,
            removedSilences = proj.silenceSegments,
            removedMistakeCaptions = removedMistakes
        )
        mutateProject {
            it.copy(
                clips = newClips,
                captions = recalculatedCaptions,
                bRollItems = recalculatedBRoll
            )
        }
        _selectedClipId.value = newClips.firstOrNull()?.id
        val savedSec = removedMs / 1000f
        _silenceState.value = AsyncActionState.Success(
            "Cut ${String.format(java.util.Locale.US, "%.1f", savedSec)}s across ${newClips.size} speech clips & synced captions + B-roll."
        )
    }

    // --- Auto Captions & Speech Mistake Review ---

    fun generateAutoCaptions(languageMode: String) {
        val proj = _activeProject.value ?: return
        viewModelScope.launch {
            _captionGenState.value = AsyncActionState.Loading("Extracting audio & transcribing via AI ($languageMode)...")
            val wavResult = AudioAnalyzer.extractCompactWavForGemini(getApplication(), proj.sourceUri)
            wavResult.onFailure { err ->
                _captionGenState.value = AsyncActionState.Error(err.localizedMessage ?: "Audio extraction failed.")
                return@launch
            }
            val wavBytes = wavResult.getOrThrow()
            geminiRepo.transcribeAudioWithTimestamps(
                wavBytes = wavBytes,
                languageMode = languageMode,
                maxDurationMs = proj.durationMs.takeIf { it > 0L }
            )
                .onSuccess { output ->
                    mutateProject {
                        it.copy(
                            captions = output.segments,
                            detectedLanguage = output.detectedLanguage
                        )
                    }
                    _captionGenState.value = AsyncActionState.Success(
                        "Transcribed ${output.segments.size} segments (${output.detectedLanguage})."
                    )
                }
                .onFailure { err ->
                    Log.e(TAG, "Gemini transcription failed", err)
                    _captionGenState.value = AsyncActionState.Error(err.localizedMessage ?: "Transcription failed.")
                }
        }
    }

    fun convertCaptionsScript(targetLanguageMode: String) {
        val proj = _activeProject.value ?: return
        if (proj.captions.isEmpty()) return
        viewModelScope.launch {
            _captionGenState.value = AsyncActionState.Loading("Converting captions to $targetLanguageMode...")
            geminiRepo.convertCaptionsScript(proj.captions, targetLanguageMode)
                .onSuccess { converted ->
                    val langCode = when (targetLanguageMode) {
                        "Hindi" -> "hi"
                        "Hinglish" -> "hi-Latn"
                        else -> "en"
                    }
                    mutateProject {
                        it.copy(captions = converted, detectedLanguage = langCode)
                    }
                    _captionGenState.value = AsyncActionState.Success("Converted ${converted.size} captions to $targetLanguageMode.")
                }
                .onFailure { err ->
                    _captionGenState.value = AsyncActionState.Error(err.localizedMessage ?: "Script conversion failed.")
                }
        }
    }

    fun addManualCaptionSegment(startMs: Long, endMs: Long, text: String, language: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val safeStart = startMs.coerceAtLeast(0L)
        val safeEnd = endMs.coerceAtLeast(safeStart + 400L)
        val words = GeminiStudioRepository.synthesizeWordTimings(clean, safeStart, safeEnd)
        val segment = CaptionSegment(
            startMs = safeStart,
            endMs = safeEnd,
            text = clean,
            language = language,
            words = words
        )
        mutateProject { proj ->
            proj.copy(captions = (proj.captions + segment).sortedBy { it.startMs })
        }
    }

    fun deleteCaptionSegment(segmentId: String) {
        mutateProject { proj ->
            proj.copy(captions = proj.captions.filterNot { it.id == segmentId })
        }
    }

    fun updateCaptionSegment(segmentId: String, newText: String, newStartMs: Long, newEndMs: Long) {
        val safeStart = newStartMs.coerceAtLeast(0L)
        val safeEnd = newEndMs.coerceAtLeast(safeStart + 200L)
        mutateProject { proj ->
            proj.copy(
                captions = proj.captions.map { seg ->
                    if (seg.id == segmentId) {
                        seg.copy(
                            text = newText,
                            startMs = safeStart,
                            endMs = safeEnd,
                            words = GeminiStudioRepository.synthesizeWordTimings(newText, safeStart, safeEnd)
                        )
                    } else seg
                }.sortedBy { it.startMs }
            )
        }
    }

    fun updateCaptionWord(segmentId: String, wordId: String, newWord: String, startMs: Long, endMs: Long) {
        mutateProject { proj ->
            proj.copy(
                captions = proj.captions.map { seg ->
                    if (seg.id != segmentId) seg
                    else {
                        val updatedWords = seg.words.map { w ->
                            if (w.id == wordId) w.copy(text = newWord, startMs = startMs, endMs = endMs.coerceAtLeast(startMs + 50L))
                            else w
                        }
                        seg.copy(words = updatedWords, text = updatedWords.joinToString(" ") { it.text })
                    }
                }
            )
        }
    }

    fun toggleCaptionMistakeRemoval(segmentId: String) {
        mutateProject { proj ->
            proj.copy(
                captions = proj.captions.map {
                    if (it.id == segmentId) it.copy(markedForRemoval = !it.markedForRemoval) else it
                }
            )
        }
    }

    fun updateCaptionStyle(transform: (CaptionStyleConfig) -> CaptionStyleConfig) {
        mutateProject(recordUndo = false) { it.copy(captionStyle = transform(it.captionStyle)) }
    }

    fun exportSubtitlesToFile(asVtt: Boolean): Result<File> {
        val proj = _activeProject.value ?: return Result.failure(IllegalStateException("No active project"))
        return runCatching {
            val content = if (asVtt) CaptionRenderer.exportVtt(proj.captions) else CaptionRenderer.exportSrt(proj.captions)
            val ext = if (asVtt) "vtt" else "srt"
            val dir = File(getApplication<Application>().filesDir, "projects/${proj.id}").apply { mkdirs() }
            val file = File(dir, "${proj.name.replace(Regex("[^A-Za-z0-9_-]"), "_")}.$ext")
            file.writeText(content)
            file
        }
    }

    // --- AI Automatic B-Roll & Stock Media ---

    fun analyzeAndSuggestBRoll() {
        val proj = _activeProject.value ?: return
        viewModelScope.launch {
            _bRollState.value = AsyncActionState.Loading("Understanding spoken context for B-roll...")
            geminiRepo.analyzeBRollOpportunities(proj.captions)
                .onSuccess { suggestions ->
                    mutateProject { it.copy(bRollItems = suggestions) }
                    _bRollState.value = AsyncActionState.Success("Generated ${suggestions.size} context-aware B-roll slots.")
                }
                .onFailure { err ->
                    _bRollState.value = AsyncActionState.Error(err.localizedMessage ?: "B-roll analysis failed.")
                }
        }
    }

    fun searchStockForQuery(query: String) {
        val s = settings.value
        viewModelScope.launch {
            _bRollState.value = AsyncActionState.Loading("Searching stock footage for \"$query\"...")
            stockRepo.searchStockMedia(query, s.pexelsApiKey, s.pixabayApiKey, s.unsplashAccessKey)
                .onSuccess { candidates ->
                    _stockCandidates.value = candidates
                    _bRollState.value = AsyncActionState.Success("Found ${candidates.size} licensed stock assets.")
                }
                .onFailure { err ->
                    _stockCandidates.value = emptyList()
                    _bRollState.value = AsyncActionState.Error(err.localizedMessage ?: "Stock search failed.")
                }
        }
    }

    fun clearBRollSearchResults() {
        _stockCandidates.value = emptyList()
    }

    fun assignStockToBRoll(bRollId: String, candidate: StockMediaCandidate) {
        val proj = _activeProject.value ?: return
        viewModelScope.launch {
            _bRollState.value = AsyncActionState.Loading("Downloading ${if (candidate.isVideo) "video clip" else "image"} from ${candidate.provider}...")
            val ext = if (candidate.isVideo) "mp4" else "jpg"
            val destFile = File(getApplication<Application>().filesDir, "projects/${proj.id}/broll_${bRollId}_${System.currentTimeMillis()}.$ext")
            val downloadedPath = stockRepo.downloadAssetToFile(candidate.mediaUrl, destFile)
                .map { it.absolutePath }
                .getOrNull()

            mutateProject { p ->
                p.copy(
                    bRollItems = p.bRollItems.map { item ->
                        if (item.id == bRollId) {
                            item.copy(
                                title = candidate.title,
                                mediaUrl = candidate.mediaUrl,
                                thumbnailUrl = candidate.thumbnailUrl,
                                localPath = downloadedPath,
                                isVideo = candidate.isVideo,
                                sourceProvider = candidate.provider,
                                licenseText = candidate.licenseText,
                                attributionUrl = candidate.attributionUrl,
                                status = BRollStatus.APPROVED
                            )
                        } else item
                    }
                )
            }
            _bRollState.value = if (downloadedPath != null) {
                AsyncActionState.Success("Downloaded & approved \"${candidate.title}\" (${candidate.provider}).")
            } else {
                AsyncActionState.Error("Saved link, but offline caching failed—check network before export.")
            }
        }
    }

    fun addStockAsNewBRoll(startMs: Long, candidate: StockMediaCandidate) {
        val proj = _activeProject.value ?: return
        val slot = BRollItem(
            keyword = candidate.title.ifBlank { "Stock Cutaway" },
            searchQuery = candidate.title,
            rationale = "Direct stock search cutaway at playhead",
            startMs = startMs.coerceAtLeast(0L),
            durationMs = 2800L,
            title = candidate.title,
            mediaUrl = candidate.mediaUrl,
            thumbnailUrl = candidate.thumbnailUrl,
            isVideo = candidate.isVideo,
            sourceProvider = candidate.provider,
            licenseText = candidate.licenseText,
            attributionUrl = candidate.attributionUrl,
            status = BRollStatus.APPROVED
        )
        mutateProject { p ->
            p.copy(bRollItems = (p.bRollItems + slot).sortedBy { it.startMs })
        }
        assignStockToBRoll(slot.id, candidate)
    }

    fun assignLocalMediaToBRoll(bRollId: String, uri: Uri) {
        val proj = _activeProject.value ?: return
        viewModelScope.launch {
            _bRollState.value = AsyncActionState.Loading("Importing local cutaway media...")
            mediaImporter.importCustomMediaFile(proj.id, uri, "broll")
                .onSuccess { (path, detectedIsVideo) ->
                    mutateProject { p ->
                        p.copy(
                            bRollItems = p.bRollItems.map { item ->
                                if (item.id == bRollId) {
                                    item.copy(
                                        localPath = path,
                                        isVideo = detectedIsVideo,
                                        sourceProvider = "User Upload",
                                        licenseText = "Personal / User-Licensed Asset",
                                        status = BRollStatus.APPROVED
                                    )
                                } else item
                            }
                        )
                    }
                    _bRollState.value = AsyncActionState.Success(
                        "Imported local ${if (detectedIsVideo) "video" else "image"} cutaway."
                    )
                }
                .onFailure { err ->
                    _bRollState.value = AsyncActionState.Error(err.localizedMessage ?: "Failed to import B-roll asset.")
                }
        }
    }

    fun addManualBRollSlot(startMs: Long, keyword: String, searchQuery: String) {
        val cleanKeyword = keyword.trim().ifBlank { "Custom Cutaway" }
        val cleanQuery = searchQuery.trim().ifBlank { cleanKeyword }
        val slot = BRollItem(
            keyword = cleanKeyword,
            searchQuery = cleanQuery,
            rationale = "Creator-placed cutaway at playhead",
            startMs = startMs.coerceAtLeast(0L),
            durationMs = 2800L,
            title = cleanKeyword,
            status = BRollStatus.SUGGESTED
        )
        mutateProject { proj ->
            proj.copy(bRollItems = (proj.bRollItems + slot).sortedBy { it.startMs })
        }
    }

    fun deleteBRollSlot(bRollId: String) {
        mutateProject { proj ->
            proj.copy(bRollItems = proj.bRollItems.filterNot { it.id == bRollId })
        }
    }

    fun updateBRollStatus(bRollId: String, status: BRollStatus) {
        mutateProject { proj ->
            proj.copy(
                bRollItems = proj.bRollItems.map {
                    if (it.id == bRollId) it.copy(status = status) else it
                }
            )
        }
    }

    fun updateBRollItem(bRollId: String, transform: (BRollItem) -> BRollItem) {
        mutateProject(recordUndo = false) { proj ->
            proj.copy(
                bRollItems = proj.bRollItems.map { if (it.id == bRollId) transform(it) else it }
            )
        }
    }

    // --- Audio Studio ---

    fun updateAudioConfig(transform: (AudioStudioConfig) -> AudioStudioConfig) {
        mutateProject(recordUndo = false) { it.copy(audioConfig = transform(it.audioConfig)) }
    }

    fun importBackgroundMusic(uri: Uri) {
        val proj = _activeProject.value ?: return
        viewModelScope.launch {
            mediaImporter.importAudioFile(proj.id, uri).onSuccess { (audioUri, title) ->
                updateAudioConfig { it.copy(musicUri = audioUri, musicTitle = title) }
            }
        }
    }

    // --- Export Engine ---

    fun updateExportConfig(transform: (ExportConfig) -> ExportConfig) {
        mutateProject(recordUndo = false) { it.copy(exportConfig = transform(it.exportConfig)) }
    }

    fun startExport() {
        val proj = _activeProject.value ?: return
        exportJob?.cancel()
        exportJob = viewModelScope.launch {
            _exportState.value = ExportState.Preparing("Initializing Media3 hardware pipeline...", 0.02f)
            val result = exportEngine.exportProjectToMp4(proj) { st ->
                _exportState.value = st
            }
            if (result is ExportState.Completed) {
                mutateProject(recordUndo = false) { it.copy(lastExportPath = result.outputPath) }
                repository.recordExport(
                    ExportHistoryEntity(
                        id = UUID.randomUUID().toString(),
                        projectId = proj.id,
                        projectName = proj.name,
                        outputPath = result.outputPath,
                        fileSizeBytes = result.fileSizeBytes,
                        resolutionLabel = "${proj.exportConfig.resolution.label} • ${proj.exportConfig.fps}fps",
                        codecLabel = proj.exportConfig.codec.label,
                        status = "COMPLETED",
                        errorMessage = null,
                        createdAt = System.currentTimeMillis()
                    )
                )
            } else if (result is ExportState.Failed) {
                repository.recordExport(
                    ExportHistoryEntity(
                        id = UUID.randomUUID().toString(),
                        projectId = proj.id,
                        projectName = proj.name,
                        outputPath = "",
                        fileSizeBytes = 0L,
                        resolutionLabel = proj.exportConfig.resolution.label,
                        codecLabel = proj.exportConfig.codec.label,
                        status = "FAILED",
                        errorMessage = result.message,
                        createdAt = System.currentTimeMillis()
                    )
                )
            }
        }
    }

    fun cancelExport() {
        exportEngine.cancelExport()
        exportJob?.cancel()
        _exportState.value = ExportState.Cancelled
    }

    fun enqueueBackgroundExportWork() {
        val proj = _activeProject.value ?: return
        VideoExportEngine.enqueueBackgroundExport(getApplication(), proj.id)
    }

    fun updateSettings(transform: (StudioSettings) -> StudioSettings) {
        viewModelScope.launch { preferences.updateSettings(transform) }
    }
}

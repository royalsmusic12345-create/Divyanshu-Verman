package com.example.core.data

import com.example.core.model.ColorGradingConfig
import com.example.core.model.ColorPresetItem
import com.example.core.model.StudioProject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

class ProjectRepository(
    private val projectDao: ProjectDao,
    private val colorPresetDao: ColorPresetDao,
    private val exportHistoryDao: ExportHistoryDao
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val projectsFlow: Flow<List<StudioProject>> = projectDao.observeAll().map { entities ->
        entities.mapNotNull { entity ->
            runCatching { json.decodeFromString<StudioProject>(entity.payloadJson) }.getOrNull()
        }
    }

    val customColorPresetsFlow: Flow<List<ColorPresetItem>> = colorPresetDao.observeAll().map { list ->
        list.mapNotNull { entity ->
            runCatching {
                val cfg = json.decodeFromString<ColorGradingConfig>(entity.configJson)
                ColorPresetItem(id = entity.id, name = entity.name, config = cfg, isCustom = true)
            }.getOrNull()
        }
    }

    val exportHistoryFlow: Flow<List<ExportHistoryEntity>> = exportHistoryDao.observeAll()

    suspend fun getProject(id: String): StudioProject? {
        val entity = projectDao.getById(id) ?: return null
        return runCatching { json.decodeFromString<StudioProject>(entity.payloadJson) }.getOrNull()
    }

    suspend fun saveProject(project: StudioProject) {
        val updated = project.copy(updatedAt = System.currentTimeMillis())
        val payload = json.encodeToString(updated)
        projectDao.upsert(
            ProjectEntity(
                id = updated.id,
                name = updated.name,
                payloadJson = payload,
                thumbnailPath = updated.thumbnailPath,
                durationMs = updated.durationMs,
                aspectRatioLabel = updated.aspectRatio.label,
                updatedAt = updated.updatedAt
            )
        )
    }

    suspend fun renameProject(id: String, newName: String) {
        val existing = getProject(id) ?: return
        val trimmed = newName.trim()
        if (trimmed.isNotEmpty()) {
            saveProject(existing.copy(name = trimmed))
        }
    }

    suspend fun duplicateProject(id: String): StudioProject? {
        val existing = getProject(id) ?: return null
        val now = System.currentTimeMillis()
        val copy = existing.copy(
            id = UUID.randomUUID().toString(),
            name = "${existing.name} (Copy)",
            createdAt = now,
            updatedAt = now,
            lastExportPath = null
        )
        saveProject(copy)
        return copy
    }

    suspend fun deleteProject(id: String) {
        projectDao.deleteById(id)
    }

    suspend fun saveCustomColorPreset(name: String, config: ColorGradingConfig) {
        val id = UUID.randomUUID().toString()
        val clean = config.copy(activePresetId = id)
        colorPresetDao.upsert(
            CustomColorPresetEntity(
                id = id,
                name = name.trim().ifEmpty { "Custom Grade" },
                configJson = json.encodeToString(clean),
                createdAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun deleteCustomColorPreset(id: String) {
        colorPresetDao.deleteById(id)
    }

    suspend fun recordExport(entity: ExportHistoryEntity) {
        exportHistoryDao.upsert(entity)
    }

    suspend fun deleteExportRecord(id: String) {
        exportHistoryDao.deleteById(id)
    }
}

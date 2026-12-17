package com.example.core.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.studioDataStore: DataStore<Preferences> by preferencesDataStore(name = "studio_settings")

data class StudioSettings(
    val proxyEditingEnabled: Boolean = true,
    val adaptivePreviewResolution: Boolean = true,
    val hardwareAccelerationEnabled: Boolean = true,
    val batteryThermalGuardEnabled: Boolean = true,
    val lowMemoryFallbackEnabled: Boolean = false,
    val aiProcessingQuality: String = "Balanced", // Fast, Balanced, High
    val pexelsApiKey: String = "",
    val pixabayApiKey: String = "",
    val unsplashAccessKey: String = "",
    val customCloudEndpoint: String = "",
    val cloudProviderMode: String = "Firebase AI Logic (Gemini)"
)

class StudioPreferences(private val context: Context) {
    private object Keys {
        val PROXY_EDITING = booleanPreferencesKey("proxy_editing")
        val ADAPTIVE_PREVIEW = booleanPreferencesKey("adaptive_preview")
        val HARDWARE_ACCEL = booleanPreferencesKey("hardware_accel")
        val BATTERY_GUARD = booleanPreferencesKey("battery_guard")
        val LOW_MEM_FALLBACK = booleanPreferencesKey("low_mem_fallback")
        val AI_QUALITY = stringPreferencesKey("ai_quality")
        val PEXELS_KEY = stringPreferencesKey("pexels_key")
        val PIXABAY_KEY = stringPreferencesKey("pixabay_key")
        val UNSPLASH_KEY = stringPreferencesKey("unsplash_key")
        val CLOUD_ENDPOINT = stringPreferencesKey("cloud_endpoint")
        val CLOUD_PROVIDER = stringPreferencesKey("cloud_provider")
    }

    val settingsFlow: Flow<StudioSettings> = context.studioDataStore.data.map { prefs ->
        StudioSettings(
            proxyEditingEnabled = prefs[Keys.PROXY_EDITING] ?: true,
            adaptivePreviewResolution = prefs[Keys.ADAPTIVE_PREVIEW] ?: true,
            hardwareAccelerationEnabled = prefs[Keys.HARDWARE_ACCEL] ?: true,
            batteryThermalGuardEnabled = prefs[Keys.BATTERY_GUARD] ?: true,
            lowMemoryFallbackEnabled = prefs[Keys.LOW_MEM_FALLBACK] ?: false,
            aiProcessingQuality = prefs[Keys.AI_QUALITY] ?: "Balanced",
            pexelsApiKey = prefs[Keys.PEXELS_KEY] ?: "",
            pixabayApiKey = prefs[Keys.PIXABAY_KEY] ?: "",
            unsplashAccessKey = prefs[Keys.UNSPLASH_KEY] ?: "",
            customCloudEndpoint = prefs[Keys.CLOUD_ENDPOINT] ?: "",
            cloudProviderMode = prefs[Keys.CLOUD_PROVIDER] ?: "Firebase AI Logic (Gemini)"
        )
    }

    suspend fun updateSettings(transform: (StudioSettings) -> StudioSettings) {
        context.studioDataStore.edit { prefs ->
            val current = StudioSettings(
                proxyEditingEnabled = prefs[Keys.PROXY_EDITING] ?: true,
                adaptivePreviewResolution = prefs[Keys.ADAPTIVE_PREVIEW] ?: true,
                hardwareAccelerationEnabled = prefs[Keys.HARDWARE_ACCEL] ?: true,
                batteryThermalGuardEnabled = prefs[Keys.BATTERY_GUARD] ?: true,
                lowMemoryFallbackEnabled = prefs[Keys.LOW_MEM_FALLBACK] ?: false,
                aiProcessingQuality = prefs[Keys.AI_QUALITY] ?: "Balanced",
                pexelsApiKey = prefs[Keys.PEXELS_KEY] ?: "",
                pixabayApiKey = prefs[Keys.PIXABAY_KEY] ?: "",
                unsplashAccessKey = prefs[Keys.UNSPLASH_KEY] ?: "",
                customCloudEndpoint = prefs[Keys.CLOUD_ENDPOINT] ?: "",
                cloudProviderMode = prefs[Keys.CLOUD_PROVIDER] ?: "Firebase AI Logic (Gemini)"
            )
            val updated = transform(current)
            prefs[Keys.PROXY_EDITING] = updated.proxyEditingEnabled
            prefs[Keys.ADAPTIVE_PREVIEW] = updated.adaptivePreviewResolution
            prefs[Keys.HARDWARE_ACCEL] = updated.hardwareAccelerationEnabled
            prefs[Keys.BATTERY_GUARD] = updated.batteryThermalGuardEnabled
            prefs[Keys.LOW_MEM_FALLBACK] = updated.lowMemoryFallbackEnabled
            prefs[Keys.AI_QUALITY] = updated.aiProcessingQuality
            prefs[Keys.PEXELS_KEY] = updated.pexelsApiKey
            prefs[Keys.PIXABAY_KEY] = updated.pixabayApiKey
            prefs[Keys.UNSPLASH_KEY] = updated.unsplashAccessKey
            prefs[Keys.CLOUD_ENDPOINT] = updated.customCloudEndpoint
            prefs[Keys.CLOUD_PROVIDER] = updated.cloudProviderMode
        }
    }
}

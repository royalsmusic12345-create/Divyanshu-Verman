package com.example.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
sealed interface StudioRoute {
    @Serializable data object Home : StudioRoute
    @Serializable data object MediaImport : StudioRoute
    @Serializable data object MainEditor : StudioRoute
    @Serializable data object BackgroundStudio : StudioRoute
    @Serializable data object ColorGrading : StudioRoute
    @Serializable data object SilenceRemover : StudioRoute
    @Serializable data object Captions : StudioRoute
    @Serializable data object BRoll : StudioRoute
    @Serializable data object AudioStudio : StudioRoute
    @Serializable data object Export : StudioRoute
    @Serializable data object ExportManager : StudioRoute
    @Serializable data object Settings : StudioRoute
}

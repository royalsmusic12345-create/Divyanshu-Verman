package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.core.firebase.configureAppCheck
import com.example.ui.StudioViewModel
import com.example.ui.navigation.StudioRoute
import com.example.ui.screens.AudioStudioScreen
import com.example.ui.screens.BRollScreen
import com.example.ui.screens.BackgroundStudioScreen
import com.example.ui.screens.CaptionsScreen
import com.example.ui.screens.ColorGradingScreen
import com.example.ui.screens.ExportManagerScreen
import com.example.ui.screens.ExportScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.MainEditorScreen
import com.example.ui.screens.MediaImportScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SilenceRemoverScreen
import com.example.ui.theme.AICreatorStudioTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configure Firebase App Check with launch intent before any UI, ViewModel, or Firebase operations.
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        setContent {
            AICreatorStudioTheme {
                StudioAppNavigation()
            }
        }
    }
}

@Composable
fun StudioAppNavigation(
    studioViewModel: StudioViewModel = viewModel()
) {
    val navController = rememberNavController()

    val navigateToStep: (StudioRoute) -> Unit = { route ->
        navController.navigate(route) {
            launchSingleTop = true
        }
    }

    NavHost(
        navController = navController,
        startDestination = StudioRoute.Home
    ) {
        composable<StudioRoute.Home> {
            HomeScreen(
                viewModel = studioViewModel,
                onNavigate = navigateToStep
            )
        }
        composable<StudioRoute.MediaImport> {
            MediaImportScreen(
                viewModel = studioViewModel,
                onBack = { navController.popBackStack() },
                onProjectOpened = {
                    navController.navigate(StudioRoute.MainEditor) {
                        popUpTo(StudioRoute.Home)
                        launchSingleTop = true
                    }
                }
            )
        }
        composable<StudioRoute.MainEditor> {
            MainEditorScreen(
                viewModel = studioViewModel,
                onBack = { navController.popBackStack(StudioRoute.Home, inclusive = false) },
                onNavigate = navigateToStep
            )
        }
        composable<StudioRoute.BackgroundStudio> {
            BackgroundStudioScreen(
                viewModel = studioViewModel,
                onBack = { navController.popBackStack() },
                onNavigate = navigateToStep
            )
        }
        composable<StudioRoute.ColorGrading> {
            ColorGradingScreen(
                viewModel = studioViewModel,
                onBack = { navController.popBackStack() },
                onNavigate = navigateToStep
            )
        }
        composable<StudioRoute.SilenceRemover> {
            SilenceRemoverScreen(
                viewModel = studioViewModel,
                onBack = { navController.popBackStack() },
                onNavigate = navigateToStep
            )
        }
        composable<StudioRoute.Captions> {
            CaptionsScreen(
                viewModel = studioViewModel,
                onBack = { navController.popBackStack() },
                onNavigate = navigateToStep
            )
        }
        composable<StudioRoute.BRoll> {
            BRollScreen(
                viewModel = studioViewModel,
                onBack = { navController.popBackStack() },
                onNavigate = navigateToStep
            )
        }
        composable<StudioRoute.AudioStudio> {
            AudioStudioScreen(
                viewModel = studioViewModel,
                onBack = { navController.popBackStack() },
                onNavigate = navigateToStep
            )
        }
        composable<StudioRoute.Export> {
            ExportScreen(
                viewModel = studioViewModel,
                onBack = { navController.popBackStack() },
                onNavigate = navigateToStep
            )
        }
        composable<StudioRoute.ExportManager> {
            ExportManagerScreen(
                viewModel = studioViewModel,
                onBack = { navController.popBackStack() }
            )
        }
        composable<StudioRoute.Settings> {
            SettingsScreen(
                viewModel = studioViewModel,
                onBack = { navController.popBackStack() }
            )
        }
    }
}

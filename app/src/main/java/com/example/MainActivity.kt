package com.example

import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.core.EphemeralCacheManager
import com.example.model.VaultTool
import com.example.ui.MainViewModel
import com.example.ui.screens.EphemeralNotesScreen
import com.example.ui.screens.FileEncryptorScreen
import com.example.ui.screens.FormatConverterScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.ImageCompressScreen
import com.example.ui.screens.MetadataScrubberScreen
import com.example.ui.screens.SecurityUtilsScreen
import com.example.ui.screens.VideoCompressScreen
import com.example.ui.screens.ZipArchiveScreen
import com.example.ui.theme.BovedaTheme

private const val ROUTE_HOME = "home"

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        setContent {
            val appState by viewModel.appState.collectAsStateWithLifecycle()
            val lifecycleOwner = LocalLifecycleOwner.current

            LaunchedEffect(appState.isDarkTheme) {
                val barStyle = if (appState.isDarkTheme) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(
                    statusBarStyle = barStyle,
                    navigationBarStyle = barStyle
                )
            }

            LaunchedEffect(appState.blockScreenshots) {
                if (appState.blockScreenshots) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_STOP -> viewModel.onAppEnteredBackground()
                        Lifecycle.Event.ON_RESUME -> viewModel.onAppResumed()
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(observer)
                }
            }

            BovedaTheme(darkTheme = appState.isDarkTheme) {
                val navController = rememberNavController()

                NavHost(
                    navController = navController,
                    startDestination = ROUTE_HOME
                ) {
                    composable(ROUTE_HOME) {
                        HomeScreen(
                            appState = appState,
                            onToolSelected = { tool ->
                                navController.navigate(tool.route)
                            },
                            onToggleTheme = { viewModel.toggleTheme() },
                            onToggleAutoWipe = { viewModel.toggleAutoWipeOnBackground() },
                            onToggleBlockScreenshots = { viewModel.toggleBlockScreenshots() },
                            onPurgeAll = { viewModel.purgeAllEphemeralData() }
                        )
                    }

                    composable(VaultTool.IMAGE_COMPRESS.route) {
                        ImageCompressScreen(
                            purgeSignal = appState.sessionPurgeSignal,
                            backgroundSignal = appState.backgroundInterruptSignal,
                            onSystemPickerOpened = { viewModel.markSystemPickerOpened() },
                            onSystemPickerClosed = { viewModel.markSystemPickerClosed() },
                            onCacheChanged = { viewModel.refreshCacheStats() },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(VaultTool.VIDEO_COMPRESS.route) {
                        VideoCompressScreen(
                            purgeSignal = appState.sessionPurgeSignal,
                            backgroundSignal = appState.backgroundInterruptSignal,
                            onSystemPickerOpened = { viewModel.markSystemPickerOpened() },
                            onSystemPickerClosed = { viewModel.markSystemPickerClosed() },
                            onCacheChanged = { viewModel.refreshCacheStats() },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(VaultTool.FORMAT_CONVERTER.route) {
                        FormatConverterScreen(
                            purgeSignal = appState.sessionPurgeSignal,
                            backgroundSignal = appState.backgroundInterruptSignal,
                            onSystemPickerOpened = { viewModel.markSystemPickerOpened() },
                            onSystemPickerClosed = { viewModel.markSystemPickerClosed() },
                            onCacheChanged = { viewModel.refreshCacheStats() },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(VaultTool.METADATA_SCRUBBER.route) {
                        MetadataScrubberScreen(
                            purgeSignal = appState.sessionPurgeSignal,
                            backgroundSignal = appState.backgroundInterruptSignal,
                            onSystemPickerOpened = { viewModel.markSystemPickerOpened() },
                            onSystemPickerClosed = { viewModel.markSystemPickerClosed() },
                            onCacheChanged = { viewModel.refreshCacheStats() },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(VaultTool.FILE_ENCRYPTOR.route) {
                        FileEncryptorScreen(
                            purgeSignal = appState.sessionPurgeSignal,
                            backgroundSignal = appState.backgroundInterruptSignal,
                            onSystemPickerOpened = { viewModel.markSystemPickerOpened() },
                            onSystemPickerClosed = { viewModel.markSystemPickerClosed() },
                            onCacheChanged = { viewModel.refreshCacheStats() },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(VaultTool.ZIP_ARCHIVE.route) {
                        ZipArchiveScreen(
                            purgeSignal = appState.sessionPurgeSignal,
                            backgroundSignal = appState.backgroundInterruptSignal,
                            onSystemPickerOpened = { viewModel.markSystemPickerOpened() },
                            onSystemPickerClosed = { viewModel.markSystemPickerClosed() },
                            onCacheChanged = { viewModel.refreshCacheStats() },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(VaultTool.EPHEMERAL_NOTES.route) {
                        EphemeralNotesScreen(
                            purgeSignal = appState.sessionPurgeSignal,
                            onSystemPickerOpened = { viewModel.markSystemPickerOpened() },
                            onSystemPickerClosed = { viewModel.markSystemPickerClosed() },
                            onCacheChanged = { viewModel.refreshCacheStats() },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(VaultTool.SECURITY_UTILS.route) {
                        SecurityUtilsScreen(
                            purgeSignal = appState.sessionPurgeSignal,
                            onSystemPickerOpened = { viewModel.markSystemPickerOpened() },
                            onSystemPickerClosed = { viewModel.markSystemPickerClosed() },
                            onBack = { navController.popBackStack() }
                        )
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) {
            EphemeralCacheManager.wipeAll(this)
        }
    }
}

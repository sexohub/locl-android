package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.VideoSettings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.EphemeralCacheManager
import com.example.engine.VideoBitratePreset
import com.example.engine.VideoCodecPreset
import com.example.engine.VideoCompressResult
import com.example.engine.VideoCompressor
import com.example.engine.VideoMetadataInfo
import com.example.engine.VideoResolutionPreset
import com.example.ui.components.ExportResultCard
import com.example.ui.components.FilePickDropCard
import com.example.ui.components.MetricBox
import com.example.ui.components.ResponsiveToolBody
import com.example.ui.components.VaultSectionCard
import com.example.ui.components.VaultToolTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VideoCompressScreen(
    purgeSignal: Int,
    backgroundSignal: Int,
    onSystemPickerOpened: () -> Unit,
    onSystemPickerClosed: () -> Unit,
    onCacheChanged: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val compressor = remember { VideoCompressor(context) }

    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    var videoInfo by remember { mutableStateOf<VideoMetadataInfo?>(null) }
    var resolution by remember { mutableStateOf(VideoResolutionPreset.P720) }
    var bitrate by remember { mutableStateOf(VideoBitratePreset.BALANCED) }
    var codec by remember { mutableStateOf(VideoCodecPreset.H264) }
    var removeAudio by remember { mutableStateOf(false) }

    var isCompressing by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<VideoCompressResult?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            compressor.cancel()
        }
    }

    LaunchedEffect(purgeSignal) {
        if (purgeSignal > 0) {
            compressor.cancel()
            isCompressing = false
            selectedUri = null
            videoInfo = null
            result = null
        }
    }

    LaunchedEffect(backgroundSignal) {
        if (backgroundSignal > 0 && isCompressing) {
            compressor.cancel()
            isCompressing = false
            progress = 0
            snackbarHostState.showSnackbar("Compresión detenida al salir (0 segundo plano)")
        }
    }

    val videoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        onSystemPickerClosed()
        if (uri != null) {
            selectedUri = uri
            result = null
            scope.launch {
                val info = withContext(Dispatchers.IO) { compressor.inspectVideo(uri) }
                videoInfo = info
            }
        }
    }

    val saveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("video/mp4")
    ) { destUri ->
        onSystemPickerClosed()
        val file = result?.outputFile
        if (destUri != null && file != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    EphemeralCacheManager.copyTempFileToUri(context, file, destUri)
                }
                snackbarHostState.showSnackbar(
                    if (ok) "Vídeo guardado localmente" else "Error al guardar el vídeo"
                )
            }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            VaultToolTopBar(
                title = "Comprimir Vídeos",
                subtitle = "Solo en primer plano · Media3",
                onBack = {
                    compressor.cancel()
                    onBack()
                },
                onClearTool = {
                    compressor.cancel()
                    isCompressing = false
                    result?.outputFile?.delete()
                    selectedUri = null
                    videoInfo = null
                    result = null
                    onCacheChanged()
                }
            )
        }
    ) { innerPadding ->
        ResponsiveToolBody(innerPadding = innerPadding) {
            FilePickDropCard(
                title = videoInfo?.displayName ?: "Elegir vídeo del dispositivo",
                description = "Transcodificación hardware 100% offline. Se cancela automáticamente si sales de la app.",
                buttonText = if (videoInfo == null) "Seleccionar vídeo" else "Cambiar vídeo",
                icon = Icons.Rounded.Movie,
                testTag = "pick_video_button",
                onClick = {
                    if (!isCompressing) {
                        onSystemPickerOpened()
                        videoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                        )
                    }
                }
            )

            videoInfo?.let { info ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MetricBox(
                        label = "Peso actual",
                        value = EphemeralCacheManager.formatBytes(info.sizeBytes),
                        modifier = Modifier.weight(1f)
                    )
                    MetricBox(
                        label = "Resolución",
                        value = if (info.width > 0) "${info.width}×${info.height}" else "Auto",
                        modifier = Modifier.weight(1f)
                    )
                    MetricBox(
                        label = "Duración",
                        value = formatDuration(info.durationMs),
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            VaultSectionCard {
                Text("Parámetros de salida MP4", style = MaterialTheme.typography.titleMedium)

                Text("Resolución objetivo", style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VideoResolutionPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = resolution == preset,
                            onClick = { if (!isCompressing) resolution = preset },
                            label = { Text(preset.label) }
                        )
                    }
                }

                Text("Tasa de bits (Peso)", style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VideoBitratePreset.entries.forEach { preset ->
                        FilterChip(
                            selected = bitrate == preset,
                            onClick = { if (!isCompressing) bitrate = preset },
                            label = { Text(preset.label) }
                        )
                    }
                }

                Text("Códec de vídeo", style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VideoCodecPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = codec == preset,
                            onClick = { if (!isCompressing) codec = preset },
                            label = { Text(preset.label) }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Eliminar pista de audio", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "Útil para ahorrar peso extra o quitar audio ambiental privado.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = removeAudio,
                        onCheckedChange = { if (!isCompressing) removeAudio = it }
                    )
                }

                if (!isCompressing) {
                    Button(
                        onClick = {
                            val uri = selectedUri ?: return@Button
                            val info = videoInfo ?: return@Button
                            result = null
                            isCompressing = true
                            progress = 0
                            compressor.startCompression(
                                uri = uri,
                                originalName = info.displayName,
                                originalSize = info.sizeBytes,
                                resolution = resolution,
                                bitrate = bitrate,
                                codec = codec,
                                removeAudio = removeAudio,
                                onProgress = { progress = it },
                                onCompleted = { res ->
                                    isCompressing = false
                                    result = res
                                    onCacheChanged()
                                },
                                onError = { err ->
                                    isCompressing = false
                                    scope.launch { snackbarHostState.showSnackbar(err) }
                                }
                            )
                        },
                        enabled = selectedUri != null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 50.dp)
                            .testTag("compress_video_action")
                    ) {
                        Icon(Icons.Rounded.VideoSettings, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(8.dp))
                        Text("Comprimir vídeo ahora")
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Transcodificando localmente...", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = "$progress%",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        LinearProgressIndicator(
                            progress = { progress / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(8.dp))
                        )
                        OutlinedButton(
                            onClick = {
                                compressor.cancel()
                                isCompressing = false
                                progress = 0
                            },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.fillMaxWidth().height(46.dp)
                        ) {
                            Icon(Icons.Rounded.Cancel, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(8.dp))
                            Text("Cancelar")
                        }
                    }
                }
            }

            result?.let { res ->
                ExportResultCard(
                    title = "Vídeo comprimido",
                    fileName = res.displayName,
                    originalBytes = res.originalBytes,
                    outputBytes = res.outputBytes,
                    extraNote = "Procesado en ${(res.durationMs / 1000.0).let { String.format(java.util.Locale.US, "%.1f s", it) }} · ${codec.label}",
                    onSave = {
                        onSystemPickerOpened()
                        saveLauncher.launch(res.displayName)
                    },
                    onShare = {
                        onSystemPickerOpened()
                        context.startActivity(
                            EphemeralCacheManager.buildShareIntent(
                                context, res.outputFile, "video/mp4", "Compartir vídeo comprimido"
                            )
                        )
                    },
                    onDiscard = {
                        res.outputFile.delete()
                        result = null
                        onCacheChanged()
                    }
                )
            }
        }
    }
}

private fun formatDuration(ms: Long): String {
    if (ms <= 0L) return "--:--"
    val totalSec = ms / 1000
    val min = totalSec / 60
    val sec = totalSec % 60
    return String.format(java.util.Locale.US, "%02d:%02d", min, sec)
}

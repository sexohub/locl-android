package com.example.ui.screens

import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.engine.AudioBitrateOption
import com.example.engine.AudioConverter
import com.example.engine.AudioOutputFormat
import com.example.engine.AudioTrackMetadata
import com.example.engine.ConversionOutput
import com.example.ui.components.FilePickDropCard
import com.example.ui.components.MetricBox
import com.example.ui.components.VaultSectionCard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AudioConverterSection(
    purgeSignal: Int,
    clearSignal: Int,
    backgroundSignal: Int,
    snackbarHostState: SnackbarHostState,
    onSystemPickerOpened: () -> Unit,
    onSystemPickerClosed: () -> Unit,
    onResultReady: (ConversionOutput) -> Unit,
    onClearResult: () -> Unit,
    onCacheChanged: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedAudioUri by remember { mutableStateOf<Uri?>(null) }
    var audioMeta by remember { mutableStateOf<AudioTrackMetadata?>(null) }
    var targetFormat by remember { mutableStateOf(AudioOutputFormat.MP3) }
    var bitrate by remember { mutableStateOf(AudioBitrateOption.K192) }
    var isConverting by remember { mutableStateOf(false) }
    var audioProgress by remember { mutableIntStateOf(0) }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            activeJob?.cancel()
            activeJob = null
        }
    }

    LaunchedEffect(purgeSignal, clearSignal) {
        if (purgeSignal > 0 || clearSignal > 0) {
            activeJob?.cancel()
            activeJob = null
            isConverting = false
            audioProgress = 0
            selectedAudioUri = null
            audioMeta = null
        }
    }

    LaunchedEffect(backgroundSignal) {
        if (backgroundSignal > 0 && isConverting) {
            activeJob?.cancel()
            activeJob = null
            isConverting = false
            audioProgress = 0
            snackbarHostState.showSnackbar("Conversión de audio detenida al salir (0 segundo plano)")
        }
    }

    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        onSystemPickerClosed()
        if (uri != null) {
            selectedAudioUri = uri
            onClearResult()
            scope.launch {
                runCatching {
                    AudioConverter.inspectAudio(context, uri)
                }.onSuccess { meta ->
                    audioMeta = meta
                }.onFailure { err ->
                    audioMeta = null
                    selectedAudioUri = null
                    snackbarHostState.showSnackbar(
                        err.localizedMessage ?: "No se pudo leer la pista de audio"
                    )
                }
            }
        }
    }

    FilePickDropCard(
        title = audioMeta?.displayName ?: "Convertir formato de audio",
        description = "Convierte notas OPUS/OGG, M4A, AAC, FLAC, WAV o pistas de vídeo a MP3, M4A, WAV u OGG offline.",
        buttonText = if (audioMeta == null) "Seleccionar audio" else "Cambiar audio",
        icon = Icons.Rounded.AudioFile,
        testTag = "pick_audio_button",
        onClick = {
            if (!isConverting) {
                onSystemPickerOpened()
                audioPicker.launch(
                    arrayOf("audio/*", "application/ogg", "video/*", "application/octet-stream")
                )
            }
        }
    )

    audioMeta?.let { meta ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MetricBox(
                label = "Origen",
                value = formatShortAudioMime(meta.sourceMime),
                modifier = Modifier.weight(1f)
            )
            MetricBox(
                label = "Muestreo",
                value = "${meta.sampleRate} Hz",
                modifier = Modifier.weight(1f)
            )
            MetricBox(
                label = "Duración",
                value = formatAudioDuration(meta.durationMs),
                modifier = Modifier.weight(1f)
            )
        }
    }

    VaultSectionCard {
        Text("Formato de salida", style = MaterialTheme.typography.titleMedium)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            AudioOutputFormat.entries.forEach { fmt ->
                val supported = fmt != AudioOutputFormat.OGG_OPUS || Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                FilterChip(
                    selected = targetFormat == fmt,
                    enabled = supported && !isConverting,
                    onClick = {
                        if (!isConverting && supported) {
                            targetFormat = fmt
                        }
                    },
                    label = {
                        Text(if (supported) fmt.label else "${fmt.label} (10+)")
                    },
                    modifier = Modifier.testTag("audio_format_${fmt.name}")
                )
            }
        }
        Text(
            text = "${targetFormat.label}: ${targetFormat.subtitle}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (targetFormat != AudioOutputFormat.WAV) {
            Text("Calidad / Bitrate", style = MaterialTheme.typography.bodyMedium)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AudioBitrateOption.entries.forEach { option ->
                    FilterChip(
                        selected = bitrate == option,
                        enabled = !isConverting,
                        onClick = { if (!isConverting) bitrate = option },
                        label = { Text(option.label) },
                        modifier = Modifier.testTag("audio_bitrate_${option.kbps}")
                    )
                }
            }
        }

        if (!isConverting) {
            Button(
                onClick = {
                    val uri = selectedAudioUri ?: return@Button
                    onClearResult()
                    isConverting = true
                    audioProgress = 0
                    activeJob = scope.launch {
                        try {
                            val output = AudioConverter.convertAudio(
                                context = context,
                                uri = uri,
                                targetFormat = targetFormat,
                                bitrate = bitrate,
                                onProgress = { pct -> audioProgress = pct }
                            )
                            onResultReady(output)
                            onCacheChanged()
                        } catch (_: CancellationException) {
                            // Cancelación intencional por el usuario o por salida de la app
                        } catch (e: Exception) {
                            snackbarHostState.showSnackbar(
                                e.localizedMessage ?: "Error al convertir el audio"
                            )
                        } finally {
                            isConverting = false
                            activeJob = null
                        }
                    }
                },
                enabled = selectedAudioUri != null && audioMeta != null,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 50.dp)
                    .testTag("convert_audio_action")
            ) {
                Icon(Icons.Rounded.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text("Convertir a ${targetFormat.label}")
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Convirtiendo audio en primer plano...", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = "$audioProgress%",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                LinearProgressIndicator(
                    progress = { audioProgress / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
                OutlinedButton(
                    onClick = {
                        activeJob?.cancel()
                        activeJob = null
                        isConverting = false
                        audioProgress = 0
                    },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("cancel_audio_action")
                ) {
                    Icon(Icons.Rounded.Cancel, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text("Cancelar")
                }
            }
        }
    }
}

private fun formatShortAudioMime(mime: String): String {
    val lower = mime.lowercase(Locale.US)
    return when {
        "opus" in lower -> "OPUS"
        "vorbis" in lower -> "OGG"
        "mpeg" in lower -> "MP3"
        "mp4a" in lower || "aac" in lower -> "AAC/M4A"
        "flac" in lower -> "FLAC"
        "raw" in lower || "wav" in lower -> "WAV/PCM"
        "amr" in lower -> "AMR"
        else -> lower.substringAfter('/').uppercase(Locale.US).take(10)
    }
}

private fun formatAudioDuration(ms: Long): String {
    if (ms <= 0L) return "--:--"
    val totalSec = ms / 1000
    val min = totalSec / 60
    val sec = totalSec % 60
    return String.format(Locale.US, "%02d:%02d", min, sec)
}

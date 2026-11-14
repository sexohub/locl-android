package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.example.core.EphemeralCacheManager
import com.example.engine.FormatConverter
import com.example.ui.components.MetricBox
import com.example.ui.components.ResponsiveToolBody
import com.example.ui.components.VaultSectionCard
import com.example.ui.components.VaultToolTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EphemeralNotesScreen(
    purgeSignal: Int,
    onSystemPickerOpened: () -> Unit,
    onSystemPickerClosed: () -> Unit,
    onCacheChanged: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var title by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }

    LaunchedEffect(purgeSignal) {
        if (purgeSignal > 0) {
            title = ""
            content = ""
        }
    }

    val saveTxtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { destUri ->
        onSystemPickerClosed()
        if (destUri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(destUri)?.use { out ->
                            val full = if (title.isNotBlank()) "$title\n\n$content" else content
                            out.write(full.toByteArray(Charsets.UTF_8))
                        } ?: return@runCatching false
                        true
                    }.getOrDefault(false)
                }
                snackbarHostState.showSnackbar(if (ok) "Nota exportada a TXT" else "No se pudo guardar")
            }
        }
    }

    var pendingPdfFile by remember { mutableStateOf<java.io.File?>(null) }
    val savePdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { destUri ->
        onSystemPickerClosed()
        val f = pendingPdfFile
        if (f != null) {
            if (destUri != null) {
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        EphemeralCacheManager.copyTempFileToUri(context, f, destUri)
                    }
                    f.delete()
                    pendingPdfFile = null
                    onCacheChanged()
                    snackbarHostState.showSnackbar(if (ok) "PDF privado guardado" else "No se pudo guardar el PDF")
                }
            } else {
                f.delete()
                pendingPdfFile = null
                onCacheChanged()
            }
        }
    }

    val wordsCount = remember(content) {
        if (content.isBlank()) 0 else content.trim().split(Regex("\\s+")).size
    }
    val linesCount = remember(content) {
        if (content.isEmpty()) 0 else content.lines().size
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            VaultToolTopBar(
                title = "Bloc en RAM",
                subtitle = "Volátil · Nunca toca el disco",
                onBack = onBack,
                onClearTool = {
                    title = ""
                    content = ""
                    pendingPdfFile?.delete()
                    pendingPdfFile = null
                    onCacheChanged()
                }
            )
        }
    ) { innerPadding ->
        ResponsiveToolBody(innerPadding = innerPadding) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricBox(label = "Caracteres", value = "${content.length}", modifier = Modifier.weight(1f))
                MetricBox(label = "Palabras", value = "$wordsCount", modifier = Modifier.weight(1f))
                MetricBox(label = "Líneas", value = "$linesCount", modifier = Modifier.weight(1f))
            }

            VaultSectionCard {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Título opcional (solo en memoria)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("Escribe borradores confidenciales, claves o notas...") },
                    minLines = 8,
                    maxLines = 16,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ephemeral_note_input")
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(content))
                            scope.launch { snackbarHostState.showSnackbar("Copiado al portapapeles") }
                        },
                        enabled = content.isNotEmpty()
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Copiar")
                    }

                    OutlinedButton(
                        onClick = {
                            onSystemPickerOpened()
                            val safeName = title.trim().ifBlank { "nota_privada" } + ".txt"
                            saveTxtLauncher.launch(safeName)
                        },
                        enabled = content.isNotBlank()
                    ) {
                        Icon(Icons.Rounded.SaveAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Exportar .TXT")
                    }

                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                try {
                                    val out = FormatConverter.textToPdf(
                                        context,
                                        title.ifBlank { "Nota Privada" },
                                        content
                                    )
                                    pendingPdfFile = out.outputFile
                                    onSystemPickerOpened()
                                    savePdfLauncher.launch(out.displayName)
                                } catch (e: Exception) {
                                    snackbarHostState.showSnackbar(e.localizedMessage ?: "Error al crear PDF")
                                }
                            }
                        },
                        enabled = content.isNotBlank()
                    ) {
                        Icon(Icons.Rounded.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Exportar .PDF")
                    }
                }

                Button(
                    onClick = {
                        title = ""
                        content = ""
                        pendingPdfFile?.delete()
                        pendingPdfFile = null
                        onCacheChanged()
                        scope.launch { snackbarHostState.showSnackbar("Memoria RAM incinerada") }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("burn_ram_note_button")
                ) {
                    Icon(Icons.Rounded.LocalFireDepartment, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text("Incinerar nota ahora")
                }
            }
        }
    }
}

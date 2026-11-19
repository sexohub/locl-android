package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.EnhancedEncryption
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.core.EphemeralCacheManager
import com.example.core.PickedFileInfo
import com.example.engine.CryptoAndArchiveEngine
import com.example.engine.CryptoFileResult
import com.example.ui.components.ExportResultCard
import com.example.ui.components.FilePickDropCard
import com.example.ui.components.ResponsiveToolBody
import com.example.ui.components.VaultSectionCard
import com.example.ui.components.VaultToolTopBar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun FileEncryptorScreen(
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

    var isEncryptMode by remember { mutableStateOf(true) }
    var pickedInfo by remember { mutableStateOf<PickedFileInfo?>(null) }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var isProcessing by remember { mutableStateOf(false) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var result by remember { mutableStateOf<CryptoFileResult?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            activeJob?.cancel()
            activeJob = null
        }
    }

    LaunchedEffect(purgeSignal) {
        if (purgeSignal > 0) {
            activeJob?.cancel()
            activeJob = null
            isProcessing = false
            pickedInfo = null
            password = ""
            confirmPassword = ""
            result = null
        }
    }

    LaunchedEffect(backgroundSignal) {
        if (backgroundSignal > 0 && isProcessing) {
            activeJob?.cancel()
            activeJob = null
            isProcessing = false
            snackbarHostState.showSnackbar("Operación criptográfica detenida al salir (0 segundo plano)")
        }
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        onSystemPickerClosed()
        if (uri != null) {
            result = null
            scope.launch {
                pickedInfo = withContext(Dispatchers.IO) {
                    EphemeralCacheManager.queryFileInfo(context, uri)
                }
            }
        }
    }

    val saveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { destUri ->
        onSystemPickerClosed()
        val f = result?.outputFile
        if (destUri != null && f != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    EphemeralCacheManager.copyTempFileToUri(context, f, destUri)
                }
                snackbarHostState.showSnackbar(if (ok) "Archivo guardado localmente" else "Error al guardar")
            }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            VaultToolTopBar(
                title = "Cifrar Archivos",
                subtitle = "AES-256-GCM · PBKDF2",
                onBack = {
                    activeJob?.cancel()
                    onBack()
                },
                onClearTool = {
                    activeJob?.cancel()
                    activeJob = null
                    isProcessing = false
                    result?.outputFile?.delete()
                    pickedInfo = null
                    password = ""
                    confirmPassword = ""
                    result = null
                    onCacheChanged()
                }
            )
        }
    ) { innerPadding ->
        ResponsiveToolBody(innerPadding = innerPadding) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilterChip(
                    selected = isEncryptMode,
                    onClick = {
                        isEncryptMode = true
                        result = null
                    },
                    leadingIcon = { Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    label = { Text("Cifrar (.locl)") },
                    modifier = Modifier.testTag("mode_encrypt_chip")
                )
                FilterChip(
                    selected = !isEncryptMode,
                    onClick = {
                        isEncryptMode = false
                        result = null
                    },
                    leadingIcon = { Icon(Icons.Rounded.LockOpen, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    label = { Text("Descifrar") },
                    modifier = Modifier.testTag("mode_decrypt_chip")
                )
            }

            FilePickDropCard(
                title = pickedInfo?.let { "${it.displayName} (${EphemeralCacheManager.formatBytes(it.sizeBytes)})" }
                    ?: if (isEncryptMode) "Elegir cualquier archivo para cifrar" else "Elegir archivo .locl para descifrar",
                description = if (isEncryptMode) {
                    "La contraseña nunca se guarda. Sin ella será imposible descifrar el archivo."
                } else {
                    "Restaura el nombre y contenido original si la contraseña coincide."
                },
                buttonText = "Seleccionar archivo",
                icon = Icons.Rounded.EnhancedEncryption,
                testTag = "pick_crypto_file_button",
                onClick = {
                    onSystemPickerOpened()
                    filePicker.launch(arrayOf("*/*"))
                }
            )

            VaultSectionCard {
                Text(
                    text = if (isEncryptMode) "Contraseña de cifrado" else "Contraseña de apertura",
                    style = MaterialTheme.typography.titleMedium
                )

                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Contraseña") },
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = "Mostrar u ocultar contraseña"
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("crypto_password_input")
                )

                if (isEncryptMode) {
                    OutlinedTextField(
                        value = confirmPassword,
                        onValueChange = { confirmPassword = it },
                        label = { Text("Repetir contraseña") },
                        singleLine = true,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("crypto_confirm_input")
                    )
                }

                Button(
                    onClick = {
                        val info = pickedInfo ?: return@Button
                        if (isEncryptMode && password != confirmPassword) {
                            scope.launch { snackbarHostState.showSnackbar("Las contraseñas no coinciden") }
                            return@Button
                        }
                        if (password.length < 4) {
                            scope.launch { snackbarHostState.showSnackbar("Usa al menos 4 caracteres") }
                            return@Button
                        }

                        isProcessing = true
                        result = null
                        val pwdChars = password.toCharArray()
                        activeJob = scope.launch {
                            try {
                                result = if (isEncryptMode) {
                                    CryptoAndArchiveEngine.encryptFile(context, info.uri, pwdChars)
                                } else {
                                    CryptoAndArchiveEngine.decryptFile(context, info.uri, pwdChars)
                                }
                                password = ""
                                confirmPassword = ""
                                onCacheChanged()
                            } catch (_: CancellationException) {
                                // Cancelación controlada al salir o limpiar
                            } catch (e: Exception) {
                                snackbarHostState.showSnackbar(e.localizedMessage ?: "Error criptográfico")
                            } finally {
                                isProcessing = false
                                activeJob = null
                            }
                        }
                    },
                    enabled = pickedInfo != null && password.isNotEmpty() && !isProcessing,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 50.dp)
                        .testTag("crypto_execute_button")
                ) {
                    Icon(
                        imageVector = if (isEncryptMode) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(if (isEncryptMode) "Cifrar con AES-256-GCM" else "Descifrar archivo")
                }

                if (isProcessing) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }

            result?.let { res ->
                ExportResultCard(
                    title = if (isEncryptMode) "Archivo cifrado listo" else "Archivo restaurado",
                    fileName = res.displayName,
                    originalBytes = res.originalBytes,
                    outputBytes = res.outputBytes,
                    extraNote = if (isEncryptMode) "Autenticado con GCM-128. Guarda el archivo .locl en tu almacenamiento."
                    else "Integridad verificada correctamente.",
                    onSave = {
                        onSystemPickerOpened()
                        saveLauncher.launch(res.displayName)
                    },
                    onShare = {
                        onSystemPickerOpened()
                        context.startActivity(
                            EphemeralCacheManager.buildShareIntent(
                                context, res.outputFile, res.mimeType, "Compartir archivo"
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

package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.EphemeralCacheManager
import com.example.engine.CryptoAndArchiveEngine
import com.example.engine.HashAlgorithm
import com.example.ui.components.MetricBox
import com.example.ui.components.ResponsiveToolBody
import com.example.ui.components.VaultSectionCard
import com.example.ui.components.VaultToolTopBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SecurityUtilsScreen(
    purgeSignal: Int,
    onSystemPickerOpened: () -> Unit,
    onSystemPickerClosed: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var isPasswordTab by remember { mutableStateOf(true) }

    // Password generator state
    var isPassphrase by remember { mutableStateOf(false) }
    var pwdLength by remember { mutableFloatStateOf(20f) }
    var wordCount by remember { mutableFloatStateOf(5f) }
    var useUpper by remember { mutableStateOf(true) }
    var useLower by remember { mutableStateOf(true) }
    var useDigits by remember { mutableStateOf(true) }
    var useSymbols by remember { mutableStateOf(true) }

    var generatedSecret by remember { mutableStateOf("") }
    var entropyBits by remember { mutableStateOf(0) }

    fun regenerate() {
        val (secret, bits) = if (isPassphrase) {
            CryptoAndArchiveEngine.generatePassphrase(wordCount.roundToInt())
        } else {
            CryptoAndArchiveEngine.generatePassword(
                length = pwdLength.roundToInt(),
                includeUpper = useUpper,
                includeLower = useLower,
                includeDigits = useDigits,
                includeSymbols = useSymbols
            )
        }
        generatedSecret = secret
        entropyBits = bits
    }

    LaunchedEffect(Unit) {
        regenerate()
    }

    // Hash verifier state
    var hashAlgorithm by remember { mutableStateOf(HashAlgorithm.SHA256) }
    var hashSourceName by remember { mutableStateOf<String?>(null) }
    var hashTextInput by remember { mutableStateOf("") }
    var computedHash by remember { mutableStateOf("") }
    var expectedHash by remember { mutableStateOf("") }

    LaunchedEffect(purgeSignal) {
        if (purgeSignal > 0) {
            hashTextInput = ""
            computedHash = ""
            expectedHash = ""
            hashSourceName = null
            regenerate()
        }
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        onSystemPickerClosed()
        if (uri != null) {
            scope.launch {
                try {
                    val info = withContext(Dispatchers.IO) {
                        EphemeralCacheManager.queryFileInfo(context, uri)
                    }
                    hashSourceName = info.displayName
                    computedHash = CryptoAndArchiveEngine.computeFileHash(context, uri, hashAlgorithm)
                } catch (e: Exception) {
                    snackbarHostState.showSnackbar(e.localizedMessage ?: "Error al calcular hash")
                }
            }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            VaultToolTopBar(
                title = "Claves y Hashes",
                subtitle = "CSPRNG local · SHA-256 / SHA-512",
                onBack = onBack,
                onClearTool = {
                    hashTextInput = ""
                    computedHash = ""
                    expectedHash = ""
                    hashSourceName = null
                    regenerate()
                }
            )
        }
    ) { innerPadding ->
        ResponsiveToolBody(innerPadding = innerPadding) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilterChip(
                    selected = isPasswordTab,
                    onClick = { isPasswordTab = true },
                    leadingIcon = { Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    label = { Text("Generador de claves") },
                    modifier = Modifier.testTag("tab_password_gen")
                )
                FilterChip(
                    selected = !isPasswordTab,
                    onClick = { isPasswordTab = false },
                    leadingIcon = { Icon(Icons.Rounded.Fingerprint, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    label = { Text("Verificador Hash") },
                    modifier = Modifier.testTag("tab_hash_verifier")
                )
            }

            if (isPasswordTab) {
                VaultSectionCard {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !isPassphrase,
                            onClick = {
                                isPassphrase = false
                                regenerate()
                            },
                            label = { Text("Caracteres") }
                        )
                        FilterChip(
                            selected = isPassphrase,
                            onClick = {
                                isPassphrase = true
                                regenerate()
                            },
                            label = { Text("Frase de palabras") }
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = generatedSecret,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontFamily = MaterialTheme.typography.labelMedium.fontFamily,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.testTag("generated_password_text")
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                MetricBox(
                                    label = "Entropía",
                                    value = "$entropyBits bits",
                                    highlight = entropyBits >= 72,
                                    modifier = Modifier.weight(1f)
                                )
                                MetricBox(
                                    label = "Nivel",
                                    value = when {
                                        entropyBits >= 90 -> "Blindada"
                                        entropyBits >= 65 -> "Fuerte"
                                        else -> "Moderada"
                                    },
                                    highlight = entropyBits >= 65,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { regenerate() },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("regenerate_password_button")
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("Generar")
                        }
                        OutlinedButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(generatedSecret))
                                scope.launch { snackbarHostState.showSnackbar("Clave copiada") }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("copy_password_button")
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("Copiar")
                        }
                    }

                    if (!isPassphrase) {
                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Longitud", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    text = "${pwdLength.roundToInt()} caracteres",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Slider(
                                value = pwdLength,
                                onValueChange = {
                                    pwdLength = it
                                    regenerate()
                                },
                                valueRange = 8f..48f
                            )
                        }
                        ToggleRow("Mayúsculas (A-Z)", useUpper) { useUpper = it; regenerate() }
                        ToggleRow("Minúsculas (a-z)", useLower) { useLower = it; regenerate() }
                        ToggleRow("Números (2-9)", useDigits) { useDigits = it; regenerate() }
                        ToggleRow("Símbolos (!@#...)", useSymbols) { useSymbols = it; regenerate() }
                    } else {
                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Palabras en español", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    text = "${wordCount.roundToInt()} palabras",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Slider(
                                value = wordCount,
                                onValueChange = {
                                    wordCount = it
                                    regenerate()
                                },
                                valueRange = 3f..9f
                            )
                        }
                    }
                }
            } else {
                VaultSectionCard {
                    Text("Algoritmo de huella", style = MaterialTheme.typography.titleMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HashAlgorithm.entries.forEach { alg ->
                            FilterChip(
                                selected = hashAlgorithm == alg,
                                onClick = {
                                    hashAlgorithm = alg
                                    if (hashTextInput.isNotEmpty() && hashSourceName == null) {
                                        computedHash = CryptoAndArchiveEngine.computeTextHash(hashTextInput, alg)
                                    }
                                },
                                label = { Text(alg.label) }
                            )
                        }
                    }

                    Button(
                        onClick = {
                            onSystemPickerOpened()
                            filePicker.launch(arrayOf("*/*"))
                        },
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                    ) {
                        Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(8.dp))
                        Text(hashSourceName ?: "Calcular hash de un archivo")
                    }

                    OutlinedTextField(
                        value = hashTextInput,
                        onValueChange = {
                            hashTextInput = it
                            hashSourceName = null
                            computedHash = if (it.isEmpty()) "" else CryptoAndArchiveEngine.computeTextHash(it, hashAlgorithm)
                        },
                        label = { Text("O escribe texto para calcular su hash") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (computedHash.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "${hashAlgorithm.label} calculado:",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = computedHash,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                OutlinedButton(
                                    onClick = {
                                        clipboard.setText(AnnotatedString(computedHash))
                                        scope.launch { snackbarHostState.showSnackbar("Hash copiado") }
                                    }
                                ) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.size(6.dp))
                                    Text("Copiar firma")
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = expectedHash,
                        onValueChange = { expectedHash = it },
                        label = { Text("Comparar con firma esperada (opcional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (computedHash.isNotEmpty() && expectedHash.isNotBlank()) {
                        val matches = computedHash.equals(expectedHash.trim(), ignoreCase = true)
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (matches) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                            else MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = if (matches) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = if (matches) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                                )
                                Text(
                                    text = if (matches) "Integridad verificada: los hashes coinciden exactamente."
                                    else "No coincide: el archivo o texto es distinto.",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

package com.capyreader.app.ui.settings.panels

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.capyreader.app.R
import com.capyreader.app.ai.AiKeyStorage
import com.capyreader.app.backup.BackupCrypto
import com.capyreader.app.backup.BackupPayload
import com.capyreader.app.backup.BackupPayloadCodec
import com.capyreader.app.backup.SettingsBackup
import com.capyreader.app.common.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Settings -> Backup: the settings and the keys of the app in one encrypted file.
 *
 * The file is written and read through the system file picker (SAF), so the owner chooses where it
 * lands — a folder of their own, a flash card, a cloud drive. The password is asked for here, used
 * once and never stored: the file cannot be opened without it, not even by this app.
 */
@Composable
fun BackupSettingsPanel(
    aiKeyStorage: AiKeyStorage = koinInject(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val backup = remember { SettingsBackup(context, aiKeyStorage) }

    var step by remember { mutableStateOf<BackupStep?>(null) }
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var errorRes by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }

    val pendingPassword: MutableState<String> = remember { mutableStateOf("") }
    val pendingBytes: MutableState<ByteArray?> = remember { mutableStateOf(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val secret = pendingPassword.value
        pendingPassword.value = ""
        step = null

        if (uri != null) {
            busy = true
            scope.launch {
                val written = withContext(Dispatchers.IO) {
                    runCatching {
                        val payload = backup.exportPayload()
                        val bytes = BackupCrypto.encrypt(
                            payload = BackupPayloadCodec.encode(payload).toByteArray(Charsets.UTF_8),
                            password = secret,
                        )
                        write(context, uri, bytes)
                    }.isSuccess
                }
                busy = false
                context.toast(
                    if (written) R.string.backup_export_success else R.string.backup_export_failure
                )
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                val bytes = withContext(Dispatchers.IO) {
                    runCatching { read(context, uri) }.getOrNull()
                }
                busy = false

                if (bytes == null || bytes.isEmpty()) {
                    context.toast(R.string.backup_import_unreadable)
                } else {
                    pendingBytes.value = bytes
                    password = ""
                    confirmation = ""
                    errorRes = null
                    step = BackupStep.ImportPassword
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.backup_intro),
            style = MaterialTheme.typography.bodyLarge,
        )

        Text(
            text = stringResource(R.string.backup_intro_contents),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Text(
            text = stringResource(R.string.backup_password_warning),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
        )

        Button(
            enabled = !busy,
            onClick = {
                password = ""
                confirmation = ""
                errorRes = null
                step = BackupStep.ExportPassword
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.backup_export_button))
        }

        OutlinedButton(
            enabled = !busy,
            onClick = { importLauncher.launch(arrayOf("*/*")) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.backup_import_button))
        }

        if (busy) {
            Text(
                text = stringResource(R.string.backup_busy),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    when (val current = step) {
        null -> Unit

        BackupStep.ExportPassword -> PasswordDialog(
            title = stringResource(R.string.backup_export_button),
            askConfirmation = true,
            password = password,
            confirmation = confirmation,
            errorRes = errorRes,
            confirmLabel = stringResource(R.string.backup_action_continue),
            onPasswordChange = {
                password = it
                errorRes = null
            },
            onConfirmationChange = {
                confirmation = it
                errorRes = null
            },
            onDismiss = { step = null },
            onConfirm = {
                val problem = passwordProblem(password, confirmation)
                if (problem != null) {
                    errorRes = problem
                } else {
                    pendingPassword.value = password
                    step = null
                    exportLauncher.launch(defaultFileName())
                }
            },
        )

        BackupStep.ImportPassword -> PasswordDialog(
            title = stringResource(R.string.backup_import_button),
            askConfirmation = false,
            password = password,
            confirmation = "",
            errorRes = errorRes,
            confirmLabel = stringResource(R.string.backup_action_open),
            onPasswordChange = {
                password = it
                errorRes = null
            },
            onConfirmationChange = {},
            onDismiss = { step = null },
            onConfirm = {
                val bytes = pendingBytes.value

                if (bytes == null) {
                    step = null
                } else {
                    busy = true
                    val secret = password
                    scope.launch {
                        val opened = withContext(Dispatchers.IO) { open(bytes, secret) }
                        busy = false

                        when (opened) {
                            is Opened.Payload -> {
                                step = BackupStep.ImportConfirm(opened.payload)
                            }

                            is Opened.Failed -> {
                                errorRes = opened.messageRes
                            }
                        }
                    }
                }
            },
        )

        is BackupStep.ImportConfirm -> AlertDialog(
            onDismissRequest = { step = null },
            title = { Text(stringResource(R.string.backup_import_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.backup_import_confirm_body,
                        current.payload.settingsCount,
                        keysText(current.payload),
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val payload = current.payload
                        step = null
                        pendingBytes.value = null
                        busy = true

                        scope.launch {
                            val restored = withContext(Dispatchers.IO) {
                                runCatching { backup.restore(payload) }.isSuccess
                            }
                            busy = false

                            context.toast(
                                if (restored) R.string.backup_import_success
                                else R.string.backup_import_failure
                            )

                            if (restored) {
                                context.findActivity()?.recreate()
                            }
                        }
                    }
                ) {
                    Text(stringResource(R.string.backup_action_restore))
                }
            },
            dismissButton = {
                TextButton(onClick = { step = null }) {
                    Text(stringResource(R.string.backup_action_cancel))
                }
            },
        )
    }
}

private sealed interface BackupStep {
    data object ExportPassword : BackupStep
    data object ImportPassword : BackupStep
    data class ImportConfirm(val payload: BackupPayload) : BackupStep
}

private sealed interface Opened {
    data class Payload(val payload: BackupPayload) : Opened
    data class Failed(val messageRes: Int) : Opened
}

@Composable
private fun PasswordDialog(
    title: String,
    askConfirmation: Boolean,
    password: String,
    confirmation: String,
    errorRes: Int?,
    confirmLabel: String,
    onPasswordChange: (String) -> Unit,
    onConfirmationChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.backup_password_warning),
                    style = MaterialTheme.typography.bodyMedium,
                )

                OutlinedTextField(
                    value = password,
                    onValueChange = onPasswordChange,
                    label = { Text(stringResource(R.string.backup_password_title)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )

                if (askConfirmation) {
                    OutlinedTextField(
                        value = confirmation,
                        onValueChange = onConfirmationChange,
                        label = { Text(stringResource(R.string.backup_password_confirm)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                errorRes?.let { message ->
                    Text(
                        text = stringResource(message),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.backup_action_cancel))
            }
        },
    )
}

@Composable
private fun keysText(payload: BackupPayload): String {
    val names = payload.secretNames

    if (names.isEmpty()) {
        return stringResource(R.string.backup_import_keys_none)
    }

    return names.map { name ->
        if (name == SettingsBackup.SECRET_AI_KEY) {
            stringResource(R.string.backup_import_keys_ai)
        } else {
            name
        }
    }.joinToString(", ")
}

private fun passwordProblem(password: String, confirmation: String): Int? {
    if (password.length < SettingsBackup.MIN_PASSWORD_LENGTH) {
        return R.string.backup_password_too_short
    }

    if (password != confirmation) {
        return R.string.backup_password_mismatch
    }

    return null
}

private fun open(bytes: ByteArray, password: String): Opened {
    val plain = try {
        BackupCrypto.decrypt(bytes, password)
    } catch (e: BackupCrypto.InvalidBackupException) {
        return Opened.Failed(
            when (e.failure) {
                BackupCrypto.Failure.NOT_A_BACKUP -> R.string.backup_error_not_a_backup
                BackupCrypto.Failure.NEWER_VERSION -> R.string.backup_error_newer_version
                BackupCrypto.Failure.WRONG_PASSWORD_OR_DAMAGED -> R.string.backup_error_wrong_password
            }
        )
    }

    return try {
        Opened.Payload(BackupPayloadCodec.decode(String(plain, Charsets.UTF_8)))
    } catch (e: Throwable) {
        Opened.Failed(R.string.backup_error_damaged)
    }
}

private fun defaultFileName(): String {
    val day = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"))
    return "${SettingsBackup.DEFAULT_FILE_PREFIX}$day.mnbak"
}

private fun write(context: Context, uri: Uri, bytes: ByteArray) {
    val stream = context.contentResolver.openOutputStream(uri)
        ?: error("no output stream for $uri")

    stream.use { it.write(bytes) }
}

private fun read(context: Context, uri: Uri): ByteArray {
    val stream = context.contentResolver.openInputStream(uri)
        ?: error("no input stream for $uri")

    return stream.use { it.readBytes() }
}

private fun Context.findActivity(): Activity? {
    var current: Context? = this

    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }

    return null
}

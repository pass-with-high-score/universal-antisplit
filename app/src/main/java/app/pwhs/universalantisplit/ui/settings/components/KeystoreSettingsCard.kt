package app.pwhs.universalantisplit.ui.settings.components

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pwhs.universalantisplit.R
import app.pwhs.universalantisplit.domain.KeystoreInfo
import app.pwhs.universalantisplit.engine.signer.CreateKeystoreParams
import app.pwhs.universalantisplit.theme.Spacing
import app.pwhs.universalantisplit.ui.components.AppConfirmDialog

@Composable
fun KeystoreSettingsCard(
    keystores: List<KeystoreInfo>,
    isLoading: Boolean,
    message: String?,
    onSelectKeystore: (String) -> Unit,
    onCreateKeystore: (CreateKeystoreParams, Uri?) -> Unit,
    onExportKeystore: (Uri, String) -> Unit,
    onImportKeystore: (Uri, String?, String?) -> Unit,
    onDeleteKeystore: (String) -> Unit,
    onClearMessage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current

    var pendingImportUri by remember { mutableStateOf<Uri?>(null) }
    var pendingExportId by remember { mutableStateOf<String?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var pendingCreateParams by remember { mutableStateOf<CreateKeystoreParams?>(null) }
    var pendingDeleteKeystore by remember { mutableStateOf<KeystoreInfo?>(null) }

    LaunchedEffect(message) {
        if (!message.isNullOrBlank()) {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            onClearMessage()
        }
    }

    val createBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-pkcs12")
    ) { uri ->
        val params = pendingCreateParams
        pendingCreateParams = null
        if (params != null && uri != null) {
            onCreateKeystore(params, uri)
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-pkcs12")
    ) { uri ->
        val id = pendingExportId
        pendingExportId = null
        if (uri != null && id != null) {
            onExportKeystore(uri, id)
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { pendingImportUri = it }
    }

    if (showCreateDialog) {
        CreateKeystoreDialog(
            onDismiss = { showCreateDialog = false },
            onCreate = { params, saveBackup ->
                showCreateDialog = false
                if (saveBackup) {
                    pendingCreateParams = params
                    val safeName = params.alias.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    createBackupLauncher.launch("$safeName.p12")
                } else {
                    onCreateKeystore(params, null)
                }
            },
        )
    }

    pendingDeleteKeystore?.let { ks ->
        AppConfirmDialog(
            onDismissRequest = { pendingDeleteKeystore = null },
            icon = Icons.Rounded.DeleteOutline,
            isDestructive = true,
            title = stringResource(R.string.keystore_delete_title),
            message = stringResource(R.string.keystore_delete_message, ks.alias),
            confirmText = stringResource(R.string.action_confirm),
            cancelText = stringResource(R.string.action_cancel),
            onConfirm = {
                pendingDeleteKeystore = null
                onDeleteKeystore(ks.id)
            },
            onCancel = { pendingDeleteKeystore = null },
        )
    }

    pendingImportUri?.let { uri ->
        var password by remember { mutableStateOf("") }
        var alias by remember { mutableStateOf("") }

        AppConfirmDialog(
            onDismissRequest = { pendingImportUri = null },
            icon = Icons.Rounded.Key,
            title = stringResource(R.string.keystore_import_dialog_title),
            message = stringResource(R.string.keystore_import_dialog_desc),
            confirmText = stringResource(R.string.action_confirm),
            cancelText = stringResource(R.string.action_cancel),
            onConfirm = {
                val pass = password.trim().ifEmpty { null }
                val al = alias.trim().ifEmpty { null }
                onImportKeystore(uri, pass, al)
                pendingImportUri = null
            },
            onCancel = { pendingImportUri = null },
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(Spacing.M),
            ) {
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(stringResource(R.string.keystore_password_field)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = alias,
                    onValueChange = { alias = it },
                    label = { Text(stringResource(R.string.keystore_alias_field)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    OutlinedCard(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
    ) {
        Column(
            modifier = Modifier.padding(Spacing.M),
            verticalArrangement = Arrangement.spacedBy(Spacing.S),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.S),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Key,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = stringResource(R.string.keystore_list_title, keystores.size),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (isLoading) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                }
            }

            keystores.forEach { ks ->
                KeystoreListItem(
                    keystore = ks,
                    enabled = !isLoading,
                    onSelect = { if (!ks.isActive) onSelectKeystore(ks.id) },
                    onCopyFingerprint = {
                        clipboardManager.setText(AnnotatedString(ks.sha256Fingerprint))
                        Toast.makeText(
                            context,
                            context.getString(R.string.keystore_fingerprint_copied),
                            Toast.LENGTH_SHORT,
                        ).show()
                    },
                    onExport = {
                        pendingExportId = ks.id
                        val safeName = ks.alias.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                        exportLauncher.launch("$safeName.p12")
                    },
                    onDelete = if (ks.isCustom) {
                        { pendingDeleteKeystore = ks }
                    } else null,
                )
            }

            Spacer(Modifier.height(Spacing.XS))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.S),
            ) {
                FilledTonalButton(
                    onClick = { showCreateDialog = true },
                    enabled = !isLoading,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.keystore_create_title),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                    )
                }

                Button(
                    onClick = { importLauncher.launch(arrayOf("*/*")) },
                    enabled = !isLoading,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FileDownload,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.keystore_import_title),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun KeystoreListItem(
    keystore: KeystoreInfo,
    enabled: Boolean,
    onSelect: () -> Unit,
    onCopyFingerprint: () -> Unit,
    onExport: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    val borderColor = if (keystore.isActive) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }
    val containerColor = if (keystore.isActive) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
    } else {
        MaterialTheme.colorScheme.surface
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        border = BorderStroke(if (keystore.isActive) 1.5.dp else 1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onSelect),
    ) {
        Column(modifier = Modifier.padding(Spacing.S + 4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = if (keystore.isActive) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = if (keystore.isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(Spacing.S))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = keystore.alias,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (keystore.isActive) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Text(
                                text = if (keystore.isActive) {
                                    stringResource(R.string.keystore_active_badge)
                                } else if (keystore.isCustom) {
                                    stringResource(R.string.keystore_badge_custom)
                                } else {
                                    stringResource(R.string.keystore_badge_default)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.sp,
                                color = if (keystore.isActive) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Text(
                        text = "${keystore.algorithm} • ${stringResource(R.string.keystore_valid_until, keystore.validUntil)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                IconButton(onClick = onExport, enabled = enabled, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.FileUpload,
                        contentDescription = stringResource(R.string.keystore_export_title),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
                if (onDelete != null) {
                    IconButton(onClick = onDelete, enabled = enabled, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = stringResource(R.string.keystore_delete_title),
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onCopyFingerprint)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "SHA-256: ${keystore.sha256Fingerprint}",
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.Rounded.ContentCopy,
                    contentDescription = stringResource(R.string.keystore_fingerprint_copied),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

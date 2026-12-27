package app.pwhs.universalantisplit.ui.main.components

import android.graphics.drawable.Drawable
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.window.DialogProperties
import app.pwhs.universalantisplit.theme.Spacing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.pwhs.universalantisplit.R
import app.pwhs.universalantisplit.domain.signature.AppSignatureInfo
import app.pwhs.universalantisplit.engine.signature.ApkSignatureReader
import app.pwhs.universalantisplit.theme.UniversalAntiSplitTheme
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private data class MergedAppInfo(
    val icon: Drawable?,
    val label: String?,
    val packageName: String?,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MergeSuccessDialog(
    outputPath: String,
    outputFile: File,
    onInstall: (File) -> Unit,
    onShare: (File) -> Unit,
    onDismiss: () -> Unit,
    onViewSignature: ((File, AppSignatureInfo?) -> Unit)? = null,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    val sizeText = remember(outputFile) {
        Formatter.formatShortFileSize(context, outputFile.length())
    }

    val appInfo by produceState<MergedAppInfo?>(initialValue = null, outputFile) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val pm = context.packageManager
                val info = pm.getPackageArchiveInfo(outputFile.absolutePath, 0)
                    ?.applicationInfo ?: return@runCatching null
                info.sourceDir = outputFile.absolutePath
                info.publicSourceDir = outputFile.absolutePath
                MergedAppInfo(info.loadIcon(pm), info.loadLabel(pm).toString(), info.packageName)
            }.getOrNull()
        }
    }

    val signatureInfo by produceState<AppSignatureInfo?>(initialValue = null, outputFile) {
        value = withContext(Dispatchers.IO) {
            runCatching { ApkSignatureReader.readFastFromApkFile(outputFile) }.getOrNull()
        }
    }

    BasicAlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.padding(horizontal = Spacing.L),
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp,
            shadowElevation = 6.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.M)
            ) {
                // Centered Icon Badge
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(32.dp)
                    )
                }

                // Centered Title
                Text(
                    text = stringResource(R.string.dialog_merge_complete_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )

                // App Info Header
                appInfo?.let { info ->
                    MergedAppHeader(info = info)
                }

                // Description
                Text(
                    text = stringResource(R.string.dialog_merge_complete_desc, "").trim(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )

                // Output File Card
                OutputFileCard(
                    fileName = outputFile.name,
                    sizeText = sizeText,
                    path = outputPath,
                    onCopy = {
                        clipboard.setText(AnnotatedString(outputPath))
                        Toast.makeText(
                            context,
                            context.getString(R.string.msg_copied_package, outputFile.name),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                )

                // Signed Certificate Summary Card
                signatureInfo?.let { sig ->
                    val primaryCert = sig.certificates.firstOrNull()
                    if (primaryCert != null) {
                        SignedCertificateSummaryCard(
                            subject = primaryCert.subject,
                            sha256 = primaryCert.sha256,
                            schemes = sig.verifiedSchemes,
                            onCopySha256 = {
                                clipboard.setText(AnnotatedString(primaryCert.sha256))
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.signature_sha256_copied),
                                    Toast.LENGTH_SHORT
                                ).show()
                            },
                            onClick = if (onViewSignature != null) {
                                { onViewSignature(outputFile, sig) }
                            } else {
                                null
                            }
                        )
                    }
                }

                Spacer(Modifier.height(Spacing.XS))

                // Action Buttons
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(Spacing.S)
                ) {
                    Button(
                        onClick = { onInstall(outputFile) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.InstallMobile,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(Spacing.XS))
                        Text(
                            text = stringResource(R.string.action_install_merged),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    if (onViewSignature != null) {
                        OutlinedButton(
                            onClick = { onViewSignature(outputFile, signatureInfo) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Fingerprint,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(Spacing.XS))
                            Text(
                                text = stringResource(R.string.signature_action_view),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.S)
                    ) {
                        OutlinedButton(
                            onClick = { onShare(outputFile) },
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(Spacing.XS))
                            Text(
                                text = stringResource(R.string.action_share_merged),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        OutlinedButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Text(
                                text = stringResource(R.string.action_close),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MergedAppHeader(info: MergedAppInfo) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (info.icon != null) {
            AsyncImage(
                model = info.icon,
                contentDescription = null,
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(10.dp))
            )
            Spacer(Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = info.label ?: info.packageName.orEmpty(),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            info.packageName?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Preview
@Composable
private fun MergeSuccessDialogPreview() {
    UniversalAntiSplitTheme {
        MergeSuccessDialog(
            outputPath = "/sdcard/Download/UniversalAntiSplit/com.example.app_v1.0_merged.apk",
            outputFile = File("/sdcard/Download/UniversalAntiSplit/com.example.app_v1.0_merged.apk"),
            onInstall = {},
            onShare = {},
            onDismiss = {},
        )
    }
}

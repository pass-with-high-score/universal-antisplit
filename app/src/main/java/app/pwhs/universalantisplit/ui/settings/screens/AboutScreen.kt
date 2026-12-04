package app.pwhs.universalantisplit.ui.settings.screens

import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Policy
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pwhs.universalantisplit.R
import app.pwhs.universalantisplit.ui.settings.SettingsScreenViewModel
import app.pwhs.universalantisplit.ui.settings.components.AboutDeviceInfoDialog
import app.pwhs.universalantisplit.ui.settings.components.AboutRow
import app.pwhs.universalantisplit.ui.settings.components.AboutRowDivider
import app.pwhs.universalantisplit.ui.settings.components.AboutRowImage
import app.pwhs.universalantisplit.ui.settings.components.AboutRowPainter
import app.pwhs.universalantisplit.ui.settings.components.AboutSectionLabel
import app.pwhs.universalantisplit.ui.settings.components.AppUpdateDialog
import app.pwhs.universalantisplit.ui.settings.components.openExternalUrl
import coil.compose.AsyncImage
import org.koin.androidx.compose.koinViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SettingsScreenViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val navBarPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    var showDeviceInfoDialog by remember { mutableStateOf(false) }

    val versionDisplay = remember {
        val info = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        val name = info?.versionName ?: "1.0.1"
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info?.longVersionCode?.toString() ?: "2"
        } else {
            @Suppress("DEPRECATION")
            info?.versionCode?.toString() ?: "2"
        }
        "v$name ($code)"
    }

    LaunchedEffect(state.updateState.statusMessage) {
        state.updateState.statusMessage?.let { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            viewModel.clearUpdateStatusMessage()
        }
    }

    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            LargeTopAppBar(
                expandedHeight = 120.dp,
                title = {
                    Text(
                        text = stringResource(R.string.settings_section_about),
                        style = MaterialTheme.typography.headlineMedium,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.settings_nav_back),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize(),
            contentPadding = PaddingValues(bottom = navBarPadding + 32.dp),
        ) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 24.dp, bottom = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    AsyncImage(
                        model = R.drawable.ic_app_logo,
                        contentDescription = stringResource(R.string.app_name),
                        modifier = Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(18.dp)),
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.sp,
                        ),
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = versionDisplay,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item { HorizontalDivider() }

            item { AboutSectionLabel(stringResource(R.string.about_section_app)) }
            item {
                AboutRow(
                    icon = Icons.Rounded.SystemUpdate,
                    title = stringResource(R.string.settings_check_update_title),
                    subtitle = if (state.updateState.isChecking) {
                        stringResource(R.string.update_checking)
                    } else {
                        stringResource(R.string.settings_check_update_sub)
                    },
                    trailing = if (state.updateState.isChecking) {
                        { CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp) }
                    } else null,
                    onClick = { viewModel.checkForUpdates(manual = true) },
                )
            }
            item { AboutRowDivider() }
            item {
                AboutRow(
                    icon = Icons.Rounded.Language,
                    title = stringResource(R.string.about_website_title),
                    subtitle = stringResource(R.string.about_website_url),
                    showExternalIcon = true,
                    onClick = { openExternalUrl(context, "https://antisplit.pwhs.app") },
                )
            }
            item { AboutRowDivider() }
            item {
                AboutRow(
                    icon = Icons.Rounded.Code,
                    title = stringResource(R.string.about_project_repo),
                    subtitle = stringResource(R.string.about_view_on_github),
                    showExternalIcon = true,
                    onClick = { openExternalUrl(context, "https://github.com/pass-with-high-score/universal-antisplit") },
                )
            }
            item { HorizontalDivider(modifier = Modifier.padding(top = 8.dp)) }

            item { AboutSectionLabel(stringResource(R.string.about_section_ecosystem)) }
            item {
                AboutRowImage(
                    drawableRes = R.drawable.ic_universal_installer,
                    title = stringResource(R.string.project_installer_title),
                    subtitle = stringResource(R.string.project_installer_desc),
                    onClick = { openExternalUrl(context, "https://universal-installer.pwhs.app") },
                )
            }
            item { AboutRowDivider() }
            item {
                AboutRowImage(
                    drawableRes = R.drawable.ic_blockads,
                    title = stringResource(R.string.project_blockads_title),
                    subtitle = stringResource(R.string.project_blockads_desc),
                    onClick = { openExternalUrl(context, "https://github.com/pass-with-high-score/blockads-android") },
                )
            }
            item { HorizontalDivider(modifier = Modifier.padding(top = 8.dp)) }

            item { AboutSectionLabel(stringResource(R.string.about_section_community)) }
            item {
                AboutRowPainter(
                    iconPainter = painterResource(R.drawable.ic_telegram),
                    iconTint = Color(0xFF0088CC),
                    title = stringResource(R.string.about_telegram_title),
                    subtitle = stringResource(R.string.about_telegram_desc),
                    onClick = { openExternalUrl(context, "https://t.me/blockads_android") },
                )
            }
            item { AboutRowDivider() }
            item {
                AboutRowPainter(
                    iconPainter = painterResource(R.drawable.ic_telegram),
                    iconTint = Color(0xFF0088CC),
                    title = stringResource(R.string.about_telegram_chat_title),
                    subtitle = stringResource(R.string.about_telegram_chat_desc),
                    onClick = { openExternalUrl(context, "https://t.me/blockads_android_chat") },
                )
            }
            item { AboutRowDivider() }
            item {
                AboutRow(
                    icon = Icons.Rounded.Person,
                    title = stringResource(R.string.about_creator_title),
                    subtitle = stringResource(R.string.about_creator_subtitle),
                    showExternalIcon = true,
                    onClick = { openExternalUrl(context, "https://github.com/pass-with-high-score") },
                )
            }
            item { HorizontalDivider(modifier = Modifier.padding(top = 8.dp)) }

            item { AboutSectionLabel(stringResource(R.string.about_section_legal)) }
            item {
                AboutRow(
                    icon = Icons.Rounded.Description,
                    title = stringResource(R.string.about_license_title),
                    subtitle = stringResource(R.string.about_license_subtitle),
                    showExternalIcon = true,
                    onClick = {
                        openExternalUrl(context, "https://github.com/pass-with-high-score/universal-antisplit/blob/main/LICENSE")
                    },
                )
            }
            item { AboutRowDivider() }
            item {
                AboutRow(
                    icon = Icons.Rounded.Policy,
                    title = stringResource(R.string.about_privacy_title),
                    subtitle = stringResource(R.string.about_privacy_subtitle),
                    showExternalIcon = true,
                    onClick = { openExternalUrl(context, "https://antisplit.pwhs.app/privacy") },
                )
            }
            item { AboutRowDivider() }
            item {
                AboutRow(
                    icon = Icons.Rounded.Gavel,
                    title = stringResource(R.string.about_terms_title),
                    subtitle = stringResource(R.string.about_terms_subtitle),
                    showExternalIcon = true,
                    onClick = { openExternalUrl(context, "https://antisplit.pwhs.app/terms") },
                )
            }
            item { HorizontalDivider(modifier = Modifier.padding(top = 8.dp)) }

            item { AboutSectionLabel(stringResource(R.string.about_section_device)) }
            item {
                AboutRow(
                    icon = Icons.Rounded.Smartphone,
                    title = stringResource(R.string.about_device_info_title),
                    subtitle = "${Build.MANUFACTURER} ${Build.MODEL}",
                    onClick = { showDeviceInfoDialog = true },
                )
            }
        }
    }

    if (showDeviceInfoDialog) {
        AboutDeviceInfoDialog(onDismiss = { showDeviceInfoDialog = false })
    }

    if (state.updateState.availableRelease != null && state.showUpdateDialog) {
        AppUpdateDialog(
            state = state.updateState,
            onStartDownload = viewModel::downloadAndInstallUpdate,
            onDismiss = viewModel::dismissUpdateDialog,
        )
    }
}

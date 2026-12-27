package app.pwhs.universalantisplit.ui.settings.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pwhs.universalantisplit.R
import app.pwhs.universalantisplit.ui.settings.SettingsScreenViewModel
import app.pwhs.universalantisplit.ui.settings.components.KeystoreSettingsCard
import app.pwhs.universalantisplit.ui.settings.components.SettingsCardGroup
import app.pwhs.universalantisplit.ui.settings.components.SettingsSwitchRow
import org.koin.androidx.compose.koinViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SigningSettingsScreen(
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SettingsScreenViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val navBarPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            LargeTopAppBar(
                expandedHeight = 120.dp,
                title = {
                    Text(
                        text = stringResource(R.string.settings_hub_signing_title),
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
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 8.dp,
                bottom = navBarPadding + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                SettingsCardGroup(
                    title = stringResource(R.string.settings_section_signature),
                    items = listOf(
                        {
                            SettingsSwitchRow(
                                title = stringResource(R.string.setting_auto_sign_title),
                                subtitle = stringResource(R.string.settings_auto_sign_desc),
                                icon = Icons.Rounded.VerifiedUser,
                                checked = state.autoSign,
                                onCheckedChange = viewModel::setAutoSign,
                            )
                        },
                        {
                            SettingsSwitchRow(
                                title = stringResource(R.string.settings_bypass_signature_title),
                                subtitle = stringResource(R.string.settings_bypass_signature_desc),
                                icon = Icons.Rounded.Shield,
                                checked = state.bypassSignature,
                                onCheckedChange = viewModel::setBypassSignature,
                            )
                        },
                    ),
                )
            }

            item {
                Box(modifier = Modifier.padding(top = 4.dp)) {
                    KeystoreSettingsCard(
                        keystores = state.keystores,
                        isLoading = state.isKeystoreLoading,
                        message = state.keystoreMessage,
                        onSelectKeystore = viewModel::selectKeystore,
                        onCreateKeystore = viewModel::createKeystore,
                        onExportKeystore = viewModel::exportKeystore,
                        onImportKeystore = viewModel::importKeystore,
                        onDeleteKeystore = viewModel::deleteKeystore,
                        onClearMessage = viewModel::clearKeystoreMessage,
                    )
                }
            }
        }
    }
}

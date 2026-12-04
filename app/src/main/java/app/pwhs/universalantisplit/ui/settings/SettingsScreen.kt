package app.pwhs.universalantisplit.ui.settings

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pwhs.universalantisplit.R
import app.pwhs.universalantisplit.ui.settings.components.AppUpdateDialog
import app.pwhs.universalantisplit.ui.settings.components.SettingsCardGroup
import app.pwhs.universalantisplit.ui.settings.components.SettingsNavRow
import app.pwhs.universalantisplit.ui.settings.components.matchesSettingsQuery
import kotlinx.coroutines.delay
import org.koin.androidx.compose.koinViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBackClick: (() -> Unit)? = null,
    onAppearanceClick: () -> Unit = {},
    onLanguageClick: () -> Unit = {},
    onEngineClick: () -> Unit = {},
    onSigningClick: () -> Unit = {},
    onAboutClick: () -> Unit = {},
    onReplayOnboardingClick: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: SettingsScreenViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val navBarPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searchActive by rememberSaveable { mutableStateOf(searchQuery.isNotBlank()) }
    val searchFocusRequester = remember { FocusRequester() }
    val q = searchQuery.trim()

    LaunchedEffect(searchActive) {
        if (searchActive) {
            delay(100)
            runCatching { searchFocusRequester.requestFocus() }
        }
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
                        text = stringResource(R.string.settings_title),
                        style = MaterialTheme.typography.headlineMedium,
                    )
                },
                navigationIcon = {
                    if (onBackClick != null) {
                        IconButton(onClick = onBackClick) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.settings_nav_back),
                            )
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            if (searchActive) {
                                searchQuery = ""
                                searchActive = false
                            } else {
                                searchActive = true
                            }
                        },
                    ) {
                        Icon(
                            imageVector = if (searchActive) Icons.Rounded.Close else Icons.Rounded.Search,
                            contentDescription = stringResource(R.string.settings_search_hint),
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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            AnimatedVisibility(visible = searchActive) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text(stringResource(R.string.settings_search_hint)) },
                    leadingIcon = {
                        Icon(imageVector = Icons.Rounded.Search, contentDescription = null)
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(imageVector = Icons.Rounded.Close, contentDescription = null)
                            }
                        }
                    },
                    singleLine = true,
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .focusRequester(searchFocusRequester),
                )
            }

            // Resolve searchable strings in composable scope
            val appearanceTitle = stringResource(R.string.settings_section_appearance)
            val appearanceSub = stringResource(R.string.settings_hub_appearance_sub)
            val languageTitle = stringResource(R.string.settings_language_title)
            val languageSub = stringResource(state.appLanguage.labelRes)
            val engineTitle = stringResource(R.string.settings_hub_engine_title)
            val compressionLabel = stringResource(state.compressionMode.labelRes)
            val engineSub = if (state.align16Kb) {
                "$compressionLabel • 16KB"
            } else {
                compressionLabel
            }
            val signingTitle = stringResource(R.string.settings_hub_signing_title)
            val signingSub = stringResource(R.string.settings_hub_signing_sub)
            val updateTitle = stringResource(R.string.settings_check_update_title)
            val updateSub = if (state.updateState.isChecking) {
                stringResource(R.string.update_checking)
            } else {
                stringResource(R.string.settings_check_update_sub)
            }
            val onboardingTitle = stringResource(R.string.settings_replay_onboarding_title)
            val onboardingSub = stringResource(R.string.settings_replay_onboarding_sub)
            val aboutTitle = stringResource(R.string.settings_section_about)

            val showAppearance = matchesSettingsQuery(q, listOf(appearanceTitle, appearanceSub, "theme dark light amoled color dynamic"))
            val showLanguage = matchesSettingsQuery(q, listOf(languageTitle, languageSub, "language locale vietnamese english"))
            val showEngine = matchesSettingsQuery(q, listOf(engineTitle, engineSub, "compression store deflate 16kb align cache rust"))
            val showSigning = matchesSettingsQuery(q, listOf(signingTitle, signingSub, "sign keystore pms hook pairip signature"))
            val showUpdate = matchesSettingsQuery(q, listOf(updateTitle, updateSub, "update version github release"))
            val showOnboarding = matchesSettingsQuery(q, listOf(onboardingTitle, onboardingSub, "onboarding tutorial welcome"))
            val showAbout = matchesSettingsQuery(q, listOf(aboutTitle, state.appVersion, "about github telegram license privacy device"))

            val anyVisible = showAppearance || showLanguage || showEngine || showSigning ||
                showUpdate || showOnboarding || showAbout

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = navBarPadding + 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // ── Update Available Banner ──
                val availableRelease = state.updateState.availableRelease
                if (availableRelease != null && q.isBlank()) {
                    item(key = "update_banner") {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SystemUpdate,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(24.dp),
                                )
                                Spacer(Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.update_available_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                    Text(
                                        text = stringResource(
                                            R.string.update_version_transition,
                                            state.appVersion,
                                            availableRelease.versionName,
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Button(
                                    onClick = viewModel::openUpdateDialog,
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                ) {
                                    Text(stringResource(R.string.update_banner_action))
                                }
                            }
                        }
                    }
                }

                // ── 1. Interface & Personalization ──
                if (showAppearance || showLanguage) {
                    item(key = "hub_interface") {
                        SettingsCardGroup(
                            title = stringResource(R.string.settings_hub_interface),
                            items = buildList {
                                if (showAppearance) {
                                    add {
                                        SettingsNavRow(
                                            title = appearanceTitle,
                                            subtitle = appearanceSub,
                                            icon = Icons.Rounded.Palette,
                                            onClick = onAppearanceClick,
                                        )
                                    }
                                }
                                if (showLanguage) {
                                    add {
                                        SettingsNavRow(
                                            title = languageTitle,
                                            subtitle = languageSub,
                                            icon = Icons.Rounded.Language,
                                            onClick = onLanguageClick,
                                        )
                                    }
                                }
                            },
                        )
                    }
                }

                // ── 2. Anti-Split & Packaging ──
                if (showEngine || showSigning) {
                    item(key = "hub_processing") {
                        SettingsCardGroup(
                            title = stringResource(R.string.settings_hub_processing),
                            items = buildList {
                                if (showEngine) {
                                    add {
                                        SettingsNavRow(
                                            title = engineTitle,
                                            subtitle = engineSub,
                                            icon = Icons.Rounded.Memory,
                                            onClick = onEngineClick,
                                        )
                                    }
                                }
                                if (showSigning) {
                                    add {
                                        SettingsNavRow(
                                            title = signingTitle,
                                            subtitle = signingSub,
                                            icon = Icons.Rounded.Key,
                                            onClick = onSigningClick,
                                        )
                                    }
                                }
                            },
                        )
                    }
                }

                // ── 3. Updates & About ──
                if (showUpdate || showOnboarding || showAbout) {
                    item(key = "hub_updates_about") {
                        SettingsCardGroup(
                            title = stringResource(R.string.settings_hub_updates_help),
                            items = buildList {
                                if (showUpdate) {
                                    add {
                                        SettingsNavRow(
                                            title = updateTitle,
                                            subtitle = updateSub,
                                            icon = Icons.Rounded.SystemUpdate,
                                            trailing = if (state.updateState.isChecking) {
                                                {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(18.dp),
                                                        strokeWidth = 2.dp,
                                                    )
                                                }
                                            } else null,
                                            onClick = { viewModel.checkForUpdates(manual = true) },
                                        )
                                    }
                                }
                                if (showOnboarding) {
                                    add {
                                        SettingsNavRow(
                                            title = onboardingTitle,
                                            subtitle = onboardingSub,
                                            icon = Icons.Rounded.Replay,
                                            onClick = onReplayOnboardingClick,
                                        )
                                    }
                                }
                                if (showAbout) {
                                    add {
                                        SettingsNavRow(
                                            title = aboutTitle,
                                            subtitle = "v${state.appVersion}",
                                            icon = Icons.Rounded.Info,
                                            onClick = onAboutClick,
                                        )
                                    }
                                }
                            },
                        )
                    }
                }

                if (q.isNotBlank() && !anyVisible) {
                    item(key = "empty_search") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 48.dp, start = 32.dp, end = 32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SearchOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(48.dp),
                            )
                            Text(
                                text = stringResource(R.string.settings_search_no_results),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                            )
                            Text(
                                text = stringResource(R.string.settings_search_no_results_sub, q),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
    }

    if (state.updateState.availableRelease != null && state.showUpdateDialog) {
        AppUpdateDialog(
            state = state.updateState,
            onStartDownload = viewModel::downloadAndInstallUpdate,
            onDismiss = viewModel::dismissUpdateDialog,
        )
    }
}

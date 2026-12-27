package app.pwhs.universalantisplit.ui.main

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import app.pwhs.universalantisplit.R
import app.pwhs.universalantisplit.data.DataRepository
import app.pwhs.universalantisplit.data.cache.AppCacheManager
import app.pwhs.universalantisplit.data.local.PreferenceKeys
import app.pwhs.universalantisplit.data.local.dataStore
import app.pwhs.universalantisplit.data.repository.HistoryRepository
import app.pwhs.universalantisplit.data.scanner.IntegrityScanner
import app.pwhs.universalantisplit.data.scanner.PackageScanner
import app.pwhs.universalantisplit.domain.InstalledAppInfo
import app.pwhs.universalantisplit.domain.SplitPackageInfo
import app.pwhs.universalantisplit.engine.merger.ApkMerger
import app.pwhs.universalantisplit.engine.merger.ApkOutputManager
import app.pwhs.universalantisplit.engine.merger.MergeOptions
import app.pwhs.universalantisplit.engine.merger.SplitExtractionHelper
import app.pwhs.universalantisplit.engine.signature.ApkSignatureReader
import app.pwhs.universalantisplit.protocol.UniversalInstallerProtocol
import app.pwhs.universalantisplit.worker.ApkMergerWorker
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

class MainScreenViewModel(
    private val context: Context,
    private val dataRepository: DataRepository,
    private val packageScanner: PackageScanner,
    private val apkMerger: ApkMerger,
    private val apkOutputManager: ApkOutputManager,
    private val splitExtractionHelper: SplitExtractionHelper,
    private val historyRepository: HistoryRepository,
    private val workManager: WorkManager,
    private val appCacheManager: AppCacheManager,
    private val apkInstaller: app.pwhs.universalantisplit.engine.ApkInstaller,
    private val apkSignerManager: app.pwhs.universalantisplit.engine.signer.ApkSignerManager,
) : ViewModel() {

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val _events = Channel<MainEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var currentInstalledApp: InstalledAppInfo? = null
    private var currentExternalPackage: SplitPackageInfo? = null

    private val singleMergeHandler = SingleMergeHandler(
        context = context,
        workManager = workManager,
        scope = viewModelScope,
        uiStateFlow = _uiState,
        sendEvent = { _events.send(it) }
    )

    init {
        loadInstalledApps()
        observeMergeWorker()
        observeSettings()
        refreshCacheSize()
        refreshKeystores()
    }

    fun refreshKeystores() {
        viewModelScope.launch {
            val list = runCatching { apkSignerManager.listKeystores() }.getOrDefault(emptyList())
            _uiState.update {
                it.copy(
                    keystores = list,
                    activeKeystore = list.firstOrNull { ks -> ks.isActive } ?: list.firstOrNull(),
                )
            }
        }
    }

    fun showKeystorePicker(show: Boolean) {
        if (show) refreshKeystores()
        _uiState.update { it.copy(isKeystorePickerVisible = show) }
    }

    fun selectKeystore(id: String) {
        viewModelScope.launch {
            apkSignerManager.setActiveKeystore(id).onSuccess { list ->
                val active = list.firstOrNull { it.isActive } ?: list.firstOrNull()
                _uiState.update {
                    it.copy(
                        keystores = list,
                        activeKeystore = active,
                        isKeystorePickerVisible = false,
                    )
                }
                if (active != null) {
                    _events.send(
                        MainEvent.ShowMessage(context.getString(R.string.keystore_switched_success, active.alias))
                    )
                }
            }
        }
    }

    private fun observeSettings() {
        viewModelScope.launch {
            context.dataStore.data.collect { prefs ->
                val autoSign = prefs[PreferenceKeys.AUTO_SIGN] ?: true
                val bypassSig = prefs[PreferenceKeys.BYPASS_SIGNATURE] ?: false
                _uiState.update { it.copy(autoSignMergedApk = autoSign, bypassSignature = bypassSig) }
            }
        }
    }

    fun loadInstalledApps() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingApps = true) }
            val apps = packageScanner.getInstalledApps()
            _uiState.update { it.copy(installedApps = apps, isLoadingApps = false) }
        }
    }

    fun showAppPicker(show: Boolean) {
        _uiState.update { it.copy(isAppPickerVisible = show) }
        if (show) {
            loadInstalledApps()
        }
    }

    fun onInstalledAppSelected(app: InstalledAppInfo) {
        currentInstalledApp = app
        currentExternalPackage = null

        val splits = mutableListOf<String>()
        splits.add("base.apk (Main)")
        app.splitPaths.forEach { path ->
            splits.add(File(path).name)
        }

        val filesToScan = mutableListOf<File>()
        if (app.baseApkPath.isNotEmpty()) filesToScan.add(File(app.baseApkPath))
        app.splitPaths.forEach { filesToScan.add(File(it)) }

        _uiState.update {
            it.copy(
                selectedAppName = app.appName,
                selectedPackageName = app.packageName,
                selectedVersionName = app.versionName,
                selectedFileSize = app.sizeFormatted,
                splitCount = splits.size,
                splitItems = splits,
                selectedSplitItems = splits.toSet(),
                isPairIpDetected = false,
                integrityResult = null,
                isAppPickerVisible = false,
                isInstalledApp = true,
                iconBitmap = null,
                isMerging = false,
            )
        }
        viewModelScope.launch {
            _events.send(MainEvent.ShowMessage(context.getString(R.string.msg_selected_app, app.appName)))
            val scanResult = withContext(Dispatchers.IO) { IntegrityScanner.scanApkFiles(filesToScan) }
            val sigInfo = withContext(Dispatchers.IO) {
                ApkSignatureReader.readFromInstalledPackage(context, app.packageName)
                    ?: filesToScan.firstOrNull()?.let { ApkSignatureReader.readFromApkFile(it) }
            }
            _uiState.update {
                it.copy(
                    integrityResult = scanResult,
                    signatureInfo = sigInfo,
                    isPairIpDetected = scanResult.isPairIpDetected,
                    bypassSignature = scanResult.isPairIpDetected,
                )
            }
        }
    }

    private fun applyExternalPackage(info: SplitPackageInfo) {
        currentExternalPackage = info
        currentInstalledApp = null
        _uiState.update {
            it.copy(
                selectedAppName = info.appName ?: info.name,
                selectedPackageName = info.packageName,
                selectedVersionName = info.versionName,
                selectedFileSize = info.sizeFormatted,
                splitCount = info.splitNames.size,
                splitItems = info.splitNames,
                selectedSplitItems = info.splitNames.toSet(),
                isPairIpDetected = info.isPairIpDetected,
                integrityResult = null,
                signatureInfo = null,
                bypassSignature = info.isPairIpDetected,
                isInstalledApp = false,
                iconBitmap = info.iconBitmap,
                isMerging = false,
            )
        }
        val baseFile = info.baseApkPath?.let { File(it) }
        if (baseFile != null && baseFile.exists()) {
            viewModelScope.launch {
                val sig = withContext(Dispatchers.IO) { ApkSignatureReader.readFromApkFile(baseFile) }
                _uiState.update { it.copy(signatureInfo = sig) }
            }
        }
    }

    fun onExternalFileSelected(uri: Uri) {
        viewModelScope.launch {
            val displayName = withContext(Dispatchers.IO) { resolveDisplayName(uri) }
            if (!app.pwhs.universalantisplit.data.scanner.PackageScanner.isSupportedFileName(displayName)) {
                _events.send(MainEvent.ShowMessage(context.getString(R.string.msg_unsupported_file_format)))
                return@launch
            }
            _uiState.update {
                it.copy(
                    isAnalyzingFile = true,
                    analyzingFileName = displayName,
                )
            }
            try {
                val info = packageScanner.inspectExternalFile(uri)
                if (info != null) {
                    applyExternalPackage(info)
                    _events.send(MainEvent.ShowMessage(context.getString(R.string.msg_loaded_file, info.appName ?: info.name)))
                } else {
                    _events.send(MainEvent.ShowMessage(context.getString(R.string.msg_unsupported_file_format)))
                }
            } finally {
                _uiState.update {
                    it.copy(
                        isAnalyzingFile = false,
                        analyzingFileName = null,
                    )
                }
            }
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver?.query(
                uri,
                arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            } ?: uri.lastPathSegment?.substringAfterLast('/')
        }.getOrNull()
    }

    fun onToggleSplitItem(item: String) {
        if (isLockedBaseComponent(item)) {
            return
        }
        _uiState.update { current ->
            val updated = if (item in current.selectedSplitItems) {
                current.selectedSplitItems - item
            } else {
                current.selectedSplitItems + item
            }
            current.copy(selectedSplitItems = updated)
        }
    }

    fun onSelectAllSplits(select: Boolean) {
        _uiState.update { current ->
            val updated = if (select) {
                current.splitItems.toSet()
            } else {
                current.splitItems.filter { isLockedBaseComponent(it) }.toSet()
            }
            current.copy(selectedSplitItems = updated)
        }
    }

    private fun isLockedBaseComponent(item: String): Boolean =
        item.startsWith("base.apk", ignoreCase = true) ||
            item.equals(app.pwhs.universalantisplit.engine.aab.AabToApkConverter.BASE_COMPONENT, ignoreCase = true)

    fun onToggleAutoSign(autoSign: Boolean) {
        _uiState.update { it.copy(autoSignMergedApk = autoSign) }
    }

    fun onToggleBypassSignature(bypass: Boolean) {
        _uiState.update { it.copy(bypassSignature = bypass) }
        if (bypass && !_uiState.value.isPairIpDetected && _uiState.value.selectedAppName != null) {
            viewModelScope.launch {
                _events.send(MainEvent.ShowMessage(context.getString(R.string.warning_pairip_not_detected_toggle)))
            }
        }
    }

    private fun observeMergeWorker() = singleMergeHandler.observe()

    fun onStartMerge() = singleMergeHandler.startMerge(currentInstalledApp, currentExternalPackage)

    fun onCancelMerge() = singleMergeHandler.cancelMerge()

    private val batchMergeHandler = BatchMergeHandler(
        context = context,
        workManager = workManager,
        scope = viewModelScope,
        uiStateFlow = _uiState,
        sendEvent = { _events.send(it) }
    )

    fun onBatchMergeApps(apps: List<InstalledAppInfo>) {
        if (apps.isEmpty()) return
        showAppPicker(false)

        if (apps.size == 1) {
            onInstalledAppSelected(apps.first())
            onStartMerge()
            return
        }

        viewModelScope.launch {
            _events.send(MainEvent.ShowMessage(context.getString(R.string.msg_batch_merge_started, apps.size)))
        }

        batchMergeHandler.startBatchMerge(
            apps = apps,
            autoSign = _uiState.value.autoSignMergedApk,
            bypassSignature = false
        )
    }

    fun setBatchSheetVisible(visible: Boolean) {
        batchMergeHandler.setSheetVisible(visible)
    }

    fun onCancelBatchMerge() {
        batchMergeHandler.cancelBatch()
    }

    fun onDismissBatchSummary() {
        batchMergeHandler.dismissBatch()
    }

    private val externalIntentHandler = ExternalIntentHandler(context, packageScanner)

    /**
     * Handles incoming intent from external apps, file managers, or Universal Installer.
     */
    fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        viewModelScope.launch {
            val displayName = intent.data?.let { uri ->
                withContext(Dispatchers.IO) { resolveDisplayName(uri) }
            }
            _uiState.update {
                it.copy(
                    isAnalyzingFile = true,
                    analyzingFileName = displayName,
                )
            }
            try {
                when (val result = externalIntentHandler.processIntent(intent, onAutoSignOverride = { onToggleAutoSign(it) })) {
                    is IntentProcessResult.TargetAppFound -> {
                        onInstalledAppSelected(result.app)
                        if (result.autoStart) onStartMerge()
                    }
                    is IntentProcessResult.ExternalFileLoaded -> {
                        applyExternalPackage(result.info)
                        _events.send(MainEvent.ShowMessage(context.getString(R.string.msg_file_received_from_app, result.info.appName ?: result.info.name)))
                        if (result.autoStart) onStartMerge()
                    }
                    is IntentProcessResult.Message -> {
                        _events.send(MainEvent.ShowMessage(result.message))
                    }
                    null -> {}
                }
            } finally {
                _uiState.update {
                    it.copy(
                        isAnalyzingFile = false,
                        analyzingFileName = null,
                    )
                }
            }
        }
    }

    fun setSignatureSheetVisible(visible: Boolean) {
        _uiState.update { it.copy(isSignatureSheetVisible = visible) }
    }

    fun inspectApkSignature(
        file: File,
        preloaded: app.pwhs.universalantisplit.domain.signature.AppSignatureInfo? = null,
    ) {
        if (preloaded != null) {
            _uiState.update { it.copy(signatureInfo = preloaded, isSignatureSheetVisible = true) }
            return
        }
        viewModelScope.launch {
            val sig = withContext(Dispatchers.IO) { ApkSignatureReader.readFromApkFile(file, context) }
            _uiState.update { it.copy(signatureInfo = sig, isSignatureSheetVisible = true) }
        }
    }

    fun installApk(file: File) {
        val uri = apkOutputManager.resolveApkUri(file.absolutePath)
        if (uri == null) {
            viewModelScope.launch {
                _events.send(MainEvent.ShowMessage(context.getString(R.string.history_file_not_found)))
            }
            return
        }
        viewModelScope.launch {
            runCatching { apkInstaller.install(uri) }.onFailure {
                _events.send(MainEvent.ShowMessage(context.getString(R.string.install_failed, it.message ?: "")))
            }
        }
    }

    fun getShareIntent(file: File) = apkOutputManager.createShareIntent(file)

    fun onReset() {
        currentInstalledApp = null
        currentExternalPackage = null
        _uiState.update {
            MainUiState(
                installedApps = it.installedApps,
                autoSignMergedApk = it.autoSignMergedApk,
                bypassSignature = it.bypassSignature,
                keystores = it.keystores,
                activeKeystore = it.activeKeystore,
            )
        }
    }

    fun refreshCacheSize() {
        viewModelScope.launch {
            val breakdown = appCacheManager.getCacheBreakdown()
            _uiState.update { it.copy(cacheSize = breakdown.formattedTotalSize) }
        }
    }

    fun showClearCacheDialog(visible: Boolean) {
        if (visible) refreshCacheSize()
        _uiState.update { it.copy(isClearCacheDialogVisible = visible) }
    }

    fun clearCache(includeLocalMerged: Boolean = false) {
        viewModelScope.launch {
            _uiState.update { it.copy(isClearingCache = true) }
            val bytesFreed = appCacheManager.clearCache(includeLocalMerged)
            val breakdown = appCacheManager.getCacheBreakdown()
            _uiState.update {
                it.copy(
                    isClearingCache = false,
                    cacheSize = breakdown.formattedTotalSize,
                    isClearCacheDialogVisible = false
                )
            }
            _events.send(MainEvent.ShowMessage(context.getString(R.string.home_cache_freed_message, appCacheManager.formatBytes(bytesFreed))))
        }
    }
}

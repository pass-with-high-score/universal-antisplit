package app.pwhs.universalantisplit.ui.main

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import app.pwhs.universalantisplit.R
import app.pwhs.universalantisplit.domain.InstalledAppInfo
import app.pwhs.universalantisplit.domain.SplitPackageInfo
import app.pwhs.universalantisplit.worker.ApkMergerWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

internal class SingleMergeHandler(
    private val context: Context,
    private val workManager: WorkManager,
    private val scope: CoroutineScope,
    private val uiStateFlow: MutableStateFlow<MainUiState>,
    private val sendEvent: suspend (MainEvent) -> Unit,
) {
    fun observe() {
        scope.launch {
            workManager.getWorkInfosForUniqueWorkFlow(ApkMergerWorker.WORK_NAME).collect { workInfos ->
                val workInfo = workInfos.firstOrNull() ?: return@collect
                when (workInfo.state) {
                    WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> {
                        if (uiStateFlow.value.isMerging) {
                            uiStateFlow.update {
                                it.copy(
                                    mergeProgress = 0.05f,
                                    mergeStatusText = context.getString(
                                        R.string.status_analyzing_structure,
                                        it.selectedSplitItems.size
                                    )
                                )
                            }
                        }
                    }
                    WorkInfo.State.RUNNING -> {
                        val progress = workInfo.progress.getFloat(ApkMergerWorker.KEY_PROGRESS, 0.05f)
                        val statusText = workInfo.progress.getString(ApkMergerWorker.KEY_STATUS_TEXT)
                            ?: context.getString(R.string.status_merging_resources)
                        uiStateFlow.update {
                            it.copy(
                                isMerging = true,
                                mergeProgress = progress,
                                mergeStatusText = statusText
                            )
                        }
                    }
                    WorkInfo.State.SUCCEEDED -> {
                        val wasMerging = uiStateFlow.value.isMerging
                        val outPath = workInfo.outputData.getString(ApkMergerWorker.KEY_OUTPUT_FILE_PATH)
                        val displayPath = workInfo.outputData.getString(ApkMergerWorker.KEY_DISPLAY_PATH)
                            ?: outPath ?: ""
                        val outFile = outPath?.let { File(it) }
                        uiStateFlow.update {
                            it.copy(
                                isMerging = false,
                                mergeProgress = 1.0f,
                                mergeStatusText = context.getString(R.string.status_merge_completed),
                                lastCompletedApkFile = outFile,
                                lastCompletedDisplayPath = displayPath
                            )
                        }
                        if (wasMerging && outFile != null) {
                            val uri = runCatching {
                                FileProvider.getUriForFile(
                                    context,
                                    "${context.packageName}.provider",
                                    outFile
                                )
                            }.getOrElse { Uri.fromFile(outFile) }
                            sendEvent(MainEvent.MergeCompleted(displayPath, outFile, uri))
                        }
                    }
                    WorkInfo.State.FAILED -> {
                        val wasMerging = uiStateFlow.value.isMerging
                        val errorMsg = workInfo.outputData.getString(ApkMergerWorker.KEY_ERROR_MESSAGE)
                            ?: context.getString(R.string.msg_merge_failed, "Unknown error")
                        uiStateFlow.update {
                            it.copy(
                                isMerging = false,
                                mergeProgress = 0f,
                                mergeStatusText = ""
                            )
                        }
                        if (wasMerging) {
                            sendEvent(MainEvent.ShowMessage(context.getString(R.string.msg_merge_failed, errorMsg)))
                        }
                    }
                    WorkInfo.State.CANCELLED -> {
                        uiStateFlow.update {
                            it.copy(
                                isMerging = false,
                                mergeProgress = 0f,
                                mergeStatusText = ""
                            )
                        }
                    }
                }
            }
        }
    }

    fun startMerge(
        installedApp: InstalledAppInfo?,
        externalPackage: SplitPackageInfo?,
    ) {
        val state = uiStateFlow.value
        val appName = state.selectedAppName
        if (appName == null) {
            scope.launch {
                sendEvent(MainEvent.ShowMessage(context.getString(R.string.msg_please_select_file)))
            }
            return
        }

        val toMerge = state.selectedSplitItems
        if (toMerge.isEmpty()) {
            scope.launch {
                sendEvent(MainEvent.ShowMessage(context.getString(R.string.msg_please_select_component)))
            }
            return
        }

        uiStateFlow.update {
            it.copy(
                isMerging = true,
                mergeProgress = 0.05f,
                mergeStatusText = context.getString(R.string.status_analyzing_structure, toMerge.size)
            )
        }

        val inputData = workDataOf(
            ApkMergerWorker.KEY_IS_INSTALLED_APP to state.isInstalledApp,
            ApkMergerWorker.KEY_INSTALLED_BASE_APK_PATH to installedApp?.baseApkPath,
            ApkMergerWorker.KEY_INSTALLED_SPLIT_PATHS to (installedApp?.splitPaths ?: emptyList()).toTypedArray(),
            ApkMergerWorker.KEY_EXTERNAL_SOURCE_URI to externalPackage?.sourceUri?.toString(),
            ApkMergerWorker.KEY_SELECTED_SPLIT_NAMES to toMerge.toTypedArray(),
            ApkMergerWorker.KEY_AUTO_SIGN to state.autoSignMergedApk,
            ApkMergerWorker.KEY_BYPASS_SIGNATURE to state.bypassSignature,
            ApkMergerWorker.KEY_APP_NAME to appName,
            ApkMergerWorker.KEY_PACKAGE_NAME to state.selectedPackageName,
            ApkMergerWorker.KEY_VERSION_NAME to state.selectedVersionName
        )

        val workRequest = OneTimeWorkRequestBuilder<ApkMergerWorker>()
            .setInputData(inputData)
            .addTag("apk_merge")
            .build()

        workManager.enqueueUniqueWork(
            ApkMergerWorker.WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            workRequest
        )
    }

    fun cancelMerge() {
        workManager.cancelUniqueWork(ApkMergerWorker.WORK_NAME)
        uiStateFlow.update {
            it.copy(
                isMerging = false,
                mergeProgress = 0f,
                mergeStatusText = ""
            )
        }
    }
}

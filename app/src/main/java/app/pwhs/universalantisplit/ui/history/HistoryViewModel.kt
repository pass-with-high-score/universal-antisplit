package app.pwhs.universalantisplit.ui.history

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pwhs.universalantisplit.data.local.db.entity.ConversionHistory
import app.pwhs.universalantisplit.data.repository.HistoryRepository
import app.pwhs.universalantisplit.domain.ApkFileInfo
import app.pwhs.universalantisplit.engine.ApkFileInfoReader
import app.pwhs.universalantisplit.engine.ApkInstaller
import app.pwhs.universalantisplit.engine.merger.ApkOutputManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

enum class HistoryStatusFilter {
    ALL,
    SUCCESS,
    FAILED,
}

enum class HistorySourceFilter {
    ALL,
    INSTALLED,
    CONTAINER,
}

data class HistoryUiState(
    val allHistoryList: List<ConversionHistory> = emptyList(),
    val searchQuery: String = "",
    val statusFilter: HistoryStatusFilter = HistoryStatusFilter.ALL,
    val sourceFilter: HistorySourceFilter = HistorySourceFilter.ALL,
    val isLoading: Boolean = true,
    val showClearConfirm: Boolean = false,
) {
    val filteredHistoryList: List<ConversionHistory>
        get() {
            return allHistoryList.filter { item ->
                val matchesQuery = if (searchQuery.isBlank()) {
                    true
                } else {
                    item.appName.contains(searchQuery, ignoreCase = true) ||
                        item.packageName.contains(searchQuery, ignoreCase = true) ||
                        item.outputPath.contains(searchQuery, ignoreCase = true)
                }
                val matchesStatus = when (statusFilter) {
                    HistoryStatusFilter.ALL -> true
                    HistoryStatusFilter.SUCCESS -> item.isSuccessful
                    HistoryStatusFilter.FAILED -> !item.isSuccessful
                }
                val matchesSource = when (sourceFilter) {
                    HistorySourceFilter.ALL -> true
                    HistorySourceFilter.INSTALLED -> item.sourceType == "INSTALLED"
                    HistorySourceFilter.CONTAINER -> item.sourceType != "INSTALLED"
                }
                matchesQuery && matchesStatus && matchesSource
            }
        }

    val isFilterActive: Boolean
        get() = searchQuery.isNotBlank() ||
            statusFilter != HistoryStatusFilter.ALL ||
            sourceFilter != HistorySourceFilter.ALL
}

class HistoryViewModel(
    private val historyRepository: HistoryRepository,
    private val apkOutputManager: ApkOutputManager,
    private val apkFileInfoReader: ApkFileInfoReader,
    private val apkInstaller: ApkInstaller,
) : ViewModel() {

    private val _uiState = MutableStateFlow(HistoryUiState())
    val uiState: StateFlow<HistoryUiState> = _uiState.asStateFlow()

    private val _events = Channel<HistoryEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    fun resolveApkFile(outputPath: String): File? = apkOutputManager.resolveApkFile(outputPath)

    fun createInstallIntent(file: File): Intent = apkOutputManager.createInstallIntent(file)

    fun createShareIntent(file: File): Intent = apkOutputManager.createShareIntent(file)

    fun createOpenFolderIntents(file: File): List<Intent> = apkOutputManager.createOpenFolderIntents(file)

    fun installApk(outputPath: String) {
        val uri = apkOutputManager.resolveApkUri(outputPath)
        if (uri == null) {
            viewModelScope.launch { _events.send(HistoryEvent.FileUnavailable) }
            return
        }
        viewModelScope.launch {
            runCatching { apkInstaller.install(uri) }.onFailure {
                if (it is CancellationException) throw it
                _events.send(HistoryEvent.InstallFailed(it.message))
            }
        }
    }

    suspend fun readApkInfo(outputPath: String): ApkFileInfo? = withContext(Dispatchers.IO) {
        resolveApkFile(outputPath)?.let { apkFileInfoReader.read(it) }
    }

    init {
        historyRepository.getAllHistory()
            .onEach { list ->
                _uiState.update { it.copy(allHistoryList = list, isLoading = false) }
            }
            .launchIn(viewModelScope)
    }

    fun onSearchQueryChanged(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun onStatusFilterChanged(filter: HistoryStatusFilter) {
        _uiState.update { it.copy(statusFilter = filter) }
    }

    fun onSourceFilterChanged(filter: HistorySourceFilter) {
        _uiState.update { it.copy(sourceFilter = filter) }
    }

    fun resetFilters() {
        _uiState.update {
            it.copy(
                searchQuery = "",
                statusFilter = HistoryStatusFilter.ALL,
                sourceFilter = HistorySourceFilter.ALL
            )
        }
    }

    fun showClearConfirm(show: Boolean) {
        _uiState.update { it.copy(showClearConfirm = show) }
    }

    fun clearAll() {
        viewModelScope.launch {
            historyRepository.clearAllHistory()
            _uiState.update { it.copy(showClearConfirm = false) }
        }
    }

    fun deleteItem(item: ConversionHistory) {
        viewModelScope.launch {
            historyRepository.deleteHistory(item)
        }
    }
}

package app.pwhs.universalantisplit.engine.updater

import android.content.Context
import android.os.Build
import androidx.core.content.FileProvider
import app.pwhs.universalantisplit.engine.ApkInstaller
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class AppReleaseInfo(
    val tagName: String,
    val versionName: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val downloadUrl: String?,
    val assetName: String?,
    val assetSizeBytes: Long,
)

sealed interface UpdateCheckResult {
    data class UpdateAvailable(val currentVersion: String, val release: AppReleaseInfo) : UpdateCheckResult
    data class UpToDate(val currentVersion: String) : UpdateCheckResult
    data class Error(val message: String) : UpdateCheckResult
}

class AppUpdateChecker(
    private val context: Context,
    private val apkInstaller: ApkInstaller,
) {
    companion object {
        private const val LATEST_RELEASE_API =
            "https://api.github.com/repos/pass-with-high-score/universal-antisplit/releases/latest"
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 15_000
    }

    fun getCurrentVersionName(): String {
        return runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "1.0.0"
    }

    fun getCurrentVersionCode(): Long {
        return runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
        }.getOrDefault(1L)
    }

    suspend fun checkForUpdate(): UpdateCheckResult = withContext(Dispatchers.IO) {
        val currentVersion = getCurrentVersionName()
        try {
            val connection = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Universal-AntiSplit/$currentVersion")
            }

            val responseCode = connection.responseCode
            if (responseCode !in 200..299) {
                connection.disconnect()
                return@withContext UpdateCheckResult.Error("HTTP $responseCode")
            }

            val body = connection.inputStream.bufferedReader().use { it.readText() }
            connection.disconnect()

            val json = JSONObject(body)
            val tagName = json.optString("tag_name", "").trim()
            val latestVersion = tagName.removePrefix("v").removePrefix("V")
            val releaseNotes = json.optString("body", "").trim()
            val htmlUrl = json.optString(
                "html_url",
                "https://github.com/pass-with-high-score/universal-antisplit/releases",
            )

            val assets = json.optJSONArray("assets")
            val selectedAsset = selectBestApkAsset(assets)

            val release = AppReleaseInfo(
                tagName = tagName,
                versionName = latestVersion,
                releaseNotes = releaseNotes,
                htmlUrl = htmlUrl,
                downloadUrl = selectedAsset?.first,
                assetName = selectedAsset?.second,
                assetSizeBytes = selectedAsset?.third ?: 0L,
            )

            if (isNewerVersion(currentVersion, latestVersion)) {
                UpdateCheckResult.UpdateAvailable(currentVersion, release)
            } else {
                UpdateCheckResult.UpToDate(currentVersion)
            }
        } catch (e: Exception) {
            Timber.e(e, "Failed to check for app updates")
            UpdateCheckResult.Error(e.localizedMessage ?: "Network error")
        }
    }

    suspend fun downloadAndInstall(
        release: AppReleaseInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val downloadUrl = release.downloadUrl
                ?: error("No APK asset available for this release")
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            updatesDir.listFiles()?.forEach { it.delete() }

            val fileName = release.assetName ?: "UniversalAntiSplit-${release.tagName}.apk"
            val targetFile = File(updatesDir, fileName)

            val connection = (URL(downloadUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = 30_000
                setRequestProperty("User-Agent", "Universal-AntiSplit/${getCurrentVersionName()}")
            }

            if (connection.responseCode !in 200..299) {
                val code = connection.responseCode
                connection.disconnect()
                error("Download failed (HTTP $code)")
            }

            val totalBytes = connection.contentLengthLong.takeIf { it > 0L } ?: release.assetSizeBytes
            var downloaded = 0L

            connection.inputStream.use { input ->
                FileOutputStream(targetFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        output.write(buffer, 0, read)
                        downloaded += read
                        onProgress(downloaded, totalBytes)
                    }
                    output.flush()
                }
            }
            connection.disconnect()

            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.provider",
                targetFile,
            )
            apkInstaller.install(uri)
        }.onFailure {
            Timber.e(it, "Failed to download or install app update")
        }
    }

    private fun selectBestApkAsset(assets: org.json.JSONArray?): Triple<String, String, Long>? {
        if (assets == null || assets.length() == 0) return null
        val apkAssets = buildList {
            for (i in 0 until assets.length()) {
                val item = assets.optJSONObject(i) ?: continue
                val name = item.optString("name", "")
                val url = item.optString("browser_download_url", "")
                val size = item.optLong("size", 0L)
                if (name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
                    add(Triple(url, name, size))
                }
            }
        }
        if (apkAssets.isEmpty()) return null

        for (abi in Build.SUPPORTED_ABIS) {
            apkAssets.firstOrNull { it.second.contains(abi, ignoreCase = true) }?.let { return it }
        }
        apkAssets.firstOrNull { it.second.contains("universal", ignoreCase = true) }?.let { return it }
        return apkAssets.first()
    }

    internal fun isNewerVersion(current: String, latest: String): Boolean {
        if (latest.isBlank()) return false
        val currentParts = current.split("-", "+").first().split(".").map { it.toIntOrNull() ?: 0 }
        val latestParts = latest.split("-", "+").first().split(".").map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(currentParts.size, latestParts.size)
        for (i in 0 until maxLen) {
            val c = currentParts.getOrElse(i) { 0 }
            val l = latestParts.getOrElse(i) { 0 }
            if (l != c) return l > c
        }
        return false
    }
}

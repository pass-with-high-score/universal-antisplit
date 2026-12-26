package app.pwhs.universalantisplit.engine.merger

import android.app.DownloadManager
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

class ApkOutputManager(private val context: Context) {

    data class OutputDestination(
        val file: File,
        val uri: Uri,
        val displayPath: String,
    )

    suspend fun saveToDownloads(
        sourceApkFile: File,
        baseName: String,
        versionName: String? = null,
    ): OutputDestination = withContext(Dispatchers.IO) {
        val safeAppName = baseName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val versionSuffix = if (!versionName.isNullOrBlank()) "_v$versionName" else ""
        val fileName = "${safeAppName}${versionSuffix}_merged.apk"

        // 1. Always keep a primary copy in app external files directory for reliable local access
        val localDir = context.getExternalFilesDir("merged") ?: context.filesDir
        localDir.mkdirs()
        val localFile = File(localDir, fileName)
        if (localFile.exists()) localFile.delete()
        sourceApkFile.copyTo(localFile, overwrite = true)

        val localUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.provider",
            localFile
        )

        // 2. Export to public Download/UniversalAntiSplit folder
        var publicPath = localFile.absolutePath
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val contentValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/vnd.android.package-archive")
                    put(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        "${Environment.DIRECTORY_DOWNLOADS}/UniversalAntiSplit"
                    )
                }

                val publicUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentValues)
                if (publicUri != null) {
                    resolver.openOutputStream(publicUri)?.use { out ->
                        FileInputStream(sourceApkFile).use { input -> input.copyTo(out) }
                    }
                    // MediaStore may deduplicate the file name (e.g. "app_merged (1).apk")
                    val actualFileName = resolver.query(
                        publicUri,
                        arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                        null,
                        null,
                        null
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    }?.takeIf { it.isNotBlank() } ?: fileName

                    val finalLocalFile = if (actualFileName != fileName) {
                        val renamed = File(localDir, actualFileName)
                        if (renamed.exists()) renamed.delete()
                        if (localFile.renameTo(renamed)) renamed else localFile
                    } else {
                        localFile
                    }
                    publicPath = "/sdcard/${Environment.DIRECTORY_DOWNLOADS}/UniversalAntiSplit/$actualFileName"
                    Timber.i("Saved to public MediaStore downloads: $publicPath")
                    return@withContext OutputDestination(finalLocalFile, publicUri, publicPath)
                }
            } else {
                @Suppress("DEPRECATION")
                val publicDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "UniversalAntiSplit"
                )
                publicDir.mkdirs()
                val publicFile = File(publicDir, fileName)
                sourceApkFile.copyTo(publicFile, overwrite = true)
                publicPath = publicFile.absolutePath
                Timber.i("Saved to public downloads folder: $publicPath")
                return@withContext OutputDestination(publicFile, localUri, publicPath)
            }
        } catch (e: Exception) {
            Timber.w(e, "Failed to copy to public downloads, using app-specific path")
        }

        OutputDestination(localFile, localUri, publicPath)
    }
    fun resolveApkFile(outputPath: String): File? {
        if (outputPath.isBlank()) return null
        val direct = File(outputPath)
        if (direct.exists() && direct.isFile) return direct

        // Check in app-specific merged dir
        val localDir = context.getExternalFilesDir("merged") ?: context.filesDir
        val localFile = File(localDir, direct.name)
        if (localFile.exists() && localFile.isFile) return localFile

        // Check in public Downloads directory
        val publicDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "UniversalAntiSplit"
        )
        val publicFile = File(publicDir, direct.name)
        if (publicFile.exists() && publicFile.isFile) return publicFile

        return null
    }

    fun resolveApkUri(outputPath: String): Uri? {
        if (outputPath.isBlank()) return null
        val name = File(outputPath).name

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            context.contentResolver.query(
                collection,
                arrayOf(MediaStore.Downloads._ID),
                "${MediaStore.Downloads.DISPLAY_NAME}=?",
                arrayOf(name),
                "${MediaStore.Downloads._ID} DESC"
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    return ContentUris.withAppendedId(collection, cursor.getLong(0))
                }
            }
        }

        val file = resolveApkFile(outputPath) ?: return null
        return if (file.canRead()) Uri.fromFile(file) else null
    }

    fun createInstallIntent(file: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.provider",
            file
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun createOpenFolderIntent(file: File): Intent = createOpenFolderIntents(file).first()

    fun createOpenFolderIntents(file: File): List<Intent> {
        val intents = mutableListOf<Intent>()
        val downloadsFolderUri = DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents",
            "primary:${Environment.DIRECTORY_DOWNLOADS}/UniversalAntiSplit"
        )
        intents += Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(downloadsFolderUri, DocumentsContract.Document.MIME_TYPE_DIR)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        intents += Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val folder = file.parentFile ?: file
        runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.provider",
                folder
            )
            intents += Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "resource/folder")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return intents
    }

    fun createShareIntent(file: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.provider",
            file
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = "application/vnd.android.package-archive"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}

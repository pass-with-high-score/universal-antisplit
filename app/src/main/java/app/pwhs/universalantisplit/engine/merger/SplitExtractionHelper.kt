package app.pwhs.universalantisplit.engine.merger

import android.content.Context
import android.net.Uri
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

data class ExtractedSplits(
    val baseApk: File,
    val splitApks: List<File>,
    val stagingDir: File? = null,
    val isAab: Boolean = false,
)

class SplitExtractionHelper(private val context: Context) {

    suspend fun prepareForMerge(
        isInstalledApp: Boolean,
        installedBaseApkPath: String?,
        installedSplitPaths: List<String>,
        externalSourceUri: Uri?,
        selectedSplitNames: Set<String>,
    ): ExtractedSplits = withContext(Dispatchers.IO) {
        if (isInstalledApp) {
            requireNotNull(installedBaseApkPath) { "Installed base APK path is null" }
            val baseFile = File(installedBaseApkPath)
            val selectedSplits = installedSplitPaths
                .map { File(it) }
                .filter { it.name in selectedSplitNames }

            return@withContext ExtractedSplits(
                baseApk = baseFile,
                splitApks = selectedSplits,
                stagingDir = null
            )
        }

        // External container archive (XAPK, APKM, APKS, AAB, ZIP)
        requireNotNull(externalSourceUri) { "External source URI is null" }
        val stagingDir = File(context.cacheDir, "staging_${System.currentTimeMillis()}")
        stagingDir.mkdirs()

        // Stage the archive first to detect whether it is an Android App Bundle (.aab)
        val stagedArchive = File(stagingDir, "source_archive.zip")
        context.contentResolver.openInputStream(externalSourceUri)?.use { input ->
            FileOutputStream(stagedArchive).use { out -> input.copyTo(out) }
        } ?: error("Cannot open external source URI")

        val isAabArchive = runCatching {
            ZipFile(stagedArchive).use { zip ->
                zip.getEntry("BundleConfig.pb") != null ||
                    zip.getEntry("base/manifest/AndroidManifest.xml") != null
            }
        }.getOrDefault(false)

        if (isAabArchive) {
            Timber.i("Detected Android App Bundle (.aab): ${stagedArchive.length()} bytes")
            return@withContext ExtractedSplits(
                baseApk = stagedArchive,
                splitApks = emptyList(),
                stagingDir = stagingDir,
                isAab = true,
            )
        }

        val extractedApks = mutableListOf<File>()
        var manifestJsonStr: String? = null

        stagedArchive.inputStream().use { stream ->
            ZipInputStream(stream).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val name = entry.name
                    val simpleName = File(name).name

                    if (!entry.isDirectory && name.equals("manifest.json", ignoreCase = true)) {
                        runCatching { manifestJsonStr = zis.bufferedReader().readText() }
                    } else if (!entry.isDirectory && name.endsWith(".apk", ignoreCase = true)) {
                        val f = File(stagingDir, simpleName)
                        FileOutputStream(f).use { out -> zis.copyTo(out) }
                        extractedApks.add(f)
                    }

                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }
        stagedArchive.delete()

        val baseApkFile = detectBaseApk(extractedApks, manifestJsonStr)
            ?: error("Could not find a valid base.apk inside the archive container")

        val splitApkFiles = extractedApks.filter { apk ->
            apk.name != baseApkFile.name && selectedSplitNames.contains(apk.name)
        }

        // Delete unselected APKs from staging to save space
        val keepNames = buildSet {
            add(baseApkFile.name)
            splitApkFiles.forEach { add(it.name) }
        }
        extractedApks.filter { it.name !in keepNames }.forEach { it.delete() }

        Timber.i("Extracted base=${baseApkFile.name}, ${splitApkFiles.size} splits to ${stagingDir.absolutePath}")
        ExtractedSplits(
            baseApk = baseApkFile,
            splitApks = splitApkFiles,
            stagingDir = stagingDir
        )
    }

    private fun detectBaseApk(apks: List<File>, manifestJsonStr: String?): File? {
        if (apks.isEmpty()) return null

        // 1. XAPK manifest.json: split_apks entry with id == "base" or "<package_name>.apk"
        if (!manifestJsonStr.isNullOrBlank()) {
            parseBaseNameFromManifestJson(manifestJsonStr)?.let { manifestBaseName ->
                apks.firstOrNull { it.name.equals(manifestBaseName, ignoreCase = true) }?.let { return it }
            }
        }

        // 2. Canonical base.apk name
        apks.firstOrNull { it.name.equals("base.apk", ignoreCase = true) }?.let { return it }

        // 3. Inspect AndroidManifest.xml inside each APK: the real base APK has no "split" attribute
        apks.firstOrNull { !hasSplitAttribute(it) }?.let { return it }

        // 4. Heuristic fallback: first APK not named like a config/split APK
        return apks.firstOrNull {
            !it.name.startsWith("config.", ignoreCase = true) &&
                !it.name.startsWith("split_", ignoreCase = true) &&
                !it.name.contains(".config.", ignoreCase = true)
        } ?: apks.first()
    }

    private fun hasSplitAttribute(apkFile: File): Boolean {
        return runCatching {
            ZipFile(apkFile).use { zip ->
                val manifestEntry = zip.getEntry("AndroidManifest.xml") ?: return true
                val bytes = zip.getInputStream(manifestEntry).use { it.readBytes() }
                val block = AndroidManifestBlock()
                block.readBytes(ByteArrayInputStream(bytes))
                val splitAttr = block.manifestElement?.searchAttributeByName("split")?.valueAsString
                !splitAttr.isNullOrBlank()
            }
        }.getOrDefault(true)
    }

    fun cleanup(extracted: ExtractedSplits) {
        try {
            extracted.stagingDir?.deleteRecursively()
        } catch (e: Exception) {
            Timber.w(e, "Failed to clean staging directory")
        }
    }

    companion object {
        private val SPLIT_APK_OBJ_REGEX = Regex("""\{[^{}]*\}""")
        private val ID_BASE_REGEX = Regex(""""id"\s*:\s*"base"""", RegexOption.IGNORE_CASE)
        private val FILE_FIELD_REGEX = Regex(""""file"\s*:\s*"([^"]+)"""")
        private val PKG_FIELD_REGEX = Regex(""""package_name"\s*:\s*"([^"]+)"""")

        internal fun parseBaseNameFromManifestJson(jsonStr: String): String? {
            // Try Android org.json first (works on device); fall back to regex (also works in JVM unit tests)
            runCatching {
                val json = JSONObject(jsonStr)
                val splitApks = json.optJSONArray("split_apks")
                if (splitApks != null) {
                    for (i in 0 until splitApks.length()) {
                        val obj = splitApks.optJSONObject(i) ?: continue
                        val id = obj.optString("id", "")
                        val file = obj.optString("file", "")
                        if (id.equals("base", ignoreCase = true) && file.isNotBlank()) {
                            return File(file).name
                        }
                    }
                }
                val pkg = json.optString("package_name", "")
                if (pkg.isNotBlank()) return "$pkg.apk"
            }

            for (match in SPLIT_APK_OBJ_REGEX.findAll(jsonStr)) {
                val obj = match.value
                if (ID_BASE_REGEX.containsMatchIn(obj)) {
                    val file = FILE_FIELD_REGEX.find(obj)?.groupValues?.getOrNull(1)
                    if (!file.isNullOrBlank()) return File(file).name
                }
            }
            val pkg = PKG_FIELD_REGEX.find(jsonStr)?.groupValues?.getOrNull(1)
            return if (!pkg.isNullOrBlank()) "$pkg.apk" else null
        }
    }
}

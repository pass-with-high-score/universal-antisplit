package app.pwhs.universalantisplit.engine.aab

import android.content.Context
import app.pwhs.universalantisplit.R
import app.pwhs.universalantisplit.engine.merger.ApkZipWriter
import app.pwhs.universalantisplit.engine.merger.KotlinManifestSanitizer
import app.pwhs.universalantisplit.engine.merger.MergeOptions
import app.pwhs.universalantisplit.engine.signer.ApkSignerManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * Offline on-device Android App Bundle (.aab) to standalone monolithic APK converter.
 *
 * Converts protobuf `AndroidManifest.xml`, `resources.pb`, and compiled XML resources
 * into binary AXML / ARSC using ARSCLib, repackages DEX, native libs, assets, and root files
 * with optional 16 KB alignment, and signs the output APK via [ApkSignerManager].
 */
class AabToApkConverter(
    private val context: Context,
    private val signerManager: ApkSignerManager = ApkSignerManager(context),
) {

    suspend fun convert(
        aabFile: File,
        outputApkFile: File,
        selectedComponents: Set<String> = emptySet(),
        options: MergeOptions = MergeOptions(),
        onProgress: (progress: Float, statusResId: Int, count: Int) -> Unit = { _, _, _ -> },
    ): Result<File> = withContext(Dispatchers.IO) {
        val tempUnsignedApk = File(context.cacheDir, "unsigned_aab_${System.currentTimeMillis()}.apk")
        var success = false

        try {
            if (!aabFile.exists() || aabFile.length() == 0L) {
                return@withContext Result.failure(IllegalArgumentException("AAB file is invalid or missing"))
            }

            onProgress(0.1f, R.string.status_analyzing_structure, 1)

            val selectedAbis = selectedComponents
                .filter { it.startsWith(ABI_PREFIX) }
                .map { it.removePrefix(ABI_PREFIX) }
                .toSet()
            val selectedModules = selectedComponents
                .filter { it.startsWith(MODULE_PREFIX) }
                .map { it.removePrefix(MODULE_PREFIX) }
                .toSet()
            val filterAbis = selectedComponents.any { it.startsWith(ABI_PREFIX) }

            ZipFile(aabFile).use { zip ->
                val allEntries = zip.entries().asSequence()
                    .filter { !it.isDirectory }
                    .toList()

                // Identify modules to include (always include "base")
                val modules = linkedSetOf("base")
                for (entry in allEntries) {
                    val module = moduleNameOf(entry.name) ?: continue
                    if (module == "base") continue
                    if (!selectedComponents.any { it.startsWith(MODULE_PREFIX) } || module in selectedModules) {
                        modules.add(module)
                    }
                }

                // 1. Convert resources.pb across included modules -> binary resources.arsc
                onProgress(0.25f, R.string.status_merging_resources, modules.size)
                val resourcesPbList = modules.mapNotNull { mod ->
                    zip.getEntry("$mod/resources.pb")?.let { e ->
                        zip.getInputStream(e).use { it.readBytes() }
                    }
                }
                val convertedTable = if (resourcesPbList.isNotEmpty()) {
                    AabResourceTableConverter.convert(resourcesPbList)
                } else {
                    null
                }
                val protoXmlPaths = convertedTable?.protoXmlPaths ?: emptySet()

                // 2. Convert base/manifest/AndroidManifest.xml -> binary AXML
                onProgress(0.45f, R.string.status_cleaning_manifest, 0)
                val baseManifestEntry = zip.getEntry("base/manifest/AndroidManifest.xml")
                    ?: error("base/manifest/AndroidManifest.xml not found in AAB")
                val protoManifestBytes = zip.getInputStream(baseManifestEntry).use { it.readBytes() }
                val binaryManifestBytes = KotlinManifestSanitizer.sanitize(
                    AabXmlConverter.convertProtoXmlToBinary(protoManifestBytes)
                )

                // 3. Assemble standalone APK
                onProgress(0.55f, R.string.status_merging_resources, 0)
                val existingEntries = mutableSetOf<String>()
                var nextDexIndex = 1

                ApkZipWriter(
                    outputStream = BufferedOutputStream(FileOutputStream(tempUnsignedApk)),
                    align16Kb = options.align16Kb,
                    compressionLevel = options.compressionMode.level,
                ).use { writer ->
                    writer.writeEntry("AndroidManifest.xml", binaryManifestBytes, ZipEntry.DEFLATED)
                    existingEntries.add("AndroidManifest.xml")

                    if (convertedTable != null) {
                        writer.writeEntry("resources.arsc", convertedTable.arscBytes, ZipEntry.STORED)
                        existingEntries.add("resources.arsc")
                    }

                    val moduleEntries = allEntries.filter { entry ->
                        val mod = moduleNameOf(entry.name)
                        mod != null && mod in modules
                    }

                    val total = moduleEntries.size.coerceAtLeast(1)
                    for ((idx, entry) in moduleEntries.withIndex()) {
                        if (idx % 50 == 0) {
                            val ratio = 0.55f + 0.28f * idx / total
                            onProgress(ratio, R.string.status_merging_resources, 0)
                        }

                        val mod = moduleNameOf(entry.name) ?: continue
                        val rel = entry.name.removePrefix("$mod/")

                        // Skip AAB metadata/protobuf descriptors and manifest (handled above)
                        if (rel == "resources.pb" || rel == "native.pb" || rel == "assets.pb" ||
                            rel.startsWith("manifest/")
                        ) {
                            continue
                        }

                        when {
                            rel.startsWith("dex/") && rel.endsWith(".dex", ignoreCase = true) -> {
                                val dexName = if (nextDexIndex == 1) "classes.dex" else "classes$nextDexIndex.dex"
                                nextDexIndex++
                                if (existingEntries.add(dexName)) {
                                    writer.copyEntry(zip, entry, dexName)
                                }
                            }
                            rel.startsWith("lib/") -> {
                                val abi = rel.removePrefix("lib/").substringBefore("/")
                                if (filterAbis && abi !in selectedAbis) continue
                                if (existingEntries.add(rel)) {
                                    writer.copyEntry(zip, entry, rel)
                                }
                            }
                            rel.startsWith("res/") -> {
                                if (!existingEntries.add(rel)) continue
                                val isProtoXml = rel in protoXmlPaths ||
                                    (rel.endsWith(".xml", ignoreCase = true) && !rel.startsWith("res/raw"))
                                if (isProtoXml) {
                                    val rawBytes = zip.getInputStream(entry).use { it.readBytes() }
                                    val converted = runCatching {
                                        AabXmlConverter.convertProtoXmlToBinary(rawBytes)
                                    }.getOrElse { err ->
                                        Timber.w(err, "Keeping raw XML bytes for $rel")
                                        rawBytes
                                    }
                                    writer.writeEntry(rel, converted, ZipEntry.DEFLATED)
                                } else {
                                    writer.copyEntry(zip, entry, rel)
                                }
                            }
                            rel.startsWith("assets/") -> {
                                if (existingEntries.add(rel)) {
                                    writer.copyEntry(zip, entry, rel)
                                }
                            }
                            rel.startsWith("root/") -> {
                                val apkPath = rel.removePrefix("root/")
                                if (apkPath.isBlank() || isSignatureFile(apkPath)) continue
                                if (existingEntries.add(apkPath)) {
                                    writer.copyEntry(zip, entry, apkPath)
                                }
                            }
                        }
                    }

                    // Preserve ART baseline profiles if present in BUNDLE-METADATA
                    for (profileName in listOf("baseline.prof", "baseline.profm")) {
                        val profEntry = zip.getEntry("BUNDLE-METADATA/com.android.tools.build.profiles/$profileName")
                        val targetPath = "assets/dexopt/$profileName"
                        if (profEntry != null && existingEntries.add(targetPath)) {
                            writer.copyEntry(zip, profEntry, targetPath)
                        }
                    }
                }
            }

            // 4. Sign or copy output APK
            if (options.autoSign) {
                onProgress(0.85f, R.string.status_signing_apk, 0)
                val signResult = signerManager.signApk(
                    inputApk = tempUnsignedApk,
                    outputApk = outputApkFile,
                )
                if (signResult.isFailure) {
                    throw signResult.exceptionOrNull() ?: IllegalStateException("Signing failed")
                }
            } else {
                tempUnsignedApk.copyTo(outputApkFile, overwrite = true)
            }

            onProgress(1.0f, R.string.status_merge_completed, 0)
            success = true
            Timber.i("AAB converted successfully -> ${outputApkFile.absolutePath} (${outputApkFile.length()} bytes)")
            Result.success(outputApkFile)
        } catch (t: Throwable) {
            Timber.e(t, "Failed to convert AAB to APK")
            Result.failure(t)
        } finally {
            if (tempUnsignedApk.exists()) tempUnsignedApk.delete()
            if (!success && outputApkFile.exists()) outputApkFile.delete()
        }
    }

    private fun moduleNameOf(entryName: String): String? {
        val slash = entryName.indexOf('/')
        if (slash <= 0) return null
        val top = entryName.substring(0, slash)
        if (top == "BUNDLE-METADATA" || top == "META-INF") return null
        return top
    }

    private fun isSignatureFile(name: String): Boolean {
        if (!name.startsWith("META-INF/")) return false
        val upper = name.uppercase()
        return upper.endsWith(".SF") ||
            upper.endsWith(".RSA") ||
            upper.endsWith(".DSA") ||
            upper.endsWith(".EC") ||
            upper == "META-INF/MANIFEST.MF" ||
            upper.startsWith("META-INF/SIG-")
    }

    companion object {
        const val BASE_COMPONENT = "base (AAB)"
        const val ABI_PREFIX = "abi:"
        const val MODULE_PREFIX = "module:"
    }
}

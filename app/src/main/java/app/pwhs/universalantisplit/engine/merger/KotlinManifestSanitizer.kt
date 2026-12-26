package app.pwhs.universalantisplit.engine.merger

import com.reandroid.app.AndroidManifest
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import timber.log.Timber
import java.io.ByteArrayInputStream

/**
 * Sanitizes binary AndroidManifest.xml using ARSCLib so only split-related attributes
 * and Play split <meta-data> elements are removed, without mutating package names,
 * class names, or user-visible strings that happen to contain "split".
 */
object KotlinManifestSanitizer {

    private val MANIFEST_SPLIT_ATTRS = listOf(
        "isSplitRequired",
        "isFeatureSplit",
        "requiredSplitTypes",
        "splitTypes",
        "isolatedSplits",
        "configForSplit",
        "split",
    )

    private val APP_SPLIT_ATTRS = listOf(
        "isSplitRequired",
        "isFeatureSplit",
        "requiredSplitTypes",
        "splitTypes",
        "isolatedSplits",
        "configForSplit",
    )

    private val VENDING_SPLIT_METADATA = setOf(
        "com.android.vending.splits.required",
        "com.android.vending.splits",
    )

    fun sanitize(axmlData: ByteArray): ByteArray {
        if (axmlData.size < 8) return axmlData
        return runCatching {
            val manifest = AndroidManifestBlock()
            manifest.readBytes(ByteArrayInputStream(axmlData))

            manifest.manifestElement?.let { root ->
                for (attrName in MANIFEST_SPLIT_ATTRS) {
                    root.searchAttributeByName(attrName)?.removeSelf()
                }
            }

            manifest.applicationElement?.let { app ->
                for (attrName in APP_SPLIT_ATTRS) {
                    app.searchAttributeByName(attrName)?.removeSelf()
                }
                val toRemove = app.listElements("meta-data").filter { meta ->
                    val name = meta.searchAttributeByResourceId(AndroidManifest.ID_name)
                        ?.valueAsString
                        ?: meta.searchAttributeByName(AndroidManifest.NAME_name)?.valueAsString
                    name in VENDING_SPLIT_METADATA
                }
                for (meta in toRemove) {
                    meta.removeSelf()
                }
            }

            manifest.refresh()
            manifest.bytes
        }.onFailure {
            Timber.w(it, "ARSCLib manifest sanitization failed; returning original manifest bytes")
        }.getOrDefault(axmlData)
    }
}

package app.pwhs.universalantisplit.engine.merger

import com.reandroid.app.AndroidManifest
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class KotlinManifestSanitizerTest {

    @Test
    fun sanitizeRemovesSplitAttributesAndPreservesPackageNameWithSplit() {
        val manifest = AndroidManifestBlock()
        manifest.packageName = "org.demo.splitbill"
        val root = manifest.manifestElement
        root.getOrCreateAttribute("split", 0).setValueAsString("config.arm64_v8a")
        root.getOrCreateAndroidAttribute("isSplitRequired", 0x01010591).setValueAsBoolean(true)

        val app = manifest.applicationElement ?: root.newElement("application")
        app.getOrCreateAndroidAttribute(AndroidManifest.NAME_name, AndroidManifest.ID_name)
            .setValueAsString("org.demo.splitbill.SplitApp")
        app.getOrCreateAndroidAttribute("isSplitRequired", 0x01010591).setValueAsBoolean(true)

        val meta = app.newElement("meta-data")
        meta.getOrCreateAndroidAttribute(AndroidManifest.NAME_name, AndroidManifest.ID_name)
            .setValueAsString("com.android.vending.splits.required")
        meta.getOrCreateAndroidAttribute(AndroidManifest.NAME_value, AndroidManifest.ID_value)
            .setValueAsBoolean(true)

        manifest.refresh()
        val sanitizedBytes = KotlinManifestSanitizer.sanitize(manifest.bytes)

        val parsed = AndroidManifestBlock()
        parsed.readBytes(ByteArrayInputStream(sanitizedBytes))

        assertEquals("org.demo.splitbill", parsed.packageName)
        assertEquals("org.demo.splitbill.SplitApp", parsed.applicationClassName)
        assertNull(parsed.manifestElement.searchAttributeByName("split"))
        assertNull(parsed.manifestElement.searchAttributeByName("isSplitRequired"))
        assertNull(parsed.applicationElement.searchAttributeByName("isSplitRequired"))
        assertTrue(parsed.applicationElement.listElements("meta-data").isEmpty())
    }

    @Test
    fun parseBaseNameFromManifestJsonFindsRealBaseRegardlessOfOrder() {
        val json = """
            {
              "package_name": "org.demo.splitbill",
              "split_apks": [
                {"id": "config.de", "file": "config.de.apk"},
                {"id": "base", "file": "org.demo.splitbill.apk"},
                {"id": "config.arm64_v8a", "file": "config.arm64_v8a.apk"}
              ]
            }
        """.trimIndent()
        assertEquals(
            "org.demo.splitbill.apk",
            SplitExtractionHelper.parseBaseNameFromManifestJson(json)
        )
    }
}

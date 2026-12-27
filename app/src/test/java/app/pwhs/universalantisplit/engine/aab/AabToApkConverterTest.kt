package app.pwhs.universalantisplit.engine.aab

import android.content.Context
import app.pwhs.universalantisplit.engine.merger.MergeOptions
import app.pwhs.universalantisplit.engine.signer.ApkSignerManager
import com.reandroid.arsc.chunk.TableBlock
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipFile

class AabToApkConverterTest {

    @Test
    fun convertRealAabToStandaloneApkProducesValidManifestAndResources() = runTest {
        val realAab = File("/tmp/UniversalAntiSplit-v1.1.4.aab")
        if (!realAab.exists()) return@runTest

        val tempDir = File(System.getProperty("java.io.tmpdir"), "aab_test_${System.currentTimeMillis()}").apply {
            mkdirs()
        }
        val outApk = File("/tmp/converted_from_aab.apk")
        val mockContext = mockk<Context>(relaxed = true)
        every { mockContext.cacheDir } returns tempDir
        val mockSigner = mockk<ApkSignerManager>(relaxed = true)

        val converter = AabToApkConverter(mockContext, mockSigner)
        val result = converter.convert(
            aabFile = realAab,
            outputApkFile = outApk,
            selectedComponents = setOf(
                AabToApkConverter.BASE_COMPONENT,
                "${AabToApkConverter.ABI_PREFIX}arm64-v8a",
                "${AabToApkConverter.ABI_PREFIX}armeabi-v7a",
                "${AabToApkConverter.ABI_PREFIX}x86_64",
            ),
            options = MergeOptions(autoSign = false, align16Kb = true),
        )

        assertTrue("Conversion failed: ${result.exceptionOrNull()}", result.isSuccess)
        assertTrue(outApk.exists() && outApk.length() > 1_000_000L)

        ZipFile(outApk).use { zip ->
            // 1. Verify binary AndroidManifest.xml
            val manifestEntry = zip.getEntry("AndroidManifest.xml")
            assertNotNull("AndroidManifest.xml missing", manifestEntry)
            val manifestBytes = zip.getInputStream(manifestEntry).use { it.readBytes() }
            assertTrue("AndroidManifest.xml is not binary AXML", AabXmlConverter.isBinaryAxml(manifestBytes))
            val manifest = AndroidManifestBlock()
            manifest.readBytes(ByteArrayInputStream(manifestBytes))
            assertEquals("app.pwhs.universalantisplit", manifest.packageName)
            assertNull(manifest.manifestElement.searchAttributeByName("split"))

            // 2. Verify binary resources.arsc
            val arscEntry = zip.getEntry("resources.arsc")
            assertNotNull("resources.arsc missing", arscEntry)
            val arscBytes = zip.getInputStream(arscEntry).use { it.readBytes() }
            val table = TableBlock()
            table.readBytes(ByteArrayInputStream(arscBytes))
            assertTrue("Expected at least 1 package in resources.arsc", table.size() >= 1)
            val pkg = table.pickOne()
            assertEquals("app.pwhs.universalantisplit", pkg.name)

            // 3. Verify DEX and native libs
            assertNotNull("classes.dex missing", zip.getEntry("classes.dex"))
            assertNotNull("arm64-v8a native lib missing", zip.getEntry("lib/arm64-v8a/librust_antisplit.so"))

            // 4. Verify compiled XML resources are binary AXML
            val xmlEntries = zip.entries().asSequence()
                .filter { it.name.startsWith("res/") && it.name.endsWith(".xml") && !it.name.startsWith("res/raw") }
                .toList()
            assertTrue("Expected compiled XML resources", xmlEntries.isNotEmpty())
            for (xmlEntry in xmlEntries) {
                val bytes = zip.getInputStream(xmlEntry).use { it.readBytes() }
                assertTrue("Resource ${xmlEntry.name} is not binary AXML", AabXmlConverter.isBinaryAxml(bytes))
            }
        }

        tempDir.deleteRecursively()
    }

    @Test
    fun convertAdditionalRealAabsIfPresent() = runTest {
        val cases = listOf(
            "/tmp/blockads.aab" to "/tmp/blockads_from_aab.apk",
            "/tmp/universal-installer.aab" to "/tmp/universal-installer_from_aab.apk",
        )
        for ((inPath, outPath) in cases) {
            val aab = File(inPath)
            if (!aab.exists()) continue

            val tempDir = File(System.getProperty("java.io.tmpdir"), "aab_extra_${System.currentTimeMillis()}").apply {
                mkdirs()
            }
            val outApk = File(outPath)
            val mockContext = mockk<Context>(relaxed = true)
            every { mockContext.cacheDir } returns tempDir
            val mockSigner = mockk<ApkSignerManager>(relaxed = true)

            val converter = AabToApkConverter(mockContext, mockSigner)
            val result = converter.convert(
                aabFile = aab,
                outputApkFile = outApk,
                options = MergeOptions(autoSign = false, align16Kb = true),
            )
            assertTrue("Conversion failed for $inPath: ${result.exceptionOrNull()}", result.isSuccess)
            assertTrue("Output APK missing for $inPath", outApk.exists() && outApk.length() > 100_000L)
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun protoWireReaderDecodesBasicTypes() {
        // field 1 (varint 150): 0x08 0x96 0x01
        // field 2 (string "hi"): 0x12 0x02 'h' 'i'
        val bytes = byteArrayOf(0x08, 0x96.toByte(), 0x01, 0x12, 0x02, 'h'.code.toByte(), 'i'.code.toByte())
        val reader = ProtoWireReader(bytes)
        val tag1 = reader.readTag()
        assertEquals(1, ProtoWireReader.fieldNumber(tag1))
        assertEquals(150, reader.readVarint32())
        val tag2 = reader.readTag()
        assertEquals(2, ProtoWireReader.fieldNumber(tag2))
        assertEquals("hi", reader.readString())
        assertTrue(!reader.hasRemaining)
    }
}

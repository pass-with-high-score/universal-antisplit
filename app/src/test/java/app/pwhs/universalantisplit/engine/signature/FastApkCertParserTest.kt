package app.pwhs.universalantisplit.engine.signature

import com.android.apksig.ApkSigner
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.cert.X509Certificate
import java.util.Date
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FastApkCertParserTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `parses V1 V2 V3 signed APK certificates without hashing payload`() {
        val (keyPair, cert) = generateTestCert("CN=FastParserTest, O=UniversalAntiSplit")
        val unsignedApk = createMinimalApk(tempFolder.newFile("unsigned.apk"))
        val signedApk = File(tempFolder.root, "signed.apk")

        val signerConfig = ApkSigner.SignerConfig.Builder(
            "test-signer",
            keyPair.private,
            listOf(cert)
        ).build()

        ApkSigner.Builder(listOf(signerConfig))
            .setInputApk(unsignedApk)
            .setOutputApk(signedApk)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .setMinSdkVersion(24)
            .build()
            .sign()

        val expected = ApkSignatureReader.formatCertificate(cert)
        val parsed = FastApkCertParser.parse(signedApk)

        assertNotNull("Expected parsed signature info", parsed)
        assertTrue(parsed!!.verified)
        assertEquals(1, parsed.certificates.size)
        assertEquals(expected.sha256, parsed.certificates.first().sha256)
        assertEquals(expected.sha1, parsed.certificates.first().sha1)
        assertTrue(parsed.certificates.first().subject.contains("FastParserTest"))
        assertTrue("Expected V1 scheme", parsed.verifiedSchemes.any { it.startsWith("V1") })
        assertTrue("Expected V2 scheme", parsed.verifiedSchemes.any { it.startsWith("V2") })
        assertTrue("Expected V3 scheme", parsed.verifiedSchemes.any { it.startsWith("V3") })
    }

    @Test
    fun `parses V1-only signed APK`() {
        val (keyPair, cert) = generateTestCert("CN=V1OnlyTest")
        val unsignedApk = createMinimalApk(tempFolder.newFile("unsigned_v1.apk"))
        val signedApk = File(tempFolder.root, "signed_v1.apk")

        val signerConfig = ApkSigner.SignerConfig.Builder(
            "v1-signer",
            keyPair.private,
            listOf(cert)
        ).build()

        ApkSigner.Builder(listOf(signerConfig))
            .setInputApk(unsignedApk)
            .setOutputApk(signedApk)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(false)
            .setV3SigningEnabled(false)
            .setMinSdkVersion(24)
            .build()
            .sign()

        val expected = ApkSignatureReader.formatCertificate(cert)
        val parsed = FastApkCertParser.parse(signedApk)

        assertNotNull("Expected V1 signature info", parsed)
        assertEquals(expected.sha256, parsed!!.certificates.first().sha256)
        assertTrue(parsed.verifiedSchemes.any { it.startsWith("V1") })
    }

    private fun createMinimalApk(file: File): File {
        ZipOutputStream(FileOutputStream(file)).use { zos ->
            zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zos.write(ByteArray(32) { 1 })
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("classes.dex"))
            zos.write(ByteArray(64) { 2 })
            zos.closeEntry()
        }
        return file
    }

    private fun generateTestCert(dn: String): Pair<java.security.KeyPair, X509Certificate> {
        val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
        val keyPair = kpg.generateKeyPair()
        val now = System.currentTimeMillis()
        val name = X500Name(dn)
        val builder = JcaX509v3CertificateBuilder(
            name,
            BigInteger.valueOf(now),
            Date(now - 60_000),
            Date(now + 365L * 86_400_000L),
            name,
            keyPair.public
        )
        val signer = JcaContentSignerBuilder("SHA256WithRSA").build(keyPair.private)
        val cert = JcaX509CertificateConverter().getCertificate(builder.build(signer))
        return keyPair to cert
    }
}

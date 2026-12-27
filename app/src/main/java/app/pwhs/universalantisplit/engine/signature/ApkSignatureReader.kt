package app.pwhs.universalantisplit.engine.signature

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import app.pwhs.universalantisplit.domain.signature.AppSignatureInfo
import app.pwhs.universalantisplit.domain.signature.SignatureCertificateInfo
import com.android.apksig.ApkVerifier
import timber.log.Timber
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

object ApkSignatureReader {

    private const val SHA_256 = "SHA-256"
    private const val SHA_1 = "SHA-1"
    private const val MD5 = "MD5"

    private const val LARGE_APK_THRESHOLD_BYTES = 16L * 1024 * 1024

    /**
     * Instant, zero-hashing certificate reader for displaying signing details on dialogs
     * or inspecting large APKs without hashing hundreds of megabytes.
     */
    fun readFastFromApkFile(file: File): AppSignatureInfo? {
        if (!file.exists()) return null
        return FastApkCertParser.parse(file)
    }

    /**
     * Reads and verifies the signature of an APK file.
     * For large APKs (> 16 MB) parses the APK Signing Block (V2/V3) and META-INF (V1) directly
     * in O(1) I/O (< 5 ms) without hashing hundreds of megabytes on-device.
     */
    fun readFromApkFile(file: File, context: Context? = null): AppSignatureInfo {
        if (!file.exists()) {
            return AppSignatureInfo(
                verified = false,
                errors = listOf("File not found: ${file.absolutePath}")
            )
        }

        if (file.length() > LARGE_APK_THRESHOLD_BYTES) {
            FastApkCertParser.parse(file)?.let { return it }
            if (context != null) {
                readFromApkViaPackageManager(context, file)?.let { return it }
            }
        }

        return try {
            val verifier = ApkVerifier.Builder(file)
                .setMinCheckedPlatformVersion(Build.VERSION.SDK_INT)
                .setMaxCheckedPlatformVersion(Build.VERSION.SDK_INT)
                .build()

            val result = verifier.verify()
            val certs = result.signerCertificates.map { formatCertificate(it) }
            if (certs.isEmpty()) {
                FastApkCertParser.parse(file)?.let { return it }
            }
            val lineageCerts = runCatching {
                result.signingCertificateLineage?.certificatesInLineage.orEmpty()
            }.getOrDefault(emptyList()).map { formatCertificate(it) }

            val schemes = buildList {
                if (result.isVerifiedUsingV1Scheme) add("V1 (JAR)")
                if (result.isVerifiedUsingV2Scheme) add("V2 (Full APK)")
                if (result.isVerifiedUsingV3Scheme) add("V3 (Lineage)")
                if (result.isVerifiedUsingV31Scheme) add("V3.1")
                if (result.isVerifiedUsingV4Scheme) add("V4")
            }

            AppSignatureInfo(
                verified = result.isVerified,
                signerSha256Set = certs.mapTo(linkedSetOf()) { it.sha256 },
                certificates = certs,
                signingCertificateHistory = lineageCerts,
                hasMultipleSigners = certs.size > 1,
                verifiedSchemes = schemes,
                warnings = result.warnings.map { it.toString() },
                errors = result.errors.map { it.toString() }
            )
        } catch (e: Exception) {
            Timber.e(e, "Failed to verify APK signature: ${file.name}")
            FastApkCertParser.parse(file) ?: AppSignatureInfo(
                verified = false,
                errors = listOf(e.localizedMessage ?: e::class.java.simpleName)
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun readFromApkViaPackageManager(context: Context, file: File): AppSignatureInfo? {
        return runCatching {
            val pm = context.packageManager
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                PackageManager.GET_SIGNATURES
            }
            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(file.absolutePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                pm.getPackageArchiveInfo(file.absolutePath, flags)
            } ?: return null

            val rawSignatures = mutableListOf<Signature>()
            val historySignatures = mutableListOf<Signature>()
            var multipleSigners = false

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val signingInfo = pkgInfo.signingInfo
                if (signingInfo != null) {
                    if (signingInfo.hasMultipleSigners()) {
                        signingInfo.apkContentsSigners?.let { rawSignatures.addAll(it) }
                        multipleSigners = true
                    } else {
                        val history = signingInfo.signingCertificateHistory?.toList().orEmpty()
                        historySignatures.addAll(history)
                        val current = history.lastOrNull() ?: signingInfo.apkContentsSigners?.firstOrNull()
                        if (current != null) rawSignatures.add(current)
                    }
                }
            } else {
                pkgInfo.signatures?.let { rawSignatures.addAll(it) }
                multipleSigners = rawSignatures.size > 1
            }

            if (rawSignatures.isEmpty()) return null
            val certs = rawSignatures.map { formatSignature(it) }
            val history = historySignatures.map { formatSignature(it) }
            AppSignatureInfo(
                verified = true,
                signerSha256Set = certs.mapTo(linkedSetOf()) { it.sha256 },
                certificates = certs,
                signingCertificateHistory = history,
                hasMultipleSigners = multipleSigners,
                verifiedSchemes = listOf("V2/V3 (Verified)"),
            )
        }.onFailure {
            Timber.w(it, "Fast archive signature read failed for ${file.name}")
        }.getOrNull()
    }

    /**
     * Reads signatures of an installed package using Android PackageManager.
     */
    @Suppress("DEPRECATION")
    fun readFromInstalledPackage(context: Context, packageName: String): AppSignatureInfo? {
        return try {
            val packageManager = context.packageManager
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.MATCH_UNINSTALLED_PACKAGES
            } else {
                PackageManager.GET_SIGNATURES or PackageManager.MATCH_UNINSTALLED_PACKAGES
            }

            val packageInfo: PackageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                packageManager.getPackageInfo(packageName, flags)
            }

            val rawSignatures = mutableListOf<Signature>()
            val historySignatures = mutableListOf<Signature>()
            var multipleSigners = false

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val signingInfo = packageInfo.signingInfo
                if (signingInfo != null) {
                    if (signingInfo.hasMultipleSigners()) {
                        signingInfo.apkContentsSigners?.let { rawSignatures.addAll(it) }
                        multipleSigners = true
                    } else {
                        val history = signingInfo.signingCertificateHistory?.toList().orEmpty()
                        historySignatures.addAll(history)
                        val current = history.lastOrNull() ?: signingInfo.apkContentsSigners?.firstOrNull()
                        if (current != null) {
                            rawSignatures.add(current)
                        }
                    }
                }
            } else {
                packageInfo.signatures?.let { rawSignatures.addAll(it) }
                multipleSigners = rawSignatures.size > 1
            }

            if (rawSignatures.isEmpty()) return null

            val certs = rawSignatures.map { formatSignature(it) }
            val history = historySignatures.map { formatSignature(it) }

            AppSignatureInfo(
                verified = true,
                signerSha256Set = certs.mapTo(linkedSetOf()) { it.sha256 },
                certificates = certs,
                signingCertificateHistory = history,
                hasMultipleSigners = multipleSigners,
                verifiedSchemes = listOf("Android System Key")
            )
        } catch (e: Exception) {
            Timber.e(e, "Failed to read installed package signature: $packageName")
            null
        }
    }

    fun formatSignature(signature: Signature): SignatureCertificateInfo {
        return formatEncodedCertificate(signature.toByteArray())
    }

    fun formatCertificate(certificate: X509Certificate): SignatureCertificateInfo {
        return formatEncodedCertificate(certificate.encoded, certificate)
    }

    private fun formatEncodedCertificate(
        encoded: ByteArray,
        cachedCert: X509Certificate? = null
    ): SignatureCertificateInfo {
        val cert = cachedCert ?: runCatching {
            CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(encoded)) as X509Certificate
        }.getOrNull()

        return SignatureCertificateInfo(
            sha256 = formatFingerprint(encoded, SHA_256),
            sha1 = formatFingerprint(encoded, SHA_1),
            md5 = formatFingerprint(encoded, MD5),
            subject = cert?.subjectX500Principal?.name ?: "Unknown",
            issuer = cert?.issuerX500Principal?.name ?: "Unknown",
            serialNumber = cert?.serialNumber?.toString(16)?.uppercase(Locale.US) ?: "Unknown",
            validFrom = cert?.notBefore?.formatDateUtc(),
            validUntil = cert?.notAfter?.formatDateUtc(),
            publicKeyAlgorithm = cert?.publicKey?.algorithm,
            signatureAlgorithm = cert?.sigAlgName
        )
    }

    private fun formatFingerprint(data: ByteArray, algorithm: String): String {
        val digest = MessageDigest.getInstance(algorithm)
        val hash = digest.digest(data)
        return hash.joinToString(":") { "%02X".format(it) }
    }

    private fun java.util.Date.formatDateUtc(): String {
        val formatter = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault())
        return formatter.format(this)
    }
}

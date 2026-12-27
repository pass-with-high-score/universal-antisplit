package app.pwhs.universalantisplit.engine.signer

import android.content.Context
import app.pwhs.universalantisplit.domain.KeystoreInfo
import com.android.apksig.ApkSigner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.X500NameBuilder
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import timber.log.Timber
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Security
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class CreateKeystoreParams(
    val alias: String,
    val password: String,
    val commonName: String,
    val organization: String = "",
    val country: String = "",
    val validityYears: Int = 25,
    val keySize: Int = 2048,
)

/**
 * Manages multiple on-device cryptographic signing keystores and APK signing
 * using Google's official `apksig` library and BouncyCastle.
 */
class ApkSignerManager(private val context: Context) {

    companion object {
        private const val KEYSTORE_FILENAME = "universal_antisplit.p12"
        private const val KEY_ALIAS = "UniversalAntiSplit"
        private const val KEY_PASSWORD_STR = "UniversalAntiSplitPassword"
        private val KEY_PASSWORD = KEY_PASSWORD_STR.toCharArray()
        private const val CERT_VALIDITY_DAYS = 365L * 30 // 30 years

        init {
            runCatching {
                Security.removeProvider(BouncyCastleProvider.PROVIDER_NAME)
                Security.insertProviderAt(BouncyCastleProvider(), 1)
            }
        }
    }

    private val keystoreDir: File
        get() = File(context.filesDir, "keystore").apply { mkdirs() }

    private val registry: KeystoreRegistry by lazy { KeystoreRegistry(keystoreDir) }

    private var cachedKeystoreId: String? = null
    private var cachedPrivateKey: PrivateKey? = null
    private var cachedCertificate: X509Certificate? = null
    private var cachedAlias: String = KEY_ALIAS

    suspend fun signApk(
        inputApk: File,
        outputApk: File,
        v1Enabled: Boolean = true,
        v2Enabled: Boolean = true,
        v3Enabled: Boolean = true,
        keystoreId: String? = null,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            require(inputApk.exists()) { "Input APK does not exist: ${inputApk.absolutePath}" }
            if (outputApk.exists()) outputApk.delete()
            outputApk.parentFile?.mkdirs()

            val (alias, privateKey, certificate) = loadCredentials(keystoreId)

            val signerConfig = ApkSigner.SignerConfig.Builder(
                alias,
                privateKey,
                listOf(certificate)
            ).build()

            val apkSigner = ApkSigner.Builder(listOf(signerConfig))
                .setInputApk(inputApk)
                .setOutputApk(outputApk)
                .setV1SigningEnabled(v1Enabled)
                .setV2SigningEnabled(v2Enabled)
                .setV3SigningEnabled(v3Enabled)
                .setMinSdkVersion(21)
                .setCreatedBy("Universal Anti-Split")
                .build()

            Timber.i("Signing APK: ${inputApk.name} -> ${outputApk.name} with alias=$alias")
            apkSigner.sign()
            Timber.i("Successfully signed APK: ${outputApk.absolutePath} (${outputApk.length()} bytes)")

            outputApk
        }.onFailure { error ->
            Timber.e(error, "Failed to sign APK: ${inputApk.absolutePath}")
        }
    }

    @Synchronized
    private fun loadRegistry(): KeystoreRegistryData =
        registry.load(KEYSTORE_FILENAME, KEY_ALIAS, KEY_PASSWORD_STR)

    @Synchronized
    private fun loadCredentials(requestedId: String? = null): Triple<String, PrivateKey, X509Certificate> {
        val reg = loadRegistry()
        val targetId = requestedId ?: reg.activeId
        val entry = reg.entries.firstOrNull { it.id == targetId }
            ?: reg.entries.firstOrNull { it.id == KeystoreRegistry.DEFAULT_ID }
            ?: reg.entries.first()

        if (cachedKeystoreId == entry.id && cachedPrivateKey != null && cachedCertificate != null) {
            return Triple(cachedAlias, cachedPrivateKey!!, cachedCertificate!!)
        }

        val ksFile = File(keystoreDir, entry.fileName)
        val passChars = entry.password.toCharArray()
        val keyStore = KeyStore.getInstance("PKCS12")

        if (ksFile.exists() && ksFile.length() > 0) {
            try {
                FileInputStream(ksFile).use { fis -> keyStore.load(fis, passChars) }
                val loadedKey = keyStore.getKey(entry.alias, passChars) as? PrivateKey
                val loadedCert = keyStore.getCertificate(entry.alias) as? X509Certificate
                if (loadedKey != null && loadedCert != null) {
                    cachedKeystoreId = entry.id
                    cachedPrivateKey = loadedKey
                    cachedCertificate = loadedCert
                    cachedAlias = entry.alias
                    return Triple(entry.alias, loadedKey, loadedCert)
                }
            } catch (e: Exception) {
                Timber.w(e, "Keystore ${entry.fileName} unreadable, regenerating if default")
                if (!entry.isCustom) ksFile.delete() else throw e
            }
        }

        // Generate default RSA-2048 keystore
        val keyPair = generateRsaKeyPair(2048)
        val certificate = generateSelfSignedCertificate(keyPair)
        keyStore.load(null, KEY_PASSWORD)
        keyStore.setKeyEntry(KEY_ALIAS, keyPair.private, KEY_PASSWORD, arrayOf(certificate))
        FileOutputStream(ksFile).use { fos -> keyStore.store(fos, KEY_PASSWORD) }

        cachedKeystoreId = entry.id
        cachedPrivateKey = keyPair.private
        cachedCertificate = certificate
        cachedAlias = KEY_ALIAS
        Timber.i("Generated default PKCS12 Keystore at ${ksFile.absolutePath}")
        return Triple(KEY_ALIAS, keyPair.private, certificate)
    }

    private fun invalidateCache() {
        cachedKeystoreId = null
        cachedPrivateKey = null
        cachedCertificate = null
    }

    private fun generateRsaKeyPair(keySize: Int = 2048): KeyPair {
        val keyGen = KeyPairGenerator.getInstance("RSA")
        keyGen.initialize(keySize)
        return keyGen.generateKeyPair()
    }

    private fun generateSelfSignedCertificate(
        keyPair: KeyPair,
        subject: X500Name = X500Name("CN=Universal Anti-Split, O=Universal Anti-Split, C=VN"),
        validityDays: Long = CERT_VALIDITY_DAYS,
    ): X509Certificate {
        val now = System.currentTimeMillis()
        val startDate = Date(now - 24 * 60 * 60 * 1000L)
        val endDate = Date(now + validityDays * 24 * 60 * 60 * 1000L)

        val certBuilder = JcaX509v3CertificateBuilder(
            subject,
            BigInteger.valueOf(now),
            startDate,
            endDate,
            subject,
            keyPair.public
        )
        val signer = JcaContentSignerBuilder("SHA256withRSA").build(keyPair.private)
        return JcaX509CertificateConverter().getCertificate(certBuilder.build(signer))
    }

    suspend fun listKeystores(): List<KeystoreInfo> = withContext(Dispatchers.IO) {
        val reg = loadRegistry()
        val dateFormat = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())
        reg.entries.mapNotNull { entry ->
            runCatching {
                val (_, _, cert) = loadCredentials(entry.id)
                KeystoreInfo(
                    id = entry.id,
                    alias = entry.alias,
                    algorithm = "${cert.publicKey.algorithm} (${cert.sigAlgName})",
                    sha256Fingerprint = getCertificateFingerprint(cert),
                    subject = cert.subjectX500Principal.name,
                    validUntil = dateFormat.format(cert.notAfter),
                    isCustom = entry.isCustom,
                    isActive = entry.id == reg.activeId,
                )
            }.onFailure {
                Timber.w(it, "Skipping unreadable keystore entry ${entry.id}")
            }.getOrNull()
        }
    }

    suspend fun getKeystoreInfo(): KeystoreInfo = withContext(Dispatchers.IO) {
        val all = listKeystores()
        all.firstOrNull { it.isActive } ?: all.first()
    }

    suspend fun setActiveKeystore(id: String): Result<List<KeystoreInfo>> = withContext(Dispatchers.IO) {
        runCatching {
            val reg = loadRegistry()
            require(reg.entries.any { it.id == id }) { "Keystore not found: $id" }
            registry.save(reg.copy(activeId = id))
            invalidateCache()
            listKeystores()
        }
    }

    suspend fun deleteKeystore(id: String): Result<List<KeystoreInfo>> = withContext(Dispatchers.IO) {
        runCatching {
            require(id != KeystoreRegistry.DEFAULT_ID) { "Cannot delete the default keystore" }
            val reg = loadRegistry()
            val target = reg.entries.firstOrNull { it.id == id }
                ?: throw IllegalArgumentException("Keystore not found: $id")
            File(keystoreDir, target.fileName).delete()
            val remaining = reg.entries.filter { it.id != id }
            val nextActive = if (reg.activeId == id) KeystoreRegistry.DEFAULT_ID else reg.activeId
            registry.save(KeystoreRegistryData(nextActive, remaining))
            invalidateCache()
            listKeystores()
        }
    }

    suspend fun createKeystore(
        params: CreateKeystoreParams,
        backupOutputStream: OutputStream? = null,
    ): Result<List<KeystoreInfo>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanAlias = params.alias.trim().ifBlank { KEY_ALIAS }
            val cleanCn = params.commonName.trim()
            require(cleanCn.isNotBlank()) { "Common Name (CN) is required" }
            val safeKeySize = if (params.keySize == 4096) 4096 else 2048
            val safeYears = params.validityYears.coerceIn(1, 100)

            val nameBuilder = X500NameBuilder(BCStyle.INSTANCE)
                .addRDN(BCStyle.CN, cleanCn)
            params.organization.trim().takeIf { it.isNotEmpty() }?.let {
                nameBuilder.addRDN(BCStyle.O, it)
            }
            params.country.trim().uppercase(Locale.ROOT).take(2).takeIf { it.length == 2 }?.let {
                nameBuilder.addRDN(BCStyle.C, it)
            }

            val keyPair = generateRsaKeyPair(safeKeySize)
            val certificate = generateSelfSignedCertificate(
                keyPair = keyPair,
                subject = nameBuilder.build(),
                validityDays = safeYears.toLong() * 365L,
            )

            val id = UUID.randomUUID().toString().take(8)
            val fileName = "ks_$id.p12"
            val effectivePass = params.password.ifEmpty { KEY_PASSWORD_STR }
            val passChars = effectivePass.toCharArray()

            val ks = KeyStore.getInstance("PKCS12")
            ks.load(null, passChars)
            ks.setKeyEntry(cleanAlias, keyPair.private, passChars, arrayOf(certificate))

            val ksFile = File(keystoreDir, fileName)
            FileOutputStream(ksFile).use { fos -> ks.store(fos, passChars) }

            if (backupOutputStream != null) {
                FileInputStream(ksFile).use { it.copyTo(backupOutputStream) }
                backupOutputStream.flush()
            }

            val reg = loadRegistry()
            val newEntry = StoredKeystoreEntry(
                id = id,
                fileName = fileName,
                alias = cleanAlias,
                password = effectivePass,
                isCustom = true,
            )
            registry.save(KeystoreRegistryData(activeId = id, entries = reg.entries + newEntry))
            invalidateCache()
            Timber.i("Created custom RSA-$safeKeySize keystore (id=$id, alias=$cleanAlias)")
            listKeystores()
        }
    }

    suspend fun exportKeystore(
        outputStream: OutputStream,
        keystoreId: String? = null,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val reg = loadRegistry()
            val targetId = keystoreId ?: reg.activeId
            loadCredentials(targetId)
            val entry = reg.entries.first { it.id == targetId }
            val ksFile = File(keystoreDir, entry.fileName)
            FileInputStream(ksFile).use { input -> input.copyTo(outputStream) }
            outputStream.flush()
        }
    }

    suspend fun importKeystore(
        inputStream: InputStream,
        password: String? = null,
        alias: String? = null,
    ): Result<List<KeystoreInfo>> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = inputStream.readBytes()
            require(bytes.isNotEmpty()) { "Keystore file is empty" }

            val passStr = if (!password.isNullOrEmpty()) password else KEY_PASSWORD_STR
            val passChars = passStr.toCharArray()

            var loadedKeyStore: KeyStore? = null
            for (type in listOf("PKCS12", "BKS", "JKS")) {
                try {
                    val ks = KeyStore.getInstance(type)
                    ByteArrayInputStream(bytes).use { bais -> ks.load(bais, passChars) }
                    loadedKeyStore = ks
                    break
                } catch (_: Exception) {
                    // Try next format
                }
            }

            val ks = loadedKeyStore
                ?: throw IllegalArgumentException("Could not decrypt or parse keystore with provided password")

            val targetAlias = if (!alias.isNullOrBlank() && ks.containsAlias(alias)) {
                alias
            } else {
                ks.aliases().asSequence().firstOrNull { ks.isKeyEntry(it) }
                    ?: throw IllegalArgumentException("No key entries found in keystore")
            }

            val key = ks.getKey(targetAlias, passChars) as? PrivateKey
                ?: throw IllegalArgumentException("Private key not found for alias: $targetAlias")
            val certChain = ks.getCertificateChain(targetAlias)
                ?: arrayOf(
                    ks.getCertificate(targetAlias)
                        ?: throw IllegalArgumentException("Certificate not found for alias: $targetAlias")
                )

            val id = UUID.randomUUID().toString().take(8)
            val fileName = "ks_$id.p12"
            val destKs = KeyStore.getInstance("PKCS12")
            destKs.load(null, passChars)
            destKs.setKeyEntry(targetAlias, key, passChars, certChain)

            FileOutputStream(File(keystoreDir, fileName)).use { fos -> destKs.store(fos, passChars) }

            val reg = loadRegistry()
            val newEntry = StoredKeystoreEntry(
                id = id,
                fileName = fileName,
                alias = targetAlias,
                password = passStr,
                isCustom = true,
            )
            registry.save(KeystoreRegistryData(activeId = id, entries = reg.entries + newEntry))
            invalidateCache()
            listKeystores()
        }
    }

    suspend fun resetToDefaultKeystore(): Result<List<KeystoreInfo>> = withContext(Dispatchers.IO) {
        runCatching {
            val reg = loadRegistry()
            File(keystoreDir, KEYSTORE_FILENAME).delete()
            registry.save(reg.copy(activeId = KeystoreRegistry.DEFAULT_ID))
            invalidateCache()
            loadCredentials(KeystoreRegistry.DEFAULT_ID)
            listKeystores()
        }
    }

    private fun getCertificateFingerprint(cert: X509Certificate): String {
        val md = MessageDigest.getInstance("SHA-256")
        val digest = md.digest(cert.encoded)
        return digest.joinToString(":") { "%02X".format(it) }
    }
}

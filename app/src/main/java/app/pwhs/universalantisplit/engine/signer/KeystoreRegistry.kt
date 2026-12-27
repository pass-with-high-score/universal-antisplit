package app.pwhs.universalantisplit.engine.signer

import timber.log.Timber
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Properties

internal data class StoredKeystoreEntry(
    val id: String,
    val fileName: String,
    val alias: String,
    val password: String,
    val isCustom: Boolean,
)

internal data class KeystoreRegistryData(
    val activeId: String,
    val entries: List<StoredKeystoreEntry>,
)

/**
 * Persists metadata for multiple signing keystores in `filesDir/keystore/keystores.properties`,
 * with automatic migration from legacy single-keystore setups.
 */
internal class KeystoreRegistry(private val keystoreDir: File) {

    private val indexFile = File(keystoreDir, "keystores.properties")

    @Synchronized
    fun load(
        defaultFileName: String,
        defaultAlias: String,
        defaultPassword: String,
    ): KeystoreRegistryData {
        keystoreDir.mkdirs()

        if (indexFile.exists() && indexFile.length() > 0) {
            runCatching {
                val props = Properties()
                FileInputStream(indexFile).use { props.load(it) }
                val activeId = props.getProperty("activeId", DEFAULT_ID).ifBlank { DEFAULT_ID }
                val ids = props.getProperty("ids", "")
                    .split(",")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }

                val entries = ids.mapNotNull { id ->
                    val fileName = props.getProperty("entry.$id.fileName", "")
                    val alias = props.getProperty("entry.$id.alias", defaultAlias)
                    val password = props.getProperty("entry.$id.password", defaultPassword)
                    val isCustom = props.getProperty("entry.$id.isCustom", (id != DEFAULT_ID).toString()).toBoolean()
                    if (fileName.isNotBlank()) {
                        StoredKeystoreEntry(id, fileName, alias, password, isCustom)
                    } else null
                }
                if (entries.isNotEmpty()) {
                    val resolvedActive = if (entries.any { it.id == activeId }) activeId else entries.first().id
                    return KeystoreRegistryData(resolvedActive, entries)
                }
            }.onFailure {
                Timber.w(it, "Failed to read keystores.properties, rebuilding registry")
            }
        }

        // Migrate legacy single-keystore layout if present
        val legacyFile = File(keystoreDir, defaultFileName)
        val legacyCustomMarker = File(keystoreDir, "is_custom_keystore")
        val legacyAliasFile = File(keystoreDir, "custom_alias")
        val legacyPassFile = File(keystoreDir, "custom_password")

        val entries = mutableListOf<StoredKeystoreEntry>()
        var activeId = DEFAULT_ID

        if (legacyFile.exists() && legacyFile.length() > 0 && legacyCustomMarker.exists()) {
            val migratedName = "ks_migrated.p12"
            legacyFile.copyTo(File(keystoreDir, migratedName), overwrite = true)
            val alias = legacyAliasFile.takeIf { it.exists() }?.readText()?.trim()?.ifBlank { defaultAlias } ?: defaultAlias
            val pass = legacyPassFile.takeIf { it.exists() }?.readText()?.ifEmpty { defaultPassword } ?: defaultPassword
            entries.add(StoredKeystoreEntry(DEFAULT_ID, defaultFileName, defaultAlias, defaultPassword, false))
            entries.add(StoredKeystoreEntry("migrated", migratedName, alias, pass, true))
            activeId = "migrated"
            legacyFile.delete()
            legacyCustomMarker.delete()
            legacyAliasFile.delete()
            legacyPassFile.delete()
        } else {
            entries.add(StoredKeystoreEntry(DEFAULT_ID, defaultFileName, defaultAlias, defaultPassword, false))
        }

        val data = KeystoreRegistryData(activeId, entries)
        save(data)
        return data
    }

    @Synchronized
    fun save(data: KeystoreRegistryData) {
        keystoreDir.mkdirs()
        val props = Properties()
        props.setProperty("activeId", data.activeId)
        props.setProperty("ids", data.entries.joinToString(",") { it.id })
        for (entry in data.entries) {
            props.setProperty("entry.${entry.id}.fileName", entry.fileName)
            props.setProperty("entry.${entry.id}.alias", entry.alias)
            props.setProperty("entry.${entry.id}.password", entry.password)
            props.setProperty("entry.${entry.id}.isCustom", entry.isCustom.toString())
        }
        FileOutputStream(indexFile).use { props.store(it, "Universal Anti-Split Keystore Registry") }
    }

    companion object {
        const val DEFAULT_ID = "default"
    }
}

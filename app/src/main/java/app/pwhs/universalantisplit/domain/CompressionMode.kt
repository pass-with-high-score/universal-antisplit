package app.pwhs.universalantisplit.domain

import androidx.annotation.StringRes
import app.pwhs.universalantisplit.R

enum class CompressionMode(
    val level: Int,
    @param:StringRes val labelRes: Int,
    @param:StringRes val descRes: Int,
) {
    Store(
        level = 0,
        labelRes = R.string.settings_compression_store,
        descRes = R.string.settings_compression_store_desc,
    ),
    Default(
        level = 6,
        labelRes = R.string.settings_compression_default,
        descRes = R.string.settings_compression_default_desc,
    ),
    Maximum(
        level = 9,
        labelRes = R.string.settings_compression_max,
        descRes = R.string.settings_compression_max_desc,
    );

    companion object {
        fun fromName(name: String?): CompressionMode {
            return entries.find { it.name == name } ?: Default
        }
    }
}

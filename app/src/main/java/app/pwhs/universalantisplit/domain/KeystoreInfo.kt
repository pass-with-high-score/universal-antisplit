package app.pwhs.universalantisplit.domain

data class KeystoreInfo(
    val id: String = "default",
    val alias: String,
    val algorithm: String,
    val sha256Fingerprint: String,
    val subject: String,
    val validUntil: String,
    val isCustom: Boolean = false,
    val isActive: Boolean = true,
)

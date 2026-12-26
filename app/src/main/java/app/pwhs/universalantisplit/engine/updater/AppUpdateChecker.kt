package app.pwhs.universalantisplit.engine.updater

import android.content.Context
import android.os.Build

class AppUpdateChecker(
    private val context: Context,
) {
    companion object {
        const val RELEASES_URL =
            "https://github.com/pass-with-high-score/universal-antisplit/releases"
    }

    fun getCurrentVersionName(): String {
        return runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "1.0.0"
    }

    fun getCurrentVersionCode(): Long {
        return runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
        }.getOrDefault(1L)
    }
}

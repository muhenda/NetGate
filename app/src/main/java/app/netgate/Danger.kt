package app.netgate

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings

/**
 * Safety net for the Debloat tab.
 *   2 = protected: removing it can break the phone, so the app refuses
 *   1 = warning:   system app, ask for confirmation
 *   0 = normal user app
 */
object Danger {
    private val never = setOf(
        "android",
        "com.android.systemui",
        "com.android.settings",
        "com.android.phone",
        "com.android.shell",
        "com.android.server.telecom",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.google.android.gms",
        "com.google.android.gsf",
        "com.android.webview",
        "com.google.android.webview",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.networkstack",
        "com.android.networkstack.inprocess",
        "com.android.inputdevices",
        "com.android.keychain",
        "com.android.certinstaller",
        "com.android.vpndialogs",
        "com.android.bluetooth",
        "com.android.nfc",
        "com.android.location.fused"
    )

    fun level(ctx: Context, pkg: String, system: Boolean): Int {
        if (pkg == ctx.packageName) return 2
        if (pkg in never) return 2
        if (pkg.startsWith("com.android.providers.") || pkg.startsWith("com.android.internal.")) return 2
        if (pkg in homeApps(ctx) || pkg == defaultKeyboard(ctx)) return 2
        return if (system) 1 else 0
    }

    private fun homeApps(ctx: Context): Set<String> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return ctx.packageManager
            .queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo.packageName }
            .toSet()
    }

    private fun defaultKeyboard(ctx: Context): String? {
        val id = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        return id?.substringBefore('/')
    }
}

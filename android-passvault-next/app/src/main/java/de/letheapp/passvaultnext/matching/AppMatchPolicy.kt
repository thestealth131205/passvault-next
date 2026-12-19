package de.letheapp.passvaultnext.matching

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build

/**
 * Entscheidet, ob für eine native App der Paketnamen-Abgleich (`de.dhl.paket` → `dhl.de`,
 * docs/crypto-spec.md Abschnitt 17.3) erlaubt ist.
 *
 * Hintergrund: Den Paketnamen kann sich jeder App-Entwickler frei aussuchen. Eine per APK
 * nachinstallierte Phishing-App `com.paypal.login` bekäme sonst automatisch die PayPal-Zugangsdaten
 * angeboten. Deshalb gilt der Abgleich nur für
 * - System-Apps (vom Gerätehersteller vorinstalliert) und
 * - Apps, die aus einem App-Store mit eindeutiger Paketnamen-Vergabe installiert wurden.
 * Browser sind immer ausgenommen — für sie zählt ausschließlich die Domain der geöffneten Seite.
 * Exakte Treffer (`androidapp://<paket>`) sind von dieser Regel nicht betroffen.
 */
object AppMatchPolicy {
    private val TRUSTED_INSTALLERS = setOf(
        "com.android.vending", // Google Play
        "com.google.android.feedback", // ältere Play-Installationen
        "org.fdroid.fdroid",
        "org.fdroid.basic",
        "com.aurora.store", // installiert unveränderte Play-Pakete
        "com.sec.android.app.samsungapps", // Galaxy Store
        "com.huawei.appmarket",
        "com.amazon.venezia",
        "com.xiaomi.market",
        "com.heytap.market",
    )

    fun targetFor(context: Context, packageName: String): MatchTarget.App =
        MatchTarget.App(packageName, isDomainHeuristicAllowed(context, packageName))

    fun isDomainHeuristicAllowed(context: Context, packageName: String): Boolean {
        if (packageName.isBlank() || packageName == context.packageName) return false
        if (PrivilegedBrowsers.isBrowser(context, packageName)) return false

        val packageManager = context.packageManager
        val appInfo = try {
            packageManager.getApplicationInfo(packageName, 0)
        } catch (e: PackageManager.NameNotFoundException) {
            return false
        }
        val systemFlags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
        if (appInfo.flags and systemFlags != 0) return true

        val installer = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                packageManager.getInstallSourceInfo(packageName).installingPackageName
            } else {
                @Suppress("DEPRECATION")
                packageManager.getInstallerPackageName(packageName)
            }
        } catch (e: Exception) {
            null
        }
        return installer != null && installer in TRUSTED_INSTALLERS
    }
}

package de.letheapp.passvaultnext.matching

import android.content.Context
import de.letheapp.passvaultnext.R
import org.json.JSONObject

/**
 * Liste der Browser, denen PassVault Next glaubt, dass sie im Auftrag einer Webseite anfragen
 * (docs/crypto-spec.md Abschnitt 12.5.1 und 17). Quelle ist die von Google gepflegte
 * „privileged apps"-Liste (`https://www.gstatic.com/gpm-passkeys-privileged-apps/apps.json`),
 * gebündelt als `res/raw/privileged_browsers.json`: Paketname plus SHA-256-Fingerabdruck des
 * Signaturzertifikats. Nur wenn beides passt, liefert
 * [androidx.credentials.provider.CallingAppInfo.getOrigin] die Web-Origin der Seite — eine
 * nachgebaute App mit gleichem Paketnamen, aber anderem Zertifikat bekommt keine Origin.
 */
object PrivilegedBrowsers {
    /**
     * Weitere verbreitete Browser, die (noch) nicht in Googles Liste stehen. Sie bekommen
     * KEINE Web-Origin zugesprochen, werden aber vom Paketnamen-Abgleich ausgenommen — sonst würde
     * z. B. `com.kiwibrowser.browser` als „App von kiwibrowser.com" behandelt.
     */
    private val EXTRA_BROWSER_PACKAGES = setOf(
        "com.kiwibrowser.browser",
        "org.bromite.bromite",
        "org.cromite.cromite",
        "us.spotco.fennec_dos",
        "org.ironfoxoss.ironfox",
        "io.github.forkmaintainers.iceraven",
        "com.ecosia.android",
        "mark.via.gp",
        "com.mi.globalbrowser",
        "com.UCMobile.intl",
        "com.cloudmosa.puffinFree",
        "org.torproject.torbrowser",
        "com.stoutner.privacybrowser.standard",
    )

    @Volatile
    private var cachedJson: String? = null

    @Volatile
    private var cachedPackages: Set<String>? = null

    /** Roh-JSON für [androidx.credentials.provider.CallingAppInfo.getOrigin]. */
    fun allowlistJson(context: Context): String {
        cachedJson?.let { return it }
        val json = context.applicationContext.resources.openRawResource(R.raw.privileged_browsers)
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
        cachedJson = json
        return json
    }

    /** Alle bekannten Browser-Pakete (privilegiert oder nicht). */
    fun browserPackages(context: Context): Set<String> {
        cachedPackages?.let { return it }
        val packages = mutableSetOf<String>()
        try {
            val apps = JSONObject(allowlistJson(context)).optJSONArray("apps")
            if (apps != null) {
                for (i in 0 until apps.length()) {
                    val name = apps.optJSONObject(i)?.optJSONObject("info")?.optString("package_name", "").orEmpty()
                    if (name.isNotEmpty()) packages.add(name)
                }
            }
        } catch (e: Exception) {
            // Defekte Ressource: nur die fest eingetragenen Browser bleiben übrig.
        }
        packages.addAll(EXTRA_BROWSER_PACKAGES)
        val result = packages.toSet()
        cachedPackages = result
        return result
    }

    fun isBrowser(context: Context, packageName: String): Boolean = packageName in browserPackages(context)
}

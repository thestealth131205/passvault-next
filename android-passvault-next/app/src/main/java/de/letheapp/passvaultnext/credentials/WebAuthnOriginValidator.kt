package de.letheapp.passvaultnext.credentials

import android.content.Context
import android.net.Uri
import androidx.credentials.provider.CallingAppInfo
import de.letheapp.passvaultnext.matching.PrivilegedBrowsers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Wer ruft an? Ergebnis von [WebAuthnOriginValidator.resolveCaller].
 */
sealed interface PasskeyCaller {
    /** Wert für `clientDataJSON.origin`. */
    val origin: String
    val packageName: String

    /**
     * Ein Browser aus [PrivilegedBrowsers] (Paketname UND Signaturzertifikat geprüft) fragt im
     * Auftrag einer Webseite an. [clientDataHash] stammt vom Browser, der das endgültige
     * `clientDataJSON` selbst baut und an die Webseite schickt.
     */
    data class Browser(
        override val origin: String,
        override val packageName: String,
        val host: String,
    ) : PasskeyCaller

    /** Eine native App; [origin] ist `android:apk-key-hash:<base64url(sha256(zertifikat))>`. */
    data class NativeApp(
        override val origin: String,
        override val packageName: String,
        val certFingerprintSha256: ByteArray,
    ) : PasskeyCaller {
        override fun equals(other: Any?): Boolean =
            other is NativeApp && other.packageName == packageName && other.certFingerprintSha256.contentEquals(certFingerprintSha256)

        override fun hashCode(): Int = 31 * packageName.hashCode() + certFingerprintSha256.contentHashCode()
    }
}

/**
 * Zentrale Origin-/`rp_id`-Prüfung für beide Passkey-Flows (Registrierung & Signatur) nach
 * docs/crypto-spec.md Abschnitt 12.5.1/12.5.2. **Vor** jeder Schlüsselerzeugung oder Signatur
 * wird festgestellt, wer tatsächlich anfragt — nie aus einem vom Aufrufer mitgelieferten
 * JSON-Feld übernommen:
 *
 * - **Browser**: Credential Manager liefert die Web-Origin nur, wenn Paketname und
 *   Signaturzertifikat des Browsers in der gebündelten Liste [PrivilegedBrowsers] stehen. Danach
 *   gilt die WebAuthn-`rpId`-Regel (Host gleich `rpId` oder Subdomain davon, nur `https`).
 * - **Native App**: Origin ist der Hash ihres Signaturzertifikats. Ob die App für `rpId`
 *   sprechen darf, entscheidet die Relying Party selbst über Digital Asset Links — dieselbe
 *   Datei (`https://<rpId>/.well-known/assetlinks.json`) prüft PassVault Next vorher auch, damit
 *   keine fremde App Passkeys einer Webseite angeboten oder erstellt bekommt.
 */
object WebAuthnOriginValidator {
    private const val ASSET_LINKS_PATH = "/.well-known/assetlinks.json"
    private val ACCEPTED_RELATIONS = setOf(
        "delegate_permission/common.get_login_creds",
        "delegate_permission/common.handle_all_urls",
    )

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
    }

    /** Positive Asset-Links-Prüfungen für die Laufzeit des Prozesses (`rpId|paket|fingerprint`). */
    private val verifiedAssetLinks = ConcurrentHashMap.newKeySet<String>()

    /** `null`, wenn sich die anfragende App nicht sicher bestimmen lässt (z. B. unbekannter Browser). */
    fun resolveCaller(context: Context, callingAppInfo: CallingAppInfo): PasskeyCaller? {
        if (callingAppInfo.isOriginPopulated()) {
            val origin = try {
                callingAppInfo.getOrigin(PrivilegedBrowsers.allowlistJson(context))
            } catch (e: Exception) {
                // Origin gesetzt, aber die App steht nicht (mit diesem Zertifikat) auf der Liste.
                null
            } ?: return null
            val uri = try {
                Uri.parse(origin)
            } catch (e: Exception) {
                return null
            }
            if (uri.scheme != "https") return null
            val host = uri.host?.lowercase() ?: return null
            return PasskeyCaller.Browser(origin.trimEnd('/'), callingAppInfo.packageName, host)
        }

        val certificate = callingAppInfo.signingInfoCompat.apkContentsSigners.firstOrNull() ?: return null
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(certificate.toByteArray())
        val origin = "android:apk-key-hash:" + Base64.getUrlEncoder().withoutPadding().encodeToString(fingerprint)
        return PasskeyCaller.NativeApp(origin, callingAppInfo.packageName, fingerprint)
    }

    /** Darf [caller] für [rpId] Passkeys erstellen bzw. verwenden? Netzwerkzugriff nur für native Apps. */
    suspend fun isCallerAllowedForRpId(caller: PasskeyCaller, rpId: String): Boolean {
        val normalizedRpId = rpId.trim().lowercase()
        if (normalizedRpId.isEmpty()) return false
        return when (caller) {
            is PasskeyCaller.Browser -> isHostAllowedForRpId(caller.host, normalizedRpId)
            is PasskeyCaller.NativeApp -> isAppLinkedToRpId(caller, normalizedRpId)
        }
    }

    /**
     * WebAuthn-`rpId`-Regel (§5.1.3/§13.4.3): `rp_id` muss gleich dem Origin-Host oder ein
     * Suffix davon an einer Label-Grenze sein ("Domain-Match"), niemals umgekehrt.
     */
    fun isHostAllowedForRpId(host: String, rpId: String): Boolean =
        host == rpId || host.endsWith(".$rpId")

    private suspend fun isAppLinkedToRpId(caller: PasskeyCaller.NativeApp, rpId: String): Boolean {
        val fingerprintHex = caller.certFingerprintSha256.joinToString(":") { "%02X".format(it) }
        val cacheKey = "$rpId|${caller.packageName}|$fingerprintHex"
        if (cacheKey in verifiedAssetLinks) return true

        val statements = withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder().url("https://$rpId$ASSET_LINKS_PATH").get().build()
                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) null else response.body?.string()
                }
            } catch (e: Exception) {
                null
            }
        } ?: return false

        val linked = try {
            val array = JSONArray(statements)
            (0 until array.length()).any { index ->
                val statement = array.optJSONObject(index) ?: return@any false
                statementGrantsApp(statement, caller.packageName, fingerprintHex)
            }
        } catch (e: Exception) {
            false
        }
        if (linked) verifiedAssetLinks.add(cacheKey)
        return linked
    }

    private fun statementGrantsApp(statement: JSONObject, packageName: String, fingerprintHex: String): Boolean {
        val relations = statement.optJSONArray("relation") ?: return false
        val hasRelation = (0 until relations.length()).any { relations.optString(it) in ACCEPTED_RELATIONS }
        if (!hasRelation) return false
        val target = statement.optJSONObject("target") ?: return false
        if (target.optString("namespace") != "android_app") return false
        if (target.optString("package_name") != packageName) return false
        val fingerprints = target.optJSONArray("sha256_cert_fingerprints") ?: return false
        return (0 until fingerprints.length()).any { fingerprints.optString(it).equals(fingerprintHex, ignoreCase = true) }
    }

    /**
     * `clientDataJSON` nach WebAuthn §5.8.1 mit der von [resolveCaller] ermittelten `origin`
     * (nie mit einem aus dem Request-JSON übernommenen Feld).
     */
    fun buildClientDataJson(type: String, challenge: ByteArray, caller: PasskeyCaller): ByteArray {
        val clientData = JSONObject().apply {
            put("type", type)
            put("challenge", Base64.getUrlEncoder().withoutPadding().encodeToString(challenge))
            put("origin", caller.origin)
            if (caller is PasskeyCaller.NativeApp) {
                put("androidPackageName", caller.packageName)
            }
        }
        return clientData.toString().toByteArray(Charsets.UTF_8)
    }

    /**
     * Hash, über den signiert wird. Ein Browser aus [PrivilegedBrowsers] baut das endgültige
     * `clientDataJSON` selbst und übergibt nur dessen Hash — dann MUSS genau darüber signiert
     * werden, sonst passt die Signatur nicht zu dem, was die Webseite prüft. Für native Apps (oder
     * wenn ein Browser keinen Hash mitschickt) wird der Hash aus dem selbst gebauten
     * `clientDataJSON` gebildet.
     */
    fun clientDataHashFor(caller: PasskeyCaller, providedHash: ByteArray?, ownClientDataJson: ByteArray): ByteArray =
        if (browserSuppliesClientData(caller, providedHash)) {
            providedHash!!
        } else {
            MessageDigest.getInstance("SHA-256").digest(ownClientDataJson)
        }

    /**
     * `true`, wenn der aufrufende Browser sein eigenes `clientDataJSON` verwendet (er hat dessen
     * Hash mitgeschickt). Dann darf die Antwort KEIN eigenes `clientDataJSON` enthalten: Chromium
     * (Chrome, Brave, Edge) übernimmt ein mitgeliefertes `clientDataJSON` unverändert an die
     * Webseite — die Signatur läuft aber über den Hash des Browser-Objekts, die Webseite würde sie
     * also gegen das falsche JSON prüfen und die Anmeldung ablehnen. Googles Referenz
     * (`androidx.credentials.webauthn.AuthenticatorAssertionResponse`/`…AttestationResponse`)
     * lässt das Feld in genau diesem Fall ebenfalls weg (docs/crypto-spec.md Abschnitt 12.5.1).
     */
    fun browserSuppliesClientData(caller: PasskeyCaller, providedHash: ByteArray?): Boolean =
        caller is PasskeyCaller.Browser && providedHash != null && providedHash.size == 32
}

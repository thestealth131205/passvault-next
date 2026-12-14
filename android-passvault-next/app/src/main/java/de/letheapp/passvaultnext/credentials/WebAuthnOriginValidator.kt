package de.letheapp.passvaultnext.credentials

import android.net.Uri
import androidx.credentials.provider.CallingAppInfo
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64

/**
 * Zentrale Origin-/`rp_id`-Validierung für beide Passkey-Flows (Registrierung & Signatur) nach
 * docs/crypto-spec.md Abschnitt 12.5.1/12.5.2: **vor** jeder Schlüsselerzeugung oder Signatur
 * muss die tatsächliche aufrufende Origin — von Credential Manager selbst über Digital Asset
 * Links verifiziert, nicht aus einem vom Aufrufer mitgelieferten JSON-Feld übernommen — exakt
 * gegen die WebAuthn-`rpId`-Regel geprüft werden. Erst danach darf überhaupt Schlüsselmaterial
 * angefasst werden.
 */
object WebAuthnOriginValidator {
    /**
     * Leere Privilegien-Allowlist: Dieser Provider vertraut keiner Browser-App pauschal beim
     * Behaupten einer fremden Origin — jede aufrufende App bekommt nur ihre eigene, von
     * Credential Manager verifizierte Origin zugewiesen (Standardfall für native Apps über
     * Digital-Asset-Links; privilegierte Mehrzweck-Browser sind hier bewusst nicht gelistet).
     */
    private const val PRIVILEGED_ALLOWLIST = """{"apps":[]}"""

    /** `null`, wenn Credential Manager der aufrufenden App keine verifizierte Origin zuordnen konnte. */
    fun resolveOrigin(callingAppInfo: CallingAppInfo): String? = try {
        if (callingAppInfo.isOriginPopulated()) callingAppInfo.getOrigin(PRIVILEGED_ALLOWLIST) else null
    } catch (e: Exception) {
        null
    }

    /**
     * WebAuthn-`rpId`-Regel (§5.1.3/§13.4.3): `rp_id` muss gleich dem Origin-Host sein oder ein
     * registrierbares Suffix davon ("Domain-Match"), niemals umgekehrt, und ausschließlich über
     * `https://` (keine Ausnahme für `http://localhost` — dieser Provider läuft nie in einer
     * Entwicklungsumgebung, in der das nötig wäre).
     */
    fun isOriginAllowedForRpId(origin: String, rpId: String): Boolean {
        if (rpId.isBlank()) return false
        val uri = try {
            Uri.parse(origin)
        } catch (e: Exception) {
            return false
        }
        if (uri.scheme != "https") return false
        val host = uri.host ?: return false
        return host == rpId || host.endsWith(".$rpId")
    }

    /**
     * `clientDataJSON` nach WebAuthn §5.8.1, mit der vom Provider selbst verifizierten `origin`
     * (nicht mit einem aus dem Request-JSON übernommenen Feld) — das ist der Kern des
     * Phishing-Schutzes: Eine bösartige App könnte im Request-JSON jede beliebige Origin
     * behaupten, aber nicht die von Credential Manager via Digital Asset Links verifizierte.
     */
    fun buildClientDataJson(type: String, challenge: ByteArray, origin: String, packageName: String): ByteArray {
        val clientData = JSONObject().apply {
            put("type", type)
            put("challenge", Base64.getUrlEncoder().withoutPadding().encodeToString(challenge))
            put("origin", origin)
            put("androidPackageName", packageName)
        }
        return clientData.toString().toByteArray(Charsets.UTF_8)
    }

    /**
     * SHA-256 von `clientDataJSON`. Bewusst immer selbst gebildet (siehe [buildClientDataJson])
     * statt einen vom Aufrufer mitgelieferten `clientDataHash` zu übernehmen: Nur so bleibt
     * garantiert, dass der Hash, über den tatsächlich signiert wird, exakt zum `clientDataJSON`
     * passt, das in der Antwort an die Relying Party zurückgeht — keine Diskrepanz zwischen
     * „was signiert wurde" und „was behauptet wird, signiert worden zu sein" möglich.
     */
    fun hashClientDataJson(clientDataJson: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(clientDataJson)
}

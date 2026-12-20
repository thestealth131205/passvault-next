package de.letheapp.passvaultnext.credentials

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.GetCredentialResponse
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import androidx.credentials.provider.PendingIntentHandler
import androidx.credentials.webauthn.PublicKeyCredentialRequestOptions
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import de.letheapp.passvaultnext.PassVaultApplication
import de.letheapp.passvaultnext.data.BiometricUnlockManager
import de.letheapp.passvaultnext.crypto.SecureBytes
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

/**
 * Unsichtbare Hilfs-Activity für die Passkey-Signatur (`GetCredential`, docs/crypto-spec.md
 * Abschnitt 12.5.1), Gegenstück zu [CreatePublicKeyCredentialActivity]. Wird vom
 * Credential-Manager-Systemdialog gestartet, nachdem der Nutzer dort einen der von
 * [PassVaultCredentialProviderService.onBeginGetCredentialRequest] angebotenen Passkey-Einträge
 * ausgewählt hat — `credentialId`/`rpId` kommen daher als Extras mit, nicht aus dem Request selbst.
 *
 * Ablauf identisch zur Registrierung: `rp_id`/Origin strikt prüfen → Biometrie-Scan → Master-
 * Passwort nur für die Dauer dieses einen Aufrufs entschlüsseln → Signatur über
 * [de.letheapp.passvaultnext.data.PasskeyRepository.sign] → Passwort-Puffer sofort löschen.
 */
class GetPublicKeyCredentialActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val request = PendingIntentHandler.retrieveProviderGetCredentialRequest(intent)
        val callingAppInfo = request?.callingAppInfo
        val credentialIdB64u = intent.getStringExtra(EXTRA_CREDENTIAL_ID)
        val rpId = intent.getStringExtra(EXTRA_RP_ID)
        val requestJson = intent.getStringExtra(EXTRA_REQUEST_JSON)

        if (request == null || callingAppInfo == null || credentialIdB64u == null || rpId == null || requestJson == null) {
            fail("Die Passkey-Anfrage von Android ist unvollständig angekommen — abgebrochen.")
            return
        }

        // Kein entsperrter Tresor nötig: Der Passkey-Zweig (Abschnitt 12) leitet MEK bei JEDER
        // Operation frisch aus dem per Biometrie freigegebenen Master-Passwort ab — so verlangt
        // jede Passkey-Nutzung einen eigenen Scan, auch bei dauerhaft entsperrtem Tresor (Abschnitt 16).
        val app = PassVaultApplication.from(this)
        val passkeyRepository = app.passkeyRepository
        if (passkeyRepository == null) {
            fail("PassVault Next ist noch nicht mit einem Server verbunden.")
            return
        }

        val options = try {
            PublicKeyCredentialRequestOptions(requestJson)
        } catch (e: Exception) {
            cancel()
            return
        }

        val caller = WebAuthnOriginValidator.resolveCaller(this, callingAppInfo)
        if (caller == null) {
            fail("Die anfragende App konnte nicht sicher erkannt werden (unbekannter Browser?) — abgebrochen.")
            return
        }
        val browserClientDataHash = request.credentialOptions
            .filterIsInstance<GetPublicKeyCredentialOption>()
            .firstOrNull { it.requestJson == requestJson }
            ?.clientDataHash
            ?: request.credentialOptions.filterIsInstance<GetPublicKeyCredentialOption>().firstOrNull()?.clientDataHash

        val biometricUnlockManager = BiometricUnlockManager(this)
        if (!biometricUnlockManager.isEnabled()) {
            fail("Biometrie für Passkeys ist nicht eingerichtet — bitte in PassVault Next unter ⋮ → Einstellungen → „Biometrie für Passkeys“ einrichten.")
            return
        }

        lifecycleScope.launch {
            // Herkunft prüfen, BEVOR der Nutzer überhaupt einen Scan sieht (Abschnitt 12.5.2).
            if (!WebAuthnOriginValidator.isCallerAllowedForRpId(caller, rpId)) {
                fail(originMismatchMessage(caller, rpId))
                return@launch
            }
            authenticateAndSign(biometricUnlockManager, options, caller, credentialIdB64u, browserClientDataHash)
        }
    }

    private fun authenticateAndSign(
        biometricUnlockManager: BiometricUnlockManager,
        options: PublicKeyCredentialRequestOptions,
        caller: PasskeyCaller,
        credentialIdB64u: String,
        browserClientDataHash: ByteArray?,
    ) {
        val passkeyRepository = PassVaultApplication.from(this).passkeyRepository
        if (passkeyRepository == null) {
            fail("PassVault Next ist noch nicht mit einem Server verbunden.")
            return
        }
        biometricUnlockManager.authenticate(this) { result ->
            val password = result.getOrNull()
            if (password == null) {
                cancel()
                return@authenticate
            }

            lifecycleScope.launch {
                try {
                    val clientDataJson = WebAuthnOriginValidator.buildClientDataJson(
                        type = "webauthn.get",
                        challenge = options.challenge,
                        caller = caller,
                    )
                    val clientDataHash = WebAuthnOriginValidator.clientDataHashFor(caller, browserClientDataHash, clientDataJson)

                    val assertion = passkeyRepository.sign(password, credentialIdB64u, clientDataHash)

                    val responseJson = buildAssertionResponseJson(
                        credentialId = assertion.credentialId,
                        clientDataJson = if (WebAuthnOriginValidator.browserSuppliesClientData(caller, browserClientDataHash)) null else clientDataJson,
                        authenticatorData = assertion.authenticatorData,
                        signature = assertion.signature,
                        userHandle = assertion.userHandle,
                    )

                    val resultIntent = Intent()
                    PendingIntentHandler.setGetCredentialResponse(
                        resultIntent,
                        GetCredentialResponse(PublicKeyCredential(responseJson)),
                    )
                    setResult(RESULT_OK, resultIntent)
                } catch (e: Exception) {
                    reportError("Anmeldung mit Passkey fehlgeschlagen: ${e.message ?: e.javaClass.simpleName}")
                } finally {
                    SecureBytes.wipe(password)
                    finish()
                }
            }
        }
    }

    private fun originMismatchMessage(caller: PasskeyCaller, rpId: String): String = when (caller) {
        is PasskeyCaller.Browser -> "Die Seite ${caller.host} darf den Passkey für $rpId nicht verwenden — abgebrochen."
        is PasskeyCaller.NativeApp ->
            "Die App ${caller.packageName} ist nicht mit $rpId verknüpft (Digital Asset Links fehlen oder sind nicht erreichbar) — abgebrochen."
    }

    /**
     * `clientDataJSON` ist `null`, wenn der Browser sein eigenes verwendet
     * ([WebAuthnOriginValidator.browserSuppliesClientData]) — dann setzt er es selbst ein.
     */
    private fun buildAssertionResponseJson(
        credentialId: ByteArray,
        clientDataJson: ByteArray?,
        authenticatorData: ByteArray,
        signature: ByteArray,
        userHandle: ByteArray,
    ): String {
        val encodedId = base64Url(credentialId)
        val response = JSONObject().apply {
            if (clientDataJson != null) put("clientDataJSON", base64Url(clientDataJson))
            put("authenticatorData", base64Url(authenticatorData))
            put("signature", base64Url(signature))
            put("userHandle", base64Url(userHandle))
        }
        return JSONObject().apply {
            put("id", encodedId)
            put("rawId", encodedId)
            put("type", "public-key")
            put("authenticatorAttachment", "platform")
            put("response", response)
            put("clientExtensionResults", JSONObject())
        }.toString()
    }

    private fun base64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun cancel() {
        setResult(RESULT_CANCELED)
        finish()
    }

    /**
     * Wie [cancel], aber mit für den Nutzer sichtbarer Ursache: als Toast und als
     * Credential-Manager-Exception, damit auch die aufrufende App/Browser eine Fehlermeldung statt
     * eines kommentarlosen Abbruchs erhält.
     */
    private fun fail(message: String) {
        reportError(message)
        finish()
    }

    private fun reportError(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        val resultIntent = Intent()
        PendingIntentHandler.setGetCredentialException(resultIntent, GetCredentialUnknownException(message))
        setResult(RESULT_OK, resultIntent)
    }

    companion object {
        private const val EXTRA_CREDENTIAL_ID = "credential_id"
        private const val EXTRA_RP_ID = "rp_id"
        private const val EXTRA_REQUEST_JSON = "request_json"
        private var requestCounter = 0

        fun buildPendingIntent(
            context: android.content.Context,
            credentialIdB64u: String,
            rpId: String,
            requestJson: String,
        ): android.app.PendingIntent {
            val intent = Intent(context, GetPublicKeyCredentialActivity::class.java).apply {
                putExtra(EXTRA_CREDENTIAL_ID, credentialIdB64u)
                putExtra(EXTRA_RP_ID, rpId)
                putExtra(EXTRA_REQUEST_JSON, requestJson)
            }
            return android.app.PendingIntent.getActivity(
                context,
                requestCounter++,
                intent,
                // MUTABLE ist Pflicht: Der Credential Manager hängt die eigentliche Anfrage
                // (ProviderCreate-/ProviderGetCredentialRequest) beim Start per fillIn an dieses
                // Intent an. Bei FLAG_IMMUTABLE fehlt sie, PendingIntentHandler liefert null und
                // die Activity bricht ab — Android zeigt dann wieder seinen Auswahldialog.
                android.app.PendingIntent.FLAG_MUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
    }
}

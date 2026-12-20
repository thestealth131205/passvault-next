package de.letheapp.passvaultnext.credentials

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.credentials.exceptions.CreateCredentialUnknownException
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.provider.PendingIntentHandler
import androidx.credentials.webauthn.PublicKeyCredentialCreationOptions
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import de.letheapp.passvaultnext.PassVaultApplication
import de.letheapp.passvaultnext.data.BiometricUnlockManager
import de.letheapp.passvaultnext.data.PasskeyRegistrationResult
import de.letheapp.passvaultnext.crypto.SecureBytes
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

/**
 * Unsichtbare Hilfs-Activity für die Passkey-Registrierung (`CreateCredential`,
 * docs/crypto-spec.md Abschnitt 12.5.1). Erweitert [androidx.fragment.app.FragmentActivity]
 * (nicht nur `ComponentActivity` wie [CreatePasswordCredentialActivity]), weil
 * [BiometricUnlockManager.authenticate] einen `FragmentActivity`-Host für den
 * System-Biometrie-Dialog braucht.
 *
 * Ablauf: `rp_id`/Origin strikt prüfen (Abschnitt 12.5.1/12.5.2) → Biometrie-Scan → Master-Passwort
 * nur für die Dauer dieses einen Aufrufs entschlüsseln → neues Schlüsselpaar über
 * [de.letheapp.passvaultnext.data.PasskeyRepository.createCredential] erzeugen → Passwort-Puffer
 * sofort löschen.
 */
class CreatePublicKeyCredentialActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val request = PendingIntentHandler.retrieveProviderCreateCredentialRequest(intent)
        val callingRequest = request?.callingRequest
        val callingAppInfo = request?.callingAppInfo

        if (callingRequest !is CreatePublicKeyCredentialRequest || callingAppInfo == null) {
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
            PublicKeyCredentialCreationOptions(callingRequest.requestJson)
        } catch (e: Exception) {
            cancel()
            return
        }

        val caller = WebAuthnOriginValidator.resolveCaller(this, callingAppInfo)
        if (caller == null) {
            fail("Die anfragende App konnte nicht sicher erkannt werden (unbekannter Browser?) — abgebrochen.")
            return
        }

        val biometricUnlockManager = BiometricUnlockManager(this)
        if (!biometricUnlockManager.isEnabled()) {
            // Ohne eingerichtete Biometrie gibt es in diesem Flow keinen Weg, risikofrei an das
            // Master-Passwort zu kommen (Abschnitt 12.5.1 verlangt einen frischen Scan vor jeder
            // Schlüsseloperation) — der Nutzer muss Biometrie zuerst in der App aktivieren.
            fail("Biometrie für Passkeys ist nicht eingerichtet — bitte in PassVault Next unter ⋮ → Einstellungen → „Biometrie für Passkeys“ einrichten.")
            return
        }

        lifecycleScope.launch {
            // Herkunft prüfen, BEVOR der Nutzer überhaupt einen Scan sieht (Abschnitt 12.5.2).
            if (!WebAuthnOriginValidator.isCallerAllowedForRpId(caller, options.rp.id)) {
                fail(originMismatchMessage(caller, options.rp.id))
                return@launch
            }
            authenticateAndCreate(biometricUnlockManager, options, caller)
        }
    }

    private fun authenticateAndCreate(
        biometricUnlockManager: BiometricUnlockManager,
        options: PublicKeyCredentialCreationOptions,
        caller: PasskeyCaller,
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
                    val registration = passkeyRepository.createCredential(
                        password = password,
                        rpId = options.rp.id,
                        userHandle = options.user.id,
                        userName = options.user.name,
                        userDisplayName = options.user.displayName,
                    )

                    // Immer mitliefern: Chromium (Chrome, Brave, Edge) verlangt das Feld beim
                    // Einlesen der Antwort und ersetzt es danach durch sein eigenes Objekt, dessen
                    // Hash es im Request mitgeschickt hat. Die Attestation „none" signiert nichts
                    // darüber (docs/crypto-spec.md Abschnitt 12.5.1).
                    val clientDataJson = WebAuthnOriginValidator.buildClientDataJson(
                        type = "webauthn.create",
                        challenge = options.challenge,
                        caller = caller,
                    )

                    val responseJson = buildRegistrationResponseJson(
                        registration = registration,
                        clientDataJson = clientDataJson,
                    )

                    val resultIntent = Intent()
                    PendingIntentHandler.setCreateCredentialResponse(
                        resultIntent,
                        CreatePublicKeyCredentialResponse(responseJson),
                    )
                    setResult(RESULT_OK, resultIntent)
                } catch (e: Exception) {
                    reportError("Passkey konnte nicht gespeichert werden: ${e.message ?: e.javaClass.simpleName}")
                } finally {
                    SecureBytes.wipe(password)
                    finish()
                }
            }
        }
    }

    private fun originMismatchMessage(caller: PasskeyCaller, rpId: String): String = when (caller) {
        is PasskeyCaller.Browser -> "Die Seite ${caller.host} darf keinen Passkey für $rpId anlegen — abgebrochen."
        is PasskeyCaller.NativeApp ->
            "Die App ${caller.packageName} ist nicht mit $rpId verknüpft (Digital Asset Links fehlen oder sind nicht erreichbar) — abgebrochen."
    }

    /**
     * `RegistrationResponseJSON` (WebAuthn L3 §5.1). Chromium (Chrome, Brave, Edge) liest die
     * Antwort mit `MakeCredentialResponseFromValue` und verlangt neben `attestationObject` auch
     * `authenticatorData`, `publicKeyAlgorithm` und — bei ES256 — `publicKey` (SPKI/DER); alle drei
     * werden gegen die Werte aus dem `attestationObject` abgeglichen. Fehlt eines, verwirft
     * Chromium die Antwort mit „NotReadableError" (docs/crypto-spec.md Abschnitt 12.5.1).
     */
    private fun buildRegistrationResponseJson(registration: PasskeyRegistrationResult, clientDataJson: ByteArray): String {
        val encodedId = base64Url(registration.credentialId)
        val response = JSONObject().apply {
            put("clientDataJSON", base64Url(clientDataJson))
            put("attestationObject", base64Url(registration.attestationObject))
            put("authenticatorData", base64Url(registration.authenticatorData))
            put("publicKey", base64Url(registration.publicKeySpki))
            put("publicKeyAlgorithm", registration.publicKeyAlgorithm)
            put("transports", JSONArray(listOf("internal")))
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
        PendingIntentHandler.setCreateCredentialException(resultIntent, CreateCredentialUnknownException(message))
        setResult(RESULT_OK, resultIntent)
    }

    companion object {
        fun buildPendingIntent(context: Context): PendingIntent {
            val intent = Intent(context, CreatePublicKeyCredentialActivity::class.java)
            return PendingIntent.getActivity(
                context,
                0,
                intent,
                // MUTABLE ist Pflicht: Der Credential Manager hängt die eigentliche Anfrage
                // (ProviderCreate-/ProviderGetCredentialRequest) beim Start per fillIn an dieses
                // Intent an. Bei FLAG_IMMUTABLE fehlt sie, PendingIntentHandler liefert null und
                // die Activity bricht ab — Android zeigt dann wieder seinen Auswahldialog.
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
    }
}

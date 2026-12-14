package de.letheapp.passvaultnext.credentials

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.provider.PendingIntentHandler
import androidx.credentials.webauthn.PublicKeyCredentialCreationOptions
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import de.letheapp.passvaultnext.PassVaultApplication
import de.letheapp.passvaultnext.data.BiometricUnlockManager
import de.letheapp.passvaultnext.data.SessionStatus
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
            cancel()
            return
        }

        val app = PassVaultApplication.from(this)
        val passkeyRepository = app.passkeyRepository
        val session = app.sessionManager
        if (passkeyRepository == null || session?.state?.value?.status != SessionStatus.UNLOCKED) {
            cancel()
            return
        }

        val options = try {
            PublicKeyCredentialCreationOptions(callingRequest.requestJson)
        } catch (e: Exception) {
            cancel()
            return
        }

        val origin = WebAuthnOriginValidator.resolveOrigin(callingAppInfo)
        if (origin == null || !WebAuthnOriginValidator.isOriginAllowedForRpId(origin, options.rp.id)) {
            cancel()
            return
        }

        val biometricUnlockManager = BiometricUnlockManager(this)
        if (!biometricUnlockManager.isEnabled()) {
            // Ohne eingerichtete Biometrie gibt es in diesem Flow keinen Weg, risikofrei an das
            // Master-Passwort zu kommen (Abschnitt 12.5.1 verlangt einen frischen Scan vor jeder
            // Schlüsseloperation) — der Nutzer muss Biometrie zuerst in der App aktivieren.
            cancel()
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

                    val clientDataJson = WebAuthnOriginValidator.buildClientDataJson(
                        type = "webauthn.create",
                        challenge = options.challenge,
                        origin = origin,
                        packageName = callingAppInfo.packageName,
                    )

                    val responseJson = buildRegistrationResponseJson(
                        credentialId = registration.credentialId,
                        clientDataJson = clientDataJson,
                        attestationObject = registration.attestationObject,
                    )

                    val resultIntent = Intent()
                    PendingIntentHandler.setCreateCredentialResponse(
                        resultIntent,
                        CreatePublicKeyCredentialResponse(responseJson),
                    )
                    setResult(RESULT_OK, resultIntent)
                } catch (e: Exception) {
                    setResult(RESULT_CANCELED)
                } finally {
                    SecureBytes.wipe(password)
                    finish()
                }
            }
        }
    }

    private fun buildRegistrationResponseJson(credentialId: ByteArray, clientDataJson: ByteArray, attestationObject: ByteArray): String {
        val encodedId = base64Url(credentialId)
        val response = JSONObject().apply {
            put("clientDataJSON", base64Url(clientDataJson))
            put("attestationObject", base64Url(attestationObject))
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

    companion object {
        fun buildPendingIntent(context: Context): PendingIntent {
            val intent = Intent(context, CreatePublicKeyCredentialActivity::class.java)
            return PendingIntent.getActivity(
                context,
                0,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
    }
}

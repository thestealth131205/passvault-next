package de.letheapp.passvaultnext.data

import android.content.Context
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Reine Anwesenheits-/Identitätsbestätigung per Biometrie (Finger-/Gesichtserkennung) ohne
 * Schlüsselfreigabe — im Gegensatz zu [BiometricUnlockManager], das ein Keystore-gebundenes
 * Master-Passwort entschlüsselt. Verwendet für das Speichern neuer Einträge (Autofill-Speichern-
 * Dialog, Credential-Manager-„Passwort speichern", neuer Eintrag in der App), damit bei dauerhaft
 * entsperrtem Tresor (docs/crypto-spec.md Abschnitt 16) niemand ohne Bestätigung Daten hochladen kann.
 *
 * Ab Android 11 ist die Geräte-PIN als Ausweichweg erlaubt (z. B. nach zu vielen Fehlversuchen),
 * darunter nur starke Biometrie.
 */
object BiometricConfirmation {
    private val allowedAuthenticators: Int
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        } else {
            BiometricManager.Authenticators.BIOMETRIC_STRONG
        }

    fun isAvailable(context: Context): Boolean =
        BiometricManager.from(context).canAuthenticate(allowedAuthenticators) == BiometricManager.BIOMETRIC_SUCCESS

    fun confirm(activity: FragmentActivity, title: String, subtitle: String?, onResult: (Result<Unit>) -> Unit) {
        if (!isAvailable(activity)) {
            onResult(
                Result.failure(
                    IllegalStateException(
                        "Keine Biometrie bzw. Displaysperre eingerichtet — Speichern ohne Bestätigung ist nicht erlaubt.",
                    ),
                ),
            )
            return
        }

        var delivered = false
        fun deliver(result: Result<Unit>) {
            if (delivered) return
            delivered = true
            onResult(result)
        }

        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                deliver(Result.success(Unit))
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                deliver(Result.failure(IllegalStateException(errString.toString())))
            }
        }

        val builder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setAllowedAuthenticators(allowedAuthenticators)
            .setConfirmationRequired(false)
        subtitle?.let { builder.setSubtitle(it) }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            builder.setNegativeButtonText("Abbrechen")
        }

        BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback).authenticate(builder.build())
    }

    /** Coroutine-Variante von [confirm]; wirft bei Abbruch/Fehler eine [IllegalStateException]. */
    suspend fun require(activity: FragmentActivity, title: String, subtitle: String?) {
        val result = suspendCancellableCoroutine { continuation ->
            confirm(activity, title, subtitle) { continuation.resume(it) }
        }
        result.getOrThrow()
    }
}

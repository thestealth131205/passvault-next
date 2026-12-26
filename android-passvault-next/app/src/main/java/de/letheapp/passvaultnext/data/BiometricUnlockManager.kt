package de.letheapp.passvaultnext.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.fragment.app.FragmentActivity
import de.letheapp.passvaultnext.crypto.Base64Codec
import de.letheapp.passvaultnext.crypto.SecureBytes
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Biometrischer Schnellzugriff aufs Master-Passwort (Finger-/Gesichtserkennung). Biometrie ersetzt
 * dabei NICHT die MK→AWK→ASK-Ableitung aus docs/crypto-spec.md Abschnitt 5 — sie entsperrt lediglich
 * einen AES-256-GCM-Schlüssel, der ausschließlich hardware-gebunden im Android Keystore liegt
 * (`setUserAuthenticationRequired`), mit dem das zuvor einmal manuell eingegebene Master-Passwort
 * lokal verschlüsselt abgelegt wurde. Jede Ver-/Entschlüsselung verlangt laut Keystore-Spezifikation
 * einen frischen erfolgreichen Scan; bei neu registrierter Biometrie wird der Schlüssel vom System
 * automatisch invalidiert (`setInvalidatedByBiometricEnrollment`) — in dem Fall wird die gespeicherte
 * Kopie verworfen und der Nutzer muss das Master-Passwort einmal erneut manuell eingeben. Die
 * verschlüsselte Kopie selbst darf in gewöhnlichen `SharedPreferences` liegen, da sie ohne den
 * nicht-exportierbaren Keystore-Schlüssel plus Biometrie wertlos ist.
 */
class BiometricUnlockManager(context: Context) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences("passvault_next_biometric", Context.MODE_PRIVATE)

    // Eigene Datei, damit [disable] (leert `prefs` komplett) die Entscheidung „nicht mehr fragen" nicht mitlöscht.
    private val offerPrefs: SharedPreferences =
        appContext.getSharedPreferences("passvault_next_biometric_offer", Context.MODE_PRIVATE)

    fun isHardwareAvailable(): Boolean {
        val manager = BiometricManager.from(appContext)
        return manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
            BiometricManager.BIOMETRIC_SUCCESS
    }

    fun isEnabled(): Boolean = prefs.contains(KEY_CIPHERTEXT) && prefs.contains(KEY_IV)

    /**
     * Ob nach einem manuellen Login gefragt werden soll, die Zugangsdaten per Biometrie zu speichern:
     * nur wenn die Hardware es kann, es noch nicht eingerichtet ist und der Nutzer nicht dauerhaft
     * abgelehnt hat. Aktivieren bleibt unabhängig davon jederzeit über die Einstellungen möglich.
     */
    fun shouldOfferEnrollment(): Boolean =
        isHardwareAvailable() && !isEnabled() && !offerPrefs.getBoolean(KEY_OFFER_DECLINED, false)

    /** „Nicht mehr fragen" — unterdrückt [shouldOfferEnrollment] dauerhaft. */
    fun declineEnrollmentOffer() {
        offerPrefs.edit().putBoolean(KEY_OFFER_DECLINED, true).apply()
    }

    /** Hebt „Nicht mehr fragen" wieder auf, sobald Biometrie bewusst aktiviert wurde. */
    private fun resetEnrollmentOffer() {
        offerPrefs.edit().remove(KEY_OFFER_DECLINED).apply()
    }

    /** Löscht die verschlüsselte Passwort-Kopie und den Keystore-Schlüssel — deaktiviert Biometrie wieder. */
    fun disable() {
        prefs.edit().clear().apply()
        runCatching {
            KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }.deleteEntry(KEY_ALIAS)
        }
    }

    /**
     * Zeigt den System-Biometrie-Dialog, um das zuvor übergebene, gerade manuell entsperrte
     * Master-Passwort verschlüsselt zu hinterlegen. Erfordert einen frischen Scan, damit der
     * Nutzer bestätigt, dass dasselbe biometrische Merkmal später zum Entsperren berechtigt sein soll.
     */
    fun enable(activity: FragmentActivity, password: CharArray, onResult: (Result<Unit>) -> Unit) {
        val cipher: Cipher
        try {
            cipher = createCipher(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        } catch (e: Exception) {
            onResult(Result.failure(e))
            return
        }

        showPrompt(
            activity = activity,
            cipher = cipher,
            title = "Biometrie für PassVault Next aktivieren",
            onAuthenticated = { authenticatedCipher ->
                try {
                    val passwordBytes = String(password).toByteArray(Charsets.UTF_8)
                    val ciphertext = authenticatedCipher.doFinal(passwordBytes)
                    SecureBytes.wipe(passwordBytes)
                    prefs.edit()
                        .putString(KEY_CIPHERTEXT, Base64Codec.encode(ciphertext))
                        .putString(KEY_IV, Base64Codec.encode(authenticatedCipher.iv))
                        .apply()
                    resetEnrollmentOffer()
                    onResult(Result.success(Unit))
                } catch (e: Exception) {
                    onResult(Result.failure(e))
                }
            },
            onError = { message -> onResult(Result.failure(IllegalStateException(message))) },
        )
    }

    /** Zeigt den System-Biometrie-Dialog und liefert bei Erfolg das entschlüsselte Master-Passwort. */
    fun authenticate(activity: FragmentActivity, onResult: (Result<CharArray>) -> Unit) {
        val ciphertextBase64 = prefs.getString(KEY_CIPHERTEXT, null)
        val ivBase64 = prefs.getString(KEY_IV, null)
        if (ciphertextBase64 == null || ivBase64 == null) {
            onResult(Result.failure(IllegalStateException("Biometrisches Entsperren ist nicht eingerichtet.")))
            return
        }

        val cipher: Cipher
        try {
            val secretKey = loadSecretKey() ?: throw IllegalStateException("Kein Biometrie-Schlüssel vorhanden.")
            cipher = createCipher(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, Base64Codec.decode(ivBase64)))
        } catch (e: KeyPermanentlyInvalidatedException) {
            disable()
            onResult(Result.failure(IllegalStateException("Biometrie wurde geändert, bitte Master-Passwort erneut eingeben.")))
            return
        } catch (e: Exception) {
            onResult(Result.failure(e))
            return
        }

        showPrompt(
            activity = activity,
            cipher = cipher,
            title = "PassVault Next entsperren",
            onAuthenticated = { authenticatedCipher ->
                try {
                    val plaintext = authenticatedCipher.doFinal(Base64Codec.decode(ciphertextBase64))
                    val password = String(plaintext, Charsets.UTF_8).toCharArray()
                    SecureBytes.wipe(plaintext)
                    onResult(Result.success(password))
                } catch (e: Exception) {
                    onResult(Result.failure(e))
                }
            },
            onError = { message -> onResult(Result.failure(IllegalStateException(message))) },
        )
    }

    private fun showPrompt(
        activity: FragmentActivity,
        cipher: Cipher,
        title: String,
        onAuthenticated: (Cipher) -> Unit,
        onError: (String) -> Unit,
    ) {
        val executor = androidx.core.content.ContextCompat.getMainExecutor(activity)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                val authenticatedCipher = result.cryptoObject?.cipher
                if (authenticatedCipher == null) {
                    onError("Biometrische Bestätigung ohne gültigen Schlüssel.")
                } else {
                    onAuthenticated(authenticatedCipher)
                }
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                onError(errString.toString())
            }
        }

        val prompt = BiometricPrompt(activity, executor, callback)
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setNegativeButtonText("Abbrechen")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build()

        prompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(cipher))
    }

    private fun loadSecretKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        return keyStore.getKey(KEY_ALIAS, null) as? SecretKey
    }

    private fun getOrCreateSecretKey(): SecretKey {
        loadSecretKey()?.let { return it }

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun createCipher(mode: Int, key: SecretKey, params: GCMParameterSpec? = null): Cipher {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        if (params != null) {
            cipher.init(mode, key, params)
        } else {
            cipher.init(mode, key)
        }
        return cipher
    }

    companion object {
        private const val ANDROID_KEY_STORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "passvault_next_biometric_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_CIPHERTEXT = "ciphertext"
        private const val KEY_IV = "iv"
        private const val KEY_OFFER_DECLINED = "offer_declined"
    }
}

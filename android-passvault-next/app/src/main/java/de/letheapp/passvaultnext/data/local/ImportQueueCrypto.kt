package de.letheapp.passvaultnext.data.local

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Verschlüsselt die lokale CSV-Import-Warteschlange ([PendingImportItemEntity]) mit einem
 * AES-256-GCM-Schlüssel, der ausschließlich im Android Keystore liegt (nicht exportierbar) —
 * schützt die zwischengespeicherten Klartext-Passwörter in der Room-Datenbank, solange sie noch
 * nicht an den Server übertragen und dort mit dem eigentlichen Vault Key (Abschnitt 7 der
 * Krypto-Spezifikation) verschlüsselt wurden. Anders als
 * [de.letheapp.passvaultnext.data.BiometricUnlockManager] ist hier kein Nutzer-Scan nötig — der
 * Schlüssel muss ohne UI im Hintergrund ([de.letheapp.passvaultnext.importer.ImportSyncWorker])
 * verfügbar sein, schützt also nur gegen Auslesen der App-Daten von außen (Backup, Root-Zugriff),
 * nicht gegen Code, der im selben Prozess läuft.
 */
object ImportQueueCrypto {
    private const val ANDROID_KEY_STORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "passvault_next_import_queue"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    data class Encrypted(val ciphertext: ByteArray, val nonce: ByteArray)

    fun encrypt(plaintext: ByteArray): Encrypted {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val ciphertext = cipher.doFinal(plaintext)
        return Encrypted(ciphertext, cipher.iv)
    }

    fun decrypt(ciphertext: ByteArray, nonce: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, loadSecretKey(), GCMParameterSpec(128, nonce))
        return cipher.doFinal(ciphertext)
    }

    private fun loadSecretKey(): SecretKey =
        (KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }.getKey(KEY_ALIAS, null) as? SecretKey)
            ?: throw IllegalStateException("Kein Schlüssel für die lokale Import-Warteschlange vorhanden.")

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }
}

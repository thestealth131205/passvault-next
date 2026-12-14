package de.letheapp.passvaultnext.crypto

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM-Verschlüsselung über `javax.crypto.Cipher` sowie Envelope-Kodierung/Dekodierung
 * nach docs/crypto-spec.md Abschnitt 7:
 *
 *   Byte 0        : Envelope-Version (0x01)
 *   Byte 1..12    : Nonce (12 Byte)
 *   Byte 13..N-16 : Ciphertext
 *   Byte N-16..N  : GCM-Tag (16 Byte)
 *
 * `Cipher.doFinal()` hängt den Tag bei GCM bereits an den Ciphertext an — das entspricht exakt
 * der vorgeschriebenen Tag-Position, keine Umsortierung nötig. Entspricht
 * nextcloud-passvault-next/src/crypto/aesgcm.ts.
 */
object AesGcm {
    class EnvelopeException(message: String) : Exception(message)

    private val secureRandom = SecureRandom()

    /** Verschlüsselt `plaintext` mit `key` (32 Byte) unter Bindung von `aad`, frische Nonce je Aufruf. */
    fun encryptToEnvelope(key: ByteArray, plaintext: ByteArray, aad: ByteArray): ByteArray {
        val nonce = ByteArray(Constants.NONCE_LENGTH).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val spec = GCMParameterSpec(Constants.TAG_LENGTH * 8, nonce)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), spec)
        cipher.updateAAD(aad)
        val ciphertextAndTag = cipher.doFinal(plaintext)

        val envelope = ByteArray(1 + nonce.size + ciphertextAndTag.size)
        envelope[0] = Constants.ENVELOPE_VERSION
        System.arraycopy(nonce, 0, envelope, 1, nonce.size)
        System.arraycopy(ciphertextAndTag, 0, envelope, 1 + nonce.size, ciphertextAndTag.size)
        return envelope
    }

    /**
     * Entschlüsselt einen Envelope (Rohbytes, bereits Base64-dekodiert) mit `key` unter Bindung
     * von `aad`. Wirft [EnvelopeException] bei falschem Schlüssel, falscher AAD (z. B. Blob aus
     * fremdem Tresor/Konto) oder manipuliertem Ciphertext.
     */
    fun decryptEnvelope(key: ByteArray, envelope: ByteArray, aad: ByteArray): ByteArray {
        if (envelope.size < Constants.ENVELOPE_OVERHEAD) {
            throw EnvelopeException("Envelope ist kürzer als die Mindestlänge (Version+Nonce+Tag)")
        }
        if (envelope[0] != Constants.ENVELOPE_VERSION) {
            throw EnvelopeException("Nicht unterstützte Envelope-Version: ${envelope[0]}")
        }

        val nonce = envelope.copyOfRange(1, 1 + Constants.NONCE_LENGTH)
        val ciphertextAndTag = envelope.copyOfRange(1 + Constants.NONCE_LENGTH, envelope.size)

        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val spec = GCMParameterSpec(Constants.TAG_LENGTH * 8, nonce)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), spec)
            cipher.updateAAD(aad)
            cipher.doFinal(ciphertextAndTag)
        } catch (e: Exception) {
            throw EnvelopeException("Entschlüsselung fehlgeschlagen — falscher Schlüssel, falsche AAD oder manipulierter Blob")
        }
    }
}

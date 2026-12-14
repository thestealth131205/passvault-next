package de.letheapp.passvaultnext.crypto

import org.bouncycastle.crypto.InvalidCipherTextException
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter
import java.security.SecureRandom

/**
 * XChaCha20-Poly1305 (192-Bit-Nonce) nach docs/crypto-spec.md Abschnitt 12.2.2/12.3 für den
 * Passkey-Zweig. BouncyCastle `bcprov-jdk18on` (bereits Projektabhängigkeit, siehe [AesGcm])
 * enthält in der hier verwendeten Version **kein** eigenständiges `XChaCha20Engine`/HChaCha20 —
 * nur das IETF-RFC-7539-`ChaCha20Poly1305` mit 96-Bit-Nonce
 * ([org.bouncycastle.crypto.modes.ChaCha20Poly1305]). Diese Klasse implementiert daher die
 * XChaCha20-Erweiterung (draft-irtf-cfrg-xchacha, identisch zu libsodiums
 * `crypto_aead_xchacha20poly1305_ietf_*`) manuell on top davon:
 *
 *   1. HChaCha20(key, nonce[0..16)) liefert einen 32-Byte-Subkey (Abschnitt 2.2 des Drafts).
 *   2. Das IETF-ChaCha20-Poly1305 wird mit diesem Subkey und einem aus `0x00000000 || nonce[16..24)`
 *      zusammengesetzten 96-Bit-Nonce betrieben.
 *
 * Damit bleibt die 192-Bit-Nonce-Garantie (kollisionsfrei bei zufälliger Erzeugung, kein
 * Zähler-Disziplin nötig) vollständig erhalten, ohne dass eine andere/inkompatible Bibliothek
 * eingebunden werden müsste.
 */
object XChaCha20Poly1305 {
    const val KEY_LENGTH = 32
    const val NONCE_LENGTH = 24
    const val TAG_LENGTH = 16

    private const val HCHACHA_NONCE_LENGTH = 16
    private const val IETF_NONCE_LENGTH = 12
    private const val MAC_SIZE_BITS = TAG_LENGTH * 8

    private val secureRandom = SecureRandom()

    class AeadException(message: String, cause: Throwable? = null) : Exception(message, cause)

    data class Ciphertext(val nonce: ByteArray, val ciphertextAndTag: ByteArray)

    /** Verschlüsselt `plaintext` mit `key` (32 Byte) unter `aad`; erzeugt eine frische 24-Byte-Nonce. */
    fun encrypt(key: ByteArray, plaintext: ByteArray, aad: ByteArray = ByteArray(0)): Ciphertext {
        require(key.size == KEY_LENGTH) { "XChaCha20-Poly1305-Schlüssel muss $KEY_LENGTH Byte lang sein." }
        val nonce = ByteArray(NONCE_LENGTH).also { secureRandom.nextBytes(it) }
        val ciphertextAndTag = process(forEncryption = true, key = key, nonce = nonce, input = plaintext, aad = aad)
        return Ciphertext(nonce, ciphertextAndTag)
    }

    /** Entschlüsselt `ciphertextAndTag` (Ciphertext + 16-Byte-Tag) mit `key`, `nonce` (24 Byte) und `aad`. */
    fun decrypt(key: ByteArray, nonce: ByteArray, ciphertextAndTag: ByteArray, aad: ByteArray = ByteArray(0)): ByteArray {
        require(key.size == KEY_LENGTH) { "XChaCha20-Poly1305-Schlüssel muss $KEY_LENGTH Byte lang sein." }
        require(nonce.size == NONCE_LENGTH) { "XChaCha20-Poly1305-Nonce muss $NONCE_LENGTH Byte lang sein." }
        return process(forEncryption = false, key = key, nonce = nonce, input = ciphertextAndTag, aad = aad)
    }

    private fun process(forEncryption: Boolean, key: ByteArray, nonce: ByteArray, input: ByteArray, aad: ByteArray): ByteArray {
        val subKey = hChaCha20(key, nonce.copyOfRange(0, HCHACHA_NONCE_LENGTH))
        try {
            // Restliche 8 Nonce-Bytes (nonce[16..24)) bilden, mit 4 führenden Null-Bytes aufgefüllt,
            // das 96-Bit-IETF-Nonce für das darunterliegende ChaCha20-Poly1305 (RFC 7539 §2.3).
            val ietfNonce = ByteArray(IETF_NONCE_LENGTH)
            System.arraycopy(nonce, HCHACHA_NONCE_LENGTH, ietfNonce, IETF_NONCE_LENGTH - (NONCE_LENGTH - HCHACHA_NONCE_LENGTH), NONCE_LENGTH - HCHACHA_NONCE_LENGTH)

            val cipher = ChaCha20Poly1305()
            cipher.init(forEncryption, AEADParameters(KeyParameter(subKey), MAC_SIZE_BITS, ietfNonce))
            if (aad.isNotEmpty()) {
                cipher.processAADBytes(aad, 0, aad.size)
            }

            val output = ByteArray(cipher.getOutputSize(input.size))
            var length = cipher.processBytes(input, 0, input.size, output, 0)
            length += cipher.doFinal(output, length)
            return if (length == output.size) output else output.copyOf(length)
        } catch (e: InvalidCipherTextException) {
            throw AeadException("Entschlüsselung fehlgeschlagen — falscher Schlüssel, falsche AAD oder manipulierter Blob", e)
        } finally {
            SecureBytes.wipe(subKey)
        }
    }

    /**
     * HChaCha20(key, nonce16) nach draft-irtf-cfrg-xchacha §2.2: dieselbe 20-Runden-ChaCha-Mischung
     * wie bei ChaCha20 selbst, aber ohne Feedforward (kein Addieren des Ausgangszustands) und ohne
     * Zähler/Keystream-Block — Ausgabe sind Wort 0..3 und 12..15 des reinen Permutationszustands.
     */
    private fun hChaCha20(key: ByteArray, nonce16: ByteArray): ByteArray {
        require(key.size == KEY_LENGTH)
        require(nonce16.size == HCHACHA_NONCE_LENGTH)

        val state = IntArray(16)
        state[0] = 0x61707865
        state[1] = 0x3320646e
        state[2] = 0x79622d32
        state[3] = 0x6b206574
        for (i in 0 until 8) {
            state[4 + i] = leBytesToInt(key, i * 4)
        }
        for (i in 0 until 4) {
            state[12 + i] = leBytesToInt(nonce16, i * 4)
        }

        repeat(10) {
            quarterRound(state, 0, 4, 8, 12)
            quarterRound(state, 1, 5, 9, 13)
            quarterRound(state, 2, 6, 10, 14)
            quarterRound(state, 3, 7, 11, 15)
            quarterRound(state, 0, 5, 10, 15)
            quarterRound(state, 1, 6, 11, 12)
            quarterRound(state, 2, 7, 8, 13)
            quarterRound(state, 3, 4, 9, 14)
        }

        val output = ByteArray(32)
        for (i in 0 until 4) intToLeBytes(state[i], output, i * 4)
        for (i in 0 until 4) intToLeBytes(state[12 + i], output, 16 + i * 4)
        return output
    }

    private fun quarterRound(s: IntArray, a: Int, b: Int, c: Int, d: Int) {
        s[a] += s[b]; s[d] = Integer.rotateLeft(s[d] xor s[a], 16)
        s[c] += s[d]; s[b] = Integer.rotateLeft(s[b] xor s[c], 12)
        s[a] += s[b]; s[d] = Integer.rotateLeft(s[d] xor s[a], 8)
        s[c] += s[d]; s[b] = Integer.rotateLeft(s[b] xor s[c], 7)
    }

    private fun leBytesToInt(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private fun intToLeBytes(value: Int, out: ByteArray, offset: Int) {
        out[offset] = (value and 0xFF).toByte()
        out[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        out[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        out[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }
}

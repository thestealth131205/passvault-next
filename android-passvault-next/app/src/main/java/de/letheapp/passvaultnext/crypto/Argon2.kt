package de.letheapp.passvaultnext.crypto

import com.lambdapioneer.argon2kt.Argon2Kt
import com.lambdapioneer.argon2kt.Argon2Mode
import java.nio.CharBuffer
import java.util.Arrays

/**
 * Argon2id-Schlüsselableitung nach docs/crypto-spec.md Abschnitt 1/2/4: `argon2kt` ist die für
 * Android vorgeschriebene Referenzimplementierung (Argon2id-Modus). Entspricht
 * nextcloud-passvault-next/src/crypto/argon2.ts, das dieselbe Operation per `hash-wasm` ausführt.
 */
object Argon2 {
    private val argon2Kt = Argon2Kt()

    /**
     * Berechnet `MK = Argon2id(password, userSalt, m, t, p, L=32)` (Abschnitt 4, Schritt 2).
     * `password` wird von argon2kt intern als UTF-8 kodiert und nach der Ableitung nicht erneut
     * referenziert — der Aufrufer bleibt dafür verantwortlich, das rückgabewert-`ByteArray` nach
     * Gebrauch über [SecureBytes.wipe] zu löschen.
     */
    fun deriveMasterKey(password: CharArray, userSalt: ByteArray, m: Int, t: Int, p: Int): ByteArray {
        val passwordBytes = encodeUtf8(password)
        try {
            val result = argon2Kt.hash(
                mode = Argon2Mode.ARGON2_ID,
                password = passwordBytes,
                salt = userSalt,
                tCostInIterations = t,
                mCostInKibibyte = m,
                parallelism = p,
                hashLengthInBytes = Constants.KEY_LENGTH,
            )
            return result.rawHashAsByteArray()
        } finally {
            SecureBytes.wipe(passwordBytes)
        }
    }

    /** UTF-8-Kodierung aus einem `CharArray`, ohne den Umweg über ein unveränderliches `String`-Objekt. */
    private fun encodeUtf8(chars: CharArray): ByteArray {
        val byteBuffer = Charsets.UTF_8.encode(CharBuffer.wrap(chars))
        val bytes = ByteArray(byteBuffer.remaining())
        byteBuffer.get(bytes)
        // CharsetEncoder.encode() kann intern eine größere Pufferkapazität reservieren, als
        // tatsächlich genutzt wird; dieser Restbereich enthält ebenfalls Passwort-Bytes.
        if (byteBuffer.hasArray()) {
            Arrays.fill(byteBuffer.array(), 0.toByte())
        }
        return bytes
    }
}

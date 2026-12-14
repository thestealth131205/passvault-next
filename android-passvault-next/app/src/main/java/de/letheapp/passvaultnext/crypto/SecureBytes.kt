package de.letheapp.passvaultnext.crypto

import java.security.SecureRandom
import java.util.Arrays

/**
 * Speicherhygiene-Hilfsfunktionen nach docs/crypto-spec.md Abschnitt 11: Schlüsselmaterial wird
 * ausschließlich in `ByteArray` gehalten (nicht `String`, da JVM-Strings wegen Interning/
 * Immutabilität nicht zuverlässig überschreibbar sind) und nach Gebrauch mit `Arrays.fill(0)`
 * überschrieben, bevor die Referenz freigegeben wird.
 */
object SecureBytes {
    private val secureRandom = SecureRandom()

    fun randomBytes(length: Int): ByteArray {
        val bytes = ByteArray(length)
        secureRandom.nextBytes(bytes)
        return bytes
    }

    /** Überschreibt `bytes` in-place mit Nullen (Best-Effort gegen GC-Verzögerung, Abschnitt 11). */
    fun wipe(bytes: ByteArray?) {
        if (bytes != null) {
            Arrays.fill(bytes, 0.toByte())
        }
    }

    fun wipe(vararg arrays: ByteArray?) {
        for (array in arrays) {
            wipe(array)
        }
    }

    /** Überschreibt `chars` in-place mit Nullen — Pendant zu [wipe] für Passwort-`CharArray`s. */
    fun wipe(chars: CharArray?) {
        if (chars != null) {
            Arrays.fill(chars, '\u0000')
        }
    }
}

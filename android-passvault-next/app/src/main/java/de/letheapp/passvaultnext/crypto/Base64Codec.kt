package de.letheapp.passvaultnext.crypto

import android.util.Base64

/** Base64-Hilfsfunktionen für den Transport von Envelope-Rohbytes in JSON-APIs (Abschnitt 7). */
object Base64Codec {
    fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)

    fun decode(base64: String): ByteArray = Base64.decode(base64, Base64.NO_WRAP)

    /**
     * base64url nach RFC 4648 §5 ohne Padding — das in Abschnitt 12.3 für alle `*_b64`-Felder des
     * Passkey-Zweigs (Vault-Header, `wrapped_dek`, `encrypted_secret`) festgelegte Format, wie es
     * auch die Browser-Erweiterung schreibt.
     */
    fun encodeUrl(bytes: ByteArray): String =
        java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    /**
     * Liest sowohl base64url (mit/ohne Padding) als auch Standard-Base64. Bewusst über den strikten
     * `java.util.Base64`-Decoder: `android.util.Base64` überspringt unbekannte Zeichen wie `-`/`_`
     * stillschweigend und liefert dann zu kurze Rohbytes (z. B. eine 23- statt 24-Byte-Nonce), statt
     * einen Fehler zu werfen. Ältere, von Android in Standard-Base64 geschriebene Passkey-Blobs
     * bleiben damit lesbar.
     */
    fun decodeLenient(value: String): ByteArray {
        val normalized = value.trim().replace('-', '+').replace('_', '/').trimEnd('=')
        val padded = normalized + "=".repeat((4 - normalized.length % 4) % 4)
        return java.util.Base64.getDecoder().decode(padded)
    }
}

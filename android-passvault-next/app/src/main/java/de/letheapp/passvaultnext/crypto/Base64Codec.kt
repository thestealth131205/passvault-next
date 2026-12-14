package de.letheapp.passvaultnext.crypto

import android.util.Base64

/** Base64-Hilfsfunktionen für den Transport von Envelope-Rohbytes in JSON-APIs (Abschnitt 7). */
object Base64Codec {
    fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)

    fun decode(base64: String): ByteArray = Base64.decode(base64, Base64.NO_WRAP)
}

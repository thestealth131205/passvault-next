package de.letheapp.passvaultnext.crypto

import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.HKDFParameters

/**
 * HKDF-SHA256-Expand nach docs/crypto-spec.md Abschnitt 1/3 über BouncyCastle
 * `HKDFBytesGenerator` — auf Android bereits Teil der Plattform-Crypto-Provider. Es wird
 * ausschließlich die Expand-Stufe benutzt (kein Extract mit separatem Salt): `MK` dient direkt
 * als PRK, wie in Abschnitt 3 des Schemas dargestellt (`HKDF-Expand(MK, info, L)`).
 */
object Hkdf {
    fun expand(prk: ByteArray, info: String, length: Int): ByteArray {
        val generator = HKDFBytesGenerator(SHA256Digest())
        // HKDFParameters.skipExtractParameters() behandelt `prk` als bereits extrahierten Pseudo-
        // Random-Key statt ihn erneut durch die Extract-Stufe zu schicken.
        generator.init(HKDFParameters.skipExtractParameters(prk, info.toByteArray(Charsets.UTF_8)))
        val output = ByteArray(length)
        generator.generateBytes(output, 0, length)
        return output
    }
}

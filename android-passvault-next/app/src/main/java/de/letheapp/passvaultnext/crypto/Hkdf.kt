package de.letheapp.passvaultnext.crypto

import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.HKDFParameters

/**
 * HKDF-SHA256 nach docs/crypto-spec.md Abschnitt 1/3 über BouncyCastle `HKDFBytesGenerator` —
 * auf Android bereits Teil der Plattform-Crypto-Provider. Führt Extract **und** Expand aus
 * (leeres Salt), weil Vue-Frontend und Browser-Extension `crypto.subtle.deriveBits({name:"HKDF"})`
 * verwenden, was bei leerem Salt laut WebCrypto/RFC-5869-Semantik immer eine Extract-Stufe mit
 * einem Null-gefüllten Salt der Hash-Länge durchläuft (`PRK = HMAC-SHA256(zero_salt, MK)`) statt
 * `MK` direkt als PRK zu verwenden. Ein reines Expand-only (`HKDFParameters.skipExtractParameters`)
 * würde für dasselbe `MK` einen anderen AK/AWK liefern als die bereits produktiv registrierten
 * Accounts — deshalb muss Android dieses tatsächliche Verhalten spiegeln, nicht den (ungenauen)
 * Spec-Text "HKDF-Expand(MK, info, L)".
 */
object Hkdf {
    fun expand(prk: ByteArray, info: String, length: Int): ByteArray {
        val generator = HKDFBytesGenerator(SHA256Digest())
        generator.init(HKDFParameters(prk, ByteArray(0), info.toByteArray(Charsets.UTF_8)))
        val output = ByteArray(length)
        generator.generateBytes(output, 0, length)
        return output
    }
}

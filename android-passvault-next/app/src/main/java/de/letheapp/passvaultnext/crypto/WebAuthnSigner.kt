package de.letheapp.passvaultnext.crypto

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec

/**
 * WebAuthn-Schlüsselerzeugung, COSE-Encoding und Signaturerstellung nach docs/crypto-spec.md
 * Abschnitt 12.3.2/12.5: ES256 (COSE-Alg. -7, NIST P-256, `SHA256withECDSA`) ist der einzige in
 * der Spezifikation vorgesehene Algorithmus — EdDSA wird hier bewusst nicht mitgebaut, weder
 * Abschnitt 12 noch der Credential-Manager-Flow verlangen danach; eine Erweiterung um weitere
 * COSE-Algorithmen wäre rein additiv (neue `alg`-Fallunterscheidung), kein Umbau.
 */
object WebAuthnSigner {
    /** COSE-Algorithmus-Kennung für ES256 (RFC 9053 Tabelle 5), identisch zum `alg`-Feld in Abschnitt 12.3.2. */
    const val COSE_ALG_ES256 = -7

    private const val CURVE_NAME = "secp256r1"
    private const val COORDINATE_LENGTH = 32
    private const val AAGUID_LENGTH = 16

    /** WebAuthn-Flag-Bits nach §6.1 (nur die hier tatsächlich gesetzten). */
    private const val FLAG_USER_PRESENT = 0x01
    private const val FLAG_USER_VERIFIED = 0x04
    private const val FLAG_ATTESTED_CREDENTIAL_DATA = 0x40

    class CryptoOperationException(message: String, cause: Throwable? = null) : Exception(message, cause)

    /** Erzeugt ein frisches P-256-Schlüsselpaar für ein neues Credential (`CreateCredential`, Abschnitt 12.5.1). */
    fun generateKeyPair(): KeyPair {
        try {
            val generator = KeyPairGenerator.getInstance("EC")
            generator.initialize(ECGenParameterSpec(CURVE_NAME))
            return generator.generateKeyPair()
        } catch (e: Exception) {
            throw CryptoOperationException("P-256-Schlüsselerzeugung fehlgeschlagen", e)
        }
    }

    /** Rekonstruiert den privaten Schlüssel aus PKCS8-Rohbytes (`SecretPayload.private_key_pkcs8_b64`). */
    fun decodePrivateKey(pkcs8: ByteArray): PrivateKey = try {
        KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(pkcs8))
    } catch (e: Exception) {
        throw CryptoOperationException("Ungültiger privater Schlüssel (PKCS8)", e)
    }

    /** Rekonstruiert den öffentlichen Schlüssel aus SPKI-Rohbytes (`SecretPayload.public_key_spki_b64`). */
    fun decodePublicKey(spki: ByteArray): PublicKey = try {
        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(spki))
    } catch (e: Exception) {
        throw CryptoOperationException("Ungültiger öffentlicher Schlüssel (SPKI)", e)
    }

    /**
     * COSE_Key-Kodierung (CBOR) des öffentlichen Schlüssels nach RFC 9053 §7.1.1 für EC2/P-256:
     * `{1: 2 (kty=EC2), 3: -7 (alg=ES256), -1: 1 (crv=P-256), -2: x, -3: y}`. Handgerollter
     * Mini-CBOR-Encoder statt einer vollen CBOR-Bibliothek, da ausschließlich diese eine feste
     * 5-Elemente-Map benötigt wird (hier wie in [buildAttestedCredentialData]/[buildAttestationObject]).
     */
    fun coseEncodePublicKey(publicKey: ECPublicKey): ByteArray {
        val x = unsignedFixedLength(publicKey.w.affineX, COORDINATE_LENGTH)
        val y = unsignedFixedLength(publicKey.w.affineY, COORDINATE_LENGTH)

        val out = ByteArrayOutputStream()
        out.write(0xA5) // Map mit 5 Einträgen
        writeCborInt(out, 1); writeCborInt(out, 2) // kty: EC2
        writeCborInt(out, 3); writeCborInt(out, COSE_ALG_ES256) // alg: ES256
        writeCborInt(out, -1); writeCborInt(out, 1) // crv: P-256
        writeCborInt(out, -2); writeCborByteString(out, x) // x-Koordinate
        writeCborInt(out, -3); writeCborByteString(out, y) // y-Koordinate
        return out.toByteArray()
    }

    /** `rpIdHash` nach WebAuthn §6.1: SHA-256 des UTF-8-kodierten `rp_id`. */
    fun hashRpId(rpId: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(rpId.toByteArray(Charsets.UTF_8))

    /**
     * `authenticatorData` nach WebAuthn §6.1. `attestedCredentialData` wird nur bei der
     * Registrierung mitgegeben (Flag `AT` dann gesetzt); bei der Signatur (`GetCredential`) ist
     * er `null`.
     */
    fun buildAuthenticatorData(
        rpId: String,
        userPresent: Boolean,
        userVerified: Boolean,
        signCount: Long,
        attestedCredentialData: ByteArray? = null,
    ): ByteArray {
        val rpIdHash = hashRpId(rpId)
        var flags = 0
        if (userPresent) flags = flags or FLAG_USER_PRESENT
        if (userVerified) flags = flags or FLAG_USER_VERIFIED
        if (attestedCredentialData != null) flags = flags or FLAG_ATTESTED_CREDENTIAL_DATA

        val buffer = ByteBuffer.allocate(32 + 1 + 4 + (attestedCredentialData?.size ?: 0))
        buffer.put(rpIdHash)
        buffer.put(flags.toByte())
        // `sign_count` ist laut WebAuthn ein 32-Bit-Zähler; bei Überlauf wird auf Int.MAX_VALUE
        // geklemmt statt zu wrappen, damit kein scheinbarer Rücksprung als Klon-Warnung auffällt.
        buffer.putInt(signCount.coerceIn(0, Int.MAX_VALUE.toLong()).toInt())
        if (attestedCredentialData != null) {
            buffer.put(attestedCredentialData)
        }
        return buffer.array()
    }

    /** `attestedCredentialData` nach WebAuthn §6.5.1: AAGUID(16, hier Null-GUID) || L(2) || credentialId || COSE-Key. */
    fun buildAttestedCredentialData(credentialId: ByteArray, cosePublicKey: ByteArray): ByteArray {
        val buffer = ByteBuffer.allocate(AAGUID_LENGTH + 2 + credentialId.size + cosePublicKey.size)
        buffer.put(ByteArray(AAGUID_LENGTH)) // Null-AAGUID: Software-Authenticator ohne Geräte-Attestierung.
        buffer.putShort(credentialId.size.toShort())
        buffer.put(credentialId)
        buffer.put(cosePublicKey)
        return buffer.array()
    }

    /**
     * `attestationObject` nach WebAuthn §6.5.4 im `"none"`-Format (keine Attestierungs-Signatur,
     * nur Selbstauskunft des Schlüsselmaterials) — konsistent mit der Null-AAGUID oben: Dieser
     * Provider ist ein reiner Software-Authenticator, eine echte Geräte-Attestierung wäre hier
     * ohnehin nicht vertrauenswürdig vortäuschbar. CBOR-Map mit 3 Text-Keys, wieder handgerollt.
     */
    fun buildAttestationObject(authenticatorData: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0xA3) // Map mit 3 Einträgen
        writeCborTextString(out, "fmt"); writeCborTextString(out, "none")
        writeCborTextString(out, "attStmt"); out.write(0xA0) // leere Map
        writeCborTextString(out, "authData"); writeCborByteString(out, authenticatorData)
        return out.toByteArray()
    }

    /**
     * Erstellt die ES256-Signatur über `authenticatorData || clientDataHash` (WebAuthn §6.1/§7.2).
     * Java liefert für `SHA256withECDSA` bereits DER-kodierte ECDSA-Signaturen — exakt das von
     * WebAuthn verlangte Encoding, keine Umkodierung nötig.
     */
    fun sign(privateKey: PrivateKey, authenticatorData: ByteArray, clientDataHash: ByteArray): ByteArray {
        try {
            val signature = Signature.getInstance("SHA256withECDSA")
            signature.initSign(privateKey)
            signature.update(authenticatorData)
            signature.update(clientDataHash)
            return signature.sign()
        } catch (e: Exception) {
            throw CryptoOperationException("ES256-Signatur fehlgeschlagen", e)
        }
    }

    /**
     * Prüft eine eben erzeugte Signatur gegen den gespeicherten öffentlichen Schlüssel — genau so,
     * wie die Webseite sie prüfen wird. Fängt ein nicht zusammenpassendes Schlüsselpaar ab, bevor
     * eine Antwort den Browser erreicht, die die Webseite nur mit „Anmeldung fehlgeschlagen" quittiert.
     */
    fun verify(publicKey: PublicKey, authenticatorData: ByteArray, clientDataHash: ByteArray, signature: ByteArray): Boolean = try {
        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(publicKey)
        verifier.update(authenticatorData)
        verifier.update(clientDataHash)
        verifier.verify(signature)
    } catch (e: Exception) {
        false
    }

    /** `sign_count` muss bei jeder Signatur strikt monoton steigen (Abschnitt 12.4.2). */
    fun incrementSignCount(current: Long): Long = (current + 1).coerceAtLeast(0)

    private fun unsignedFixedLength(value: BigInteger, length: Int): ByteArray {
        val raw = value.toByteArray()
        val trimmed = if (raw.size > length && raw[0] == 0.toByte()) raw.copyOfRange(raw.size - length, raw.size) else raw
        if (trimmed.size == length) return trimmed
        val result = ByteArray(length)
        System.arraycopy(trimmed, 0, result, length - trimmed.size, trimmed.size)
        return result
    }

    private fun writeCborInt(out: ByteArrayOutputStream, value: Int) {
        if (value >= 0) writeCborUInt(out, 0x00, value) else writeCborUInt(out, 0x20, -1 - value)
    }

    private fun writeCborUInt(out: ByteArrayOutputStream, majorType: Int, value: Int) {
        when {
            value < 24 -> out.write(majorType or value)
            value <= 0xFF -> {
                out.write(majorType or 24)
                out.write(value)
            }
            value <= 0xFFFF -> {
                out.write(majorType or 25)
                out.write((value ushr 8) and 0xFF)
                out.write(value and 0xFF)
            }
            else -> {
                out.write(majorType or 26)
                out.write((value ushr 24) and 0xFF)
                out.write((value ushr 16) and 0xFF)
                out.write((value ushr 8) and 0xFF)
                out.write(value and 0xFF)
            }
        }
    }

    private fun writeCborByteString(out: ByteArrayOutputStream, bytes: ByteArray) {
        writeCborUInt(out, 0x40, bytes.size)
        out.write(bytes)
    }

    private fun writeCborTextString(out: ByteArrayOutputStream, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        writeCborUInt(out, 0x60, bytes.size)
        out.write(bytes)
    }
}

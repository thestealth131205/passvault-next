package de.letheapp.passvaultnext.crypto

import java.net.URLDecoder
import java.nio.ByteBuffer
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** HMAC-Variante eines TOTP-Schlüssels (Key-URI-Parameter `algorithm`, docs/crypto-spec.md Abschnitt 19). */
enum class TotpAlgorithm(val macName: String, val uriName: String) {
    SHA1("HmacSHA1", "SHA1"),
    SHA256("HmacSHA256", "SHA256"),
    SHA512("HmacSHA512", "SHA512"),
    ;

    companion object {
        fun fromUriName(value: String): TotpAlgorithm? = entries.firstOrNull { it.uriName.equals(value, ignoreCase = true) }
    }
}

/** Eingabe im Feld `totpSecret` ist weder ein gültiger Base32-Schlüssel noch ein `otpauth://totp/`-Link. */
class TotpFormatException(message: String) : IllegalArgumentException(message)

/**
 * Geparster TOTP-Schlüssel. [secret] ist das rohe Schlüsselmaterial — Aufrufer, die es nur
 * kurzzeitig brauchen, überschreiben es danach mit [SecureBytes.wipe] (Abschnitt 11).
 */
class TotpParameters(
    val secret: ByteArray,
    val algorithm: TotpAlgorithm,
    val digits: Int,
    val periodSeconds: Int,
    /** Anbieter aus dem Link (`issuer=` bzw. Label-Präfix), `null` bei reinem Base32-Schlüssel. */
    val issuer: String?,
    /** Kontoname aus dem Link-Label, `null` bei reinem Base32-Schlüssel. */
    val accountName: String?,
)

/** Ein erzeugter Code samt Restlaufzeit im aktuellen Zeitfenster. */
data class TotpCode(val code: String, val secondsRemaining: Int, val periodSeconds: Int) {
    /** `123 456` bzw. `1234 5678` — leichter abzulesen und abzutippen. */
    val grouped: String
        get() = if (code.length >= 6) "${code.substring(0, code.length / 2)} ${code.substring(code.length / 2)}" else code
}

/**
 * TOTP-Codes nach RFC 6238 (zeitbasiert, HMAC-SHA1/-SHA256/-SHA512, dynamische Kürzung nach
 * RFC 4226 Abschnitt 5.3) — docs/crypto-spec.md Abschnitt 19.
 *
 * Der Schlüssel liegt ausschließlich im verschlüsselten Eintrags-Klartext (Feld `totpSecret`,
 * Abschnitt 7); erzeugt wird rein lokal, ohne Server-Kontakt. Unterstützte Eingaben:
 * - Base32-Schlüssel, wie Webseiten ihn unter „Schlüssel manuell eingeben" anzeigen
 *   (Groß-/Kleinschreibung, Leerzeichen, Bindestriche und `=`-Auffüllung egal),
 * - `otpauth://totp/…`-Links (Inhalt des QR-Codes) inkl. `algorithm`, `digits`, `period`, `issuer`.
 */
object Totp {
    const val DEFAULT_DIGITS = 6
    const val DEFAULT_PERIOD_SECONDS = 30
    private const val OTPAUTH_PREFIX = "otpauth://"
    private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    /** `true`, wenn [input] ein Schlüssel-Link (`otpauth://…`) und kein reiner Base32-Schlüssel ist. */
    fun isUri(input: String): Boolean = input.trim().startsWith(OTPAUTH_PREFIX, ignoreCase = true)

    /** Wirft [TotpFormatException] mit einer für Nutzer verständlichen Meldung. */
    fun parse(input: String): TotpParameters {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) throw TotpFormatException("Kein TOTP-Schlüssel angegeben.")
        return if (isUri(trimmed)) parseUri(trimmed) else TotpParameters(
            secret = decodeBase32(trimmed),
            algorithm = TotpAlgorithm.SHA1,
            digits = DEFAULT_DIGITS,
            periodSeconds = DEFAULT_PERIOD_SECONDS,
            issuer = null,
            accountName = null,
        )
    }

    /**
     * Speicherform für `totpSecret`: Links bleiben (getrimmt) vollständig erhalten, damit
     * abweichende Parameter (`digits`, `period`, `algorithm`) nicht verloren gehen; reine Schlüssel
     * werden auf Großbuchstaben ohne Leerzeichen/Bindestriche/Auffüllung gebracht. Leere Eingabe
     * bleibt leer. Wirft [TotpFormatException] bei ungültiger Eingabe.
     */
    fun normalize(input: String): String {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return ""
        val parameters = parse(trimmed)
        SecureBytes.wipe(parameters.secret)
        return if (isUri(trimmed)) trimmed else cleanBase32(trimmed)
    }

    /** Code für den Zeitpunkt [nowMillis] (Unix-Zeit in Millisekunden). */
    fun generate(parameters: TotpParameters, nowMillis: Long = System.currentTimeMillis()): TotpCode {
        val nowSeconds = Math.floorDiv(nowMillis, 1000L)
        val counter = Math.floorDiv(nowSeconds, parameters.periodSeconds.toLong())
        val mac = Mac.getInstance(parameters.algorithm.macName)
        val keySpec = SecretKeySpec(parameters.secret, parameters.algorithm.macName)
        mac.init(keySpec)
        val hash = mac.doFinal(ByteBuffer.allocate(8).putLong(counter).array())
        val offset = hash[hash.size - 1].toInt() and 0x0f
        val binary = ((hash[offset].toInt() and 0x7f) shl 24) or
            ((hash[offset + 1].toInt() and 0xff) shl 16) or
            ((hash[offset + 2].toInt() and 0xff) shl 8) or
            (hash[offset + 3].toInt() and 0xff)
        SecureBytes.wipe(hash)
        var modulus = 1L
        repeat(parameters.digits) { modulus *= 10L }
        val code = (binary.toLong() % modulus).toString().padStart(parameters.digits, '0')
        val secondsRemaining = (parameters.periodSeconds - Math.floorMod(nowSeconds, parameters.periodSeconds.toLong())).toInt()
        return TotpCode(code = code, secondsRemaining = secondsRemaining, periodSeconds = parameters.periodSeconds)
    }

    /**
     * Bequemer Einstieg für Oberflächen und Autofill: Code für den gespeicherten `totpSecret`
     * oder `null`, wenn das Feld leer bzw. ungültig ist. Das rohe Schlüsselmaterial wird nach der
     * Berechnung überschrieben.
     */
    fun currentCodeOrNull(totpSecret: String, nowMillis: Long = System.currentTimeMillis()): TotpCode? {
        if (totpSecret.isBlank()) return null
        val parameters = try {
            parse(totpSecret)
        } catch (e: TotpFormatException) {
            return null
        }
        return try {
            generate(parameters, nowMillis)
        } finally {
            SecureBytes.wipe(parameters.secret)
        }
    }

    /** Key-URI-Format (`otpauth://totp/Anbieter:konto?secret=…&issuer=…`), wie es QR-Codes enthalten. */
    private fun parseUri(uri: String): TotpParameters {
        val afterScheme = uri.substring(OTPAUTH_PREFIX.length)
        val type = afterScheme.substringBefore('/').lowercase()
        when (type) {
            "totp" -> Unit
            "hotp" -> throw TotpFormatException("Zählerbasierte Codes (HOTP) werden nicht unterstützt, nur zeitbasierte (TOTP).")
            else -> throw TotpFormatException("Unbekannter Schlüssel-Link „otpauth://$type“.")
        }
        val pathAndQuery = afterScheme.substringAfter('/', "")
        val rawLabel = pathAndQuery.substringBefore('?')
        val query = pathAndQuery.substringAfter('?', "")
        val parameters = query.split('&')
            .filter { it.isNotEmpty() }
            .associate { pair ->
                val key = decodeComponent(pair.substringBefore('=')).lowercase()
                val value = decodeComponent(pair.substringAfter('=', ""))
                key to value
            }

        val secretText = parameters["secret"]?.takeIf { it.isNotBlank() }
            ?: throw TotpFormatException("Der Schlüssel-Link enthält keinen Schlüssel (secret).")
        val algorithm = parameters["algorithm"]?.takeIf { it.isNotBlank() }?.let {
            TotpAlgorithm.fromUriName(it) ?: throw TotpFormatException("Algorithmus „$it“ wird nicht unterstützt (nur SHA1, SHA256, SHA512).")
        } ?: TotpAlgorithm.SHA1
        val digits = parameters["digits"]?.takeIf { it.isNotBlank() }?.let {
            it.toIntOrNull()?.takeIf { value -> value in 6..8 }
                ?: throw TotpFormatException("Ungültige Stellenzahl „$it“ (erlaubt: 6 bis 8).")
        } ?: DEFAULT_DIGITS
        val period = parameters["period"]?.takeIf { it.isNotBlank() }?.let {
            it.toIntOrNull()?.takeIf { value -> value in 5..300 }
                ?: throw TotpFormatException("Ungültige Gültigkeitsdauer „$it“ (erlaubt: 5 bis 300 Sekunden).")
        } ?: DEFAULT_PERIOD_SECONDS

        val label = decodeComponent(rawLabel).trim()
        val labelIssuer = if (label.contains(':')) label.substringBefore(':').trim().ifEmpty { null } else null
        val accountName = (if (label.contains(':')) label.substringAfter(':') else label).trim().ifEmpty { null }
        val issuer = parameters["issuer"]?.trim()?.ifEmpty { null } ?: labelIssuer

        return TotpParameters(
            secret = decodeBase32(secretText),
            algorithm = algorithm,
            digits = digits,
            periodSeconds = period,
            issuer = issuer,
            accountName = accountName,
        )
    }

    /** Prozent-Dekodierung; `+` bleibt ein Pluszeichen (in Key-URIs kein Leerzeichen-Ersatz). */
    private fun decodeComponent(value: String): String = try {
        URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
    } catch (e: IllegalArgumentException) {
        value
    }

    private fun cleanBase32(input: String): String =
        input.filterNot { it.isWhitespace() || it == '-' || it == '=' }.uppercase()

    /** Base32 nach RFC 4648 (Alphabet `A–Z2–7`), ohne Auffüllung. */
    private fun decodeBase32(input: String): ByteArray {
        val cleaned = cleanBase32(input)
        if (cleaned.isEmpty()) throw TotpFormatException("Kein TOTP-Schlüssel angegeben.")
        val invalid = cleaned.firstOrNull { BASE32_ALPHABET.indexOf(it) < 0 }
        if (invalid != null) {
            throw TotpFormatException("Ungültiges Zeichen „$invalid“ im Schlüssel — erlaubt sind A–Z und 2–7.")
        }
        val output = ByteArray(cleaned.length * 5 / 8)
        if (output.isEmpty()) throw TotpFormatException("Der Schlüssel ist zu kurz.")
        var buffer = 0
        var bitsInBuffer = 0
        var index = 0
        for (char in cleaned) {
            buffer = (buffer shl 5) or BASE32_ALPHABET.indexOf(char)
            bitsInBuffer += 5
            if (bitsInBuffer >= 8) {
                bitsInBuffer -= 8
                if (index < output.size) {
                    output[index++] = (buffer shr bitsInBuffer).toByte()
                }
                buffer = buffer and ((1 shl bitsInBuffer) - 1)
            }
        }
        return output
    }
}

import { ENVELOPE_OVERHEAD, ENVELOPE_VERSION, NONCE_LENGTH, TAG_LENGTH } from './constants'
import { concatBytes } from './encoding'
import { randomBytes } from './random'

/**
 * AES-256-GCM-Verschlüsselung über WebCrypto `SubtleCrypto.encrypt/decrypt` sowie Envelope-
 * Kodierung/Dekodierung nach docs/crypto-spec.md Abschnitt 7:
 *
 *   Byte 0        : Envelope-Version (0x01)
 *   Byte 1..12    : Nonce (12 Byte)
 *   Byte 13..N-16 : Ciphertext
 *   Byte N-16..N  : GCM-Tag (16 Byte)
 *
 * WebCrypto liefert Ciphertext und Tag bereits als einen zusammenhängenden Puffer (Tag an den
 * Ciphertext angehängt) — das entspricht bereits exakt der in der Spezifikation vorgeschriebenen
 * Tag-Position, es ist also keine Umsortierung nötig, nur das Voranstellen von Version und Nonce.
 */

export class EnvelopeError extends Error {}

/**
 * Importiert Schlüsselbytes als nicht-extrahierbaren `CryptoKey` (Abschnitt 11: wo möglich keine
 * auslesbaren Rohschlüssel im JS-Kontext halten, sobald sie einmal als `CryptoKey` vorliegen).
 */
async function importAesKey(keyBytes: Uint8Array): Promise<CryptoKey> {
    return crypto.subtle.importKey('raw', keyBytes as BufferSource, { name: 'AES-GCM' }, false, ['encrypt', 'decrypt'])
}

/**
 * Verschlüsselt `plaintext` mit `key` (32 Byte) unter Bindung von `aad` und gibt den fertigen,
 * noch nicht Base64-kodierten Envelope zurück. Erzeugt bei jedem Aufruf eine frische Nonce
 * (Abschnitt 8) — niemals eine Nonce wiederverwenden.
 */
export async function encryptToEnvelope(
    key: Uint8Array,
    plaintext: Uint8Array,
    aad: string,
): Promise<Uint8Array> {
    const nonce = randomBytes(NONCE_LENGTH)
    const cryptoKey = await importAesKey(key)
    const aadBytes = new TextEncoder().encode(aad)

    const ciphertextAndTag = new Uint8Array(
        await crypto.subtle.encrypt(
            { name: 'AES-GCM', iv: nonce as BufferSource, additionalData: aadBytes, tagLength: TAG_LENGTH * 8 },
            cryptoKey,
            plaintext as BufferSource,
        ),
    )

    return concatBytes(new Uint8Array([ENVELOPE_VERSION]), nonce, ciphertextAndTag)
}

/**
 * Entschlüsselt einen Envelope (Rohbytes, bereits Base64-dekodiert) mit `key` unter Bindung von
 * `aad`. Schlägt die GCM-Authentifizierung fehl (falsches `key`, falsche `aad` — z. B. Blob aus
 * fremdem Tresor/Konto — oder manipulierter Ciphertext), wirft WebCrypto eine `OperationError`,
 * die hier als `EnvelopeError` weitergereicht wird.
 */
export async function decryptEnvelope(
    key: Uint8Array,
    envelope: Uint8Array,
    aad: string,
): Promise<Uint8Array> {
    if (envelope.length < ENVELOPE_OVERHEAD) {
        throw new EnvelopeError('Envelope ist kürzer als die Mindestlänge (Version+Nonce+Tag)')
    }
    if (envelope[0] !== ENVELOPE_VERSION) {
        throw new EnvelopeError(`Nicht unterstützte Envelope-Version: ${envelope[0]}`)
    }

    const nonce = envelope.slice(1, 1 + NONCE_LENGTH)
    const ciphertextAndTag = envelope.slice(1 + NONCE_LENGTH)
    const cryptoKey = await importAesKey(key)
    const aadBytes = new TextEncoder().encode(aad)

    try {
        const plaintext = await crypto.subtle.decrypt(
            { name: 'AES-GCM', iv: nonce, additionalData: aadBytes, tagLength: TAG_LENGTH * 8 },
            cryptoKey,
            ciphertextAndTag,
        )
        return new Uint8Array(plaintext)
    } catch {
        throw new EnvelopeError('Entschlüsselung fehlgeschlagen — falscher Schlüssel, falsche AAD oder manipulierter Blob')
    }
}

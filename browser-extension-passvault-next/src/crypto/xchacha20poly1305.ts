import { xchacha20poly1305 } from '@noble/ciphers/chacha.js'
import { concatBytes } from './encoding'
import { randomBytes } from './random'

/**
 * XChaCha20-Poly1305-AEAD nach docs/crypto-spec.md Abschnitt 12.2.2/12.3: WebCrypto
 * `SubtleCrypto` unterstützt XChaCha20-Poly1305 nicht nativ (nur AES-GCM, siehe `aesgcm.ts`),
 * daher wird hier `@noble/ciphers` verwendet — eine kleine, auditierte, reine TS/JS-
 * Implementierung ohne WASM-Abhängigkeit. Envelope-Format (eigenständig für Passkey-Blobs,
 * separat vom AES-GCM-Envelope aus Abschnitt 7):
 *
 *   Byte 0..23  : Nonce (24 Byte, 192 Bit)
 *   Byte 24..N  : Ciphertext || Poly1305-Tag (16 Byte, von `@noble/ciphers` bereits angehängt)
 *
 * Es gibt bewusst kein separates Versions-Byte wie beim AES-GCM-Envelope: Passkey-Blobs tragen
 * ihre Versionierung bereits auf JSON-Ebene (`version`/`spec_version`, siehe `passkeyVaultCodec.ts`).
 */

export const XCHACHA20POLY1305_NONCE_LENGTH = 24

export class XChaChaEnvelopeError extends Error {}

/** Verschlüsselt `plaintext` mit `key` (32 Byte) unter Bindung von `aad` (kann leer sein). */
export function xchachaEncrypt(key: Uint8Array, plaintext: Uint8Array, aad?: Uint8Array): { nonce: Uint8Array; ciphertext: Uint8Array } {
    const nonce = randomBytes(XCHACHA20POLY1305_NONCE_LENGTH)
    const cipher = xchacha20poly1305(key, nonce, aad)
    const ciphertext = cipher.encrypt(plaintext)
    return { nonce, ciphertext }
}

/** Entschlüsselt einen über {@link xchachaEncrypt} erzeugten Ciphertext-Block mit `key`/`aad`. */
export function xchachaDecrypt(key: Uint8Array, nonce: Uint8Array, ciphertext: Uint8Array, aad?: Uint8Array): Uint8Array {
    if (nonce.length !== XCHACHA20POLY1305_NONCE_LENGTH) {
        throw new XChaChaEnvelopeError(`Ungültige Nonce-Länge: ${nonce.length} (erwartet ${XCHACHA20POLY1305_NONCE_LENGTH})`)
    }
    try {
        const cipher = xchacha20poly1305(key, nonce, aad)
        return cipher.decrypt(ciphertext)
    } catch {
        throw new XChaChaEnvelopeError('Entschlüsselung fehlgeschlagen — falscher Schlüssel, falsche AAD oder manipulierter Blob')
    }
}

/** Praktischer Helfer: Nonce und Ciphertext zu einem einzigen Puffer verketten (für Speicherung außerhalb von JSON). */
export function concatNonceAndCiphertext(nonce: Uint8Array, ciphertext: Uint8Array): Uint8Array {
    return concatBytes(nonce, ciphertext)
}

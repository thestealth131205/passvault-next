/**
 * CSPRNG-Zugriff nach docs/crypto-spec.md Abschnitt 1: ausschließlich WebCrypto
 * `crypto.getRandomValues()`, keine Eigenimplementierung.
 */
export function randomBytes(length: number): Uint8Array<ArrayBuffer> {
    const buffer = new Uint8Array(length)
    crypto.getRandomValues(buffer)
    return buffer
}

/**
 * CSPRNG-Zugriff nach docs/crypto-spec.md Abschnitt 1: ausschließlich WebCrypto
 * `crypto.getRandomValues()`, keine Eigenimplementierung. In einem MV3-Service-Worker ist
 * `crypto` global verfügbar (kein `window` nötig), genauso wie im Content-Script- und
 * Popup-/Optionsseiten-Kontext.
 */
export function randomBytes(length: number): Uint8Array {
    const buffer = new Uint8Array(length)
    crypto.getRandomValues(buffer)
    return buffer
}

/** Erzeugt eine zufällige UUIDv4 für Vault-/Item-IDs (über WebCrypto, nicht `Math.random()`). */
export function randomId(): string {
    return crypto.randomUUID()
}

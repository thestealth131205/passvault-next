/**
 * Base64- und UTF-8-Hilfsfunktionen für den Transport von Rohbytes in JSON-APIs (Abschnitt 7).
 * Bewusst ohne Abhängigkeit auf Node-Buffer — reine Browser-/WebExtension-APIs, da dieses Modul
 * später 1:1 in die Browser-Erweiterung übernommen wird.
 */

export function bytesToBase64(bytes: Uint8Array<ArrayBuffer>): string {
    let binary = ''
    for (const byte of bytes) {
        binary += String.fromCharCode(byte)
    }
    return btoa(binary)
}

export function base64ToBytes(base64: string): Uint8Array<ArrayBuffer> {
    const binary = atob(base64)
    const bytes = new Uint8Array(binary.length)
    for (let i = 0; i < binary.length; i++) {
        bytes[i] = binary.charCodeAt(i)
    }
    return bytes
}

export function utf8ToBytes(text: string): Uint8Array<ArrayBuffer> {
    return new TextEncoder().encode(text)
}

export function bytesToUtf8(bytes: Uint8Array<ArrayBuffer>): string {
    return new TextDecoder().decode(bytes)
}

export function concatBytes(...chunks: Uint8Array<ArrayBuffer>[]): Uint8Array<ArrayBuffer> {
    const length = chunks.reduce((sum, chunk) => sum + chunk.length, 0)
    const result = new Uint8Array(length)
    let offset = 0
    for (const chunk of chunks) {
        result.set(chunk, offset)
        offset += chunk.length
    }
    return result
}

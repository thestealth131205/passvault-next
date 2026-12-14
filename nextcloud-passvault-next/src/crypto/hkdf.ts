/**
 * HKDF-SHA256 über WebCrypto `SubtleCrypto.deriveBits` nach docs/crypto-spec.md Abschnitt 1/3.
 *
 * Für HKDF-Expand mit einem bereits vollentropischen 32-Byte-Eingabeschlüssel (MK) ohne
 * zusätzliches Salt verwendet die Spezifikation implizit HKDF mit leerem Extract-Salt — WebCrypto
 * bildet HKDF-Extract-then-Expand in einem Aufruf ab, daher wird hier ein leeres `salt`
 * übergeben, was dem in Abschnitt 3 beschriebenen `HKDF-Expand(MK, info, L)` entspricht (MK
 * fungiert bereits als PRK, da es selbst aus einer hochentropischen Argon2id-Ableitung stammt).
 */
export async function hkdfExpand(
    inputKeyMaterial: Uint8Array<ArrayBuffer>,
    info: string,
    lengthBytes: number,
): Promise<Uint8Array<ArrayBuffer>> {
    const baseKey = await crypto.subtle.importKey(
        'raw',
        inputKeyMaterial,
        'HKDF',
        false,
        ['deriveBits'],
    )

    const infoBytes = new TextEncoder().encode(info)
    const bits = await crypto.subtle.deriveBits(
        {
            name: 'HKDF',
            hash: 'SHA-256',
            salt: new Uint8Array(0),
            info: infoBytes,
        },
        baseKey,
        lengthBytes * 8,
    )

    return new Uint8Array(bits)
}

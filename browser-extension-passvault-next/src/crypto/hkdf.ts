/**
 * HKDF-SHA256 über WebCrypto `SubtleCrypto.deriveBits` nach docs/crypto-spec.md Abschnitt 1/3.
 * Allgemeine Form mit explizitem Extract-Salt — WebCrypto bildet HKDF-Extract-then-Expand in
 * einem einzigen Aufruf ab.
 *
 * Wird u. a. von Abschnitt 12.2.2 benötigt (`KEK = HKDF-SHA256(IKM=MEK, salt=wrap_salt,
 * info="passkey-vault:v1:dek-wrap")`), wo — anders als bei `hkdfExpand()` unten — ein echtes,
 * zufälliges Salt verwendet wird.
 */
export async function hkdfSha256(
    inputKeyMaterial: Uint8Array,
    salt: Uint8Array,
    info: string,
    lengthBytes: number,
): Promise<Uint8Array> {
    const baseKey = await crypto.subtle.importKey(
        'raw',
        inputKeyMaterial as BufferSource,
        'HKDF',
        false,
        ['deriveBits'],
    )

    const infoBytes = new TextEncoder().encode(info)
    const bits = await crypto.subtle.deriveBits(
        {
            name: 'HKDF',
            hash: 'SHA-256',
            salt: salt as BufferSource,
            info: infoBytes,
        },
        baseKey,
        lengthBytes * 8,
    )

    return new Uint8Array(bits)
}

/**
 * Für HKDF-Expand mit einem bereits vollentropischen 32-Byte-Eingabeschlüssel (MK) ohne
 * zusätzliches Salt verwendet die Spezifikation implizit HKDF mit leerem Extract-Salt, was dem in
 * Abschnitt 3 beschriebenen `HKDF-Expand(MK, info, L)` entspricht (MK fungiert bereits als PRK, da
 * es selbst aus einer hochentropischen Argon2id-Ableitung stammt). Dünner Wrapper um
 * {@link hkdfSha256} mit leerem Salt.
 */
export async function hkdfExpand(
    inputKeyMaterial: Uint8Array,
    info: string,
    lengthBytes: number,
): Promise<Uint8Array> {
    return hkdfSha256(inputKeyMaterial, new Uint8Array(0), info, lengthBytes)
}

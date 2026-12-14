import { argon2id } from 'hash-wasm'

/**
 * Argon2id-Schlüsselableitung nach docs/crypto-spec.md Abschnitt 1/2/4: `hash-wasm` ist der
 * vorgeschriebene WASM-Build der Argon2-Referenzimplementierung für die Browser-Plattform. Läuft
 * hier im MV3-Service-Worker (Hintergrund) bzw. im Options-/Popup-Seitenkontext — WebAssembly ist
 * in allen dreien verfügbar, sofern die Extension-CSP `'wasm-unsafe-eval'` erlaubt (siehe
 * `manifest.json`).
 *
 * Berechnet `MK = Argon2id(password, user_salt, m, t, p, L=32)` (Abschnitt 4, Schritt 2).
 */
export async function deriveMasterKey(
    password: string,
    userSalt: Uint8Array,
    params: { m: number; t: number; p: number },
): Promise<Uint8Array> {
    const hash = await argon2id({
        password,
        salt: userSalt,
        memorySize: params.m,
        iterations: params.t,
        parallelism: params.p,
        hashLength: 32,
        outputType: 'binary',
    })

    return hash
}

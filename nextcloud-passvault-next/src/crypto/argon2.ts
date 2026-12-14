import { argon2id } from 'hash-wasm'

/**
 * Argon2id-Schlüsselableitung nach docs/crypto-spec.md Abschnitt 1/2/4: `hash-wasm` ist der
 * vorgeschriebene WASM-Build der Argon2-Referenzimplementierung für die Browser-Plattform
 * (identische Bibliothek wird in der Browser-Erweiterung verwendet — dieses Modul ist bewusst so
 * geschrieben, dass es dort unverändert wiederverwendet werden kann).
 *
 * Berechnet `MK = Argon2id(password, user_salt, m, t, p, L=32)` (Abschnitt 4, Schritt 2).
 */
export async function deriveMasterKey(
    password: string,
    userSalt: Uint8Array<ArrayBuffer>,
    params: { m: number; t: number; p: number },
): Promise<Uint8Array<ArrayBuffer>> {
    const hash = await argon2id({
        password,
        salt: userSalt,
        memorySize: params.m,
        iterations: params.t,
        parallelism: params.p,
        hashLength: 32,
        outputType: 'binary',
    })

    return hash as Uint8Array<ArrayBuffer>
}

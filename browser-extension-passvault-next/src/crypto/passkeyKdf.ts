import { deriveMasterKey } from './argon2'
import { hkdfSha256 } from './hkdf'

/**
 * Schlüsselableitung für den Passkey-Tresor nach docs/crypto-spec.md Abschnitt 12.2.
 *
 * `MEK` (Master Encryption Key) wird — analog zu `MK` in `keyHierarchy.ts`, aber mit eigenem
 * Salt/eigenen Parametern im Passkey-Vault-Header statt dem Account-`user_salt` — per Argon2id aus
 * dem Master-Passwort abgeleitet (12.2.1). `KEK` wird je Credential per HKDF-SHA256 mit einem
 * zufälligen `wrap_salt` abgeleitet (12.2.2) — bewusst ein eigenes Salt pro Credential, damit ein
 * Re-Wrap einzelner Credentials (Rotation) möglich ist, ohne andere Credentials oder den Header
 * anzufassen.
 */

export const PASSKEY_DEK_WRAP_INFO = 'passkey-vault:v1:dek-wrap'

export interface PasskeyKdfParams {
    memoryKib: number
    iterations: number
    parallelism: number
}

/** Richtwerte für neu angelegte Passkey-Vault-Header (Abschnitt 12.2.1) — identisch zu `kdfVersion=1`. */
export const DEFAULT_PASSKEY_KDF_PARAMS: PasskeyKdfParams = {
    memoryKib: 65536,
    iterations: 3,
    parallelism: 4,
}

export const PASSKEY_VAULT_SALT_LENGTH = 16
export const PASSKEY_WRAP_SALT_LENGTH = 16
export const PASSKEY_MEK_LENGTH = 32
export const PASSKEY_DEK_LENGTH = 32

/** `MEK = Argon2id(password, salt, memory_kib, iterations, parallelism, L=32)` (12.2.1). */
export async function derivePasskeyMek(password: string, salt: Uint8Array, params: PasskeyKdfParams): Promise<Uint8Array> {
    return deriveMasterKey(password, salt, { m: params.memoryKib, t: params.iterations, p: params.parallelism })
}

/** `KEK = HKDF-SHA256(IKM=MEK, salt=wrap_salt, info="passkey-vault:v1:dek-wrap", L=32)` (12.2.2). */
export async function deriveWrapKek(mek: Uint8Array, wrapSalt: Uint8Array): Promise<Uint8Array> {
    return hkdfSha256(mek, wrapSalt, PASSKEY_DEK_WRAP_INFO, PASSKEY_MEK_LENGTH)
}

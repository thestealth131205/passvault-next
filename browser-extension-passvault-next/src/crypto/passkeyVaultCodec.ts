import { base64UrlToBytes, bytesToBase64Url, bytesToUtf8, utf8ToBytes } from './encoding'
import { PASSKEY_DEK_LENGTH, PASSKEY_WRAP_SALT_LENGTH, deriveWrapKek, type PasskeyKdfParams } from './passkeyKdf'
import { wipe } from './memory'
import { randomBytes } from './random'
import { xchachaDecrypt, xchachaEncrypt, XChaChaEnvelopeError } from './xchacha20poly1305'

/**
 * Serialisierung/Deserialisierung des Passkey-Vault-Headers (12.3.1), des verschlüsselten
 * Passkey-Objekts (12.3.2) und des nur im RAM gehaltenen `SecretPayload` (12.3.3), exakt nach den
 * JSON-Feldnamen aus docs/crypto-spec.md Abschnitt 12 (snake_case, wie in der Spezifikation
 * vorgeschrieben — bewusst kein camelCase-Mapping wie bei den übrigen DTOs in `src/api/types.ts`,
 * da dieses JSON laut Spezifikation 1:1 zwischen allen drei Plattformen synchronisiert wird und
 * nicht serverseitig interpretiert werden muss).
 */

export const PASSKEY_SPEC_VERSION = 1
export const KEY_VERIFIER_CONSTANT = 'PASSKEY_VAULT_V1_OK'

export interface PasskeyVaultHeaderKdf {
    alg: 'argon2id'
    memory_kib: number
    iterations: number
    parallelism: number
    salt_b64: string
}

export interface PasskeyVaultHeaderVerifier {
    alg: 'xchacha20-poly1305'
    nonce_b64: string
    ciphertext_b64: string
}

export interface PasskeyVaultHeader {
    spec_version: number
    vault_id: string
    kdf: PasskeyVaultHeaderKdf
    key_verifier: PasskeyVaultHeaderVerifier
}

export interface WrappedDek {
    alg: 'xchacha20-poly1305'
    wrap_salt_b64: string
    nonce_b64: string
    ciphertext_b64: string
}

export interface EncryptedSecret {
    alg: 'xchacha20-poly1305'
    nonce_b64: string
    ciphertext_b64: string
}

export interface PasskeySyncMeta {
    revision: number
    device_id: string
    deleted: boolean
}

export interface EncryptedPasskeyCredential {
    version: number
    credential_id_b64u: string
    rp_id: string
    user_handle_b64u: string
    user_name: string
    user_display_name: string
    alg: number
    created_at: string
    updated_at: string
    revoked: boolean
    sync_meta: PasskeySyncMeta
    wrapped_dek: WrappedDek
    encrypted_secret: EncryptedSecret
}

export interface SecretPayload {
    private_key_pkcs8_b64: string
    public_key_spki_b64?: string
    sign_count: number
    backup_eligible: boolean
    backup_state: boolean
}

/** AAD für `encrypted_secret` nach Abschnitt 12.3.4 — bindet Version, Credential-ID und RP an den Ciphertext. */
export function buildSecretAad(version: number, credentialIdB64u: string, rpId: string): Uint8Array {
    return utf8ToBytes(`passkey-secret:v1|${version}|${credentialIdB64u}|${rpId}`)
}

export function parseVaultHeader(json: string): PasskeyVaultHeader {
    return JSON.parse(json) as PasskeyVaultHeader
}

export function serializeVaultHeader(header: PasskeyVaultHeader): string {
    return JSON.stringify(header)
}

export function parseCredentialBlob(json: string): EncryptedPasskeyCredential {
    return JSON.parse(json) as EncryptedPasskeyCredential
}

export function serializeCredentialBlob(credential: EncryptedPasskeyCredential): string {
    return JSON.stringify(credential)
}

/** Baut einen neuen Vault-Header samt `key_verifier` für ein frisch abgeleitetes `mek` (Erstanlage, 12.3.1/12.4.3). */
export async function buildVaultHeader(
    vaultId: string,
    salt: Uint8Array,
    params: PasskeyKdfParams,
    mek: Uint8Array,
): Promise<PasskeyVaultHeader> {
    const { nonce, ciphertext } = xchachaEncrypt(mek, utf8ToBytes(KEY_VERIFIER_CONSTANT))
    return {
        spec_version: PASSKEY_SPEC_VERSION,
        vault_id: vaultId,
        kdf: {
            alg: 'argon2id',
            memory_kib: params.memoryKib,
            iterations: params.iterations,
            parallelism: params.parallelism,
            salt_b64: bytesToBase64Url(salt),
        },
        key_verifier: {
            alg: 'xchacha20-poly1305',
            nonce_b64: bytesToBase64Url(nonce),
            ciphertext_b64: bytesToBase64Url(ciphertext),
        },
    }
}

/** Prüft, ob `mek` den `key_verifier` des Headers korrekt entschlüsselt (12.3.1) — ohne alle Credentials zu entschlüsseln. */
export async function verifyMekAgainstHeader(header: PasskeyVaultHeader, mek: Uint8Array): Promise<boolean> {
    try {
        const nonce = base64UrlToBytes(header.key_verifier.nonce_b64)
        const ciphertext = base64UrlToBytes(header.key_verifier.ciphertext_b64)
        const plaintext = xchachaDecrypt(mek, nonce, ciphertext)
        const ok = bytesToUtf8(plaintext) === KEY_VERIFIER_CONSTANT
        wipe(plaintext)
        return ok
    } catch (error) {
        if (error instanceof XChaChaEnvelopeError) return false
        throw error
    }
}

/**
 * Erzeugt einen frischen `DEK` (12.2.2, Schritt 1), verpackt ihn mit `KEK = f(mek, wrap_salt)`
 * (Schritt 2+3) und gibt sowohl den rohen `DEK` (zur sofortigen Verwendung beim Verschlüsseln des
 * `SecretPayload`) als auch den fertigen `wrapped_dek`-Record zurück.
 */
/** Verpackt einen (bereits existierenden) `DEK` unter einem (neuen) `mek` mit frischem `wrap_salt` — Grundlage für {@link wrapNewDek} sowie Re-Wrapping bei Passwort-Wechsel (12.4.3). */
export async function wrapDekWithMek(mek: Uint8Array, dek: Uint8Array): Promise<WrappedDek> {
    const wrapSalt = randomBytes(PASSKEY_WRAP_SALT_LENGTH)
    const kek = await deriveWrapKek(mek, wrapSalt)
    try {
        const { nonce, ciphertext } = xchachaEncrypt(kek, dek)
        return {
            alg: 'xchacha20-poly1305',
            wrap_salt_b64: bytesToBase64Url(wrapSalt),
            nonce_b64: bytesToBase64Url(nonce),
            ciphertext_b64: bytesToBase64Url(ciphertext),
        }
    } finally {
        wipe(kek)
    }
}

export async function wrapNewDek(mek: Uint8Array): Promise<{ dek: Uint8Array; wrappedDek: WrappedDek }> {
    const dek = randomBytes(PASSKEY_DEK_LENGTH)
    const wrappedDek = await wrapDekWithMek(mek, dek)
    return { dek, wrappedDek }
}

/** Kehrfunktion zu {@link wrapNewDek}: entpackt den `DEK` aus `wrapped_dek` mit demselben `mek`. */
export async function unwrapDek(mek: Uint8Array, wrappedDek: WrappedDek): Promise<Uint8Array> {
    const wrapSalt = base64UrlToBytes(wrappedDek.wrap_salt_b64)
    const kek = await deriveWrapKek(mek, wrapSalt)
    try {
        const nonce = base64UrlToBytes(wrappedDek.nonce_b64)
        const ciphertext = base64UrlToBytes(wrappedDek.ciphertext_b64)
        return xchachaDecrypt(kek, nonce, ciphertext)
    } finally {
        wipe(kek)
    }
}

/** Verschlüsselt den `SecretPayload` eines Credentials mit seinem `DEK` (12.2.2 Schritt 4, AAD nach 12.3.4). */
export function encryptSecretPayload(
    dek: Uint8Array,
    version: number,
    credentialIdB64u: string,
    rpId: string,
    payload: SecretPayload,
): EncryptedSecret {
    const plaintext = utf8ToBytes(JSON.stringify(payload))
    const aad = buildSecretAad(version, credentialIdB64u, rpId)
    const { nonce, ciphertext } = xchachaEncrypt(dek, plaintext, aad)
    wipe(plaintext)
    return {
        alg: 'xchacha20-poly1305',
        nonce_b64: bytesToBase64Url(nonce),
        ciphertext_b64: bytesToBase64Url(ciphertext),
    }
}

/** Entschlüsselt `encrypted_secret` mit dem zuvor via {@link unwrapDek} gewonnenen `DEK`. */
export function decryptSecretPayload(
    dek: Uint8Array,
    version: number,
    credentialIdB64u: string,
    rpId: string,
    encryptedSecret: EncryptedSecret,
): SecretPayload {
    const nonce = base64UrlToBytes(encryptedSecret.nonce_b64)
    const ciphertext = base64UrlToBytes(encryptedSecret.ciphertext_b64)
    const aad = buildSecretAad(version, credentialIdB64u, rpId)
    const plaintext = xchachaDecrypt(dek, nonce, ciphertext, aad)
    try {
        return JSON.parse(bytesToUtf8(plaintext)) as SecretPayload
    } finally {
        wipe(plaintext)
    }
}

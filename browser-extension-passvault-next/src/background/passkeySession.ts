import { PassVaultApiClient } from '@/api/client'
import { ApiException } from '@/api/errors'
import type { PasskeyHeaderResponse, PutPasskeyHeaderRequest } from '@/api/types'
import { base64ToBytes, base64UrlToBytes, bytesToBase64, bytesToBase64Url, utf8ToBytes } from '@/crypto/encoding'
import { wipe } from '@/crypto/memory'
import { randomBytes, randomId } from '@/crypto/random'
import {
    DEFAULT_PASSKEY_KDF_PARAMS,
    PASSKEY_VAULT_SALT_LENGTH,
    derivePasskeyMek,
} from '@/crypto/passkeyKdf'
import {
    PASSKEY_SPEC_VERSION,
    buildVaultHeader,
    decryptSecretPayload,
    encryptSecretPayload,
    parseCredentialBlob,
    unwrapDek,
    verifyMekAgainstHeader,
    wrapDekWithMek,
    wrapNewDek,
    type EncryptedPasskeyCredential,
    type PasskeyVaultHeader,
    type SecretPayload,
} from '@/crypto/passkeyVaultCodec'
import {
    buildAuthenticatorDataForAssertion,
    buildAuthenticatorDataForCreation,
    buildNoneAttestationObject,
    generateEs256KeyPair,
    importPrivateKeyForSigning,
    sha256,
    signWebauthnData,
} from '@/crypto/webauthnSigner'
import { applyPull, credentialToBlob, mergeSignCount } from '@/sync/passkeySync'
import { isValidRpIdForOrigin } from '@/shared/webauthnOrigin'

/**
 * Hält den Passkey-Vault-Zustand der laufenden Session: `MEK` nur im Prozessspeicher (Abschnitt
 * 11/12.1), niemals in `chrome.storage`, Lebenszyklus exakt an die bestehende {@link
 * import('./session').Session}-Instanz gekoppelt (siehe `ensureInitializedAfterUnlock()`/`lock()`,
 * aufgerufen aus `session.ts`). Modul-Pendant zu `sync/vault_sync.ts` aus der Modulstruktur in
 * Abschnitt 12.6, hier `background/passkeySession.ts` genannt, weil es (anders als die reinen
 * Merge-Funktionen in `sync/passkeySync.ts`) zustandsbehaftet ist und direkt mit dem
 * API-Client spricht — exakt das gleiche Muster wie `Session` selbst für Tresor-Items.
 */

export interface PasskeyMetadataForRp {
    credentialIdB64u: string
    rpId: string
    userHandleB64u: string
    userName: string
    userDisplayName: string
    createdAt: string
}

export interface CreatedPasskeyResult {
    credentialIdB64u: string
    attestationObjectB64u: string
    publicKeySpkiB64u: string
}

export interface PasskeyAssertionResult {
    credentialIdB64u: string
    authenticatorDataB64u: string
    signatureB64u: string
    userHandleB64u: string
}

function headerToDto(header: PasskeyVaultHeader): PutPasskeyHeaderRequest {
    return {
        kdfMemoryKib: header.kdf.memory_kib,
        kdfIterations: header.kdf.iterations,
        kdfParallelism: header.kdf.parallelism,
        kdfSaltB64: header.kdf.salt_b64,
        verifierNonceB64: header.key_verifier.nonce_b64,
        verifierCiphertextB64: header.key_verifier.ciphertext_b64,
    }
}

/** `vault_id` ist laut 12.3.1 rein informationell (nicht Teil irgendeiner AAD) — der Header-Endpunkt speichert ihn nicht separat, daher wird er beim Laden neu erzeugt. */
function dtoToHeader(vaultId: string, dto: PasskeyHeaderResponse): PasskeyVaultHeader {
    return {
        spec_version: PASSKEY_SPEC_VERSION,
        vault_id: vaultId,
        kdf: {
            alg: 'argon2id',
            memory_kib: dto.kdfMemoryKib,
            iterations: dto.kdfIterations,
            parallelism: dto.kdfParallelism,
            salt_b64: dto.kdfSaltB64,
        },
        key_verifier: {
            alg: 'xchacha20-poly1305',
            nonce_b64: dto.verifierNonceB64,
            ciphertext_b64: dto.verifierCiphertextB64,
        },
    }
}

export class PasskeySession {
    private mek: Uint8Array | null = null
    private header: PasskeyVaultHeader | null = null
    private credentials = new Map<string, EncryptedPasskeyCredential>()
    private syncCursor = 0

    constructor(private readonly api: PassVaultApiClient, private readonly deviceId: string) {}

    get isReady(): boolean {
        return this.mek !== null && this.header !== null
    }

    /**
     * Wird aus `Session.unlock()` aufgerufen, solange `password` noch im Klartext vorliegt (12.2.1:
     * `MEK` braucht das Master-Passwort zur Ableitung). Lädt den Vault-Header; existiert noch
     * keiner (404 `not_found`), wird einer bei dieser Gelegenheit transparent angelegt — der
     * Nutzer merkt vom ersten Passkey-Setup nichts, bis er den ersten Passkey tatsächlich anlegt.
     */
    async ensureInitializedAfterUnlock(password: string): Promise<void> {
        let headerDto: PasskeyHeaderResponse
        try {
            headerDto = await this.api.getPasskeyHeader()
        } catch (error) {
            if (error instanceof ApiException && error.code === 'not_found') {
                await this.setupNewVault(password)
                return
            }
            throw error
        }

        const header = dtoToHeader(randomId(), headerDto)
        const mek = await derivePasskeyMek(password, base64UrlToBytes(header.kdf.salt_b64), {
            memoryKib: header.kdf.memory_kib,
            iterations: header.kdf.iterations,
            parallelism: header.kdf.parallelism,
        })

        const verified = await verifyMekAgainstHeader(header, mek)
        if (!verified) {
            wipe(mek)
            throw new Error('Passkey-Tresor: Master-Passwort passt nicht zum gespeicherten Schlüssel-Verifier.')
        }

        this.header = header
        this.mek = mek
        await this.sync()
    }

    private async setupNewVault(password: string): Promise<void> {
        const salt = randomBytes(PASSKEY_VAULT_SALT_LENGTH)
        const mek = await derivePasskeyMek(password, salt, DEFAULT_PASSKEY_KDF_PARAMS)
        const header = await buildVaultHeader(randomId(), salt, DEFAULT_PASSKEY_KDF_PARAMS, mek)
        await this.api.putPasskeyHeader(headerToDto(header))
        this.header = header
        this.mek = mek
        this.credentials = new Map()
        this.syncCursor = 0
    }

    /** Sperrt den Passkey-Tresor: löscht `MEK` und alle entschlüsselbaren Zwischenzustände (Abschnitt 11). */
    lock(): void {
        if (this.mek) wipe(this.mek)
        this.mek = null
        this.header = null
        this.credentials = new Map()
        this.syncCursor = 0
    }

    /**
     * Abschnitt 22 (dauerhafte Entsperrung): `MEK` + Header sind nach einmal erfolgter Ableitung
     * reines Schlüsselmaterial ohne Bezug zum Master-Passwort — anders als beim initialen
     * Entsperren braucht ein Wiederherstellen aus einer laufenden Session daher NICHT erneut das
     * Klartext-Passwort, nur `MEK` und `header` selbst.
     */
    exportKeyMaterial(): { mekB64: string; header: PasskeyVaultHeader } | null {
        if (!this.mek || !this.header) return null
        return { mekB64: bytesToBase64(this.mek), header: this.header }
    }

    /** Pendant zu {@link exportKeyMaterial} — stellt `MEK`/Header wieder her und synchronisiert die Credential-Liste neu. */
    async restoreKeyMaterial(mekB64: string, header: PasskeyVaultHeader): Promise<void> {
        this.mek = base64ToBytes(mekB64)
        this.header = header
        this.credentials = new Map()
        this.syncCursor = 0
        await this.sync()
    }

    private requireReady(): { mek: Uint8Array; header: PasskeyVaultHeader } {
        if (!this.mek || !this.header) {
            throw new Error('Passkey-Tresor ist nicht entsperrt.')
        }
        return { mek: this.mek, header: this.header }
    }

    /** Delta-Pull nach Abschnitt 12.4.1, Schritt 1+2. */
    async sync(): Promise<void> {
        const response = await this.api.listPasskeys(this.syncCursor)
        const { updated, cursor } = applyPull(this.credentials, response.passkeys)
        this.credentials = updated
        this.syncCursor = Math.max(this.syncCursor, cursor, response.cursor)
    }

    /** Nicht-sensible Metadaten aller zu `rpId` passenden, aktiven Credentials (für die Auswahl-UI im Content-Script). */
    listCredentialsForRp(rpId: string): PasskeyMetadataForRp[] {
        return this.listAllCredentials().filter((credential) => credential.rpId === rpId)
    }

    /**
     * Nicht-sensible Metadaten aller aktiven Credentials, neueste zuerst — für die Verwaltungsansicht
     * im Popup (Kategorie „Passkeys", Abschnitt 17.5): dort geht es nicht um einen WebAuthn-Vorgang
     * für eine bestimmte `rpId`, sondern um einen Überblick über alle echten Passkeys dieses Kontos.
     */
    listAllCredentials(): PasskeyMetadataForRp[] {
        const result: PasskeyMetadataForRp[] = []
        for (const credential of this.credentials.values()) {
            if (credential.revoked || credential.sync_meta.deleted) continue
            result.push({
                credentialIdB64u: credential.credential_id_b64u,
                rpId: credential.rp_id,
                userHandleB64u: credential.user_handle_b64u,
                userName: credential.user_name,
                userDisplayName: credential.user_display_name,
                createdAt: credential.created_at,
            })
        }
        result.sort((a, b) => b.createdAt.localeCompare(a.createdAt))
        return result
    }

    /**
     * Registrierung (12.5.2, `CreateCredential`): erzeugt Schlüsselpaar + `DEK`, verschlüsselt den
     * `SecretPayload`, baut `authenticatorData`/`attestationObject` (Format `none`, siehe
     * `webauthnSigner.ts`) und synchronisiert den neuen Credential sofort zum Server.
     */
    async createCredential(
        rpId: string,
        userHandleB64u: string,
        userName: string,
        userDisplayName: string,
        excludeCredentialIds: readonly string[],
        callerOrigin: string,
    ): Promise<CreatedPasskeyResult> {
        const { mek } = this.requireReady()

        if (!isValidRpIdForOrigin(callerOrigin, rpId)) {
            throw new Error('rp_id passt nicht zur aufrufenden Origin — Registrierung verweigert.')
        }

        for (const existing of this.credentials.values()) {
            if (existing.rp_id === rpId && !existing.revoked && !existing.sync_meta.deleted && excludeCredentialIds.includes(existing.credential_id_b64u)) {
                throw new Error('credential_excluded')
            }
        }

        const credentialIdBytes = randomBytes(16)
        const credentialIdB64u = bytesToBase64Url(credentialIdBytes)

        const keyPair = await generateEs256KeyPair()
        const { dek, wrappedDek } = await wrapNewDek(mek)

        const secretPayload: SecretPayload = {
            private_key_pkcs8_b64: bytesToBase64(keyPair.privateKeyPkcs8),
            public_key_spki_b64: bytesToBase64(keyPair.publicKeySpki),
            sign_count: 0,
            backup_eligible: true,
            backup_state: true,
        }
        wipe(keyPair.privateKeyPkcs8)

        const encryptedSecret = encryptSecretPayload(dek, PASSKEY_SPEC_VERSION, credentialIdB64u, rpId, secretPayload)
        wipe(dek)

        const nowIso = new Date().toISOString()
        const credential: EncryptedPasskeyCredential = {
            version: PASSKEY_SPEC_VERSION,
            credential_id_b64u: credentialIdB64u,
            rp_id: rpId,
            user_handle_b64u: userHandleB64u,
            user_name: userName,
            user_display_name: userDisplayName,
            alg: -7,
            created_at: nowIso,
            updated_at: nowIso,
            revoked: false,
            sync_meta: { revision: 1, device_id: this.deviceId, deleted: false },
            wrapped_dek: wrappedDek,
            encrypted_secret: encryptedSecret,
        }

        this.credentials.set(credentialIdB64u, credential)
        await this.pushCredential(credential, true)

        const rpIdHash = await sha256(utf8ToBytes(rpId))
        const authenticatorData = buildAuthenticatorDataForCreation(rpIdHash, 0, credentialIdBytes, keyPair.publicKeyCose)
        const attestationObject = buildNoneAttestationObject(authenticatorData)

        return {
            credentialIdB64u,
            attestationObjectB64u: bytesToBase64Url(attestationObject),
            publicKeySpkiB64u: bytesToBase64Url(keyPair.publicKeySpki),
        }
    }

    /**
     * Assertion (12.5.2, `GetCredential`): entschlüsselt `SecretPayload` im RAM, signiert
     * `authenticatorData || clientDataHash`, erhöht `sign_count` und persistiert die Erhöhung
     * sofort (Clone-Erkennungs-Schutz bei synchronisierten Multi-Device-Credentials, 12.4.2).
     */
    async sign(credentialIdB64u: string, clientDataHash: Uint8Array, callerOrigin: string): Promise<PasskeyAssertionResult> {
        const { mek } = this.requireReady()
        const credential = this.credentials.get(credentialIdB64u)
        if (!credential || credential.revoked || credential.sync_meta.deleted) {
            throw new Error('Unbekannter oder widerrufener Passkey.')
        }
        if (!isValidRpIdForOrigin(callerOrigin, credential.rp_id)) {
            throw new Error('rp_id passt nicht zur aufrufenden Origin — Signatur verweigert.')
        }

        const dek = await unwrapDek(mek, credential.wrapped_dek)
        const secretPayload = decryptSecretPayload(dek, credential.version, credential.credential_id_b64u, credential.rp_id, credential.encrypted_secret)

        const privateKeyPkcs8 = base64ToBytes(secretPayload.private_key_pkcs8_b64)
        const privateKey = await importPrivateKeyForSigning(privateKeyPkcs8)
        wipe(privateKeyPkcs8)

        const newSignCount = secretPayload.sign_count + 1
        const rpIdHash = await sha256(utf8ToBytes(credential.rp_id))
        const authenticatorData = buildAuthenticatorDataForAssertion(rpIdHash, newSignCount)
        const signature = await signWebauthnData(privateKey, authenticatorData, clientDataHash)

        const updatedSecret: SecretPayload = { ...secretPayload, sign_count: newSignCount }
        const encryptedSecret = encryptSecretPayload(dek, credential.version, credential.credential_id_b64u, credential.rp_id, updatedSecret)
        wipe(dek)

        const updatedCredential: EncryptedPasskeyCredential = {
            ...credential,
            encrypted_secret: encryptedSecret,
            updated_at: new Date().toISOString(),
            sync_meta: { ...credential.sync_meta, revision: credential.sync_meta.revision + 1, device_id: this.deviceId },
        }
        this.credentials.set(credentialIdB64u, updatedCredential)
        await this.pushCredential(updatedCredential, false)

        return {
            credentialIdB64u,
            authenticatorDataB64u: bytesToBase64Url(authenticatorData),
            signatureB64u: bytesToBase64Url(signature),
            userHandleB64u: credential.user_handle_b64u,
        }
    }

    /** Soft-Delete (Tombstone, 12.4.1) — Server markiert, Client entfernt den lokalen Eintrag sofort. */
    async deleteCredential(credentialIdB64u: string): Promise<void> {
        await this.api.deletePasskey(credentialIdB64u)
        this.credentials.delete(credentialIdB64u)
    }

    /**
     * Master-Passwort-Wechsel (12.4.3): neuer `salt`/`key_verifier`, alle `wrapped_dek`s neu
     * verpackt — `encrypted_secret` bleibt unangetastet. `this.mek` ist zu diesem Zeitpunkt noch
     * das *alte* (die aufrufende `Session.changePassword()` hat die alte Session noch nicht
     * gesperrt), daher wird kein zweites Mal nach dem alten Passwort gefragt.
     */
    async rotateOnPasswordChange(newPassword: string): Promise<void> {
        if (!this.isReady) return
        const { mek: oldMek, header: oldHeader } = this.requireReady()

        const newSalt = randomBytes(PASSKEY_VAULT_SALT_LENGTH)
        const newMek = await derivePasskeyMek(newPassword, newSalt, DEFAULT_PASSKEY_KDF_PARAMS)
        const newHeader = await buildVaultHeader(oldHeader.vault_id, newSalt, DEFAULT_PASSKEY_KDF_PARAMS, newMek)

        const rewrapped: EncryptedPasskeyCredential[] = []
        for (const credential of this.credentials.values()) {
            if (credential.sync_meta.deleted) continue
            const dek = await unwrapDek(oldMek, credential.wrapped_dek)
            const wrappedDek = await wrapDekWithMek(newMek, dek)
            wipe(dek)
            rewrapped.push({
                ...credential,
                wrapped_dek: wrappedDek,
                updated_at: new Date().toISOString(),
                sync_meta: { ...credential.sync_meta, revision: credential.sync_meta.revision + 1, device_id: this.deviceId },
            })
        }

        await this.api.putPasskeyHeader(headerToDto(newHeader))

        wipe(oldMek)
        this.mek = newMek
        this.header = newHeader

        for (const credential of rewrapped) {
            this.credentials.set(credential.credential_id_b64u, credential)
            await this.pushCredential(credential, false)
        }
    }

    private async pushCredential(credential: EncryptedPasskeyCredential, isNew: boolean): Promise<void> {
        const blob = credentialToBlob(credential)

        if (isNew) {
            await this.api.createPasskey({
                credentialId: credential.credential_id_b64u,
                rpId: credential.rp_id,
                blob,
                revision: credential.sync_meta.revision,
                deviceId: credential.sync_meta.device_id,
            })
            return
        }

        try {
            await this.api.updatePasskey(credential.credential_id_b64u, {
                blob,
                revision: credential.sync_meta.revision,
                deviceId: credential.sync_meta.device_id,
            })
        } catch (error) {
            if (error instanceof ApiException && error.code === 'stale_revision') {
                await this.resolveStaleRevisionAndRetry(credential)
                return
            }
            throw error
        }
    }

    /**
     * Konfliktauflösung nach 12.4.2: zieht den aktuellen Serverstand, übernimmt `max(sign_count)`
     * aus dem eigenen Versuch und dem Serverstand, schreibt einmalig mit der jetzt bekannten,
     * aktuellen `revision` erneut.
     */
    private async resolveStaleRevisionAndRetry(attempted: EncryptedPasskeyCredential): Promise<void> {
        const { mek } = this.requireReady()
        await this.sync()
        const remote = this.credentials.get(attempted.credential_id_b64u)
        if (!remote) {
            throw new Error('Passkey wurde serverseitig gelöscht — lokale Änderung kann nicht angewendet werden.')
        }

        const dekAttempted = await unwrapDek(mek, attempted.wrapped_dek)
        const secretAttempted = decryptSecretPayload(dekAttempted, attempted.version, attempted.credential_id_b64u, attempted.rp_id, attempted.encrypted_secret)
        wipe(dekAttempted)

        const dekRemote = await unwrapDek(mek, remote.wrapped_dek)
        const secretRemote = decryptSecretPayload(dekRemote, remote.version, remote.credential_id_b64u, remote.rp_id, remote.encrypted_secret)

        const mergedSecret: SecretPayload = { ...secretAttempted, sign_count: mergeSignCount(secretAttempted.sign_count, secretRemote.sign_count) }
        const encryptedSecret = encryptSecretPayload(dekRemote, remote.version, remote.credential_id_b64u, remote.rp_id, mergedSecret)
        wipe(dekRemote)

        const merged: EncryptedPasskeyCredential = {
            ...remote,
            encrypted_secret: encryptedSecret,
            updated_at: new Date().toISOString(),
            sync_meta: { ...remote.sync_meta, revision: remote.sync_meta.revision + 1, device_id: this.deviceId },
        }
        this.credentials.set(merged.credential_id_b64u, merged)
        await this.api.updatePasskey(merged.credential_id_b64u, {
            blob: credentialToBlob(merged),
            revision: merged.sync_meta.revision,
            deviceId: merged.sync_meta.device_id,
        })
    }
}

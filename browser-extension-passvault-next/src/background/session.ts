import { PassVaultApiClient } from '@/api/client'
import { ApiException } from '@/api/errors'
import type { AttachmentMetaDto, ItemDto, VaultDto } from '@/api/types'
import {
    ATTACHMENT_SCHEMA_VERSION,
    isValidItemTimestamp,
    resolveItemTimestamps,
    type AttachmentPlaintext,
    type ItemPlaintext,
} from '@/crypto/constants'
import {
    buildNewVault,
    buildPasswordChange,
    buildRegistration,
    decryptAttachment,
    decryptItem,
    deriveLoginKeys,
    encryptAttachment,
    encryptItem,
    rotateVaultKey,
    unwrapAccountAndVaultKeys,
    wipeLoginKeys,
    type KdfParams,
} from '@/crypto/keyHierarchy'
import { base64ToBytes, bytesToBase64 } from '@/crypto/encoding'
import { wipe } from '@/crypto/memory'
import { randomId } from '@/crypto/random'
import type { ServerCredentials } from '@/shared/settings'
import type { DownloadedAttachment, SessionStatus, SessionStatusPayload, VaultItemSummary } from '@/shared/messages'
import { PasskeySession, type CreatedPasskeyResult, type PasskeyAssertionResult, type PasskeyMetadataForRp } from './passkeySession'
import type { PasskeyVaultHeader } from '@/crypto/passkeyVaultCodec'

/** Siehe {@link Session.exportPersistableKeys} — Abschnitt 22 der Krypto-Spezifikation. */
export interface PersistedSessionKeys {
    userId: string
    userSaltB64: string
    kdfParams: KdfParams
    askB64: string
    activeVaultId: string | null
    vaultKeys: Record<string, string>
    passkey: { mekB64: string; header: PasskeyVaultHeader } | null
}

/**
 * Hält den gesamten PassVault-Sitzungszustand inklusive des nach Entsperren entschlüsselten
 * Schlüsselmaterials (ASK, VK je Tresor) und entschlüsselter Tresor-Einträge ausschließlich im
 * Prozessspeicher des Hintergrund-Service-Workers (kein `chrome.storage`-Cache für irgendetwas
 * Sensibles) — Pendant zu `android-passvault-next/.../data/SessionManager.kt` und
 * `nextcloud-passvault-next/src/stores/session.ts`.
 *
 * MV3-Besonderheit (Abschnitt 11, letzter Absatz der Krypto-Spezifikation): Ein MV3-Service-Worker
 * kann von Chrome jederzeit nach Inaktivität beendet werden — das wischt diesen Prozessspeicher
 * implizit, was im Sinne der Spezifikation (kein dauerhaftes Schlüsselmaterial) sogar gewünschtes
 * Verhalten ist, aber *vor* dem eigentlich konfigurierten Auto-Lock-Timeout passieren könnte. Der
 * in `src/background/index.ts` registrierte Keep-Alive-Alarm verhindert das für die Dauer einer
 * tatsächlich entsperrten Session; der separate Auto-Lock-Alarm erzwingt die gewünschte Sperrung
 * nach Ablauf des konfigurierten Timeouts unabhängig davon.
 */

interface SessionData {
    status: SessionStatus
    userId: string | null
    userSalt: Uint8Array | null
    kdfParams: KdfParams | null
    ask: Uint8Array | null
    vaultKeys: Map<string, Uint8Array>
    vaults: VaultDto[]
    activeVaultId: string | null
    itemsByVault: Map<string, ItemDto[]>
    decryptedItems: Map<string, ItemPlaintext>
    attachmentsByItem: Map<string, AttachmentMetaDto[]>
    errorMessage: string | null
}

function freshSessionData(): SessionData {
    return {
        status: 'loading',
        userId: null,
        userSalt: null,
        kdfParams: null,
        ask: null,
        vaultKeys: new Map(),
        vaults: [],
        activeVaultId: null,
        itemsByVault: new Map(),
        decryptedItems: new Map(),
        attachmentsByItem: new Map(),
        errorMessage: null,
    }
}

export class Session {
    private data: SessionData = freshSessionData()
    private api: PassVaultApiClient | null = null
    private passkeys: PasskeySession | null = null

    get status(): SessionStatus {
        return this.data.status
    }

    get isUnlocked(): boolean {
        return this.data.status === 'unlocked' && this.data.ask !== null
    }

    statusPayload(): SessionStatusPayload {
        return {
            status: this.data.status,
            userId: this.data.userId,
            activeVaultId: this.data.activeVaultId,
            vaultIds: this.data.vaults.map((v) => v.vaultId),
            errorMessage: this.data.errorMessage ?? undefined,
        }
    }

    /**
     * Abschnitt 22: Schlüsselmaterial einer entsperrten Session für `chrome.storage.session`
     * (von Chrome selbst verwaltetes, nie auf Platte geschriebenes Speicherareal, das — anders als
     * der Prozessspeicher des Service Workers selbst — dessen jederzeit mögliche Terminierung durch
     * Chrome überlebt, aber beim Schließen des Browsers verworfen wird). Liefert `null`, solange
     * nicht entsperrt, insbesondere direkt nach `lock()`.
     */
    exportPersistableKeys(): PersistedSessionKeys | null {
        if (!this.isUnlocked || !this.data.userId || !this.data.userSalt || !this.data.kdfParams || !this.data.ask) {
            return null
        }
        const vaultKeys: Record<string, string> = {}
        for (const [vaultId, vk] of this.data.vaultKeys) vaultKeys[vaultId] = bytesToBase64(vk)
        return {
            userId: this.data.userId,
            userSaltB64: bytesToBase64(this.data.userSalt),
            kdfParams: this.data.kdfParams,
            askB64: bytesToBase64(this.data.ask),
            activeVaultId: this.data.activeVaultId,
            vaultKeys,
            passkey: this.passkeys?.exportKeyMaterial() ?? null,
        }
    }

    /**
     * Gegenstück zu {@link exportPersistableKeys}: stellt eine zuvor entsperrte Session wieder her,
     * ohne das Master-Passwort erneut abzufragen — der Nutzer muss sich laut Vorgabe nur nach einem
     * manuellen `lock()` wieder entsperren, nicht nach jedem Neustart des Service Workers.
     */
    async restoreFromPersisted(persisted: PersistedSessionKeys, credentials: ServerCredentials, deviceId: string): Promise<void> {
        this.api = new PassVaultApiClient(credentials)
        this.passkeys = new PasskeySession(this.api, deviceId)

        this.data.userId = persisted.userId
        this.data.userSalt = base64ToBytes(persisted.userSaltB64)
        this.data.kdfParams = persisted.kdfParams
        this.data.ask = base64ToBytes(persisted.askB64)
        this.data.vaultKeys = new Map(Object.entries(persisted.vaultKeys).map(([vaultId, b64]) => [vaultId, base64ToBytes(b64)]))
        this.data.status = 'unlocked'
        this.data.errorMessage = null

        await this.loadVaults()

        if (persisted.passkey) {
            await this.passkeys.restoreKeyMaterial(persisted.passkey.mekB64, persisted.passkey.header)
        }
    }

    /** Konfiguriert den API-Client neu und lädt KDF-Parameter des Kontos (Abschnitt 5, Schritt 1). */
    async configure(credentials: ServerCredentials, deviceId: string): Promise<void> {
        this.api = new PassVaultApiClient(credentials)
        this.passkeys = new PasskeySession(this.api, deviceId)
        this.data.userId = credentials.username
        this.data.status = 'loading'

        try {
            const params = await this.api.authParams()
            if (!params.registered || !params.userSalt || !params.kdfVersion || !params.kdfParams) {
                this.data.status = 'needs_registration'
                return
            }
            this.data.userSalt = base64ToBytes(params.userSalt)
            this.data.kdfParams = params.kdfParams
            this.data.status = 'locked'
        } catch (error) {
            this.data.status = 'error'
            this.data.errorMessage = error instanceof Error ? error.message : 'Unbekannter Fehler.'
        }
    }

    private requireApi(): PassVaultApiClient {
        if (!this.api) {
            throw new Error('Kein Server konfiguriert — bitte zuerst in den Optionen Server-URL und Zugangsdaten eintragen.')
        }
        return this.api
    }

    /** Registrierung nach Abschnitt 4 inkl. initialem Default-Tresor. */
    async register(password: string): Promise<void> {
        const api = this.requireApi()
        const userId = this.data.userId
        if (!userId) throw new Error('Kein Benutzer konfiguriert.')

        const defaultVaultId = randomId()
        const built = await buildRegistration(userId, password, defaultVaultId)

        await api.register(built.request)

        this.data.userSalt = base64ToBytes(built.request.userSalt)
        this.data.kdfParams = built.request.kdfParams
        this.data.ask = built.ask
        this.data.vaultKeys = new Map(Object.entries(built.vaultKeys))
        this.data.status = 'unlocked'
        this.data.errorMessage = null

        await this.passkeysOrThrow().ensureInitializedAfterUnlock(password)
    }

    /** Login/Entsperren nach Abschnitt 5. */
    async unlock(password: string): Promise<void> {
        const api = this.requireApi()
        const userId = this.data.userId
        const userSalt = this.data.userSalt
        const kdfParams = this.data.kdfParams
        if (!userId || !userSalt || !kdfParams) {
            throw new Error('KDF-Parameter wurden noch nicht geladen — bitte Verbindung in den Optionen prüfen.')
        }

        const loginKeys = await deriveLoginKeys(password, userSalt, kdfParams)
        try {
            const response = await api.login({ ak: bytesToBase64(loginKeys.ak) })
            const { ask, vaultKeys } = await unwrapAccountAndVaultKeys(
                userId,
                loginKeys.awk,
                response.askBlob,
                response.vaults,
            )
            this.data.ask = ask
            this.data.vaultKeys = new Map(Object.entries(vaultKeys))
            this.data.status = 'unlocked'
            this.data.errorMessage = null
        } finally {
            wipeLoginKeys(loginKeys)
        }

        await this.loadVaults()

        // Passkey-MEK (Abschnitt 12.2.1) muss noch mit dem Klartext-Passwort abgeleitet werden,
        // solange es hier im Call-Stack verfügbar ist — danach verlässt es den Speicher endgültig.
        await this.passkeysOrThrow().ensureInitializedAfterUnlock(password)
    }

    /** Sperrt den Tresor wieder: löscht ASK/VK/entschlüsselte Items aus dem Speicher. */
    lock(): void {
        if (this.data.ask) wipe(this.data.ask)
        for (const vk of this.data.vaultKeys.values()) wipe(vk)

        this.data.ask = null
        this.data.vaultKeys = new Map()
        this.data.itemsByVault = new Map()
        this.data.decryptedItems = new Map()
        this.data.attachmentsByItem = new Map()
        this.data.activeVaultId = null
        this.data.status = 'locked'
        this.passkeys?.lock()
    }

    /** Master-Passwort-Wechsel nach Abschnitt 6 — VK/Items bleiben unangetastet. */
    async changePassword(oldPassword: string, newPassword: string): Promise<void> {
        const api = this.requireApi()
        const userId = this.data.userId
        const userSalt = this.data.userSalt
        const kdfParams = this.data.kdfParams
        const ask = this.data.ask
        if (!userId || !userSalt || !kdfParams || !ask) {
            throw new Error('Tresor ist nicht entsperrt.')
        }

        const result = await buildPasswordChange(userId, oldPassword, userSalt, kdfParams, newPassword, ask)
        try {
            await api.changePassword({
                oldAk: bytesToBase64(result.oldAk),
                newUserSalt: bytesToBase64(result.newUserSalt),
                newKdfVersion: result.newKdfVersion,
                newKdfParams: result.newKdfParams,
                newAk: bytesToBase64(result.newAk),
                newAskBlob: bytesToBase64(result.newAskBlob),
            })
        } catch (error) {
            if (error instanceof ApiException && error.code === 'invalid_credentials') {
                throw new Error('Das aktuelle Master-Passwort ist falsch.')
            }
            throw error
        } finally {
            wipe(result.oldAk, result.newAk)
        }

        this.data.userSalt = result.newUserSalt
        this.data.kdfParams = result.newKdfParams

        await this.passkeysOrThrow().rotateOnPasswordChange(newPassword)
    }

    async loadVaults(): Promise<void> {
        const api = this.requireApi()
        const response = await api.listVaults()
        this.data.vaults = response.vaults
        if (!this.data.activeVaultId && response.vaults.length > 0) {
            await this.selectVault(response.vaults[0]!.vaultId)
        }
    }

    async selectVault(vaultId: string): Promise<void> {
        const api = this.requireApi()
        const vk = this.vaultKeyOrThrow(vaultId)
        const response = await api.listItems(vaultId)
        this.data.itemsByVault.set(vaultId, response.items)

        for (const item of response.items) {
            const plaintext = await decryptItem(vk, vaultId, item.itemId, base64ToBytes(item.blob))
            this.data.decryptedItems.set(item.itemId, plaintext)
        }
        this.data.activeVaultId = vaultId
    }

    async createVault(): Promise<string> {
        const api = this.requireApi()
        const ask = this.askOrThrow()
        const vaultId = randomId()
        const { vkBlob, vk } = await buildNewVault(ask, vaultId)
        await api.createVault({ vaultId, vkBlob: bytesToBase64(vkBlob) })
        this.data.vaultKeys.set(vaultId, vk)
        await this.loadVaults()
        await this.selectVault(vaultId)
        return vaultId
    }

    async deleteVault(vaultId: string): Promise<void> {
        const api = this.requireApi()
        await api.deleteVault(vaultId)
        this.data.vaults = this.data.vaults.filter((v) => v.vaultId !== vaultId)
        this.data.itemsByVault.delete(vaultId)
        const vk = this.data.vaultKeys.get(vaultId)
        if (vk) wipe(vk)
        this.data.vaultKeys.delete(vaultId)
        if (this.data.activeVaultId === vaultId) {
            this.data.activeVaultId = null
        }
    }

    /** Einträge des aktiven Tresors, neuester zuerst (Abschnitt 18.1). */
    listActiveVaultItems(): VaultItemSummary[] {
        const vaultId = this.data.activeVaultId
        if (!vaultId) return []
        return this.summariesNewestFirst([[vaultId, this.data.itemsByVault.get(vaultId) ?? []]])
    }

    /**
     * Alle entschlüsselten Items über alle geladenen Tresore (für domain-basiertes
     * Autofill-Matching), neuester zuerst — Vorschläge erscheinen damit von neu nach alt
     * (Abschnitt 18.1).
     */
    listAllDecryptedItems(): VaultItemSummary[] {
        return this.summariesNewestFirst([...this.data.itemsByVault.entries()])
    }

    private summariesNewestFirst(vaults: Array<[string, ItemDto[]]>): VaultItemSummary[] {
        const result: VaultItemSummary[] = []
        for (const [vaultId, items] of vaults) {
            for (const dto of items) {
                const plaintext = this.data.decryptedItems.get(dto.itemId)
                if (!plaintext) continue
                const { createdAt, updatedAt } = resolveItemTimestamps(plaintext, dto)
                result.push({ itemId: dto.itemId, vaultId, item: plaintext, createdAt, updatedAt })
            }
        }
        return result.sort((a, b) => b.updatedAt - a.updatedAt || a.item.title.localeCompare(b.item.title, 'de'))
    }

    /**
     * `plainUrl` wird nur gesendet, wenn der Aufrufer (background/index.ts) die
     * "Passwörter immer bereitstellen"-Option (Abschnitt 14) aktiv weiß — die Session selbst kennt
     * die Einstellung nicht, um Settings-Zugriff nicht in die Krypto-/API-Schicht zu ziehen.
     */
    /**
     * Abschnitt 14 ("Passwörter immer bereitstellen"): prüft über `items/lookup`, ob für eine
     * Domain ein Eintrag existiert — funktioniert unabhängig vom Sperrzustand, solange die
     * Erweiterung gegenüber dem Server authentifiziert ist (`this.api` wird in `configure()`
     * gesetzt, nicht erst beim Entsperren). Liefert niemals Iteminhalte, nur ob ein Treffer
     * existiert.
     */
    async hasLockedMatchForDomain(plainUrl: string): Promise<boolean> {
        if (!this.api || !plainUrl) return false
        try {
            const response = await this.api.lookupItemsByUrl(plainUrl)
            return response.matches.length > 0
        } catch {
            return false
        }
    }

    /** Legt einen Eintrag im aktiven Tresor an; Anlege-/Änderungszeitpunkt werden gesetzt (Abschnitt 18.1). */
    async createItem(item: ItemPlaintext, plainUrl = ''): Promise<string> {
        const vaultId = this.requireActiveVaultId()
        const itemId = randomId()
        const now = Date.now()
        const stamped: ItemPlaintext = {
            ...item,
            createdAt: isValidItemTimestamp(item.createdAt) ? item.createdAt : now,
            updatedAt: now,
        }

        await this.writeWithRotationRetry(vaultId, async (vk) => {
            const blob = await encryptItem(vk, vaultId, itemId, stamped)
            const api = this.requireApi()
            await api.createItem(vaultId, { itemId, blob: bytesToBase64(blob), plainUrl })
        })

        this.data.decryptedItems.set(itemId, stamped)
        await this.refreshVaultMetadata(vaultId)
        return itemId
    }

    /**
     * Aktualisiert einen Eintrag in seinem Tresor (nicht zwingend dem aktiven — Autofill-Treffer
     * kommen aus allen Tresoren). `createdAt` bleibt erhalten, fehlt es, wird der
     * Server-Zeitstempel übernommen; `updatedAt` wird neu gesetzt (Abschnitt 18.1).
     */
    async updateItem(itemId: string, item: ItemPlaintext, plainUrl = ''): Promise<void> {
        const vaultId = this.vaultIdOfItem(itemId)
        const dto = (this.data.itemsByVault.get(vaultId) ?? []).find((i) => i.itemId === itemId)
        const previous = this.data.decryptedItems.get(itemId)
        const now = Date.now()
        const createdAt = isValidItemTimestamp(item.createdAt)
            ? item.createdAt
            : previous && isValidItemTimestamp(previous.createdAt)
                ? previous.createdAt
                : dto && dto.createdAt > 0 ? dto.createdAt * 1000 : now
        const stamped: ItemPlaintext = { ...item, createdAt, updatedAt: now }

        await this.writeWithRotationRetry(vaultId, async (vk) => {
            const blob = await encryptItem(vk, vaultId, itemId, stamped)
            const api = this.requireApi()
            await api.updateItem(itemId, { blob: bytesToBase64(blob), plainUrl })
        })

        this.data.decryptedItems.set(itemId, stamped)
        await this.refreshVaultMetadata(vaultId)
    }

    async deleteItem(itemId: string): Promise<void> {
        const api = this.requireApi()
        const vaultId = this.vaultIdOfItem(itemId)
        await api.deleteItem(itemId)
        this.data.decryptedItems.delete(itemId)
        const items = this.data.itemsByVault.get(vaultId) ?? []
        this.data.itemsByVault.set(vaultId, items.filter((i) => i.itemId !== itemId))
    }

    /** Lädt die Metadaten (ohne `blob`) aller Anhänge eines Eintrags neu (Abschnitt 7). */
    async loadAttachments(itemId: string): Promise<AttachmentMetaDto[]> {
        const api = this.requireApi()
        const response = await api.listAttachments(itemId)
        this.data.attachmentsByItem.set(itemId, response.attachments)
        return response.attachments
    }

    /** Liefert die zuletzt geladenen Anhang-Metadaten eines Eintrags aus dem Zwischenspeicher. */
    listAttachments(itemId: string): AttachmentMetaDto[] {
        return this.data.attachmentsByItem.get(itemId) ?? []
    }

    /**
     * Verschlüsselt und lädt einen neuen Dateianhang hoch (Abschnitt 7). Nutzt denselben
     * `vk_rotation_required`-Retry wie Item-Schreibvorgänge (`writeWithRotationRetry()`), da das
     * Encryption-Limit pro VK Items und Anhänge gemeinsam zählt (Abschnitt 8).
     */
    async uploadAttachment(itemId: string, fileName: string, mimeType: string, dataBase64: string): Promise<void> {
        const vaultId = this.requireActiveVaultId()
        const attachmentId = randomId()
        const plaintext: AttachmentPlaintext = {
            schemaVersion: ATTACHMENT_SCHEMA_VERSION,
            fileName,
            mimeType,
            data: dataBase64,
        }

        await this.writeWithRotationRetry(vaultId, async (vk) => {
            const blob = await encryptAttachment(vk, vaultId, itemId, attachmentId, plaintext)
            const api = this.requireApi()
            await api.createAttachment(itemId, { attachmentId, blob: bytesToBase64(blob) })
        })

        await this.loadAttachments(itemId)
    }

    /** Lädt einen Anhang vom Server und entschlüsselt ihn (Abschnitt 7). */
    async downloadAttachment(attachmentId: string, itemId: string): Promise<DownloadedAttachment> {
        const api = this.requireApi()
        const vaultId = this.requireActiveVaultId()
        const vk = this.vaultKeyOrThrow(vaultId)
        const dto = await api.getAttachment(attachmentId)
        const plaintext = await decryptAttachment(vk, vaultId, itemId, attachmentId, base64ToBytes(dto.blob))
        return { fileName: plaintext.fileName, mimeType: plaintext.mimeType, dataBase64: plaintext.data }
    }

    async deleteAttachment(attachmentId: string, itemId: string): Promise<void> {
        const api = this.requireApi()
        await api.deleteAttachment(attachmentId)
        const remaining = (this.data.attachmentsByItem.get(itemId) ?? []).filter((a) => a.attachmentId !== attachmentId)
        this.data.attachmentsByItem.set(itemId, remaining)
    }

    /**
     * Führt einen Schreibvorgang aus; schlägt der Server mit `vk_rotation_required` fehl
     * (Abschnitt 8, VK-Encryption-Limit erreicht), wird zuerst [performVaultKeyRotation] für den
     * gesamten Tresor durchgeführt und der Schreibvorgang danach einmalig wiederholt — Pendant zu
     * `VaultRepository.writeWithRotationRetry()` in der Android-App.
     */
    private async writeWithRotationRetry(vaultId: string, write: (vk: Uint8Array) => Promise<void>): Promise<void> {
        const vk = this.vaultKeyOrThrow(vaultId)
        try {
            await write(vk)
        } catch (error) {
            if (error instanceof ApiException && error.code === 'vk_rotation_required') {
                await this.performVaultKeyRotation(vaultId)
                const rotatedVk = this.vaultKeyOrThrow(vaultId)
                await write(rotatedVk)
                return
            }
            throw error
        }
    }

    /**
     * Sammelt vor der Rotation alle Anhänge aller Items dieses Tresors ein (Abschnitt 8) — der
     * Server verlangt bei `rotate-key`, dass `attachments` exakt die vorhandene Anhang-Menge des
     * Tresors widerspiegelt (`attachment_set_mismatch`), analog zu `items`.
     */
    private async performVaultKeyRotation(vaultId: string): Promise<void> {
        const api = this.requireApi()
        const ask = this.askOrThrow()
        const oldVk = this.vaultKeyOrThrow(vaultId)
        const existingItems = this.data.itemsByVault.get(vaultId) ?? []

        const existingAttachments: Array<{ attachmentId: string; itemId: string; blob: Uint8Array }> = []
        for (const item of existingItems) {
            const metas = await api.listAttachments(item.itemId)
            for (const meta of metas.attachments) {
                const dto = await api.getAttachment(meta.attachmentId)
                existingAttachments.push({ attachmentId: meta.attachmentId, itemId: item.itemId, blob: base64ToBytes(dto.blob) })
            }
        }

        const rotation = await rotateVaultKey(
            ask,
            vaultId,
            oldVk,
            existingItems.map((item) => ({ itemId: item.itemId, blob: base64ToBytes(item.blob) })),
            existingAttachments,
        )

        await api.rotateVaultKey(vaultId, {
            newVkBlob: bytesToBase64(rotation.newVkBlob),
            items: rotation.items.map((entry) => ({ itemId: entry.itemId, blob: bytesToBase64(entry.blob) })),
            attachments: rotation.attachments.map((entry) => ({ attachmentId: entry.attachmentId, blob: bytesToBase64(entry.blob) })),
        })

        wipe(oldVk)
        this.data.vaultKeys.set(vaultId, rotation.newVk)
        await this.selectVault(vaultId)

        for (const item of existingItems) {
            await this.loadAttachments(item.itemId)
        }
    }

    private async refreshVaultMetadata(vaultId: string): Promise<void> {
        const api = this.requireApi()
        const response = await api.listItems(vaultId)
        this.data.itemsByVault.set(vaultId, response.items)
    }

    /** Tresor, zu dem ein Eintrag gehört; ersatzweise der aktive. */
    private vaultIdOfItem(itemId: string): string {
        for (const [vaultId, items] of this.data.itemsByVault.entries()) {
            if (items.some((i) => i.itemId === itemId)) return vaultId
        }
        return this.requireActiveVaultId()
    }

    /** Abschnitt 12: Passkey-Vault-Zugriff für `background/index.ts` — stets über die aktive Session, nie direkt instanziiert. */
    get passkeysReady(): boolean {
        return this.passkeys?.isReady ?? false
    }

    listPasskeysForRp(rpId: string): PasskeyMetadataForRp[] {
        return this.passkeysOrThrow().listCredentialsForRp(rpId)
    }

    /** Für die Passkeys-Verwaltungsansicht im Popup — alle echten Passkeys dieses Kontos, neueste zuerst. */
    listAllPasskeys(): PasskeyMetadataForRp[] {
        return this.passkeysOrThrow().listAllCredentials()
    }

    async createPasskey(
        rpId: string,
        userHandleB64u: string,
        userName: string,
        userDisplayName: string,
        excludeCredentialIds: string[],
        callerOrigin: string,
    ): Promise<CreatedPasskeyResult> {
        return this.passkeysOrThrow().createCredential(rpId, userHandleB64u, userName, userDisplayName, excludeCredentialIds, callerOrigin)
    }

    async signPasskeyAssertion(credentialIdB64u: string, clientDataHash: Uint8Array, callerOrigin: string): Promise<PasskeyAssertionResult> {
        return this.passkeysOrThrow().sign(credentialIdB64u, clientDataHash, callerOrigin)
    }

    async deletePasskey(credentialIdB64u: string): Promise<void> {
        await this.passkeysOrThrow().deleteCredential(credentialIdB64u)
    }

    private passkeysOrThrow(): PasskeySession {
        if (!this.passkeys) {
            throw new Error('Kein Server konfiguriert — Passkey-Tresor ist nicht verfügbar.')
        }
        return this.passkeys
    }

    private vaultKeyOrThrow(vaultId: string): Uint8Array {
        const vk = this.data.vaultKeys.get(vaultId)
        if (!vk) throw new Error(`Kein Vault Key für Tresor ${vaultId} im Speicher — bitte erneut entsperren.`)
        return vk
    }

    private askOrThrow(): Uint8Array {
        if (!this.data.ask) throw new Error('Tresor ist nicht entsperrt.')
        return this.data.ask
    }

    private requireActiveVaultId(): string {
        if (!this.data.activeVaultId) throw new Error('Kein Tresor ausgewählt.')
        return this.data.activeVaultId
    }
}

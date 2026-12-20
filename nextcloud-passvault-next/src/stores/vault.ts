import { defineStore } from 'pinia'
import * as attachmentApi from '../api/attachmentApi'
import * as itemApi from '../api/itemApi'
import { ApiError } from '../api/httpClient'
import * as vaultApi from '../api/vaultApi'
import type { AttachmentMetaDto, ItemDto, VaultDto } from '../api/types'
import {
    buildNewVault,
    decryptAttachment,
    decryptItem,
    decryptVaultName,
    encryptAttachment,
    encryptItem,
    encryptVaultName,
    rotateVaultKey,
} from '../crypto/keyHierarchy'
import type { AttachmentPlaintext, ItemPlaintext } from '../crypto/constants'
import { ATTACHMENT_SCHEMA_VERSION, VAULT_NAME_MAX_LENGTH } from '../crypto/constants'
import { base64ToBytes, bytesToBase64 } from '../crypto/encoding'
import { isValidItemTimestamp } from '../crypto/keyHierarchy'
import type { ItemTimestamps } from '../items/timestamps'
import { compareNewestFirst, resolveItemTimestamps } from '../items/timestamps'
import { useSessionStore } from './session'

/** Entschlüsselter Eintrag samt Herkunft und Zeitstempeln (Abschnitt 18.1). */
export interface ItemEntry {
    itemId: string
    vaultId: string
    item: ItemPlaintext
    timestamps: ItemTimestamps
}

interface VaultState {
    vaults: VaultDto[]
    activeVaultId: string | null
    /** Entschlüsselte Tresor-Namen (Abschnitt 15), nur im RAM. */
    vaultNames: Record<string, string>
    itemsByVault: Record<string, ItemDto[]>
    decryptedItems: Record<string, ItemPlaintext>
    attachmentsByItem: Record<string, AttachmentMetaDto[]>
    loading: boolean
    errorMessage: string
}

/**
 * Lädt Tresore und Einträge über die API und entschlüsselt sie sofort clientseitig mit den im
 * `session`-Store gehaltenen Schlüsseln (Abschnitt 5/7). Enthält niemals Logik, die
 * Klartext-Felder an den Server sendet — jeder Schreibpfad geht über `encryptItem()`, bevor er
 * die API erreicht.
 */
export const useVaultStore = defineStore('vault', {
    state: (): VaultState => ({
        vaults: [],
        activeVaultId: null,
        vaultNames: {},
        itemsByVault: {},
        decryptedItems: {},
        attachmentsByItem: {},
        loading: false,
        errorMessage: '',
    }),

    getters: {
        activeItems(state): ItemPlaintext[] {
            if (!state.activeVaultId) {
                return []
            }
            const items = state.itemsByVault[state.activeVaultId] ?? []
            return items.map((item) => state.decryptedItems[item.itemId]).filter((item): item is ItemPlaintext => !!item)
        },

        /**
         * Entschlüsselte Einträge eines Tresors, neuester zuerst (Abschnitt 18.1: Sortierung nach
         * Änderungszeitpunkt). Einträge, die nicht entschlüsselt werden konnten, fehlen.
         */
        entriesForVault(state): (vaultId: string) => ItemEntry[] {
            return (vaultId: string): ItemEntry[] => {
                const entries: ItemEntry[] = []
                for (const dto of state.itemsByVault[vaultId] ?? []) {
                    const item = state.decryptedItems[dto.itemId]
                    if (item) {
                        entries.push({ itemId: dto.itemId, vaultId, item, timestamps: resolveItemTimestamps(item, dto) })
                    }
                }
                return entries.sort(compareNewestFirst)
            }
        },

        /** Alle bereits geladenen Einträge über alle Tresore, neuester zuerst. */
        allLoadedEntries(): ItemEntry[] {
            return this.vaults.flatMap((vault) => this.entriesForVault(vault.vaultId)).sort(compareNewestFirst)
        },

        /** Anzeigename eines Tresors; ohne vergebenen Namen ein Ersatzname aus Position + ID. */
        vaultDisplayName(state): (vaultId: string) => string {
            return (vaultId: string): string => {
                const name = state.vaultNames[vaultId]
                if (name) {
                    return name
                }
                const index = state.vaults.findIndex((v) => v.vaultId === vaultId)
                return index === 0 ? 'Mein Tresor' : `Tresor ${vaultId.slice(0, 8)}`
            }
        },
    },

    actions: {
        async loadVaults(): Promise<void> {
            this.loading = true
            try {
                const response = await vaultApi.listVaults()
                this.vaults = response.vaults
                await this.decryptVaultNames()
                if (!this.activeVaultId && this.vaults.length > 0) {
                    const first = this.vaults[0]
                    if (first) {
                        await this.selectVault(first.vaultId)
                    }
                }
            } finally {
                this.loading = false
            }
        },

        async selectVault(vaultId: string): Promise<void> {
            const session = useSessionStore()
            const vk = session.vaultKeys[vaultId]
            if (!vk) {
                throw new Error(`Kein Vault Key für Tresor ${vaultId} im Speicher — bitte erneut entsperren.`)
            }

            this.activeVaultId = vaultId
            this.loading = true
            try {
                await this.loadVaultItems(vaultId)
            } finally {
                this.loading = false
            }
        },

        /**
         * Lädt und entschlüsselt die Einträge eines Tresors, ohne die Auswahl zu ändern. Ein
         * einzelner nicht entschlüsselbarer Eintrag (manipulierter Blob) wird übersprungen, statt
         * den ganzen Tresor unlesbar zu machen.
         */
        async loadVaultItems(vaultId: string): Promise<void> {
            const session = useSessionStore()
            const vk = this.requireVaultKey(session, vaultId)
            const response = await itemApi.listItems(vaultId)
            const previousIds = (this.itemsByVault[vaultId] ?? []).map((item) => item.itemId)
            for (const itemId of previousIds) {
                delete this.decryptedItems[itemId]
            }
            this.itemsByVault[vaultId] = response.items
            for (const item of response.items) {
                try {
                    this.decryptedItems[item.itemId] = await decryptItem(vk, vaultId, item.itemId, item.blob)
                } catch {
                    // übersprungen
                }
            }
        },

        /**
         * Lädt die Einträge aller Tresore, für die ein Vault Key im Speicher liegt — Grundlage
         * der Dubletten-Erkennung über alle Tresore hinweg (Abschnitt 18.3).
         */
        async loadAllVaultItems(): Promise<void> {
            const session = useSessionStore()
            this.loading = true
            try {
                for (const vault of this.vaults) {
                    if (session.vaultKeys[vault.vaultId]) {
                        await this.loadVaultItems(vault.vaultId)
                    }
                }
            } finally {
                this.loading = false
            }
        },

        /**
         * Entschlüsselt alle vorhandenen `nameBlob`s (Abschnitt 15) mit dem ASK. Ein nicht
         * entschlüsselbarer Name (manipulierter Blob) wird verworfen statt den ganzen Ladevorgang
         * abzubrechen — der Tresor erscheint dann mit Ersatznamen.
         */
        async decryptVaultNames(): Promise<void> {
            const session = useSessionStore()
            if (!session.ask) {
                return
            }
            const names: Record<string, string> = {}
            for (const vault of this.vaults) {
                if (!vault.nameBlob) {
                    continue
                }
                try {
                    names[vault.vaultId] = await decryptVaultName(session.ask, vault.vaultId, vault.nameBlob)
                } catch {
                    // Ersatzname über vaultDisplayName
                }
            }
            this.vaultNames = names
        },

        normalizeVaultName(name: string): string {
            const trimmed = name.trim()
            if (!trimmed) {
                throw new Error('Der Tresor-Name darf nicht leer sein.')
            }
            if (trimmed.length > VAULT_NAME_MAX_LENGTH) {
                throw new Error(`Der Tresor-Name darf höchstens ${VAULT_NAME_MAX_LENGTH} Zeichen lang sein.`)
            }
            return trimmed
        },

        /**
         * Benennt einen Tresor um (Abschnitt 15): nur der ASK-verschlüsselte Name wird ersetzt,
         * `vaultId`, VK, Einträge und Anhänge bleiben unverändert.
         */
        async renameVault(vaultId: string, name: string): Promise<void> {
            const session = useSessionStore()
            if (!session.ask) {
                throw new Error('Tresor ist nicht entsperrt.')
            }
            const normalized = this.normalizeVaultName(name)
            const nameBlob = await encryptVaultName(session.ask, vaultId, normalized)
            const response = await vaultApi.renameVault(vaultId, nameBlob)
            const vault = this.vaults.find((v) => v.vaultId === vaultId)
            if (vault) {
                vault.nameBlob = response.nameBlob
                vault.updatedAt = response.updatedAt
            }
            this.vaultNames[vaultId] = normalized
        },

        async createVault(name: string): Promise<string> {
            const session = useSessionStore()
            if (!session.ask) {
                throw new Error('Tresor ist nicht entsperrt.')
            }

            const normalized = this.normalizeVaultName(name)
            const vaultId = crypto.randomUUID()
            const { vkBlob, vk } = await buildNewVault(session.ask, vaultId)
            const nameBlob = await encryptVaultName(session.ask, vaultId, normalized)
            await vaultApi.createVault(vaultId, vkBlob, nameBlob)
            session.registerVaultKey(vaultId, vk)
            this.vaultNames[vaultId] = normalized
            await this.loadVaultsOnly()
            await this.selectVault(vaultId)
            return vaultId
        },

        async loadVaultsOnly(): Promise<void> {
            const response = await vaultApi.listVaults()
            this.vaults = response.vaults
            await this.decryptVaultNames()
        },

        async deleteVault(vaultId: string): Promise<void> {
            await vaultApi.deleteVault(vaultId)
            this.vaults = this.vaults.filter((v) => v.vaultId !== vaultId)
            delete this.itemsByVault[vaultId]
            delete this.vaultNames[vaultId]
            if (this.activeVaultId === vaultId) {
                this.activeVaultId = null
            }
        },

        /**
         * Legt einen Eintrag im aktiven Tresor an. Anlege- und Änderungszeitpunkt werden
         * verschlüsselt im Eintrag gesetzt (Abschnitt 18.1).
         */
        async createItem(item: ItemPlaintext): Promise<void> {
            const vaultId = this.requireActiveVaultId()
            const itemId = crypto.randomUUID()
            const now = Date.now()
            const stamped: ItemPlaintext = {
                ...item,
                createdAt: isValidItemTimestamp(item.createdAt) ? item.createdAt : now,
                updatedAt: now,
            }

            await this.writeWithRotationRetry(vaultId, async (currentVk) => {
                const blob = await encryptItem(currentVk, vaultId, itemId, stamped)
                await itemApi.createItem(vaultId, itemId, blob)
            })

            this.decryptedItems[itemId] = stamped
            await this.refreshVaultMetadata(vaultId)
        },

        /**
         * Aktualisiert einen Eintrag in seinem Tresor (nicht zwingend dem aktiven). Der
         * Anlegezeitpunkt bleibt erhalten — fehlt er im Eintrag, wird der Server-Zeitstempel
         * übernommen und damit ab jetzt verschlüsselt mitgeführt; `updatedAt` wird neu gesetzt.
         */
        async updateItem(itemId: string, item: ItemPlaintext): Promise<void> {
            const vaultId = this.requireVaultIdOfItem(itemId)
            const dto = (this.itemsByVault[vaultId] ?? []).find((i) => i.itemId === itemId)
            const now = Date.now()
            const previous = this.decryptedItems[itemId]
            const createdAt = isValidItemTimestamp(item.createdAt)
                ? item.createdAt
                : previous && isValidItemTimestamp(previous.createdAt)
                    ? previous.createdAt
                    : dto && dto.createdAt > 0 ? dto.createdAt * 1000 : now
            const stamped: ItemPlaintext = { ...item, createdAt, updatedAt: now }

            await this.writeWithRotationRetry(vaultId, async (currentVk) => {
                const blob = await encryptItem(currentVk, vaultId, itemId, stamped)
                await itemApi.updateItem(itemId, blob)
            })

            this.decryptedItems[itemId] = stamped
            await this.refreshVaultMetadata(vaultId)
        },

        async deleteItem(itemId: string): Promise<void> {
            await itemApi.deleteItem(itemId)
            this.forgetItems([itemId])
        },

        /**
         * Sammel-Löschen (Abschnitt 18.2) über beliebige Tresore: teilt große Mengen in Aufrufe zu
         * höchstens `BATCH_DELETE_MAX_ITEMS` IDs auf. Bricht ein Aufruf ab, bleiben die bereits
         * gelöschten Einträge gelöscht und werden aus dem Speicher entfernt, bevor der Fehler
         * weitergereicht wird. `onProgress` meldet die Zahl der bisher verarbeiteten IDs.
         */
        async deleteItems(itemIds: string[], onProgress?: (done: number, total: number) => void): Promise<number> {
            const unique = [...new Set(itemIds)]
            let deletedCount = 0
            for (let offset = 0; offset < unique.length; offset += itemApi.BATCH_DELETE_MAX_ITEMS) {
                const chunk = unique.slice(offset, offset + itemApi.BATCH_DELETE_MAX_ITEMS)
                const response = await itemApi.batchDeleteItems(chunk)
                // Auch `notFound` vergessen: diese Einträge existieren auf dem Server nicht (mehr).
                this.forgetItems([...response.deleted, ...response.notFound])
                deletedCount += response.deleted.length
                onProgress?.(Math.min(offset + chunk.length, unique.length), unique.length)
            }
            return deletedCount
        },

        /** Entfernt Einträge samt Anhang-Metadaten aus dem lokalen Zustand. */
        forgetItems(itemIds: string[]): void {
            const removed = new Set(itemIds)
            for (const itemId of itemIds) {
                delete this.decryptedItems[itemId]
                delete this.attachmentsByItem[itemId]
            }
            for (const vaultId of Object.keys(this.itemsByVault)) {
                const items = this.itemsByVault[vaultId] ?? []
                if (items.some((i) => removed.has(i.itemId))) {
                    this.itemsByVault[vaultId] = items.filter((i) => !removed.has(i.itemId))
                }
            }
        },

        async loadAttachments(itemId: string): Promise<void> {
            const response = await attachmentApi.listAttachments(itemId)
            this.attachmentsByItem[itemId] = response.attachments
        },

        /**
         * Verschlüsselt eine lokale Datei mit dem VK des Eintrags-Tresors und lädt sie als neuen Anhang hoch
         * (Abschnitt 7). Nutzt denselben `vk_rotation_required`-Retry wie Item-Schreibvorgänge,
         * da Anhänge ebenfalls gegen `VK_ENCRYPTION_LIMIT` zählen.
         */
        async uploadAttachment(itemId: string, file: File): Promise<void> {
            const vaultId = this.requireVaultIdOfItem(itemId)
            const attachmentId = crypto.randomUUID()
            const data = new Uint8Array(await file.arrayBuffer()) as Uint8Array<ArrayBuffer>

            const plaintext: AttachmentPlaintext = {
                schemaVersion: ATTACHMENT_SCHEMA_VERSION,
                fileName: file.name,
                mimeType: file.type || 'application/octet-stream',
                data: bytesToBase64(data),
            }

            await this.writeWithRotationRetry(vaultId, async (currentVk) => {
                const blob = await encryptAttachment(currentVk, vaultId, itemId, attachmentId, plaintext)
                await attachmentApi.createAttachment(itemId, attachmentId, blob)
            })

            await this.loadAttachments(itemId)
        },

        /** Lädt einen Anhang herunter und entschlüsselt ihn zu einer herunterladbaren Datei. */
        async downloadAttachment(attachmentId: string, itemId: string): Promise<{ fileName: string; mimeType: string; bytes: Uint8Array<ArrayBuffer> }> {
            const session = useSessionStore()
            const vaultId = this.requireVaultIdOfItem(itemId)
            const vk = this.requireVaultKey(session, vaultId)

            const dto = await attachmentApi.getAttachment(attachmentId)
            const plaintext = await decryptAttachment(vk, vaultId, itemId, attachmentId, dto.blob)

            return {
                fileName: plaintext.fileName,
                mimeType: plaintext.mimeType,
                bytes: base64ToBytes(plaintext.data),
            }
        },

        async deleteAttachment(attachmentId: string, itemId: string): Promise<void> {
            await attachmentApi.deleteAttachment(attachmentId)
            this.attachmentsByItem[itemId] = (this.attachmentsByItem[itemId] ?? []).filter(
                (a) => a.attachmentId !== attachmentId,
            )
        },

        /**
         * Führt einen Schreibvorgang aus; schlägt der Server mit `vk_rotation_required` fehl
         * (Abschnitt 8, `CryptoService::VK_ENCRYPTION_LIMIT` erreicht), wird zuerst
         * `rotateVaultKey()` für den gesamten Tresor durchgeführt und der Schreibvorgang danach
         * einmalig wiederholt.
         */
        async writeWithRotationRetry(vaultId: string, write: (vk: Uint8Array<ArrayBuffer>) => Promise<void>): Promise<void> {
            const session = useSessionStore()
            const vk = this.requireVaultKey(session, vaultId)

            try {
                await write(vk)
            } catch (error) {
                if (error instanceof ApiError && error.code === 'vk_rotation_required') {
                    await this.performVaultKeyRotation(vaultId)
                    const rotatedVk = this.requireVaultKey(session, vaultId)
                    await write(rotatedVk)
                    return
                }
                throw error
            }
        },

        async performVaultKeyRotation(vaultId: string): Promise<void> {
            const session = useSessionStore()
            if (!session.ask) {
                throw new Error('Tresor ist nicht entsperrt.')
            }
            const oldVk = this.requireVaultKey(session, vaultId)
            const existingItems = this.itemsByVault[vaultId] ?? []

            const existingAttachments: Array<{ attachmentId: string; itemId: string; blob: string }> = []
            for (const item of existingItems) {
                const metas = (await attachmentApi.listAttachments(item.itemId)).attachments
                for (const meta of metas) {
                    const dto = await attachmentApi.getAttachment(meta.attachmentId)
                    existingAttachments.push({ attachmentId: meta.attachmentId, itemId: item.itemId, blob: dto.blob })
                }
            }

            const rotation = await rotateVaultKey(
                session.ask,
                vaultId,
                oldVk,
                existingItems.map((item) => ({ itemId: item.itemId, blob: item.blob })),
                existingAttachments,
            )

            await vaultApi.rotateVaultKey(vaultId, rotation.newVkBlob, rotation.items, rotation.attachments)
            session.registerVaultKey(vaultId, rotation.newVk)
            await this.selectVault(vaultId)
        },

        async refreshActiveVaultMetadata(): Promise<void> {
            if (!this.activeVaultId) {
                return
            }
            await this.refreshVaultMetadata(this.activeVaultId)
        },

        /** Lädt nur die Metadaten (IDs, Blobs, Server-Zeitstempel) eines Tresors neu, ohne neu zu entschlüsseln. */
        async refreshVaultMetadata(vaultId: string): Promise<void> {
            const response = await itemApi.listItems(vaultId)
            this.itemsByVault[vaultId] = response.items
        },

        requireVaultIdOfItem(itemId: string): string {
            for (const [vaultId, items] of Object.entries(this.itemsByVault)) {
                if (items.some((i) => i.itemId === itemId)) {
                    return vaultId
                }
            }
            return this.requireActiveVaultId()
        },

        requireActiveVaultId(): string {
            if (!this.activeVaultId) {
                throw new Error('Kein Tresor ausgewählt.')
            }
            return this.activeVaultId
        },

        requireVaultKey(session: ReturnType<typeof useSessionStore>, vaultId: string): Uint8Array<ArrayBuffer> {
            const vk = session.vaultKeys[vaultId]
            if (!vk) {
                throw new Error(`Kein Vault Key für Tresor ${vaultId} im Speicher — bitte erneut entsperren.`)
            }
            return vk
        },
    },
})

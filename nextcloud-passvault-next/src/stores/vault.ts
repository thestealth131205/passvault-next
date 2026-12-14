import { defineStore } from 'pinia'
import * as itemApi from '../api/itemApi'
import { ApiError } from '../api/httpClient'
import * as vaultApi from '../api/vaultApi'
import type { ItemDto, VaultDto } from '../api/types'
import { buildNewVault, decryptItem, encryptItem, rotateVaultKey } from '../crypto/keyHierarchy'
import type { ItemPlaintext } from '../crypto/constants'
import { useSessionStore } from './session'

interface VaultState {
    vaults: VaultDto[]
    activeVaultId: string | null
    itemsByVault: Record<string, ItemDto[]>
    decryptedItems: Record<string, ItemPlaintext>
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
        itemsByVault: {},
        decryptedItems: {},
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
    },

    actions: {
        async loadVaults(): Promise<void> {
            this.loading = true
            try {
                const response = await vaultApi.listVaults()
                this.vaults = response.vaults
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
                const response = await itemApi.listItems(vaultId)
                this.itemsByVault[vaultId] = response.items
                for (const item of response.items) {
                    this.decryptedItems[item.itemId] = await decryptItem(vk, vaultId, item.itemId, item.blob)
                }
            } finally {
                this.loading = false
            }
        },

        async createVault(): Promise<string> {
            const session = useSessionStore()
            if (!session.ask) {
                throw new Error('Tresor ist nicht entsperrt.')
            }

            const vaultId = crypto.randomUUID()
            const { vkBlob, vk } = await buildNewVault(session.ask, vaultId)
            await vaultApi.createVault(vaultId, vkBlob)
            session.registerVaultKey(vaultId, vk)
            await this.loadVaultsOnly()
            await this.selectVault(vaultId)
            return vaultId
        },

        async loadVaultsOnly(): Promise<void> {
            const response = await vaultApi.listVaults()
            this.vaults = response.vaults
        },

        async deleteVault(vaultId: string): Promise<void> {
            await vaultApi.deleteVault(vaultId)
            this.vaults = this.vaults.filter((v) => v.vaultId !== vaultId)
            delete this.itemsByVault[vaultId]
            if (this.activeVaultId === vaultId) {
                this.activeVaultId = null
            }
        },

        async createItem(item: ItemPlaintext): Promise<void> {
            const vaultId = this.requireActiveVaultId()
            const itemId = crypto.randomUUID()

            await this.writeWithRotationRetry(vaultId, async (currentVk) => {
                const blob = await encryptItem(currentVk, vaultId, itemId, item)
                await itemApi.createItem(vaultId, itemId, blob)
            })

            this.decryptedItems[itemId] = item
            await this.refreshActiveVaultMetadata()
        },

        async updateItem(itemId: string, item: ItemPlaintext): Promise<void> {
            const vaultId = this.requireActiveVaultId()

            await this.writeWithRotationRetry(vaultId, async (currentVk) => {
                const blob = await encryptItem(currentVk, vaultId, itemId, item)
                await itemApi.updateItem(itemId, blob)
            })

            this.decryptedItems[itemId] = item
            await this.refreshActiveVaultMetadata()
        },

        async deleteItem(itemId: string): Promise<void> {
            const vaultId = this.requireActiveVaultId()
            await itemApi.deleteItem(itemId)
            delete this.decryptedItems[itemId]
            this.itemsByVault[vaultId] = (this.itemsByVault[vaultId] ?? []).filter((i) => i.itemId !== itemId)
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

            const rotation = await rotateVaultKey(
                session.ask,
                vaultId,
                oldVk,
                existingItems.map((item) => ({ itemId: item.itemId, blob: item.blob })),
            )

            await vaultApi.rotateVaultKey(vaultId, rotation.newVkBlob, rotation.items)
            session.registerVaultKey(vaultId, rotation.newVk)
            await this.selectVault(vaultId)
        },

        async refreshActiveVaultMetadata(): Promise<void> {
            if (!this.activeVaultId) {
                return
            }
            const response = await itemApi.listItems(this.activeVaultId)
            this.itemsByVault[this.activeVaultId] = response.items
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

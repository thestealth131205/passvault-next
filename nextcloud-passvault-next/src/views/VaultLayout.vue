<template>
    <div class="passvault-layout">
        <aside class="passvault-sidebar">
            <h3>Tresore</h3>
            <ul class="passvault-sidebar__list">
                <li
                    v-for="v in vaultStore.vaults"
                    :key="v.vaultId"
                    :class="{ 'passvault-sidebar__item--active': v.vaultId === vaultStore.activeVaultId }"
                    class="passvault-sidebar__item"
                    @click="onSelectVault(v.vaultId)"
                >
                    {{ shortVaultLabel(v.vaultId) }}
                    <span class="passvault-sidebar__count">{{ (vaultStore.itemsByVault[v.vaultId] ?? []).length }}</span>
                </li>
            </ul>
            <NcButton variant="secondary" @click="onCreateVault">Neuer Tresor</NcButton>
            <NcButton variant="tertiary" @click="changePasswordOpen = true">Master-Passwort ändern</NcButton>
            <NcButton variant="tertiary" @click="onLock">Sperren</NcButton>
            <p v-if="errorMessage" class="passvault-layout__error">{{ errorMessage }}</p>
        </aside>

        <main class="passvault-main">
            <div class="passvault-main__header">
                <h2>Einträge</h2>
                <div class="passvault-main__header-actions">
                    <NcButton variant="secondary" :disabled="!vaultStore.activeVaultId" @click="importOpen = true">
                        Importieren
                    </NcButton>
                    <NcButton variant="primary" :disabled="!vaultStore.activeVaultId" @click="onNewItem">
                        Neuer Eintrag
                    </NcButton>
                </div>
            </div>

            <p v-if="vaultStore.loading">Lade …</p>
            <p v-else-if="vaultStore.activeItems.length === 0" class="passvault-main__empty">
                Dieser Tresor enthält noch keine Einträge.
            </p>

            <div v-else class="passvault-item-list">
                <ItemCard
                    v-for="(entry, index) in activeItemEntries"
                    :key="entry.itemId"
                    :item="entry.item"
                    @edit="onEditItem(entry.itemId, entry.item)"
                    @delete="onDeleteItem(entry.itemId)"
                />
            </div>
        </main>

        <ItemEditorDialog
            v-if="editorOpen"
            :initial="editorInitial"
            :saving="editorSaving"
            :item-id="editingItemId"
            @close="editorOpen = false"
            @save="onSaveItem"
        />

        <ChangePasswordDialog v-if="changePasswordOpen" @close="changePasswordOpen = false" />

        <ImportDialog v-if="importOpen" @close="importOpen = false" />
    </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import NcButton from '@nextcloud/vue/components/NcButton'
import ChangePasswordDialog from '../components/ChangePasswordDialog.vue'
import ImportDialog from '../components/ImportDialog.vue'
import ItemCard from '../components/ItemCard.vue'
import ItemEditorDialog from '../components/ItemEditorDialog.vue'
import type { ItemPlaintext } from '../crypto/constants'
import { useSessionStore } from '../stores/session'
import { useVaultStore } from '../stores/vault'

const session = useSessionStore()
const vaultStore = useVaultStore()

const errorMessage = ref('')
const changePasswordOpen = ref(false)
const importOpen = ref(false)
const editorOpen = ref(false)
const editorSaving = ref(false)
const editorInitial = ref<ItemPlaintext | null>(null)
const editingItemId = ref<string | null>(null)

void vaultStore.loadVaults().catch((error: unknown) => {
    errorMessage.value = error instanceof Error ? error.message : 'Tresore konnten nicht geladen werden.'
})

const activeItemEntries = computed(() => {
    const vaultId = vaultStore.activeVaultId
    if (!vaultId) {
        return []
    }
    return (vaultStore.itemsByVault[vaultId] ?? [])
        .map((dto) => ({ itemId: dto.itemId, item: vaultStore.decryptedItems[dto.itemId] }))
        .filter((entry): entry is { itemId: string; item: ItemPlaintext } => !!entry.item)
})

function shortVaultLabel(vaultId: string): string {
    return vaultId.slice(0, 8)
}

async function onSelectVault(vaultId: string): Promise<void> {
    errorMessage.value = ''
    try {
        await vaultStore.selectVault(vaultId)
    } catch (error) {
        errorMessage.value = error instanceof Error ? error.message : 'Tresor konnte nicht geöffnet werden.'
    }
}

async function onCreateVault(): Promise<void> {
    errorMessage.value = ''
    try {
        await vaultStore.createVault()
    } catch (error) {
        errorMessage.value = error instanceof Error ? error.message : 'Tresor konnte nicht angelegt werden.'
    }
}

function onLock(): void {
    session.lock()
}

function onNewItem(): void {
    editingItemId.value = null
    editorInitial.value = null
    editorOpen.value = true
}

function onEditItem(itemId: string, item: ItemPlaintext): void {
    editingItemId.value = itemId
    editorInitial.value = item
    editorOpen.value = true
}

async function onSaveItem(item: ItemPlaintext): Promise<void> {
    editorSaving.value = true
    errorMessage.value = ''
    try {
        if (editingItemId.value) {
            await vaultStore.updateItem(editingItemId.value, item)
        } else {
            await vaultStore.createItem(item)
        }
        editorOpen.value = false
    } catch (error) {
        errorMessage.value = error instanceof Error ? error.message : 'Eintrag konnte nicht gespeichert werden.'
    } finally {
        editorSaving.value = false
    }
}

async function onDeleteItem(itemId: string): Promise<void> {
    errorMessage.value = ''
    try {
        await vaultStore.deleteItem(itemId)
    } catch (error) {
        errorMessage.value = error instanceof Error ? error.message : 'Eintrag konnte nicht gelöscht werden.'
    }
}
</script>

<style scoped>
.passvault-layout {
    display: flex;
    gap: 24px;
}

.passvault-sidebar {
    width: 220px;
    flex-shrink: 0;
    display: flex;
    flex-direction: column;
    gap: 8px;
}

.passvault-sidebar__list {
    list-style: none;
    margin: 0;
    padding: 0;
}

.passvault-sidebar__item {
    display: flex;
    justify-content: space-between;
    padding: 8px 12px;
    border-radius: var(--border-radius);
    cursor: pointer;
}

.passvault-sidebar__item:hover {
    background: var(--color-background-hover);
}

.passvault-sidebar__item--active {
    background: var(--color-primary-element-light);
}

.passvault-sidebar__count {
    color: var(--color-text-maxcontrast);
}

.passvault-layout__error {
    color: var(--color-error);
}

.passvault-main {
    flex: 1;
}

.passvault-main__header {
    display: flex;
    justify-content: space-between;
    align-items: center;
}

.passvault-main__empty {
    color: var(--color-text-maxcontrast);
}

.passvault-main__header-actions {
    display: flex;
    gap: 8px;
}

.passvault-item-list {
    border: 1px solid var(--color-border);
    border-radius: var(--border-radius);
}
</style>

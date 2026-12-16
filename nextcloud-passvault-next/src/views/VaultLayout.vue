<template>
    <NcContent app-name="passvault_next">
        <NcAppNavigation aria-label="Tresore">
            <template #list>
                <NcAppNavigationItem
                    v-for="v in vaultStore.vaults"
                    :key="v.vaultId"
                    :name="shortVaultLabel(v.vaultId)"
                    icon="icon-category-security"
                    :active="v.vaultId === vaultStore.activeVaultId"
                    @click="onSelectVault(v.vaultId)"
                >
                    <template #counter>
                        {{ (vaultStore.itemsByVault[v.vaultId] ?? []).length }}
                    </template>
                </NcAppNavigationItem>
            </template>

            <template #footer>
                <ul class="passvault-nav-footer">
                    <NcAppNavigationItem name="Neuer Tresor" icon="icon-add" @click="onCreateVault" />
                    <NcAppNavigationItem name="Master-Passwort ändern" icon="icon-password" @click="changePasswordOpen = true" />
                    <NcAppNavigationItem name="Sperren" icon="icon-close" @click="onLock" />
                </ul>
                <p v-if="errorMessage" class="passvault-layout__error">{{ errorMessage }}</p>
            </template>
        </NcAppNavigation>

        <NcAppContent>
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

            <div class="passvault-main__search">
                <NcTextField
                    :value="searchQuery"
                    label="Suche nach URL oder Benutzername"
                    placeholder="Suche nach URL oder Benutzername …"
                    trailing-button-icon="close"
                    :show-trailing-button="searchQuery.length > 0"
                    @update:value="searchQuery = $event"
                    @trailing-button-click="searchQuery = ''"
                />
            </div>

            <p v-if="vaultStore.loading" class="passvault-main__empty">Lade …</p>
            <p v-else-if="vaultStore.activeItems.length === 0" class="passvault-main__empty">
                Dieser Tresor enthält noch keine Einträge.
            </p>
            <p v-else-if="filteredItemEntries.length === 0" class="passvault-main__empty">
                Keine Einträge gefunden.
            </p>

            <div v-else class="passvault-item-list">
                <ItemCard
                    v-for="entry in filteredItemEntries"
                    :key="entry.itemId"
                    :item="entry.item"
                    @edit="onEditItem(entry.itemId, entry.item)"
                    @delete="onDeleteItem(entry.itemId)"
                />
            </div>
        </NcAppContent>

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
    </NcContent>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import NcAppContent from '@nextcloud/vue/components/NcAppContent'
import NcAppNavigation from '@nextcloud/vue/components/NcAppNavigation'
import NcAppNavigationItem from '@nextcloud/vue/components/NcAppNavigationItem'
import NcButton from '@nextcloud/vue/components/NcButton'
import NcContent from '@nextcloud/vue/components/NcContent'
import NcTextField from '@nextcloud/vue/components/NcTextField'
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
const searchQuery = ref('')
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

const filteredItemEntries = computed(() => {
    const query = searchQuery.value.trim().toLowerCase()
    if (!query) {
        return activeItemEntries.value
    }
    return activeItemEntries.value.filter(
        (entry) =>
            entry.item.title.toLowerCase().includes(query) ||
            entry.item.username.toLowerCase().includes(query) ||
            entry.item.url.toLowerCase().includes(query),
    )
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
.passvault-nav-footer {
    list-style: none;
    margin: 0;
    padding: 0;
}

.passvault-layout__error {
    padding: 8px 16px;
    color: var(--color-error);
}

.passvault-main__header {
    display: flex;
    justify-content: space-between;
    align-items: center;
    padding: 16px 16px 0;
}

.passvault-main__search {
    padding: 8px 16px 0;
    max-width: 400px;
}

.passvault-main__empty {
    padding: 0 16px;
    color: var(--color-text-maxcontrast);
}

.passvault-main__header-actions {
    display: flex;
    gap: 8px;
}

.passvault-item-list {
    margin: 16px;
    border: 1px solid var(--color-border);
    border-radius: var(--border-radius);
}
</style>

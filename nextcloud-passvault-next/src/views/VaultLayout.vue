<template>
    <NcContent app-name="passvault_next">
        <NcAppNavigation aria-label="PassVault Navigation">
            <template #list>
                <NcAppNavigationCaption name="Tresore" />
                <NcAppNavigationItem
                    v-for="v in vaultStore.vaults"
                    :key="v.vaultId"
                    :name="vaultStore.vaultDisplayName(v.vaultId)"
                    :active="v.vaultId === vaultStore.activeVaultId && activeCategory === 'all'"
                    @click="onSelectVault(v.vaultId)">
                    <template #icon>
                        <NcIconSvgWrapper :path="mdiSafe" />
                    </template>
                    <template #counter>
                        <NcCounterBubble :count="(vaultStore.itemsByVault[v.vaultId] ?? []).length" />
                    </template>
                    <template #actions>
                        <NcActionButton close-after-click @click="openRename(v.vaultId)">
                            <template #icon>
                                <NcIconSvgWrapper :path="mdiPencil" />
                            </template>
                            Umbenennen
                        </NcActionButton>
                    </template>
                </NcAppNavigationItem>

                <NcAppNavigationCaption name="Kategorien" />
                <NcAppNavigationItem
                    name="Alle Einträge"
                    :active="activeCategory === 'all'"
                    @click="activeCategory = 'all'">
                    <template #icon>
                        <NcIconSvgWrapper :path="mdiFormatListBulleted" />
                    </template>
                    <template #counter>
                        <NcCounterBubble :count="activeItemEntries.length" />
                    </template>
                </NcAppNavigationItem>
                <NcAppNavigationItem
                    v-for="cat in ITEM_CATEGORIES"
                    :key="cat"
                    :name="ITEM_CATEGORY_LABELS[cat]"
                    :active="activeCategory === cat"
                    @click="activeCategory = cat">
                    <template #icon>
                        <NcIconSvgWrapper :path="CATEGORY_META[cat].icon" />
                    </template>
                    <template #counter>
                        <NcCounterBubble :count="categoryCounts[cat]" />
                    </template>
                </NcAppNavigationItem>
            </template>

            <template #footer>
                <ul class="passvault-nav-footer">
                    <NcAppNavigationItem name="Neuer Tresor" @click="openCreateVault">
                        <template #icon>
                            <NcIconSvgWrapper :path="mdiPlus" />
                        </template>
                    </NcAppNavigationItem>
                    <NcAppNavigationItem v-if="vaultStore.activeVaultId" name="Importieren" @click="importOpen = true">
                        <template #icon>
                            <NcIconSvgWrapper :path="mdiTrayArrowDown" />
                        </template>
                    </NcAppNavigationItem>
                    <NcAppNavigationItem name="Master-Passwort ändern" @click="changePasswordOpen = true">
                        <template #icon>
                            <NcIconSvgWrapper :path="mdiLockReset" />
                        </template>
                    </NcAppNavigationItem>
                    <NcAppNavigationItem name="Sperren" @click="onLock">
                        <template #icon>
                            <NcIconSvgWrapper :path="mdiLock" />
                        </template>
                    </NcAppNavigationItem>
                </ul>
                <p v-if="errorMessage" class="passvault-layout__error">{{ errorMessage }}</p>
            </template>
        </NcAppNavigation>

        <NcAppContent>
            <div class="passvault-main__header">
                <h2 class="passvault-main__title">
                    {{ headerTitle }}
                </h2>
                <NcActions
                    menu-name="Neu"
                    variant="secondary"
                    :disabled="!vaultStore.activeVaultId"
                    aria-label="Neuen Eintrag anlegen">
                    <template #icon>
                        <NcIconSvgWrapper :path="mdiPlus" />
                    </template>
                    <NcActionButton
                        v-for="cat in ITEM_CATEGORIES"
                        :key="cat"
                        close-after-click
                        @click="onNewItem(cat)">
                        <template #icon>
                            <NcIconSvgWrapper :path="CATEGORY_META[cat].icon" />
                        </template>
                        {{ ITEM_CATEGORY_SINGULAR[cat] }}
                    </NcActionButton>
                </NcActions>
            </div>

            <div class="passvault-main__search">
                <NcTextField
                    v-model="searchQuery"
                    label="Suche nach Titel, URL oder Benutzername"
                    trailing-button-icon="close"
                    :show-trailing-button="searchQuery.length > 0"
                    @trailing-button-click="searchQuery = ''" />
            </div>

            <p v-if="vaultStore.loading" class="passvault-main__empty">Lade …</p>
            <NcEmptyContent
                v-else-if="categoryItemEntries.length === 0"
                :name="activeCategory === 'all' ? 'Dieser Tresor enthält noch keine Einträge.' : `Keine Einträge in „${ITEM_CATEGORY_LABELS[activeCategory]}“.`"
                description="Über „Neu“ kannst du einen Eintrag der gewünschten Kategorie anlegen.">
                <template #icon>
                    <NcIconSvgWrapper :path="activeCategory === 'all' ? mdiSafe : CATEGORY_META[activeCategory].icon" />
                </template>
            </NcEmptyContent>
            <p v-else-if="filteredItemEntries.length === 0" class="passvault-main__empty">
                Keine Einträge gefunden.
            </p>

            <div v-else class="passvault-item-list">
                <ItemCard
                    v-for="entry in filteredItemEntries"
                    :key="entry.itemId"
                    :item="entry.item"
                    @edit="onEditItem(entry.itemId, entry.item)"
                    @delete="onDeleteItem(entry.itemId)" />
            </div>
        </NcAppContent>

        <ItemEditorDialog
            v-if="editorOpen"
            :initial="editorInitial"
            :saving="editorSaving"
            :item-id="editingItemId"
            :category="editorCategory"
            @close="editorOpen = false"
            @save="onSaveItem" />

        <VaultNameDialog
            v-if="vaultNameDialog"
            :mode="vaultNameDialog.mode"
            :vault-id="vaultNameDialog.vaultId"
            :initial-name="vaultNameDialog.initialName"
            @close="vaultNameDialog = null"
            @done="vaultNameDialog = null" />

        <ChangePasswordDialog v-if="changePasswordOpen" @close="changePasswordOpen = false" />

        <ImportDialog v-if="importOpen" @close="importOpen = false" />
    </NcContent>
</template>

<script setup lang="ts">
import {
    mdiFormatListBulleted,
    mdiLock,
    mdiLockReset,
    mdiPencil,
    mdiPlus,
    mdiSafe,
    mdiTrayArrowDown,
} from '@mdi/js'
import { computed, ref } from 'vue'
import NcActionButton from '@nextcloud/vue/components/NcActionButton'
import NcActions from '@nextcloud/vue/components/NcActions'
import NcAppContent from '@nextcloud/vue/components/NcAppContent'
import NcAppNavigation from '@nextcloud/vue/components/NcAppNavigation'
import NcAppNavigationCaption from '@nextcloud/vue/components/NcAppNavigationCaption'
import NcAppNavigationItem from '@nextcloud/vue/components/NcAppNavigationItem'
import NcContent from '@nextcloud/vue/components/NcContent'
import NcCounterBubble from '@nextcloud/vue/components/NcCounterBubble'
import NcEmptyContent from '@nextcloud/vue/components/NcEmptyContent'
import NcIconSvgWrapper from '@nextcloud/vue/components/NcIconSvgWrapper'
import NcTextField from '@nextcloud/vue/components/NcTextField'
import { CATEGORY_META } from '../components/categoryMeta'
import ChangePasswordDialog from '../components/ChangePasswordDialog.vue'
import ImportDialog from '../components/ImportDialog.vue'
import ItemCard from '../components/ItemCard.vue'
import ItemEditorDialog from '../components/ItemEditorDialog.vue'
import VaultNameDialog from '../components/VaultNameDialog.vue'
import {
    ITEM_CATEGORIES,
    ITEM_CATEGORY_LABELS,
    ITEM_CATEGORY_SINGULAR,
    resolveItemCategory,
} from '../crypto/constants'
import type { ItemCategory, ItemPlaintext } from '../crypto/constants'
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
const editorCategory = ref<ItemCategory>('website')
const activeCategory = ref<ItemCategory | 'all'>('all')
const vaultNameDialog = ref<{ mode: 'create' | 'rename'; vaultId: string | null; initialName: string } | null>(null)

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

const categoryCounts = computed(() => {
    const counts: Record<ItemCategory, number> = { app: 0, website: 0, passkey: 0, pin: 0, note: 0 }
    for (const entry of activeItemEntries.value) {
        counts[resolveItemCategory(entry.item)]++
    }
    return counts
})

const categoryItemEntries = computed(() => {
    if (activeCategory.value === 'all') {
        return activeItemEntries.value
    }
    const category = activeCategory.value
    return activeItemEntries.value.filter((entry) => resolveItemCategory(entry.item) === category)
})

const filteredItemEntries = computed(() => {
    const query = searchQuery.value.trim().toLowerCase()
    if (!query) {
        return categoryItemEntries.value
    }
    return categoryItemEntries.value.filter(
        (entry) =>
            entry.item.title.toLowerCase().includes(query) ||
            entry.item.username.toLowerCase().includes(query) ||
            entry.item.url.toLowerCase().includes(query) ||
            entry.item.customFields.some((f) => !f.sensitive && f.value.toLowerCase().includes(query)),
    )
})

const headerTitle = computed(() => {
    const vaultName = vaultStore.activeVaultId ? vaultStore.vaultDisplayName(vaultStore.activeVaultId) : 'PassVault'
    return activeCategory.value === 'all' ? vaultName : `${vaultName} · ${ITEM_CATEGORY_LABELS[activeCategory.value]}`
})

function openCreateVault(): void {
    vaultNameDialog.value = { mode: 'create', vaultId: null, initialName: '' }
}

function openRename(vaultId: string): void {
    vaultNameDialog.value = { mode: 'rename', vaultId, initialName: vaultStore.vaultNames[vaultId] ?? '' }
}

async function onSelectVault(vaultId: string): Promise<void> {
    errorMessage.value = ''
    activeCategory.value = 'all'
    try {
        await vaultStore.selectVault(vaultId)
    } catch (error) {
        errorMessage.value = error instanceof Error ? error.message : 'Tresor konnte nicht geöffnet werden.'
    }
}

function onLock(): void {
    session.lock()
}

function onNewItem(category: ItemCategory): void {
    editingItemId.value = null
    editorInitial.value = null
    editorCategory.value = category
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
    align-items: center;
    gap: 12px;
    min-height: var(--default-clickable-area);
    /* Platz für den Seitenleisten-Schalter von NcAppContent links oben */
    padding: 8px 16px 0 calc(var(--default-clickable-area) + 16px);
}

.passvault-main__title {
    margin: 0;
    font-size: 20px;
    font-weight: bold;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
}

.passvault-main__search {
    padding: 12px 16px 0;
    max-width: 480px;
}

.passvault-main__empty {
    padding: 16px;
    color: var(--color-text-maxcontrast);
}

.passvault-item-list {
    margin: 16px;
    border: 1px solid var(--color-border);
    border-radius: var(--border-radius-large);
    overflow: hidden;
}
</style>

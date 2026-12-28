<template>
    <NcContent app-name="passvault_next">
        <NcAppNavigation aria-label="PassVault Navigation">
            <template #list>
                <NcAppNavigationCaption name="Tresore" />
                <NcAppNavigationItem
                    v-for="v in vaultStore.vaults"
                    :key="v.vaultId"
                    :name="vaultStore.vaultDisplayName(v.vaultId)"
                    :active="mainView === 'items' && v.vaultId === vaultStore.activeVaultId && activeCategory === 'all'"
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
                    :active="mainView === 'items' && activeCategory === 'all'"
                    @click="onSelectCategory('all')">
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
                    :active="mainView === 'items' && activeCategory === cat"
                    @click="onSelectCategory(cat)">
                    <template #icon>
                        <NcIconSvgWrapper :path="CATEGORY_META[cat].icon" />
                    </template>
                    <template #counter>
                        <NcCounterBubble :count="categoryCounts[cat]" />
                    </template>
                </NcAppNavigationItem>

                <NcAppNavigationCaption name="Verwaltung" />
                <NcAppNavigationItem
                    name="Doppelte Einträge"
                    :active="mainView === 'duplicates'"
                    @click="openDuplicates">
                    <template #icon>
                        <NcIconSvgWrapper :path="mdiContentDuplicate" />
                    </template>
                </NcAppNavigationItem>
                <NcAppNavigationItem
                    name="Passkeys"
                    :active="mainView === 'passkeys'"
                    @click="openPasskeys">
                    <template #icon>
                        <NcIconSvgWrapper :path="mdiKeyVariant" />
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
                <NcButton
                    v-if="mainView === 'duplicates'"
                    variant="secondary"
                    :disabled="duplicatesLoading"
                    @click="openDuplicates">
                    <template #icon>
                        <NcIconSvgWrapper :path="mdiRefresh" />
                    </template>
                    Neu prüfen
                </NcButton>
                <NcButton
                    v-if="mainView === 'passkeys'"
                    variant="secondary"
                    @click="passkeysViewRef?.reload()">
                    <template #icon>
                        <NcIconSvgWrapper :path="mdiRefresh" />
                    </template>
                    Neu laden
                </NcButton>
                <NcButton
                    v-if="mainView === 'items' && !selectionMode"
                    variant="secondary"
                    :disabled="activeItemEntries.length === 0"
                    @click="startSelection">
                    <template #icon>
                        <NcIconSvgWrapper :path="mdiCheckboxMultipleMarkedOutline" />
                    </template>
                    Auswählen
                </NcButton>
                <NcActions
                    v-if="mainView === 'items' && !selectionMode"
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

            <DuplicatesView v-if="mainView === 'duplicates'" :loading="duplicatesLoading" />
            <PasskeysView v-else-if="mainView === 'passkeys'" ref="passkeysViewRef" />

            <template v-else>
            <div v-if="selectionMode" class="passvault-main__selection">
                <span class="passvault-main__selection-count">
                    {{ selectedIds.size }} ausgewählt
                </span>
                <NcButton variant="tertiary" :disabled="filteredItemEntries.length === 0" @click="selectAllVisible">
                    Alle angezeigten auswählen ({{ filteredItemEntries.length }})
                </NcButton>
                <NcButton variant="tertiary" :disabled="selectedIds.size === 0" @click="selectedIds = new Set()">
                    Auswahl aufheben
                </NcButton>
                <NcButton variant="error" :disabled="selectedIds.size === 0" @click="openBulkDelete">
                    <template #icon>
                        <NcIconSvgWrapper :path="mdiDelete" />
                    </template>
                    Löschen
                </NcButton>
                <NcButton variant="secondary" @click="stopSelection">Fertig</NcButton>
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
                    :timestamps="entry.timestamps"
                    :selectable="selectionMode"
                    :selected="selectedIds.has(entry.itemId)"
                    @toggle-select="toggleSelected(entry.itemId)"
                    @edit="onEditItem(entry.itemId, entry.item)"
                    @delete="onRequestDeleteItem(entry.itemId)" />
            </div>
            </template>
        </NcAppContent>

        <ConfirmDeleteDialog
            v-if="deleteDialog"
            :count="deleteDialog.itemIds.length"
            :detail="deleteDialog.detail"
            :busy="deleteBusy"
            :done="deleteDone"
            :total="deleteDialog.itemIds.length"
            :error-message="deleteError"
            @close="deleteDialog = null"
            @confirm="onConfirmDelete" />

        <ItemEditorDialog
            v-if="editorOpen"
            :initial="editorInitial"
            :saving="editorSaving"
            :item-id="editingItemId"
            :timestamps="editorTimestamps"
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
    mdiCheckboxMultipleMarkedOutline,
    mdiContentDuplicate,
    mdiDelete,
    mdiFormatListBulleted,
    mdiKeyVariant,
    mdiLock,
    mdiLockReset,
    mdiPencil,
    mdiPlus,
    mdiRefresh,
    mdiSafe,
    mdiTrayArrowDown,
} from '@mdi/js'
import { computed, ref } from 'vue'
import NcActionButton from '@nextcloud/vue/components/NcActionButton'
import NcButton from '@nextcloud/vue/components/NcButton'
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
import ConfirmDeleteDialog from '../components/ConfirmDeleteDialog.vue'
import DuplicatesView from '../components/DuplicatesView.vue'
import ImportDialog from '../components/ImportDialog.vue'
import ItemCard from '../components/ItemCard.vue'
import ItemEditorDialog from '../components/ItemEditorDialog.vue'
import PasskeysView from '../components/PasskeysView.vue'
import VaultNameDialog from '../components/VaultNameDialog.vue'
import {
    ITEM_CATEGORIES,
    ITEM_CATEGORY_LABELS,
    ITEM_CATEGORY_SINGULAR,
    resolveItemCategory,
} from '../crypto/constants'
import type { ItemCategory, ItemPlaintext } from '../crypto/constants'
import type { ItemTimestamps } from '../items/timestamps'
import { useSessionStore } from '../stores/session'
import { useVaultStore } from '../stores/vault'
import type { ItemEntry } from '../stores/vault'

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
const editorTimestamps = ref<ItemTimestamps | null>(null)

/** Hauptbereich: Eintragsliste, Dubletten- oder Passkeys-Ansicht (Abschnitt 18.3). */
const mainView = ref<'items' | 'duplicates' | 'passkeys'>('items')
const duplicatesLoading = ref(false)
const passkeysViewRef = ref<InstanceType<typeof PasskeysView> | null>(null)

/** Auswahl-Modus fürs Sammel-Löschen (Abschnitt 18.2). */
const selectionMode = ref(false)
const selectedIds = ref<Set<string>>(new Set())
const deleteDialog = ref<{ itemIds: string[]; detail: string } | null>(null)
const deleteBusy = ref(false)
const deleteDone = ref(0)
const deleteError = ref('')

void vaultStore.loadVaults().catch((error: unknown) => {
    errorMessage.value = error instanceof Error ? error.message : 'Tresore konnten nicht geladen werden.'
})

/** Einträge des aktiven Tresors, neuester zuerst (Abschnitt 18.1). */
const activeItemEntries = computed<ItemEntry[]>(() => {
    const vaultId = vaultStore.activeVaultId
    return vaultId ? vaultStore.entriesForVault(vaultId) : []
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
    if (mainView.value === 'duplicates') {
        return 'Doppelte Einträge'
    }
    if (mainView.value === 'passkeys') {
        return 'Passkeys'
    }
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
    mainView.value = 'items'
    stopSelection()
    try {
        await vaultStore.selectVault(vaultId)
    } catch (error) {
        errorMessage.value = error instanceof Error ? error.message : 'Tresor konnte nicht geöffnet werden.'
    }
}

function onLock(): void {
    session.lock()
}

function onSelectCategory(category: ItemCategory | 'all'): void {
    activeCategory.value = category
    mainView.value = 'items'
}

/** Lädt alle Tresore (Dubletten können tresorübergreifend sein) und zeigt die Dubletten-Ansicht. */
async function openDuplicates(): Promise<void> {
    errorMessage.value = ''
    stopSelection()
    mainView.value = 'duplicates'
    duplicatesLoading.value = true
    try {
        await vaultStore.loadAllVaultItems()
    } catch (error) {
        errorMessage.value = error instanceof Error ? error.message : 'Einträge konnten nicht geladen werden.'
    } finally {
        duplicatesLoading.value = false
    }
}

function openPasskeys(): void {
    errorMessage.value = ''
    stopSelection()
    mainView.value = 'passkeys'
}

function startSelection(): void {
    selectedIds.value = new Set()
    selectionMode.value = true
}

function stopSelection(): void {
    selectionMode.value = false
    selectedIds.value = new Set()
}

function toggleSelected(itemId: string): void {
    const next = new Set(selectedIds.value)
    if (next.has(itemId)) {
        next.delete(itemId)
    } else {
        next.add(itemId)
    }
    selectedIds.value = next
}

function selectAllVisible(): void {
    const next = new Set(selectedIds.value)
    for (const entry of filteredItemEntries.value) {
        next.add(entry.itemId)
    }
    selectedIds.value = next
}

function openBulkDelete(): void {
    // Nur Einträge des aktiven Tresors, die es noch gibt — die Auswahl wird beim Tresor-Wechsel geleert.
    const existing = new Set(activeItemEntries.value.map((entry) => entry.itemId))
    const itemIds = [...selectedIds.value].filter((id) => existing.has(id))
    const visible = new Set(filteredItemEntries.value.map((entry) => entry.itemId))
    const hidden = itemIds.filter((id) => !visible.has(id)).length
    openDeleteDialog(
        itemIds,
        hidden > 0 ? `${hidden} davon ${hidden === 1 ? 'ist' : 'sind'} durch Suche oder Kategorie gerade ausgeblendet.` : '',
    )
}

function onRequestDeleteItem(itemId: string): void {
    const title = vaultStore.decryptedItems[itemId]?.title ?? ''
    openDeleteDialog([itemId], title ? `„${title}"` : '')
}

function openDeleteDialog(itemIds: string[], detail: string): void {
    if (itemIds.length === 0) {
        return
    }
    deleteError.value = ''
    deleteDone.value = 0
    deleteDialog.value = { itemIds, detail }
}

async function onConfirmDelete(): Promise<void> {
    if (!deleteDialog.value) {
        return
    }
    const itemIds = deleteDialog.value.itemIds
    deleteBusy.value = true
    deleteError.value = ''
    try {
        if (itemIds.length === 1 && itemIds[0]) {
            await vaultStore.deleteItem(itemIds[0])
            deleteDone.value = 1
        } else {
            await vaultStore.deleteItems(itemIds, (done) => {
                deleteDone.value = done
            })
        }
        const next = new Set(selectedIds.value)
        for (const id of itemIds) {
            next.delete(id)
        }
        selectedIds.value = next
        deleteDialog.value = null
    } catch (error) {
        deleteError.value = error instanceof Error ? error.message : 'Löschen fehlgeschlagen.'
    } finally {
        deleteBusy.value = false
    }
}

function onNewItem(category: ItemCategory): void {
    editingItemId.value = null
    editorInitial.value = null
    editorTimestamps.value = null
    editorCategory.value = category
    editorOpen.value = true
}

function onEditItem(itemId: string, item: ItemPlaintext): void {
    editingItemId.value = itemId
    editorInitial.value = item
    editorTimestamps.value = activeItemEntries.value.find((entry) => entry.itemId === itemId)?.timestamps ?? null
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

.passvault-main__selection {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 8px;
    margin: 12px 16px 0;
    padding: 8px 12px;
    border-radius: var(--border-radius-large);
    background-color: var(--color-primary-element-light);
}

.passvault-main__selection-count {
    font-weight: bold;
    margin-right: 8px;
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

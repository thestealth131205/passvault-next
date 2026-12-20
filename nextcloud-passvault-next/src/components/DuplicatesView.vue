<template>
    <div class="passvault-duplicates">
        <p class="passvault-duplicates__intro">
            Gesucht wird in allen Tresoren, egal ob ein Eintrag per CSV importiert, in der Android-App, in der
            Browser-Erweiterung oder hier angelegt wurde. Als doppelt gelten Logins mit derselben Seite (Basis-Domain,
            App und Webseite derselben Domain zählen gleich) und demselben Benutzernamen sowie Pins und Notizen mit
            gleichem Titel und gleichem Inhalt. Der neueste Eintrag jeder Gruppe steht oben.
        </p>

        <p v-if="loading" class="passvault-duplicates__muted">Lade und vergleiche alle Einträge …</p>

        <NcEmptyContent
            v-else-if="groups.length === 0"
            name="Keine doppelten Einträge gefunden."
            description="Alle Einträge sind eindeutig.">
            <template #icon>
                <NcIconSvgWrapper :path="mdiCheckCircleOutline" />
            </template>
        </NcEmptyContent>

        <template v-else>
            <div class="passvault-duplicates__toolbar">
                <span class="passvault-duplicates__summary">
                    {{ groups.length }} {{ groups.length === 1 ? 'Gruppe' : 'Gruppen' }} ·
                    {{ duplicateEntryCount }} Einträge · {{ olderCount }} davon älter als der jeweils neueste
                </span>
                <NcButton variant="secondary" @click="selectOlder">Ältere Dubletten auswählen</NcButton>
                <NcButton variant="tertiary" :disabled="selected.size === 0" @click="selected = new Set()">
                    Auswahl aufheben
                </NcButton>
                <NcButton variant="error" :disabled="selected.size === 0" @click="openConfirm">
                    {{ selected.size }} ausgewählte löschen
                </NcButton>
            </div>
            <p v-if="errorMessage" class="passvault-duplicates__error">{{ errorMessage }}</p>

            <section v-for="group in groups" :key="group.key" class="passvault-duplicates__group">
                <h3 class="passvault-duplicates__group-title">
                    <NcIconSvgWrapper :path="CATEGORY_META[group.category].icon" :size="20" />
                    <span>{{ group.label }}</span>
                    <span class="passvault-duplicates__muted">({{ group.entries.length }}×)</span>
                </h3>

                <label
                    v-for="(entry, index) in group.entries"
                    :key="entry.itemId"
                    class="passvault-duplicates__entry"
                    :class="{ 'passvault-duplicates__entry--selected': selected.has(entry.itemId) }">
                    <input
                        type="checkbox"
                        class="passvault-duplicates__checkbox"
                        :checked="selected.has(entry.itemId)"
                        @change="toggle(entry.itemId)" />
                    <NcIconSvgWrapper
                        class="passvault-duplicates__entry-icon"
                        :path="CATEGORY_META[resolveItemCategory(entry.item)].icon"
                        :name="ITEM_CATEGORY_SINGULAR[resolveItemCategory(entry.item)]" />
                    <span class="passvault-duplicates__entry-main">
                        <strong>{{ entry.item.title || '(ohne Titel)' }}</strong>
                        <span class="passvault-duplicates__muted">
                            {{ [entry.item.username, entry.item.url].filter(Boolean).join(' · ') || '—' }}
                        </span>
                        <span class="passvault-duplicates__meta">
                            {{ vaultStore.vaultDisplayName(entry.vaultId) }} ·
                            Angelegt {{ formatItemTimestamp(entry.timestamps.createdAt) }} ·
                            Geändert {{ formatItemTimestamp(entry.timestamps.updatedAt) }}
                        </span>
                    </span>
                    <span class="passvault-duplicates__badges">
                        <span v-if="index === 0" class="passvault-duplicates__badge passvault-duplicates__badge--newest">neuester</span>
                        <span
                            v-else-if="hasPassword(group)"
                            class="passvault-duplicates__badge"
                            :class="samePasswordAsNewest(group.entries, entry) ? '' : 'passvault-duplicates__badge--warning'">
                            {{ samePasswordAsNewest(group.entries, entry) ? 'gleiches Passwort' : 'anderes Passwort' }}
                        </span>
                    </span>
                </label>
            </section>
        </template>

        <ConfirmDeleteDialog
            v-if="confirmOpen"
            :count="selected.size"
            :detail="confirmDetail"
            :busy="deleting"
            :done="deleteDone"
            :total="deleteTotal"
            :error-message="deleteError"
            @close="confirmOpen = false"
            @confirm="onConfirmDelete" />
    </div>
</template>

<script setup lang="ts">
import { mdiCheckCircleOutline } from '@mdi/js'
import { computed, ref } from 'vue'
import NcButton from '@nextcloud/vue/components/NcButton'
import NcEmptyContent from '@nextcloud/vue/components/NcEmptyContent'
import NcIconSvgWrapper from '@nextcloud/vue/components/NcIconSvgWrapper'
import { ITEM_CATEGORY_SINGULAR, resolveItemCategory } from '../crypto/constants'
import type { DuplicateEntry, DuplicateGroup } from '../items/duplicates'
import { findDuplicateGroups, olderDuplicateIds } from '../items/duplicates'
import { formatItemTimestamp } from '../items/timestamps'
import { useVaultStore } from '../stores/vault'
import { CATEGORY_META } from './categoryMeta'
import ConfirmDeleteDialog from './ConfirmDeleteDialog.vue'

/**
 * Dubletten-Ansicht (Abschnitt 18.3): gruppiert alle entschlüsselten Einträge aller Tresore und
 * erlaubt, ältere Dubletten gesammelt zu löschen (Abschnitt 18.2). Das Laden aller Tresore
 * übernimmt der Aufrufer (`vaultStore.loadAllVaultItems()`), angezeigt wird `loading` solange.
 */
defineProps<{
    loading: boolean
}>()

const vaultStore = useVaultStore()

const selected = ref<Set<string>>(new Set())
const errorMessage = ref('')
const confirmOpen = ref(false)
const deleting = ref(false)
const deleteDone = ref(0)
const deleteTotal = ref(0)
const deleteError = ref('')

const groups = computed<DuplicateGroup[]>(() => findDuplicateGroups(vaultStore.allLoadedEntries))

const duplicateEntryCount = computed(() => groups.value.reduce((sum, group) => sum + group.entries.length, 0))

const olderCount = computed(() => duplicateEntryCount.value - groups.value.length)

const confirmDetail = computed(() => {
    const selectedIds = selected.value
    const fullyRemoved = groups.value.filter((group) => group.entries.every((e) => selectedIds.has(e.itemId))).length
    if (fullyRemoved === 0) {
        return 'Von jeder Gruppe bleibt mindestens ein Eintrag erhalten.'
    }
    return `Achtung: Bei ${fullyRemoved} ${fullyRemoved === 1 ? 'Gruppe sind' : 'Gruppen sind'} alle Einträge ausgewählt — davon bleibt dann nichts übrig.`
})

function toggle(itemId: string): void {
    const next = new Set(selected.value)
    if (next.has(itemId)) {
        next.delete(itemId)
    } else {
        next.add(itemId)
    }
    selected.value = next
}

function selectOlder(): void {
    selected.value = new Set(olderDuplicateIds(groups.value))
}

function hasPassword(group: DuplicateGroup): boolean {
    return group.entries.some((entry) => entry.item.password.length > 0)
}

function samePasswordAsNewest(entries: DuplicateEntry[], entry: DuplicateEntry): boolean {
    return entries[0]?.item.password === entry.item.password
}

function openConfirm(): void {
    deleteError.value = ''
    deleteDone.value = 0
    deleteTotal.value = 0
    confirmOpen.value = true
}

async function onConfirmDelete(): Promise<void> {
    deleting.value = true
    deleteError.value = ''
    const ids = [...selected.value]
    deleteTotal.value = ids.length
    try {
        await vaultStore.deleteItems(ids, (done) => {
            deleteDone.value = done
        })
        selected.value = new Set()
        confirmOpen.value = false
    } catch (error) {
        deleteError.value = error instanceof Error ? error.message : 'Löschen fehlgeschlagen.'
        // Bereits gelöschte Einträge sind aus dem Speicher entfernt — Auswahl darauf beschränken, was noch existiert.
        const remaining = new Set(vaultStore.allLoadedEntries.map((e) => e.itemId))
        selected.value = new Set(ids.filter((id) => remaining.has(id)))
        errorMessage.value = deleteError.value
    } finally {
        deleting.value = false
    }
}
</script>

<style scoped>
.passvault-duplicates {
    padding: 0 16px 16px;
}

.passvault-duplicates__intro {
    max-width: 760px;
    color: var(--color-text-maxcontrast);
    margin: 12px 0;
}

.passvault-duplicates__toolbar {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 8px;
    margin-bottom: 12px;
}

.passvault-duplicates__summary {
    flex-basis: 100%;
    font-weight: bold;
}

.passvault-duplicates__group {
    border: 1px solid var(--color-border);
    border-radius: var(--border-radius-large);
    margin-bottom: 12px;
    overflow: hidden;
}

.passvault-duplicates__group-title {
    display: flex;
    align-items: center;
    gap: 8px;
    margin: 0;
    padding: 8px 16px;
    font-size: 1em;
    background-color: var(--color-background-dark);
}

.passvault-duplicates__entry {
    display: flex;
    align-items: center;
    gap: 12px;
    padding: 8px 16px;
    border-top: 1px solid var(--color-border);
    cursor: pointer;
}

.passvault-duplicates__entry:hover {
    background-color: var(--color-background-hover);
}

.passvault-duplicates__entry--selected {
    background-color: var(--color-primary-element-light);
}

.passvault-duplicates__checkbox {
    width: 18px;
    height: 18px;
    flex-shrink: 0;
    accent-color: var(--color-primary-element);
}

.passvault-duplicates__entry-icon {
    color: var(--color-text-maxcontrast);
    flex-shrink: 0;
}

.passvault-duplicates__entry-main {
    display: flex;
    flex-direction: column;
    flex: 1;
    min-width: 0;
}

.passvault-duplicates__entry-main > * {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
}

.passvault-duplicates__muted {
    color: var(--color-text-maxcontrast);
}

.passvault-duplicates__meta {
    color: var(--color-text-maxcontrast);
    font-size: 0.8em;
}

.passvault-duplicates__badges {
    flex-shrink: 0;
}

.passvault-duplicates__badge {
    display: inline-block;
    padding: 2px 8px;
    border-radius: var(--border-radius-pill);
    font-size: 0.8em;
    background-color: var(--color-background-dark);
}

.passvault-duplicates__badge--newest {
    background-color: var(--color-success);
    color: var(--color-primary-element-text);
}

.passvault-duplicates__badge--warning {
    background-color: var(--color-warning);
    color: var(--color-primary-element-text);
}

.passvault-duplicates__error {
    color: var(--color-error);
}
</style>

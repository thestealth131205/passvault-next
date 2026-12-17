<template>
    <div class="passvault-item-card">
        <NcIconSvgWrapper class="passvault-item-card__icon" :path="CATEGORY_META[category].icon" :name="ITEM_CATEGORY_SINGULAR[category]" />

        <div class="passvault-item-card__main">
            <strong>{{ item.title }}</strong>
            <span v-if="subtitle" class="passvault-item-card__subtitle">{{ subtitle }}</span>
        </div>

        <div class="passvault-item-card__actions">
            <NcButton v-if="item.password" variant="tertiary" @click="onCopyPassword">
                {{ copied ? 'Kopiert' : copyLabel }}
            </NcButton>
            <NcButton variant="tertiary" @click="emit('edit')">Bearbeiten</NcButton>
            <NcButton variant="tertiary" @click="emit('delete')">Löschen</NcButton>
        </div>
    </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import NcButton from '@nextcloud/vue/components/NcButton'
import NcIconSvgWrapper from '@nextcloud/vue/components/NcIconSvgWrapper'
import { ITEM_CATEGORY_SINGULAR, resolveItemCategory } from '../crypto/constants'
import type { ItemPlaintext } from '../crypto/constants'
import { CATEGORY_META } from './categoryMeta'

const props = defineProps<{
    item: ItemPlaintext
}>()

const emit = defineEmits<{
    edit: []
    delete: []
}>()

const copied = ref(false)

const category = computed(() => resolveItemCategory(props.item))

const copyLabel = computed(() => (category.value === 'pin' ? 'PIN kopieren' : 'Passwort kopieren'))

/**
 * Zweite Zeile je Kategorie: Benutzername bzw. URL für Logins/Passkeys, erste Feldbezeichnung
 * oder erste Textzeile für Pins und Notizen. Verdeckte Feldwerte werden nie angezeigt.
 */
const subtitle = computed(() => {
    const item = props.item
    if (category.value === 'pin' || category.value === 'note') {
        const visibleField = item.customFields.find((f) => !f.sensitive && f.value.trim())
        if (visibleField) {
            return `${visibleField.label}: ${visibleField.value}`
        }
        return item.notes.split('\n')[0]?.slice(0, 80) ?? ''
    }
    return item.username || item.url
})

async function onCopyPassword(): Promise<void> {
    await navigator.clipboard.writeText(props.item.password)
    copied.value = true
    setTimeout(() => {
        copied.value = false
    }, 2000)
}
</script>

<style scoped>
.passvault-item-card {
    display: flex;
    align-items: center;
    gap: 12px;
    padding: 12px 16px;
    border-bottom: 1px solid var(--color-border);
}

.passvault-item-card:last-child {
    border-bottom: none;
}

.passvault-item-card:hover {
    background-color: var(--color-background-hover);
}

.passvault-item-card__icon {
    color: var(--color-text-maxcontrast);
    flex-shrink: 0;
}

.passvault-item-card__main {
    display: flex;
    flex-direction: column;
    flex: 1;
    min-width: 0;
}

.passvault-item-card__main > * {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
}

.passvault-item-card__subtitle {
    color: var(--color-text-maxcontrast);
    font-size: 0.9em;
}

.passvault-item-card__actions {
    display: flex;
    flex-wrap: wrap;
    justify-content: flex-end;
    gap: 4px;
}
</style>

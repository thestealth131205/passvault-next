<template>
    <div
        class="passvault-item-card"
        :class="{ 'passvault-item-card--selected': selected, 'passvault-item-card--selectable': selectable }"
        @click="selectable && emit('toggle-select')">
        <input
            v-if="selectable"
            type="checkbox"
            class="passvault-item-card__checkbox"
            :checked="selected"
            :aria-label="`${item.title} auswählen`"
            @click.stop
            @change="emit('toggle-select')" />
        <NcIconSvgWrapper class="passvault-item-card__icon" :path="CATEGORY_META[category].icon" :name="ITEM_CATEGORY_SINGULAR[category]" />

        <div class="passvault-item-card__main">
            <strong>{{ item.title }}</strong>
            <span v-if="subtitle" class="passvault-item-card__subtitle">{{ subtitle }}</span>
            <span v-if="timestamps" class="passvault-item-card__meta" :title="timestampTooltip">
                {{ timestampLabel }}
            </span>
        </div>

        <div v-if="!selectable" class="passvault-item-card__actions">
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
import type { ItemTimestamps } from '../items/timestamps'
import { formatItemTimestamp } from '../items/timestamps'
import { CATEGORY_META } from './categoryMeta'

const props = withDefaults(defineProps<{
    item: ItemPlaintext
    /** Anlege-/Änderungszeitpunkt (Abschnitt 18.1); ohne Angabe keine Datumszeile. */
    timestamps?: ItemTimestamps | null
    /** Auswahl-Modus fürs Sammel-Löschen: Checkbox statt Aktions-Buttons. */
    selectable?: boolean
    selected?: boolean
}>(), {
    timestamps: null,
    selectable: false,
    selected: false,
})

const emit = defineEmits<{
    edit: []
    delete: []
    'toggle-select': []
}>()

const timestampLabel = computed(() => {
    const t = props.timestamps
    if (!t) {
        return ''
    }
    if (t.updatedAt > t.createdAt) {
        return `Geändert ${formatItemTimestamp(t.updatedAt)}`
    }
    return `Angelegt ${formatItemTimestamp(t.createdAt)}`
})

const timestampTooltip = computed(() => {
    const t = props.timestamps
    if (!t) {
        return ''
    }
    return `Angelegt: ${formatItemTimestamp(t.createdAt)}\nZuletzt geändert: ${formatItemTimestamp(t.updatedAt)}`
})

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

.passvault-item-card--selectable {
    cursor: pointer;
}

.passvault-item-card--selected {
    background-color: var(--color-primary-element-light);
}

.passvault-item-card__checkbox {
    width: 18px;
    height: 18px;
    flex-shrink: 0;
    cursor: pointer;
    accent-color: var(--color-primary-element);
}

.passvault-item-card__meta {
    color: var(--color-text-maxcontrast);
    font-size: 0.8em;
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

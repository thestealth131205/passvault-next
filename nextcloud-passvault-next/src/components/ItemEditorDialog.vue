<template>
    <NcModal :can-close="!saving" size="normal" @close="emit('close')">
        <div class="passvault-editor">
            <h3>{{ heading }}</h3>
            <p v-if="timestamps" class="passvault-editor__timestamps">
                Angelegt: {{ formatItemTimestamp(timestamps.createdAt) }} ·
                Zuletzt geändert: {{ formatItemTimestamp(timestamps.updatedAt) }}
            </p>

            <div class="passvault-editor__categories" role="radiogroup" aria-label="Kategorie">
                <NcButton
                    v-for="cat in ITEM_CATEGORIES"
                    :key="cat"
                    :variant="form.category === cat ? 'primary' : 'tertiary'"
                    :aria-checked="form.category === cat"
                    role="radio"
                    :disabled="saving"
                    @click="form.category = cat">
                    <template #icon>
                        <NcIconSvgWrapper :path="CATEGORY_META[cat].icon" />
                    </template>
                    {{ ITEM_CATEGORY_SINGULAR[cat] }}
                </NcButton>
            </div>

            <form class="passvault-editor__form" @submit.prevent="onSave">
                <NcTextField v-model="form.title" label="Titel" required :disabled="saving" />
                <NcTextField v-if="meta.showUsername" v-model="form.username" :label="meta.usernameLabel" :disabled="saving" />

                <div v-if="meta.showPassword" class="passvault-editor__password-row">
                    <NcPasswordField
                        v-model="form.password"
                        :label="meta.passwordLabel"
                        :disabled="saving" />
                    <NcButton v-if="form.category !== 'pin'" variant="tertiary" :disabled="saving" @click="onGeneratePassword">
                        Generieren
                    </NcButton>
                </div>

                <NcTextField
                    v-if="meta.showUrl"
                    v-model="form.url"
                    :label="meta.urlLabel"
                    :placeholder="meta.urlPlaceholder"
                    :disabled="saving" />
                <NcTextField v-if="meta.showTotp" v-model="form.totpSecret" label="TOTP-Secret" :disabled="saving" />

                <NcTextArea
                    v-model="form.notes"
                    :label="meta.notesLabel"
                    :rows="meta.notesRows"
                    resize="vertical"
                    :disabled="saving" />

                <div class="passvault-editor__custom-fields">
                    <h4>Zusätzliche Felder</h4>
                    <div v-for="(field, index) in form.customFields" :key="index" class="passvault-editor__custom-field">
                        <NcTextField v-model="field.label" label="Feldname" :disabled="saving" />
                        <NcPasswordField v-if="field.sensitive" v-model="field.value" label="Wert" :disabled="saving" />
                        <NcTextField v-else v-model="field.value" label="Wert" :disabled="saving" />
                        <NcCheckboxRadioSwitch v-model="field.sensitive" :disabled="saving">
                            Verdeckt
                        </NcCheckboxRadioSwitch>
                        <NcButton variant="tertiary" :aria-label="'Feld entfernen'" :disabled="saving" @click="removeCustomField(index)">
                            <template #icon>
                                <NcIconSvgWrapper :path="mdiDelete" />
                            </template>
                        </NcButton>
                    </div>
                    <div class="passvault-editor__field-templates">
                        <NcButton
                            v-for="template in meta.fieldTemplates"
                            :key="template.label"
                            variant="secondary"
                            :disabled="saving"
                            @click="addCustomField(template.label, template.sensitive)">
                            + {{ template.label }}
                        </NcButton>
                        <NcButton variant="tertiary" :disabled="saving" @click="addCustomField('', false)">
                            + Eigenes Feld
                        </NcButton>
                    </div>
                </div>

                <div v-if="itemId" class="passvault-editor__attachments">
                    <h4>Anhänge</h4>
                    <p v-if="attachmentError" class="passvault-editor__error">{{ attachmentError }}</p>
                    <ul v-if="attachments.length > 0" class="passvault-editor__attachment-list">
                        <li v-for="attachment in attachments" :key="attachment.attachmentId" class="passvault-editor__attachment">
                            <span>{{ formatSize(attachment.size) }}</span>
                            <NcButton
                                variant="tertiary"
                                :disabled="attachmentBusy"
                                @click="onDownloadAttachment(attachment.attachmentId)"
                            >
                                Herunterladen
                            </NcButton>
                            <NcButton
                                variant="tertiary"
                                :disabled="attachmentBusy"
                                @click="onDeleteAttachment(attachment.attachmentId)"
                            >
                                Löschen
                            </NcButton>
                        </li>
                    </ul>
                    <p v-else-if="!attachmentBusy">Keine Anhänge vorhanden.</p>

                    <input ref="fileInput" type="file" class="passvault-editor__file-input" :disabled="attachmentBusy" @change="onFileSelected" />
                </div>

                <p v-if="errorMessage" class="passvault-editor__error">{{ errorMessage }}</p>

                <div class="passvault-editor__actions">
                    <NcButton variant="secondary" :disabled="saving" @click="emit('close')">Abbrechen</NcButton>
                    <NcButton variant="primary" type="submit" :disabled="saving">
                        {{ saving ? 'Speichere …' : 'Speichern' }}
                    </NcButton>
                </div>
            </form>
        </div>
    </NcModal>
</template>

<script setup lang="ts">
import { mdiDelete } from '@mdi/js'
import { computed, onMounted, reactive, ref, toRaw, toRefs } from 'vue'
import NcButton from '@nextcloud/vue/components/NcButton'
import NcCheckboxRadioSwitch from '@nextcloud/vue/components/NcCheckboxRadioSwitch'
import NcIconSvgWrapper from '@nextcloud/vue/components/NcIconSvgWrapper'
import NcModal from '@nextcloud/vue/components/NcModal'
import NcPasswordField from '@nextcloud/vue/components/NcPasswordField'
import NcTextArea from '@nextcloud/vue/components/NcTextArea'
import NcTextField from '@nextcloud/vue/components/NcTextField'
import {
    ITEM_CATEGORIES,
    ITEM_CATEGORY_SINGULAR,
    ITEM_SCHEMA_VERSION,
    resolveItemCategory,
} from '../crypto/constants'
import type { ItemCategory, ItemPlaintext } from '../crypto/constants'
import { CATEGORY_META } from './categoryMeta'
import { generatePassword } from '../crypto/passwordGenerator'
import { useVaultStore } from '../stores/vault'
import type { ItemTimestamps } from '../items/timestamps'
import { formatItemTimestamp } from '../items/timestamps'

const props = defineProps<{
    initial: ItemPlaintext | null
    saving: boolean
    itemId?: string | null
    /** Kategorie für neue Einträge (Auswahl aus dem Plus-Menü). */
    category?: ItemCategory
    /** Anlege-/Änderungszeitpunkt eines bestehenden Eintrags (Abschnitt 18.1). */
    timestamps?: ItemTimestamps | null
}>()

const emit = defineEmits<{
    close: []
    save: [item: ItemPlaintext]
}>()

const vaultStore = useVaultStore()

const { saving } = toRefs(props)
const isNew = !props.initial
const errorMessage = ref('')
const attachmentError = ref('')
const attachmentBusy = ref(false)
const fileInput = ref<HTMLInputElement | null>(null)

const attachments = computed(() => (props.itemId ? vaultStore.attachmentsByItem[props.itemId] ?? [] : []))

onMounted(async () => {
    if (props.itemId) {
        attachmentBusy.value = true
        try {
            await vaultStore.loadAttachments(props.itemId)
        } catch (error) {
            attachmentError.value = error instanceof Error ? error.message : 'Anhänge konnten nicht geladen werden.'
        } finally {
            attachmentBusy.value = false
        }
    }
})

function formatSize(bytes: number): string {
    if (bytes < 1024) {
        return `${bytes} B`
    }
    if (bytes < 1024 * 1024) {
        return `${(bytes / 1024).toFixed(1)} KB`
    }
    return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}

async function onFileSelected(event: Event): Promise<void> {
    const input = event.target as HTMLInputElement
    const file = input.files?.[0]
    if (!file || !props.itemId) {
        return
    }

    attachmentError.value = ''
    attachmentBusy.value = true
    try {
        await vaultStore.uploadAttachment(props.itemId, file)
    } catch (error) {
        attachmentError.value = error instanceof Error ? error.message : 'Anhang konnte nicht hochgeladen werden.'
    } finally {
        attachmentBusy.value = false
        if (fileInput.value) {
            fileInput.value.value = ''
        }
    }
}

async function onDownloadAttachment(attachmentId: string): Promise<void> {
    if (!props.itemId) {
        return
    }
    attachmentError.value = ''
    attachmentBusy.value = true
    try {
        const { fileName, mimeType, bytes } = await vaultStore.downloadAttachment(attachmentId, props.itemId)
        const blob = new Blob([bytes], { type: mimeType })
        const url = URL.createObjectURL(blob)
        const link = document.createElement('a')
        link.href = url
        link.download = fileName
        link.click()
        URL.revokeObjectURL(url)
    } catch (error) {
        attachmentError.value = error instanceof Error ? error.message : 'Anhang konnte nicht heruntergeladen werden.'
    } finally {
        attachmentBusy.value = false
    }
}

async function onDeleteAttachment(attachmentId: string): Promise<void> {
    if (!props.itemId) {
        return
    }
    attachmentError.value = ''
    attachmentBusy.value = true
    try {
        await vaultStore.deleteAttachment(attachmentId, props.itemId)
    } catch (error) {
        attachmentError.value = error instanceof Error ? error.message : 'Anhang konnte nicht gelöscht werden.'
    } finally {
        attachmentBusy.value = false
    }
}

const form = reactive<ItemPlaintext & { category: ItemCategory }>(
    props.initial
        ? { ...structuredClone(props.initial), category: resolveItemCategory(props.initial) }
        : {
            schemaVersion: ITEM_SCHEMA_VERSION,
            category: props.category ?? 'website',
            title: '',
            username: '',
            password: '',
            url: '',
            notes: '',
            totpSecret: '',
            customFields: [],
        },
)

const meta = computed(() => CATEGORY_META[form.category])

const heading = computed(() => {
    const singular = ITEM_CATEGORY_SINGULAR[form.category]
    return isNew ? `Neuer Eintrag: ${singular}` : `${singular} bearbeiten`
})

function addCustomField(label: string, sensitive: boolean): void {
    form.customFields.push({ label, value: '', sensitive })
}

function removeCustomField(index: number): void {
    form.customFields.splice(index, 1)
}

function onGeneratePassword(): void {
    form.password = generatePassword({ length: 20, useUpper: true, useDigits: true, useSymbols: true })
}

function onSave(): void {
    errorMessage.value = ''
    if (!form.title.trim()) {
        errorMessage.value = 'Titel darf nicht leer sein.'
        return
    }

    // Felder, die die Kategorie nicht anzeigt, bleiben erhalten (z. B. nach einem
    // Kategoriewechsel) — es geht nichts verloren, was der Nutzer früher eingetragen hat.
    emit('save', { ...structuredClone(toRaw(form)), schemaVersion: ITEM_SCHEMA_VERSION })
}
</script>

<style scoped>
.passvault-editor {
    padding: 24px;
}

.passvault-editor__timestamps {
    margin: -4px 0 0;
    color: var(--color-text-maxcontrast);
    font-size: 0.9em;
}

.passvault-editor__categories {
    display: flex;
    flex-wrap: wrap;
    gap: 4px;
    margin: 12px 0 16px;
}

.passvault-editor__field-templates {
    display: flex;
    flex-wrap: wrap;
    gap: 4px;
}

.passvault-editor__form {
    display: flex;
    flex-direction: column;
    gap: 12px;
}

.passvault-editor__password-row {
    display: flex;
    align-items: flex-end;
    gap: 8px;
}

.passvault-editor__password-row > :first-child {
    flex: 1;
}

.passvault-editor__custom-fields {
    display: flex;
    flex-direction: column;
    gap: 8px;
    border-top: 1px solid var(--color-border);
    padding-top: 12px;
}

.passvault-editor__custom-field {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
    align-items: flex-end;
}

.passvault-editor__custom-field > :first-child,
.passvault-editor__custom-field > :nth-child(2) {
    flex: 1 1 160px;
}

.passvault-editor__error {
    color: var(--color-error);
}

.passvault-editor__attachments {
    display: flex;
    flex-direction: column;
    gap: 8px;
    border-top: 1px solid var(--color-border);
    padding-top: 12px;
}

.passvault-editor__attachment-list {
    list-style: none;
    margin: 0;
    padding: 0;
    display: flex;
    flex-direction: column;
    gap: 4px;
}

.passvault-editor__attachment {
    display: flex;
    align-items: center;
    gap: 8px;
}

.passvault-editor__file-input {
    margin-top: 4px;
}

.passvault-editor__actions {
    display: flex;
    justify-content: flex-end;
    gap: 8px;
}
</style>

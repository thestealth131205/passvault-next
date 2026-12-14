<template>
    <NcModal :can-close="!saving" @close="emit('close')">
        <div class="passvault-editor">
            <h3>{{ isNew ? 'Neuer Eintrag' : 'Eintrag bearbeiten' }}</h3>

            <form class="passvault-editor__form" @submit.prevent="onSave">
                <NcTextField v-model="form.title" label="Titel" required :disabled="saving" />
                <NcTextField v-model="form.username" label="Benutzername" :disabled="saving" />

                <div class="passvault-editor__password-row">
                    <NcTextField
                        v-model="form.password"
                        type="password"
                        label="Passwort"
                        :disabled="saving"
                    />
                    <NcButton variant="tertiary" :disabled="saving" @click="onGeneratePassword">
                        Generieren
                    </NcButton>
                </div>

                <NcTextField v-model="form.url" label="URL" :disabled="saving" />
                <NcTextField v-model="form.totpSecret" label="TOTP-Secret" :disabled="saving" />

                <label class="passvault-editor__label" for="passvault-notes">Notizen</label>
                <textarea id="passvault-notes" v-model="form.notes" :disabled="saving" rows="4" />

                <div class="passvault-editor__custom-fields">
                    <div v-for="(field, index) in form.customFields" :key="index" class="passvault-editor__custom-field">
                        <NcTextField v-model="field.label" label="Feldname" :disabled="saving" />
                        <NcTextField v-model="field.value" label="Wert" :disabled="saving" />
                        <NcButton variant="tertiary" :disabled="saving" @click="removeCustomField(index)">
                            Entfernen
                        </NcButton>
                    </div>
                    <NcButton variant="tertiary" :disabled="saving" @click="addCustomField">
                        Benutzerdefiniertes Feld hinzufügen
                    </NcButton>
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
import { computed, onMounted, reactive, ref, toRefs } from 'vue'
import NcButton from '@nextcloud/vue/components/NcButton'
import NcModal from '@nextcloud/vue/components/NcModal'
import NcTextField from '@nextcloud/vue/components/NcTextField'
import { ITEM_SCHEMA_VERSION } from '../crypto/constants'
import type { ItemPlaintext } from '../crypto/constants'
import { generatePassword } from '../crypto/passwordGenerator'
import { useVaultStore } from '../stores/vault'

const props = defineProps<{
    initial: ItemPlaintext | null
    saving: boolean
    itemId?: string | null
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

const form = reactive<ItemPlaintext>(
    props.initial
        ? structuredClone(props.initial)
        : {
            schemaVersion: ITEM_SCHEMA_VERSION,
            title: '',
            username: '',
            password: '',
            url: '',
            notes: '',
            totpSecret: '',
            customFields: [],
        },
)

function addCustomField(): void {
    form.customFields.push({ label: '', value: '', sensitive: false })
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

    emit('save', { ...form, schemaVersion: ITEM_SCHEMA_VERSION })
}
</script>

<style scoped>
.passvault-editor {
    padding: 24px;
    min-width: 420px;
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

.passvault-editor__label {
    font-weight: bold;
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
    gap: 8px;
    align-items: flex-end;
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

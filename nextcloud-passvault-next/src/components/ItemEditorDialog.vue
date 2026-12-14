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
                    <NcButton type="tertiary" :disabled="saving" @click="onGeneratePassword">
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
                        <NcButton type="tertiary" :disabled="saving" @click="removeCustomField(index)">
                            Entfernen
                        </NcButton>
                    </div>
                    <NcButton type="tertiary" :disabled="saving" @click="addCustomField">
                        Benutzerdefiniertes Feld hinzufügen
                    </NcButton>
                </div>

                <p v-if="errorMessage" class="passvault-editor__error">{{ errorMessage }}</p>

                <div class="passvault-editor__actions">
                    <NcButton type="secondary" :disabled="saving" @click="emit('close')">Abbrechen</NcButton>
                    <NcButton type="primary" native-type="submit" :disabled="saving">
                        {{ saving ? 'Speichere …' : 'Speichern' }}
                    </NcButton>
                </div>
            </form>
        </div>
    </NcModal>
</template>

<script setup lang="ts">
import { reactive, ref, toRefs } from 'vue'
import NcButton from '@nextcloud/vue/dist/Components/NcButton.js'
import NcModal from '@nextcloud/vue/dist/Components/NcModal.js'
import NcTextField from '@nextcloud/vue/dist/Components/NcTextField.js'
import { ITEM_SCHEMA_VERSION } from '../crypto/constants'
import type { ItemPlaintext } from '../crypto/constants'
import { generatePassword } from '../crypto/passwordGenerator'

const props = defineProps<{
    initial: ItemPlaintext | null
    saving: boolean
}>()

const emit = defineEmits<{
    close: []
    save: [item: ItemPlaintext]
}>()

const { saving } = toRefs(props)
const isNew = !props.initial
const errorMessage = ref('')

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

.passvault-editor__actions {
    display: flex;
    justify-content: flex-end;
    gap: 8px;
}
</style>

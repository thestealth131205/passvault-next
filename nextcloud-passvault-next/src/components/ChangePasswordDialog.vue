<template>
    <NcModal :can-close="!saving" @close="emit('close')">
        <div class="passvault-change-password">
            <h3>Master-Passwort ändern</h3>
            <p class="passvault-change-password__hint">
                Tresor-Einträge bleiben unverändert — nur die Ableitung aus deinem Master-Passwort
                wird neu verpackt (docs/crypto-spec.md Abschnitt 6).
            </p>

            <form class="passvault-change-password__form" @submit.prevent="onSubmit">
                <NcTextField v-model="oldPassword" type="password" label="Aktuelles Master-Passwort" :disabled="saving" required />
                <NcTextField v-model="newPassword" type="password" label="Neues Master-Passwort" :disabled="saving" required />
                <NcTextField v-model="newPasswordConfirm" type="password" label="Neues Master-Passwort wiederholen" :disabled="saving" required />

                <p v-if="errorMessage" class="passvault-change-password__error">{{ errorMessage }}</p>

                <div class="passvault-change-password__actions">
                    <NcButton type="secondary" :disabled="saving" @click="emit('close')">Abbrechen</NcButton>
                    <NcButton type="primary" native-type="submit" :disabled="saving">
                        {{ saving ? 'Ändere …' : 'Passwort ändern' }}
                    </NcButton>
                </div>
            </form>
        </div>
    </NcModal>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import NcButton from '@nextcloud/vue/dist/Components/NcButton.js'
import NcModal from '@nextcloud/vue/dist/Components/NcModal.js'
import NcTextField from '@nextcloud/vue/dist/Components/NcTextField.js'
import { useSessionStore } from '../stores/session'

const emit = defineEmits<{
    close: []
}>()

const session = useSessionStore()

const oldPassword = ref('')
const newPassword = ref('')
const newPasswordConfirm = ref('')
const saving = ref(false)
const errorMessage = ref('')

async function onSubmit(): Promise<void> {
    errorMessage.value = ''

    if (newPassword.value.length < 12) {
        errorMessage.value = 'Das neue Master-Passwort muss mindestens 12 Zeichen lang sein.'
        return
    }
    if (newPassword.value !== newPasswordConfirm.value) {
        errorMessage.value = 'Die beiden Eingaben stimmen nicht überein.'
        return
    }

    saving.value = true
    try {
        await session.changePassword(oldPassword.value, newPassword.value)
        emit('close')
    } catch (error) {
        errorMessage.value = error instanceof Error ? error.message : 'Passwort-Wechsel fehlgeschlagen.'
    } finally {
        saving.value = false
        oldPassword.value = ''
        newPassword.value = ''
        newPasswordConfirm.value = ''
    }
}
</script>

<style scoped>
.passvault-change-password {
    padding: 24px;
    min-width: 380px;
}

.passvault-change-password__hint {
    color: var(--color-text-maxcontrast);
    margin-bottom: 16px;
}

.passvault-change-password__form {
    display: flex;
    flex-direction: column;
    gap: 12px;
}

.passvault-change-password__error {
    color: var(--color-error);
}

.passvault-change-password__actions {
    display: flex;
    justify-content: flex-end;
    gap: 8px;
}
</style>

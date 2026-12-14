<template>
    <div class="passvault-auth">
        <h2>Tresor entsperren</h2>
        <p class="passvault-auth__hint">
            Gib dein Master-Passwort ein. Die Entschlüsselung läuft vollständig in diesem Browser-Tab
            ab, das Passwort wird nie an den Server gesendet.
        </p>

        <form class="passvault-auth__form" @submit.prevent="onSubmit">
            <NcTextField
                v-model="password"
                type="password"
                label="Master-Passwort"
                :disabled="submitting"
                required
            />

            <p v-if="errorMessage" class="passvault-auth__error">{{ errorMessage }}</p>

            <NcButton type="primary" native-type="submit" :disabled="submitting">
                {{ submitting ? 'Entsperre …' : 'Entsperren' }}
            </NcButton>
        </form>
    </div>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import NcButton from '@nextcloud/vue/dist/Components/NcButton.js'
import NcTextField from '@nextcloud/vue/dist/Components/NcTextField.js'
import { ApiError } from '../api/httpClient'
import { useSessionStore } from '../stores/session'

const session = useSessionStore()

const password = ref('')
const submitting = ref(false)
const errorMessage = ref('')

async function onSubmit(): Promise<void> {
    errorMessage.value = ''
    submitting.value = true
    try {
        await session.unlock(password.value)
    } catch (error) {
        if (error instanceof ApiError && (error.code === 'invalid_credentials' || error.code === 'not_registered')) {
            errorMessage.value = 'Master-Passwort ist falsch.'
        } else {
            errorMessage.value = error instanceof Error ? error.message : 'Entsperren fehlgeschlagen.'
        }
    } finally {
        submitting.value = false
        password.value = ''
    }
}
</script>

<style scoped>
.passvault-auth {
    max-width: 420px;
    margin: 60px auto;
}

.passvault-auth__hint {
    color: var(--color-text-maxcontrast);
    margin-bottom: 20px;
}

.passvault-auth__form {
    display: flex;
    flex-direction: column;
    gap: 12px;
}

.passvault-auth__error {
    color: var(--color-error);
}
</style>

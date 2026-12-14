<template>
    <div class="passvault-auth">
        <h2>PassVault Next einrichten</h2>
        <p class="passvault-auth__hint">
            Lege dein Master-Passwort fest. Es verlässt dieses Gerät niemals — der Server speichert
            ausschließlich eine Ableitung davon, niemals das Passwort selbst oder deine
            Tresor-Inhalte im Klartext.
        </p>

        <form class="passvault-auth__form" @submit.prevent="onSubmit">
            <NcTextField
                v-model="password"
                type="password"
                label="Master-Passwort"
                :disabled="submitting"
                required
            />
            <NcTextField
                v-model="passwordConfirm"
                type="password"
                label="Master-Passwort wiederholen"
                :disabled="submitting"
                required
            />

            <p v-if="errorMessage" class="passvault-auth__error">{{ errorMessage }}</p>

            <NcButton type="primary" native-type="submit" :disabled="submitting">
                {{ submitting ? 'Richte Tresor ein …' : 'Tresor anlegen' }}
            </NcButton>
        </form>
    </div>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import NcButton from '@nextcloud/vue/dist/Components/NcButton.js'
import NcTextField from '@nextcloud/vue/dist/Components/NcTextField.js'
import { useSessionStore } from '../stores/session'

const session = useSessionStore()

const password = ref('')
const passwordConfirm = ref('')
const submitting = ref(false)
const errorMessage = ref('')

async function onSubmit(): Promise<void> {
    errorMessage.value = ''

    if (password.value.length < 12) {
        errorMessage.value = 'Das Master-Passwort muss mindestens 12 Zeichen lang sein.'
        return
    }
    if (password.value !== passwordConfirm.value) {
        errorMessage.value = 'Die beiden Eingaben stimmen nicht überein.'
        return
    }

    submitting.value = true
    try {
        await session.registerAccount(password.value)
    } catch (error) {
        errorMessage.value = error instanceof Error ? error.message : 'Einrichtung fehlgeschlagen.'
    } finally {
        submitting.value = false
        password.value = ''
        passwordConfirm.value = ''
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

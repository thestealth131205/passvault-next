<template>
    <div class="passvault-app">
        <div v-if="session.status === 'loading'" class="passvault-status">
            Lade Konto-Informationen …
        </div>

        <div v-else-if="session.status === 'error'" class="passvault-status passvault-status--error">
            {{ session.errorMessage }}
        </div>

        <RegisterView v-else-if="session.status === 'needs-registration'" />

        <UnlockView v-else-if="session.status === 'locked'" />

        <VaultLayout v-else-if="session.status === 'unlocked'" />
    </div>
</template>

<script setup lang="ts">
import { onMounted } from 'vue'
import { useSessionStore } from './stores/session'
import RegisterView from './views/RegisterView.vue'
import UnlockView from './views/UnlockView.vue'
import VaultLayout from './views/VaultLayout.vue'

const session = useSessionStore()

onMounted(() => {
    void session.init()
})
</script>

<style scoped>
.passvault-app {
    max-width: 960px;
    margin: 0 auto;
    padding: 20px;
}

.passvault-status {
    padding: 40px;
    text-align: center;
    color: var(--color-text-maxcontrast);
}

.passvault-status--error {
    color: var(--color-error);
}
</style>

<template>
    <VaultLayout v-if="session.status === 'unlocked'" />

    <NcContent v-else app-name="passvault_next">
        <NcAppContent>
            <div v-if="session.status === 'loading'" class="passvault-status">
                Lade Konto-Informationen …
            </div>

            <div v-else-if="session.status === 'error'" class="passvault-status passvault-status--error">
                {{ session.errorMessage }}
            </div>

            <RegisterView v-else-if="session.status === 'needs-registration'" />

            <UnlockView v-else-if="session.status === 'locked'" />
        </NcAppContent>
    </NcContent>
</template>

<script setup lang="ts">
import { onMounted } from 'vue'
import NcAppContent from '@nextcloud/vue/components/NcAppContent'
import NcContent from '@nextcloud/vue/components/NcContent'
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
.passvault-status {
    max-width: 480px;
    margin: 60px auto;
    padding: 20px;
    text-align: center;
    color: var(--color-text-maxcontrast);
}

.passvault-status--error {
    color: var(--color-error);
}
</style>

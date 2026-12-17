<template>
    <NcModal :can-close="!saving" size="small" @close="emit('close')">
        <div class="passvault-vault-name">
            <h3>{{ mode === 'create' ? 'Neuer Tresor' : 'Tresor umbenennen' }}</h3>
            <p class="passvault-vault-name__hint">
                Der Name wird mit deinem Kontoschlüssel verschlüsselt gespeichert — der Server sieht
                ihn nie im Klartext. Die Tresor-ID bleibt beim Umbenennen unverändert.
            </p>

            <form class="passvault-vault-name__form" @submit.prevent="onSubmit">
                <NcTextField
                    v-model="name"
                    label="Name des Tresors"
                    :maxlength="VAULT_NAME_MAX_LENGTH"
                    :disabled="saving"
                    required />

                <p v-if="errorMessage" class="passvault-vault-name__error">{{ errorMessage }}</p>

                <div class="passvault-vault-name__actions">
                    <NcButton variant="secondary" :disabled="saving" @click="emit('close')">Abbrechen</NcButton>
                    <NcButton variant="primary" type="submit" :disabled="saving || !name.trim()">
                        {{ saving ? 'Speichere …' : (mode === 'create' ? 'Anlegen' : 'Umbenennen') }}
                    </NcButton>
                </div>
            </form>
        </div>
    </NcModal>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import NcButton from '@nextcloud/vue/components/NcButton'
import NcModal from '@nextcloud/vue/components/NcModal'
import NcTextField from '@nextcloud/vue/components/NcTextField'
import { VAULT_NAME_MAX_LENGTH } from '../crypto/constants'
import { useVaultStore } from '../stores/vault'

const props = defineProps<{
    mode: 'create' | 'rename'
    /** Bei `rename`: ID des umzubenennenden Tresors. */
    vaultId?: string | null
    initialName?: string
}>()

const emit = defineEmits<{
    close: []
    done: [vaultId: string]
}>()

const vaultStore = useVaultStore()

const name = ref(props.initialName ?? '')
const saving = ref(false)
const errorMessage = ref('')

async function onSubmit(): Promise<void> {
    errorMessage.value = ''
    saving.value = true
    try {
        if (props.mode === 'create') {
            const vaultId = await vaultStore.createVault(name.value)
            emit('done', vaultId)
        } else {
            if (!props.vaultId) {
                throw new Error('Kein Tresor zum Umbenennen ausgewählt.')
            }
            await vaultStore.renameVault(props.vaultId, name.value)
            emit('done', props.vaultId)
        }
    } catch (error) {
        errorMessage.value = error instanceof Error ? error.message : 'Tresor konnte nicht gespeichert werden.'
    } finally {
        saving.value = false
    }
}
</script>

<style scoped>
.passvault-vault-name {
    padding: 24px;
}

.passvault-vault-name__hint {
    color: var(--color-text-maxcontrast);
    margin: 8px 0 16px;
}

.passvault-vault-name__form {
    display: flex;
    flex-direction: column;
    gap: 12px;
}

.passvault-vault-name__error {
    color: var(--color-error);
}

.passvault-vault-name__actions {
    display: flex;
    justify-content: flex-end;
    gap: 8px;
}
</style>

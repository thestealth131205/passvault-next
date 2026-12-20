<template>
    <NcModal :can-close="!busy" size="small" @close="emit('close')">
        <div class="passvault-confirm-delete">
            <h3>{{ count === 1 ? 'Eintrag löschen?' : `${count} Einträge löschen?` }}</h3>
            <p>
                {{ count === 1 ? 'Der Eintrag wird' : 'Die Einträge werden' }} samt Anhängen endgültig vom Server
                gelöscht. Das lässt sich nicht rückgängig machen.
            </p>
            <p v-if="detail" class="passvault-confirm-delete__detail">{{ detail }}</p>

            <NcProgressBar v-if="busy && total > 0" :value="Math.round((done / total) * 100)" size="medium" />
            <p v-if="busy && total > 0" class="passvault-confirm-delete__detail">{{ done }} von {{ total }} verarbeitet …</p>
            <p v-if="errorMessage" class="passvault-confirm-delete__error">{{ errorMessage }}</p>

            <div class="passvault-confirm-delete__actions">
                <NcButton variant="secondary" :disabled="busy" @click="emit('close')">Abbrechen</NcButton>
                <NcButton variant="error" :disabled="busy || count === 0" @click="emit('confirm')">
                    {{ busy ? 'Lösche …' : 'Endgültig löschen' }}
                </NcButton>
            </div>
        </div>
    </NcModal>
</template>

<script setup lang="ts">
import NcButton from '@nextcloud/vue/components/NcButton'
import NcModal from '@nextcloud/vue/components/NcModal'
import NcProgressBar from '@nextcloud/vue/components/NcProgressBar'

/**
 * Bestätigung vor dem Löschen eines oder mehrerer Einträge (Sammel-Löschen, Abschnitt 18.2).
 * Zeigt während des Löschens den Fortschritt; das Löschen selbst führt der Aufrufer aus.
 */
withDefaults(defineProps<{
    count: number
    detail?: string
    busy?: boolean
    done?: number
    total?: number
    errorMessage?: string
}>(), {
    detail: '',
    busy: false,
    done: 0,
    total: 0,
    errorMessage: '',
})

const emit = defineEmits<{
    close: []
    confirm: []
}>()
</script>

<style scoped>
.passvault-confirm-delete {
    padding: 24px;
    display: flex;
    flex-direction: column;
    gap: 12px;
}

.passvault-confirm-delete h3 {
    margin: 0;
}

.passvault-confirm-delete__detail {
    color: var(--color-text-maxcontrast);
}

.passvault-confirm-delete__error {
    color: var(--color-error);
}

.passvault-confirm-delete__actions {
    display: flex;
    justify-content: flex-end;
    gap: 8px;
}
</style>

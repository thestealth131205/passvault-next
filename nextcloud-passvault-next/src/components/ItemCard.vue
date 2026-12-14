<template>
    <div class="passvault-item-card">
        <div class="passvault-item-card__main">
            <strong>{{ item.title }}</strong>
            <span v-if="item.username" class="passvault-item-card__username">{{ item.username }}</span>
        </div>

        <div class="passvault-item-card__actions">
            <NcButton variant="tertiary" :title="copied ? 'Kopiert!' : 'Passwort kopieren'" @click="onCopyPassword">
                {{ copied ? 'Kopiert' : 'Passwort kopieren' }}
            </NcButton>
            <NcButton variant="tertiary" @click="emit('edit')">Bearbeiten</NcButton>
            <NcButton variant="tertiary" @click="emit('delete')">Löschen</NcButton>
        </div>
    </div>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import NcButton from '@nextcloud/vue/components/NcButton'
import type { ItemPlaintext } from '../crypto/constants'

const props = defineProps<{
    item: ItemPlaintext
}>()

const emit = defineEmits<{
    edit: []
    delete: []
}>()

const copied = ref(false)

async function onCopyPassword(): Promise<void> {
    await navigator.clipboard.writeText(props.item.password)
    copied.value = true
    setTimeout(() => {
        copied.value = false
    }, 2000)
}
</script>

<style scoped>
.passvault-item-card {
    display: flex;
    justify-content: space-between;
    align-items: center;
    padding: 12px 16px;
    border-bottom: 1px solid var(--color-border);
}

.passvault-item-card__main {
    display: flex;
    flex-direction: column;
}

.passvault-item-card__username {
    color: var(--color-text-maxcontrast);
    font-size: 0.9em;
}

.passvault-item-card__actions {
    display: flex;
    gap: 4px;
}
</style>

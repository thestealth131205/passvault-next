<template>
    <div class="passvault-passkeys">
        <p class="passvault-passkeys__intro">
            Echte WebAuthn-Passkeys dieses Kontos, angelegt in Android oder der Browser-Erweiterung — nicht zu
            verwechseln mit der Textnotiz-Kategorie „Passkeys". Hier im Nextcloud-Frontend lassen sie sich nur
            einsehen und löschen, anlegen geht ausschließlich über einen echten WebAuthn-Vorgang auf der jeweiligen
            Webseite bzw. in einer App.
        </p>

        <p v-if="loading" class="passvault-passkeys__muted">Lade Passkeys …</p>
        <p v-else-if="errorMessage" class="passvault-passkeys__error">{{ errorMessage }}</p>

        <NcEmptyContent
            v-else-if="entries.length === 0"
            name="Keine Passkeys vorhanden."
            description="Lege auf einer Webseite oder in einer App einen Passkey an und wähle dabei PassVault Next als Anbieter.">
            <template #icon>
                <NcIconSvgWrapper :path="mdiKeyVariant" />
            </template>
        </NcEmptyContent>

        <div v-else class="passvault-passkeys__list">
            <div v-for="entry in entries" :key="entry.credentialId" class="passvault-passkeys__entry">
                <NcIconSvgWrapper class="passvault-passkeys__entry-icon" :path="mdiKeyVariant" />
                <span class="passvault-passkeys__entry-main">
                    <strong>{{ entry.rpId }}</strong>
                    <span class="passvault-passkeys__muted">
                        {{ entry.userDisplayName || entry.userName || '—' }}
                    </span>
                    <span class="passvault-passkeys__meta">Angelegt {{ formatItemTimestamp(entry.createdAtMillis) }}</span>
                </span>
                <NcButton variant="tertiary" @click="requestDelete(entry)">
                    <template #icon>
                        <NcIconSvgWrapper :path="mdiDelete" />
                    </template>
                    Löschen
                </NcButton>
            </div>
        </div>

        <ConfirmDeleteDialog
            v-if="deleteTarget"
            :count="1"
            :detail="`„${deleteTarget.rpId}“`"
            :busy="deleteBusy"
            :error-message="deleteError"
            @close="deleteTarget = null"
            @confirm="confirmDelete" />
    </div>
</template>

<script setup lang="ts">
import { mdiDelete, mdiKeyVariant } from '@mdi/js'
import { onMounted, ref } from 'vue'
import NcButton from '@nextcloud/vue/components/NcButton'
import NcEmptyContent from '@nextcloud/vue/components/NcEmptyContent'
import NcIconSvgWrapper from '@nextcloud/vue/components/NcIconSvgWrapper'
import { deletePasskey, listAllPasskeys } from '../api/passkeyApi'
import { formatItemTimestamp } from '../items/timestamps'
import ConfirmDeleteDialog from './ConfirmDeleteDialog.vue'

/**
 * Verwaltungsansicht für echte WebAuthn-Passkeys (Abschnitt 12), analog zur „Passkeys
 * verwalten"-Ansicht in Android/Browser-Erweiterung. `rp_id`, `user_name`, `user_display_name`
 * und `created_at` stehen laut Abschnitt 12.3.2 als Klartext im `blob`-JSON — nur `wrapped_dek`
 * und `encrypted_secret` sind verschlüsselt. Für diese reine Übersicht reicht es also, `blob` zu
 * parsen; ein Entschlüsseln (Master-Passwort/MEK) ist nicht nötig, siehe Abschnitt 12.3/17.5.
 */
interface PasskeyEntry {
    credentialId: string
    rpId: string
    userName: string
    userDisplayName: string
    createdAtMillis: number
}

const entries = ref<PasskeyEntry[]>([])
const loading = ref(false)
const errorMessage = ref('')
const deleteTarget = ref<PasskeyEntry | null>(null)
const deleteBusy = ref(false)
const deleteError = ref('')

async function load(): Promise<void> {
    loading.value = true
    errorMessage.value = ''
    try {
        const { passkeys } = await listAllPasskeys()
        const parsed: PasskeyEntry[] = []
        for (const dto of passkeys) {
            if (dto.deleted) continue
            try {
                const blob = JSON.parse(dto.blob) as {
                    rp_id?: string
                    user_name?: string
                    user_display_name?: string
                    created_at?: string
                    revoked?: boolean
                }
                if (blob.revoked) continue
                parsed.push({
                    credentialId: dto.credentialId,
                    rpId: blob.rp_id ?? dto.rpId,
                    userName: blob.user_name ?? '',
                    userDisplayName: blob.user_display_name ?? '',
                    createdAtMillis: blob.created_at ? new Date(blob.created_at).getTime() : dto.createdAt * 1000,
                })
            } catch {
                // Unlesbarer Blob (z. B. von einer künftigen Spec-Version) — in dieser reinen Übersicht übersprungen.
            }
        }
        parsed.sort((a, b) => b.createdAtMillis - a.createdAtMillis)
        entries.value = parsed
    } catch (error) {
        errorMessage.value = error instanceof Error ? error.message : 'Passkeys konnten nicht geladen werden.'
    } finally {
        loading.value = false
    }
}

function requestDelete(entry: PasskeyEntry): void {
    deleteError.value = ''
    deleteTarget.value = entry
}

async function confirmDelete(): Promise<void> {
    if (!deleteTarget.value) return
    deleteBusy.value = true
    deleteError.value = ''
    try {
        await deletePasskey(deleteTarget.value.credentialId)
        entries.value = entries.value.filter((e) => e.credentialId !== deleteTarget.value?.credentialId)
        deleteTarget.value = null
    } catch (error) {
        deleteError.value = error instanceof Error ? error.message : 'Löschen fehlgeschlagen.'
    } finally {
        deleteBusy.value = false
    }
}

onMounted(load)

defineExpose({ reload: load })
</script>

<style scoped>
.passvault-passkeys {
    margin: 16px;
}

.passvault-passkeys__intro {
    color: var(--color-text-maxcontrast);
    max-width: 640px;
    margin-bottom: 16px;
}

.passvault-passkeys__muted {
    color: var(--color-text-maxcontrast);
}

.passvault-passkeys__error {
    color: var(--color-error);
}

.passvault-passkeys__list {
    border: 1px solid var(--color-border);
    border-radius: var(--border-radius-large);
    overflow: hidden;
}

.passvault-passkeys__entry {
    display: flex;
    align-items: center;
    gap: 12px;
    padding: 12px 16px;
    border-bottom: 1px solid var(--color-border);
}

.passvault-passkeys__entry:last-child {
    border-bottom: none;
}

.passvault-passkeys__entry-icon {
    flex-shrink: 0;
}

.passvault-passkeys__entry-main {
    display: flex;
    flex-direction: column;
    flex-grow: 1;
    min-width: 0;
}

.passvault-passkeys__meta {
    color: var(--color-text-maxcontrast);
    font-size: 12px;
}
</style>

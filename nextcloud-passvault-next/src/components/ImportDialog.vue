<template>
    <NcModal :can-close="!importing" @close="emit('close')">
        <div class="passvault-import">
            <h3>Einträge importieren</h3>
            <p class="passvault-import__hint">
                Generische CSV-Exports werden unterstützt (z. B. aus Chrome, Bitwarden oder 1Password). Erkannte Spalten:
                Titel, Benutzername, Passwort, URL, Notizen. Nichts wird an den Server übertragen, bevor es hier
                clientseitig geprüft und bestätigt wurde.
            </p>

            <input type="file" accept=".csv,text/csv" :disabled="importing" @change="onFileSelected" />

            <p v-if="parseError" class="passvault-import__error">{{ parseError }}</p>

            <template v-if="parsed">
                <p>
                    {{ parsed.items.length }} Eintrag/Einträge erkannt
                    <span v-if="parsed.skippedRows > 0">({{ parsed.skippedRows }} Zeile(n) ohne Titel übersprungen)</span>.
                </p>

                <table v-if="parsed.items.length > 0" class="passvault-import__preview">
                    <thead>
                        <tr>
                            <th>Titel</th>
                            <th>Benutzername</th>
                            <th>URL</th>
                        </tr>
                    </thead>
                    <tbody>
                        <tr v-for="row in previewRows" :key="row.rowIndex">
                            <td>{{ row.item.title }}</td>
                            <td>{{ row.item.username }}</td>
                            <td>{{ row.item.url }}</td>
                        </tr>
                    </tbody>
                </table>
                <p v-if="parsed.items.length > previewRows.length" class="passvault-import__hint">
                    … und {{ parsed.items.length - previewRows.length }} weitere.
                </p>
            </template>

            <p v-if="importProgress" class="passvault-import__progress">{{ importProgress }}</p>
            <p v-if="importError" class="passvault-import__error">{{ importError }}</p>

            <div class="passvault-import__actions">
                <NcButton variant="secondary" :disabled="importing" @click="emit('close')">Abbrechen</NcButton>
                <NcButton
                    variant="primary"
                    :disabled="importing || !parsed || parsed.items.length === 0"
                    @click="onImport"
                >
                    {{ importing ? 'Importiere …' : `${parsed?.items.length ?? 0} Einträge importieren` }}
                </NcButton>
            </div>
        </div>
    </NcModal>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import NcButton from '@nextcloud/vue/components/NcButton'
import NcModal from '@nextcloud/vue/components/NcModal'
import { parseImportCsv } from '../import/mapping'
import type { ImportParseResult } from '../import/mapping'
import { useVaultStore } from '../stores/vault'

const emit = defineEmits<{
    close: []
}>()

const vaultStore = useVaultStore()

const parsed = ref<ImportParseResult | null>(null)
const parseError = ref('')
const importing = ref(false)
const importProgress = ref('')
const importError = ref('')

const previewRows = computed(() => parsed.value?.items.slice(0, 20) ?? [])

async function onFileSelected(event: Event): Promise<void> {
    parseError.value = ''
    parsed.value = null

    const input = event.target as HTMLInputElement
    const file = input.files?.[0]
    if (!file) {
        return
    }

    try {
        const text = await file.text()
        parsed.value = parseImportCsv(text)
        if (parsed.value.items.length === 0) {
            parseError.value = 'Es konnten keine Einträge mit erkennbarem Titel in dieser Datei gefunden werden.'
        }
    } catch {
        parseError.value = 'Datei konnte nicht gelesen werden.'
    }
}

async function onImport(): Promise<void> {
    if (!parsed.value) {
        return
    }

    importing.value = true
    importError.value = ''
    let imported = 0

    try {
        for (const [index, row] of parsed.value.items.entries()) {
            importProgress.value = `Importiere ${index + 1} von ${parsed.value.items.length} …`
            await vaultStore.createItem(row.item)
            imported++
        }
        emit('close')
    } catch (error) {
        importError.value =
            (error instanceof Error ? error.message : 'Import fehlgeschlagen.') +
            ` (${imported} von ${parsed.value.items.length} Einträgen erfolgreich importiert)`
    } finally {
        importing.value = false
        importProgress.value = ''
    }
}
</script>

<style scoped>
.passvault-import {
    padding: 24px;
    min-width: 480px;
    max-width: 640px;
    display: flex;
    flex-direction: column;
    gap: 12px;
}

.passvault-import__hint {
    color: var(--color-text-maxcontrast);
}

.passvault-import__error {
    color: var(--color-error);
}

.passvault-import__preview {
    width: 100%;
    border-collapse: collapse;
    max-height: 300px;
    overflow-y: auto;
    display: block;
}

.passvault-import__preview th,
.passvault-import__preview td {
    text-align: left;
    padding: 4px 8px;
    border-bottom: 1px solid var(--color-border);
}

.passvault-import__actions {
    display: flex;
    justify-content: flex-end;
    gap: 8px;
}
</style>

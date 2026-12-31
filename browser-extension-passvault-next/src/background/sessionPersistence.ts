import type { PersistedSessionKeys } from './session'

/**
 * Persistiert das Schlüsselmaterial einer entsperrten Session in `chrome.storage.session`
 * (Abschnitt 22 der Krypto-Spezifikation) — siehe die ausführliche Erklärung in
 * `background/index.ts`. Eigenes Modul, damit `index.ts` nicht direkt mit der
 * `chrome.storage.session`-API hantiert und der Speicherschlüssel an einer Stelle feststeht.
 */

const STORAGE_KEY = 'passvault_next_persisted_session'

export async function savePersistedSession(keys: PersistedSessionKeys): Promise<void> {
    await chrome.storage.session.set({ [STORAGE_KEY]: keys })
}

export async function loadPersistedSession(): Promise<PersistedSessionKeys | null> {
    const stored = await chrome.storage.session.get(STORAGE_KEY)
    return (stored[STORAGE_KEY] as PersistedSessionKeys | undefined) ?? null
}

export async function clearPersistedSession(): Promise<void> {
    await chrome.storage.session.remove(STORAGE_KEY)
}

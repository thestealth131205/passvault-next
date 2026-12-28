/**
 * Erweiterungs-Einstellungen: Server-URL/Nextcloud-Instanz, Nextcloud-Zugangsdaten
 * (Benutzername + App-Passwort) und Auto-Lock-Timeout. Gespeichert in `chrome.storage.local`
 * (durch Chrome pro Extension sandboxed, aber NICHT zusätzlich verschlüsselt — anders als die
 * Android-App, die dafür `EncryptedSharedPreferences` mit einem Android-Keystore-Schlüssel nutzt,
 * gibt es in der MV3-Extension-Plattform kein äquivalentes Keystore-API für beliebige
 * Erweiterungsdaten; das ist Standardverhalten vergleichbarer Zero-Knowledge-Passwortmanager-
 * Erweiterungen). Wichtig: Das PassVault-Master-Passwort sowie jegliches davon abgeleitetes
 * Schlüsselmaterial (MK/AK/AWK/ASK/VK) wird hier **nie** gespeichert — nur die rein administrative
 * Nextcloud-App-Passwort-Zugangsdaten, mit denen die Erweiterung sich gegenüber dem Server
 * authentisiert (Abschnitt 10 der Krypto-Spezifikation: eine von PassVault unabhängige Schicht).
 */
import type { BiometricUnlockRecord } from '@/crypto/biometricUnlock'

export interface ServerCredentials {
    serverBaseUrl: string
    username: string
    appPassword: string
}

export interface ExtensionSettings {
    credentials: ServerCredentials | null
    autoLockMinutes: number
    /**
     * Abschnitt 12.3.2/12.4: `device_id` zur Konfliktauflösung beim Passkey-Sync (`sync_meta.
     * device_id`) — rein lokal erzeugte, nicht-geheime Kennung dieser Browser-Installation, einmalig
     * generiert und dauerhaft in `chrome.storage.local` gehalten (kein Zusammenhang mit
     * Schlüsselmaterial, daher unproblematisch hier neben den sonst unverschlüsselten Einstellungen).
     */
    deviceId: string
    /**
     * Abschnitt 14 der Krypto-Spezifikation ("Passwörter immer bereitstellen"): Standardmäßig
     * `false` — solange deaktiviert, bleibt die URL jedes Eintrags ausschließlich im
     * verschlüsselten Blob (Zero-Knowledge). Aktiviert man diese Option, sendet die Erweiterung
     * bei jedem Speichern/Ändern eines Eintrags zusätzlich dessen Domain unverschlüsselt an den
     * Server (`plainUrl`), damit auch im gesperrten Zustand ein echtes Domain-Matching
     * (`items/lookup`) möglich ist. Bewusster, nutzergesteuerter Trade-off — siehe
     * docs/crypto-spec.md Abschnitt 14.
     */
    alwaysOfferPasswords: boolean
    /**
     * Biometrische Entsperrung (siehe `src/crypto/biometricUnlock.ts`) — `null`, solange nicht
     * eingerichtet. Enthält nie das Master-Passwort im Klartext, nur dessen mit einem
     * biometrie-gebundenen WebAuthn-PRF-Schlüssel verschlüsselten Envelope.
     */
    biometricUnlock: BiometricUnlockRecord | null
}

const STORAGE_KEY = 'passvault_next_settings'
export const DEFAULT_AUTO_LOCK_MINUTES = 5
export const MIN_AUTO_LOCK_MINUTES = 1
export const MAX_AUTO_LOCK_MINUTES = 60

function generateDeviceId(): string {
    return `browser-ext-${crypto.randomUUID()}`
}

const DEFAULT_SETTINGS: ExtensionSettings = {
    credentials: null,
    autoLockMinutes: DEFAULT_AUTO_LOCK_MINUTES,
    deviceId: generateDeviceId(),
    alwaysOfferPasswords: false,
    biometricUnlock: null,
}

export async function loadSettings(): Promise<ExtensionSettings> {
    const stored = await chrome.storage.local.get(STORAGE_KEY)
    const value = stored[STORAGE_KEY] as ExtensionSettings | undefined
    if (!value) {
        const fresh = { ...DEFAULT_SETTINGS }
        await saveSettings(fresh)
        return fresh
    }
    if (!value.deviceId) {
        const withDeviceId: ExtensionSettings = {
            credentials: value.credentials ?? null,
            autoLockMinutes: value.autoLockMinutes ?? DEFAULT_AUTO_LOCK_MINUTES,
            deviceId: generateDeviceId(),
            alwaysOfferPasswords: value.alwaysOfferPasswords ?? false,
            biometricUnlock: value.biometricUnlock ?? null,
        }
        await saveSettings(withDeviceId)
        return withDeviceId
    }
    return {
        credentials: value.credentials ?? null,
        autoLockMinutes: value.autoLockMinutes ?? DEFAULT_AUTO_LOCK_MINUTES,
        deviceId: value.deviceId,
        alwaysOfferPasswords: value.alwaysOfferPasswords ?? false,
        biometricUnlock: value.biometricUnlock ?? null,
    }
}

export async function saveSettings(settings: ExtensionSettings): Promise<void> {
    await chrome.storage.local.set({ [STORAGE_KEY]: settings })
}

export async function saveCredentials(credentials: ServerCredentials): Promise<void> {
    const current = await loadSettings()
    await saveSettings({ ...current, credentials })
}

export async function clearCredentials(): Promise<void> {
    const current = await loadSettings()
    // Biometrische Entsperrung ist an diesen Nextcloud-Account gebunden (AAD enthält die
    // `userId`) — entfernt man die Verbindung, wäre der Envelope ohnehin nutzlos.
    await saveSettings({ ...current, credentials: null, biometricUnlock: null })
}

export async function saveBiometricUnlock(record: BiometricUnlockRecord | null): Promise<void> {
    const current = await loadSettings()
    await saveSettings({ ...current, biometricUnlock: record })
}

export async function saveAutoLockMinutes(minutes: number): Promise<void> {
    const clamped = Math.min(MAX_AUTO_LOCK_MINUTES, Math.max(MIN_AUTO_LOCK_MINUTES, Math.round(minutes)))
    const current = await loadSettings()
    await saveSettings({ ...current, autoLockMinutes: clamped })
}

export async function saveAlwaysOfferPasswords(enabled: boolean): Promise<void> {
    const current = await loadSettings()
    await saveSettings({ ...current, alwaysOfferPasswords: enabled })
}

/** Benachrichtigt über Änderungen (z. B. damit der Service Worker reagiert, falls Optionsseite speichert). */
export function onSettingsChanged(callback: (settings: ExtensionSettings) => void): void {
    chrome.storage.onChanged.addListener((changes, areaName) => {
        if (areaName !== 'local') return
        const change = changes[STORAGE_KEY]
        if (!change) return
        callback(change.newValue as ExtensionSettings)
    })
}

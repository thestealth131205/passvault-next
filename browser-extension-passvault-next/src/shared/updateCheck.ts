/**
 * Automatische Update-Prüfung für die Browser-Erweiterung.
 *
 * Die Erweiterung wird nicht über einen Store vertrieben, sondern als ZIP aus einem GitHub
 * Release manuell installiert (siehe CLAUDE.md) — Chromes eingebauter `update_url`-Mechanismus
 * (nur für aus dem Store/mit `update_url` signierte Pakete) greift hier nicht. Stattdessen liest
 * diese Datei periodisch die `version` aus der `manifest.json` auf dem `main`-Branch des
 * öffentlichen Repos (roh über `raw.githubusercontent.com`, kein API-Token nötig) und vergleicht
 * sie mit der installierten Version (`chrome.runtime.getManifest().version`). Eine „automatische
 * Aktualisierung" im Sinne eines stillen Ersetzens der Dateien ist für eine manuell geladene
 * Erweiterung nicht möglich — das Ergebnis ist eine Benachrichtigung mit Link zur Release-Seite,
 * von der aus der Nutzer die neue ZIP selbst herunterlädt und die Erweiterung neu lädt.
 */

const MANIFEST_RAW_URL = 'https://raw.githubusercontent.com/thestealth131205/passvault-next/main/browser-extension-passvault-next/manifest.json'
export const RELEASES_URL = 'https://github.com/thestealth131205/passvault-next/releases/latest'

const STORAGE_KEY = 'passvault_next_update_status'

export interface UpdateStatus {
    /** Zeitpunkt der letzten erfolgreichen Prüfung (ms seit Epoch), `null` = noch nie geprüft. */
    checkedAt: number | null
    /** Neueste bekannte Version laut `main`-Branch, `null` falls die letzte Prüfung fehlschlug. */
    latestVersion: string | null
    /** Installierte Version dieser Erweiterung (`chrome.runtime.getManifest().version`). */
    installedVersion: string
    updateAvailable: boolean
    /** Fehlermeldung der letzten Prüfung, falls sie fehlschlug (z. B. kein Netzwerk). */
    lastError: string | null
}

/** Vergleicht zwei punktgetrennte Versionsnummern (z. B. "0.1.10" vs "0.1.9"); >0 wenn `a` > `b`. */
export function compareVersions(a: string, b: string): number {
    const partsA = a.split('.').map((part) => parseInt(part, 10) || 0)
    const partsB = b.split('.').map((part) => parseInt(part, 10) || 0)
    const length = Math.max(partsA.length, partsB.length)
    for (let i = 0; i < length; i++) {
        const diff = (partsA[i] ?? 0) - (partsB[i] ?? 0)
        if (diff !== 0) return diff
    }
    return 0
}

export async function loadUpdateStatus(): Promise<UpdateStatus> {
    const stored = await chrome.storage.local.get(STORAGE_KEY)
    const value = stored[STORAGE_KEY] as UpdateStatus | undefined
    return value ?? {
        checkedAt: null,
        latestVersion: null,
        installedVersion: chrome.runtime.getManifest().version,
        updateAvailable: false,
        lastError: null,
    }
}

async function saveUpdateStatus(status: UpdateStatus): Promise<void> {
    await chrome.storage.local.set({ [STORAGE_KEY]: status })
}

/** Führt die eigentliche Prüfung durch, speichert das Ergebnis und gibt es zurück. */
export async function checkForUpdate(): Promise<UpdateStatus> {
    const installedVersion = chrome.runtime.getManifest().version
    try {
        const response = await fetch(`${MANIFEST_RAW_URL}?t=${Date.now()}`, { cache: 'no-store' })
        if (!response.ok) throw new Error(`HTTP ${response.status}`)
        const manifest = (await response.json()) as { version?: unknown }
        const latestVersion = typeof manifest.version === 'string' ? manifest.version : null
        const status: UpdateStatus = {
            checkedAt: Date.now(),
            latestVersion,
            installedVersion,
            updateAvailable: latestVersion !== null && compareVersions(latestVersion, installedVersion) > 0,
            lastError: null,
        }
        await saveUpdateStatus(status)
        return status
    } catch (error) {
        const previous = await loadUpdateStatus()
        const status: UpdateStatus = {
            ...previous,
            installedVersion,
            lastError: error instanceof Error ? error.message : String(error),
        }
        await saveUpdateStatus(status)
        return status
    }
}

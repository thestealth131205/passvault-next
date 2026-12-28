import { apiDelete, apiGet } from './httpClient'
import type { PasskeyDto } from './types'

/**
 * Nur-Lese-Zugriff auf die echten WebAuthn-Passkeys eines Kontos (Abschnitt 12.4.1) für die
 * Verwaltungsansicht im Nextcloud-Frontend — analog zur „Passkeys verwalten"-Ansicht in Android
 * und der Browser-Erweiterung. `since=0` holt immer den vollständigen Bestand, da es hier nur um
 * eine einmalige Übersicht geht, keinen laufenden Delta-Sync.
 */
export function listAllPasskeys(): Promise<{ passkeys: PasskeyDto[]; cursor: number }> {
    return apiGet('/passkeys?since=0')
}

export function deletePasskey(credentialId: string): Promise<{ deleted: true }> {
    return apiDelete(`/passkeys/${encodeURIComponent(credentialId)}`)
}

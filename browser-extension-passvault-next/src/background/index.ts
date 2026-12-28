import { Session } from './session'
import { ApiException } from '@/api/errors'
import { generatePassword, DEFAULT_PASSWORD_OPTIONS } from '@/crypto/passwordGenerator'
import { emptyItemPlaintext, isAutofillCandidate, type ItemPlaintext } from '@/crypto/constants'
import { extractRegistrableDomain, sortByCloseness } from '@/shared/domain'
import { loadSettings, onSettingsChanged, type ExtensionSettings } from '@/shared/settings'
import { base64UrlToBytes } from '@/crypto/encoding'
import { isValidRpIdForOrigin } from '@/shared/webauthnOrigin'
import { checkForUpdate, loadUpdateStatus, type UpdateStatus } from '@/shared/updateCheck'
import type {
    AttachmentMetaDto,
    BackgroundBroadcast,
    BackgroundRequest,
    BackgroundResponse,
    DownloadedAttachment,
    PendingSaveCredentials,
    VaultItemSummary,
} from '@/shared/messages'

/**
 * MV3-Hintergrund-Service-Worker: hält die einzige {@link Session}-Instanz des Browsers (kein
 * Master-Passwort/MK dauerhaft, siehe `session.ts`), orchestriert alle API-Aufrufe/Krypto-
 * Operationen und beantwortet `chrome.runtime`-Nachrichten von Popup, Optionsseite und
 * Content-Scripts.
 *
 * Auto-Lock (docs/crypto-spec.md Abschnitt 11): über `chrome.alarms`, NICHT über `setTimeout` —
 * ein MV3-Service-Worker wird von Chrome bei Inaktivität beendet, wodurch `setTimeout`-Timer
 * verloren gingen; `chrome.alarms` überlebt das (der Alarm feuert beim nächsten Aufwachen des
 * Workers auch dann, wenn der Worker zwischenzeitlich beendet wurde). Ein wiederkehrender
 * "Tick"-Alarm alle 30 Sekunden prüft, ob seit der letzten Nutzeraktivität das konfigurierte
 * Auto-Lock-Timeout überschritten wurde, und sperrt in diesem Fall sofort den kompletten
 * In-Memory-Schlüsselzustand (nicht nur eine UI-Markierung als "gesperrt").
 */

const TICK_ALARM_NAME = 'passvault-next-tick'
const TICK_PERIOD_MINUTES = 0.5

/**
 * Automatische Update-Prüfung (siehe `src/shared/updateCheck.ts`): Alle 6 Stunden sowie sofort
 * bei jedem Start des Service Workers ein Blick auf die `manifest.json` des `main`-Branches.
 * Steht dort eine neuere Version, zeigt ein Badge auf dem Erweiterungssymbol (sichtbar auch ohne
 * geöffnetes Popup) darauf hin — ein echtes stilles Nachinstallieren ist für eine manuell aus
 * einer GitHub-Release-ZIP geladene Erweiterung nicht möglich (kein `update_url`).
 */
const UPDATE_CHECK_ALARM_NAME = 'passvault-next-update-check'
const UPDATE_CHECK_PERIOD_MINUTES = 360

const session = new Session()
let settings: ExtensionSettings = {
    credentials: null,
    autoLockMinutes: 5,
    deviceId: 'uninitialized',
    alwaysOfferPasswords: false,
    biometricUnlock: null,
}
let lastActivityAt = Date.now()

/**
 * Formular-Übermittlungen navigieren die Seite typischerweise weg, bevor ein Nutzer den
 * "Passwort speichern?"-Prompt sehen könnte (der Content-Script-Kontext der alten Seite wird
 * dabei zerstört) — daher stashed das Content-Script die erfassten Zugangsdaten hier, keyed nach
 * Tab-ID, und das Content-Script der *nächsten* geladenen Seite im selben Tab fragt beim
 * Hochfahren einmalig danach (siehe `src/content/index.ts`). TTL verhindert, dass ein sehr alter,
 * nie abgeholter Eintrag unbegrenzt im Speicher verbleibt.
 */
const PENDING_SAVE_TTL_MS = 2 * 60_000
const pendingSavesByTab = new Map<number, { pending: PendingSaveCredentials; storedAt: number }>()

chrome.tabs.onRemoved.addListener((tabId) => {
    pendingSavesByTab.delete(tabId)
})

async function initializeFromSettings(): Promise<void> {
    settings = await loadSettings()
    if (settings.credentials) {
        await session.configure(settings.credentials, settings.deviceId)
    }
}

function touchActivity(): void {
    lastActivityAt = Date.now()
}

function broadcast(message: BackgroundBroadcast): void {
    chrome.runtime.sendMessage(message).catch(() => {
        // Kein Listener (z. B. Popup gerade geschlossen) — unkritisch, Broadcasts sind best-effort.
    })
}

chrome.alarms.create(TICK_ALARM_NAME, { periodInMinutes: TICK_PERIOD_MINUTES })
chrome.alarms.create(UPDATE_CHECK_ALARM_NAME, { periodInMinutes: UPDATE_CHECK_PERIOD_MINUTES })

chrome.alarms.onAlarm.addListener((alarm) => {
    if (alarm.name === UPDATE_CHECK_ALARM_NAME) {
        void runUpdateCheck()
        return
    }
    if (alarm.name !== TICK_ALARM_NAME) return
    if (!session.isUnlocked) return

    const idleMs = Date.now() - lastActivityAt
    const timeoutMs = settings.autoLockMinutes * 60_000
    if (idleMs >= timeoutMs) {
        session.lock()
        broadcast({ type: 'SESSION_STATUS_CHANGED', status: session.statusPayload(settings.autoLockMinutes) })
    }
})

async function runUpdateCheck(): Promise<UpdateStatus> {
    const status = await checkForUpdate()
    await chrome.action.setBadgeText({ text: status.updateAvailable ? '1' : '' })
    if (status.updateAvailable) {
        await chrome.action.setBadgeBackgroundColor({ color: '#d93025' })
    }
    broadcast({ type: 'UPDATE_STATUS_CHANGED', status })
    return status
}

// Sofortige erste Prüfung beim Hochfahren des Service Workers (nicht erst nach 6 Stunden warten).
void runUpdateCheck()

chrome.runtime.onStartup.addListener(() => {
    void initializeFromSettings()
})

chrome.runtime.onInstalled.addListener(() => {
    void initializeFromSettings()
})

// Service Worker kann auch ohne onInstalled/onStartup-Ereignis neu hochfahren (z. B. nach
// Terminierung durch Chrome) — daher zusätzlich direkt beim Laden des Moduls initialisieren.
void initializeFromSettings()

onSettingsChanged((updated) => {
    settings = updated
    if (updated.credentials) {
        void session.configure(updated.credentials, updated.deviceId).then(() => {
            broadcast({ type: 'SESSION_STATUS_CHANGED', status: session.statusPayload(settings.autoLockMinutes) })
        })
    }
})

async function handleRequest(request: BackgroundRequest, tabId: number | null, origin: string | null): Promise<unknown> {
    switch (request.type) {
        case 'STASH_PENDING_SAVE':
            if (tabId !== null) {
                pendingSavesByTab.set(tabId, { pending: request.pending, storedAt: Date.now() })
            }
            return { stashed: tabId !== null }

        case 'TAKE_PENDING_SAVE': {
            if (tabId === null) return { pending: null }
            const entry = pendingSavesByTab.get(tabId)
            pendingSavesByTab.delete(tabId)
            if (!entry || Date.now() - entry.storedAt > PENDING_SAVE_TTL_MS) {
                return { pending: null }
            }
            return { pending: entry.pending }
        }

        case 'GET_SESSION_STATUS':
            return session.statusPayload(settings.autoLockMinutes)

        case 'REGISTER':
            await session.register(request.password)
            return session.statusPayload(settings.autoLockMinutes)

        case 'UNLOCK':
            await session.unlock(request.password)
            return session.statusPayload(settings.autoLockMinutes)

        case 'LOCK':
            session.lock()
            return session.statusPayload(settings.autoLockMinutes)

        case 'CHANGE_PASSWORD':
            await session.changePassword(request.oldPassword, request.newPassword)
            return { changed: true }

        case 'LIST_VAULTS':
            await session.loadVaults()
            return session.statusPayload(settings.autoLockMinutes)

        case 'SELECT_VAULT':
            await session.selectVault(request.vaultId)
            return session.statusPayload(settings.autoLockMinutes)

        case 'CREATE_VAULT':
            return { vaultId: await session.createVault() }

        case 'DELETE_VAULT':
            await session.deleteVault(request.vaultId)
            return session.statusPayload(settings.autoLockMinutes)

        case 'LIST_ACTIVE_VAULT_ITEMS':
            return session.listActiveVaultItems() satisfies VaultItemSummary[]

        case 'FIND_ITEMS_FOR_DOMAIN': {
            // Pins, Notizen und Passkey-Notizen nie per Autofill anbieten (Abschnitt 7.1).
            // Abgleich über die Basis-Domain, nicht über die exakte URL (Abschnitt 17); sortiert
            // nach Nähe zur Seite (17.4), bei gleicher Nähe neu → alt (18.1).
            const candidates = session.listAllDecryptedItems().filter((entry) => isAutofillCandidate(entry.item))
            return sortByCloseness(candidates, request.hostname, request.pathname ?? '') satisfies VaultItemSummary[]
        }

        case 'CHECK_LOCKED_MATCH_FOR_DOMAIN': {
            // Abschnitt 14: Nur relevant, wenn der Tresor gesperrt ist (im entsperrten Zustand
            // liefert FIND_ITEMS_FOR_DOMAIN bereits echte Treffer) und die Option aktiv ist.
            if (session.isUnlocked || !settings.alwaysOfferPasswords) return { hasMatch: false }
            const plainUrl = extractRegistrableDomain(request.hostname) ?? request.hostname
            return { hasMatch: await session.hasLockedMatchForDomain(plainUrl) }
        }

        case 'CREATE_ITEM': {
            const plainUrl = settings.alwaysOfferPasswords ? (extractRegistrableDomain(request.item.url) ?? '') : ''
            return { itemId: await session.createItem(request.item, plainUrl) }
        }

        case 'UPDATE_ITEM': {
            const plainUrl = settings.alwaysOfferPasswords ? (extractRegistrableDomain(request.item.url) ?? '') : ''
            await session.updateItem(request.itemId, request.item, plainUrl)
            return { updated: true }
        }

        case 'DELETE_ITEM':
            await session.deleteItem(request.itemId)
            return { deleted: true }

        case 'GENERATE_PASSWORD':
            return { password: generatePassword(DEFAULT_PASSWORD_OPTIONS) }

        case 'LOAD_ATTACHMENTS':
            return (await session.loadAttachments(request.itemId)) satisfies AttachmentMetaDto[]

        case 'UPLOAD_ATTACHMENT':
            await session.uploadAttachment(request.itemId, request.fileName, request.mimeType, request.dataBase64)
            return { uploaded: true }

        case 'DOWNLOAD_ATTACHMENT':
            return (await session.downloadAttachment(request.attachmentId, request.itemId)) satisfies DownloadedAttachment

        case 'DELETE_ATTACHMENT':
            await session.deleteAttachment(request.attachmentId, request.itemId)
            return { deleted: true }

        case 'RECORD_SUBMITTED_CREDENTIALS': {
            // Vom Content-Script nach einem bestätigten "Passwort speichern?"-Prompt gesendet
            // (siehe src/content/promptUi.ts). Legt einen neuen Eintrag an oder aktualisiert einen
            // bestehenden Login derselben Domain mit demselben Benutzernamen (ohne Groß-/
            // Kleinschreibung, Abschnitt 18.3) — so entstehen keine Dubletten. Bei mehreren
            // Treffern gewinnt der nächstgelegene (Abschnitt 17.4), bei gleicher Nähe der neueste.
            const submittedUsername = request.username.trim().toLowerCase()
            const sameUser = session
                .listAllDecryptedItems()
                .filter((entry) => (
                    isAutofillCandidate(entry.item)
                    && entry.item.username.trim().toLowerCase() === submittedUsername
                ))
            const existing = sortByCloseness(sameUser, request.hostname)[0]

            const plainUrl = settings.alwaysOfferPasswords ? (extractRegistrableDomain(request.hostname) ?? '') : ''

            if (existing) {
                const updated: ItemPlaintext = { ...existing.item, password: request.password }
                await session.updateItem(existing.itemId, updated, plainUrl)
                return { itemId: existing.itemId, created: false }
            }

            const plaintext: ItemPlaintext = {
                ...emptyItemPlaintext(),
                title: request.hostname,
                username: request.username,
                password: request.password,
                url: request.hostname,
            }
            const itemId = await session.createItem(plaintext, plainUrl)
            return { itemId, created: true }
        }

        case 'PASSKEY_LIST_ALL':
            return session.listAllPasskeys()

        case 'PASSKEY_LIST_FOR_RP':
            if (!origin || !isValidRpIdForOrigin(origin, request.rpId)) {
                throw new Error('rp_id passt nicht zur aufrufenden Origin.')
            }
            return session.listPasskeysForRp(request.rpId)

        case 'PASSKEY_CREATE':
            if (!origin) throw new Error('Unbekannte Origin — Registrierung verweigert.')
            return session.createPasskey(
                request.rpId,
                request.userHandleB64u,
                request.userName,
                request.userDisplayName,
                request.excludeCredentialIds,
                origin,
            )

        case 'PASSKEY_SIGN':
            if (!origin) throw new Error('Unbekannte Origin — Signatur verweigert.')
            return session.signPasskeyAssertion(request.credentialIdB64u, base64UrlToBytes(request.clientDataHashB64u), origin)

        case 'PASSKEY_DELETE':
            await session.deletePasskey(request.credentialIdB64u)
            return { deleted: true }

        case 'GET_UPDATE_STATUS':
            return await loadUpdateStatus() satisfies UpdateStatus

        case 'CHECK_FOR_UPDATE':
            return await runUpdateCheck() satisfies UpdateStatus

        default: {
            const exhaustiveCheck: never = request
            throw new Error(`Unbekannter Request-Typ: ${JSON.stringify(exhaustiveCheck)}`)
        }
    }
}

chrome.runtime.onMessage.addListener((request: BackgroundRequest, sender, sendResponse) => {
    touchActivity()

    handleRequest(request, sender.tab?.id ?? null, sender.origin ?? null)
        .then((data) => {
            const response: BackgroundResponse = { ok: true, data }
            sendResponse(response)
        })
        .catch((error: unknown) => {
            const response: BackgroundResponse = {
                ok: false,
                error: error instanceof ApiException
                    ? error.code
                    : error instanceof Error
                        ? 'client_error'
                        : 'unknown_error',
                message: error instanceof Error ? error.message : String(error),
            }
            sendResponse(response)
        })

    return true // signalisiert: sendResponse wird asynchron aufgerufen
})

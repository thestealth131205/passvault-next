import { attachAutofillIcon, fillCredentials } from './autofillUi'
import { detectForms, type DetectedForm } from './formDetector'
import { showSavePrompt } from './promptUi'
import type {
    BackgroundRequest,
    BackgroundResponse,
    ContentScriptRequest,
    PendingSaveCredentials,
    VaultItemSummary,
} from '@/shared/messages'

let lastDetectedForms: DetectedForm[] = []

/**
 * Content-Script-Einstiegspunkt: Formular-Erkennung, Autofill-Icon pro erkanntem Feld-Paar,
 * "Passwort speichern?"-Prompt bei Formular-Submit bzw. nach einem Navigationswechsel (siehe
 * Kommentar in `src/background/index.ts` zu `STASH_PENDING_SAVE`/`TAKE_PENDING_SAVE`).
 *
 * Läuft auf jeder `http(s)://`-Seite (`manifest.json` → `content_scripts`), `all_frames: true` für
 * Login-Formulare in Iframes (z. B. eingebettete SSO-Formulare). Enthält selbst keinerlei
 * Schlüsselmaterial oder dauerhaften Klartext — jede Entschlüsselung erfolgt im Hintergrund-
 * Service-Worker, das Content-Script bekommt nur das Ergebnis für die aktuelle Domain.
 */

function sendToBackground<T>(request: BackgroundRequest): Promise<T> {
    return new Promise((resolve, reject) => {
        chrome.runtime.sendMessage(request, (response: BackgroundResponse<T> | undefined) => {
            if (chrome.runtime.lastError) {
                reject(new Error(chrome.runtime.lastError.message))
                return
            }
            if (!response) {
                reject(new Error('Keine Antwort vom Hintergrund-Service-Worker erhalten.'))
                return
            }
            if (!response.ok) {
                reject(new Error(response.message ?? response.error))
                return
            }
            resolve(response.data)
        })
    })
}

async function loadMatchesForCurrentDomain(): Promise<VaultItemSummary[]> {
    try {
        return await sendToBackground<VaultItemSummary[]>({
            type: 'FIND_ITEMS_FOR_DOMAIN',
            hostname: window.location.hostname,
        })
    } catch {
        // Tresor gesperrt, kein Server konfiguriert, o. ä. — Autofill-Dropdown zeigt dann "keine Treffer".
        return []
    }
}

function wireFormDetection(): void {
    const forms = detectForms(document)
    lastDetectedForms = forms
    for (const { passwordInput, usernameInput } of forms) {
        attachAutofillIcon(usernameInput, passwordInput, loadMatchesForCurrentDomain)
    }
}

/**
 * Manuelles Ausfüllen aus dem Popup heraus (`src/popup/`): füllt den zuletzt erkannten
 * Formular-Feldsatz der Seite mit dem vom Nutzer gewählten Eintrag. Antwortet mit `{ filled:
 * false }`, wenn auf der aktuellen Seite kein Passwortfeld erkannt wurde — das Popup zeigt dem
 * Nutzer dann einen entsprechenden Hinweis, statt stillschweigend nichts zu tun.
 */
chrome.runtime.onMessage.addListener((request: ContentScriptRequest, _sender, sendResponse) => {
    if (request.type !== 'FILL_ITEM') return undefined

    const target = lastDetectedForms[0]
    if (!target) {
        sendResponse({ filled: false })
        return undefined
    }

    fillCredentials(target.usernameInput, target.passwordInput, request.item)
    sendResponse({ filled: true })
    return undefined
})

function wireSubmitCapture(): void {
    document.addEventListener(
        'submit',
        (event) => {
            const formEl = event.target
            if (!(formEl instanceof HTMLFormElement)) return

            const passwordInput = formEl.querySelector<HTMLInputElement>('input[type="password"]')
            if (!passwordInput || !passwordInput.value) return

            const forms = detectForms(document)
            const match = forms.find((f) => f.passwordInput === passwordInput)
            const usernameValue = match?.usernameInput?.value ?? ''

            const pending: PendingSaveCredentials = {
                hostname: window.location.hostname,
                pageUrl: window.location.href,
                username: usernameValue,
                password: passwordInput.value,
                existingItemId: null,
            }

            // Best-effort, ohne auf die Antwort zu warten — das Formular navigiert ggf. sofort weg.
            void sendToBackground({ type: 'STASH_PENDING_SAVE', pending }).catch(() => {})
        },
        true,
    )
}

async function showPendingSavePromptIfAny(): Promise<void> {
    let pending: PendingSaveCredentials | null
    try {
        const result = await sendToBackground<{ pending: PendingSaveCredentials | null }>({ type: 'TAKE_PENDING_SAVE' })
        pending = result.pending
    } catch {
        return
    }
    if (!pending) return
    if (pending.hostname !== window.location.hostname) return

    const matches = await loadMatchesForCurrentDomain()
    const existing = matches.find((m) => m.item.username === pending!.username)

    showSavePrompt(pending.hostname, pending.username, existing !== undefined, (choice) => {
        if (choice.action === 'dismiss') return
        void sendToBackground({
            type: 'RECORD_SUBMITTED_CREDENTIALS',
            hostname: pending!.hostname,
            username: pending!.username,
            password: pending!.password,
        }).catch(() => {
            // Tresor gesperrt o. ä. — der Nutzer kann den Eintrag später manuell im Popup anlegen.
        })
    })
}

function observeDynamicForms(): void {
    const observer = new MutationObserver(() => {
        wireFormDetection()
    })
    observer.observe(document.documentElement, { childList: true, subtree: true })
}

wireFormDetection()
wireSubmitCapture()
observeDynamicForms()
void showPendingSavePromptIfAny()

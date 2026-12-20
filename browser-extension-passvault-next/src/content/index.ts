import { attachAutofillIcon, fillCredentials } from './autofillUi'
import { sendToBackground } from './backgroundRelay'
import { detectForms, type DetectedForm } from './formDetector'
import { showSavePrompt } from './promptUi'
import { initWebauthnRelay } from './webauthnRelay'
import type { ContentScriptRequest, PendingSaveCredentials, VaultItemSummary } from '@/shared/messages'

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

/**
 * Liefert die entschlüsselten Treffer für die aktuelle Domain sowie (Abschnitt 14, "Passwörter
 * immer bereitstellen") einen Hinweis, ob trotz gesperrtem Tresor ein Treffer existiert — rein
 * anhand der unverschlüsselten `plainUrl`, ohne jeden Inhalt. Das Dropdown zeigt dann "Eintrag
 * gefunden — entsperren" statt pauschal "keine Treffer", sofern die Option aktiv ist.
 */
async function loadMatchesForCurrentDomain(): Promise<{ matches: VaultItemSummary[]; lockedMatchExists: boolean }> {
    try {
        const matches = await sendToBackground<VaultItemSummary[]>({
            type: 'FIND_ITEMS_FOR_DOMAIN',
            hostname: window.location.hostname,
            pathname: window.location.pathname,
        })
        if (matches.length > 0) {
            return { matches, lockedMatchExists: false }
        }
        const { hasMatch } = await sendToBackground<{ hasMatch: boolean }>({
            type: 'CHECK_LOCKED_MATCH_FOR_DOMAIN',
            hostname: window.location.hostname,
        })
        return { matches: [], lockedMatchExists: hasMatch }
    } catch {
        // Kein Server konfiguriert, o. ä. — Autofill-Dropdown zeigt dann "keine Treffer".
        return { matches: [], lockedMatchExists: false }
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

    const { matches } = await loadMatchesForCurrentDomain()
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
initWebauthnRelay()
void showPendingSavePromptIfAny()

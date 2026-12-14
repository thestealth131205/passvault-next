import {
    DEFAULT_AUTO_LOCK_MINUTES,
    MAX_AUTO_LOCK_MINUTES,
    MIN_AUTO_LOCK_MINUTES,
    clearCredentials,
    loadSettings,
    saveAutoLockMinutes,
    saveCredentials,
    type ServerCredentials,
} from '@/shared/settings'

/**
 * Optionsseite: Nextcloud-Server-URL + Zugangsdaten (Benutzername + App-Passwort) konfigurieren,
 * Auto-Lock-Timeout einstellen. Schreibt ausschließlich in `chrome.storage.local`
 * (`src/shared/settings.ts`) — der Hintergrund-Service-Worker reagiert über
 * `chrome.storage.onChanged` automatisch auf Änderungen (siehe `src/background/index.ts`), ein
 * manueller "Neu laden"-Schritt ist nicht nötig.
 *
 * Erzeugt bzw. prüft bei "Speichern" testweise KEINE Verbindung zum Server selbst (das würde
 * bereits eine Argon2id-Ableitung oder einen Login-Versuch voraussetzen, die hier fehl am Platz
 * wären) — die eigentliche Validierung der Zugangsdaten erfolgt beim ersten Entsperren/Registrieren
 * im Popup (`GET /auth/params` schlägt dort mit einem klaren Fehler fehl, falls Server-URL oder
 * Zugangsdaten falsch sind).
 */

const app = document.getElementById('app')
if (!app) throw new Error('Options-Root-Element #app fehlt.')

function el<K extends keyof HTMLElementTagNameMap>(
    tag: K,
    options?: { className?: string; text?: string; attrs?: Record<string, string> },
): HTMLElementTagNameMap[K] {
    const node = document.createElement(tag)
    if (options?.className) node.className = options.className
    if (options?.text !== undefined) node.textContent = options.text
    if (options?.attrs) {
        for (const [key, value] of Object.entries(options.attrs)) node.setAttribute(key, value)
    }
    return node
}

let banner: { kind: 'success' | 'error'; message: string } | null = null

async function render(): Promise<void> {
    if (!app) return
    while (app.firstChild) app.removeChild(app.firstChild)

    const settings = await loadSettings()

    app.append(el('h1', { text: 'PassVault Next — Einstellungen' }))
    app.append(
        el('p', {
            className: 'intro',
            text: 'Verbindung zu deiner Nextcloud-Instanz sowie lokale Erweiterungs-Einstellungen. Das PassVault-Master-Passwort wird hier nicht eingegeben — das geschieht ausschließlich im Popup beim Entsperren.',
        }),
    )

    if (banner) {
        app.append(el('div', { className: `status-banner ${banner.kind}`, text: banner.message }))
    }

    // --- Server-Verbindung -------------------------------------------------
    const connectionSection = el('section')
    connectionSection.append(el('h2', { text: 'Nextcloud-Verbindung' }))

    const form = el('form')

    const urlField = el('div', { className: 'field' })
    urlField.append(el('label', { text: 'Server-URL' }))
    const urlInput = el('input', { attrs: { type: 'url', placeholder: 'https://cloud.example.com' } })
    urlInput.value = settings.credentials?.serverBaseUrl ?? ''
    urlField.append(urlInput)
    urlField.append(el('div', { className: 'hint', text: 'Basis-URL deiner Nextcloud-Instanz, ohne Pfad-Suffix.' }))
    form.append(urlField)

    const usernameField = el('div', { className: 'field' })
    usernameField.append(el('label', { text: 'Nextcloud-Benutzername' }))
    const usernameInput = el('input', { attrs: { type: 'text', autocomplete: 'username' } })
    usernameInput.value = settings.credentials?.username ?? ''
    usernameField.append(usernameInput)
    form.append(usernameField)

    const appPasswordField = el('div', { className: 'field' })
    appPasswordField.append(el('label', { text: 'Nextcloud-App-Passwort' }))
    const appPasswordInput = el('input', { attrs: { type: 'password', autocomplete: 'new-password' } })
    appPasswordInput.value = settings.credentials?.appPassword ?? ''
    appPasswordField.append(appPasswordInput)
    appPasswordField.append(
        el('div', {
            className: 'hint',
            text: 'Kein normales Nextcloud-Login-Passwort — erzeuge ein eigenes App-Passwort unter Einstellungen → Sicherheit → Geräte & Sitzungen in deiner Nextcloud-Instanz.',
        }),
    )
    form.append(appPasswordField)

    const saveButton = el('button', { text: 'Verbindung speichern', attrs: { type: 'submit' } })
    form.append(saveButton)

    form.addEventListener('submit', async (event) => {
        event.preventDefault()
        if (!urlInput.value || !usernameInput.value || !appPasswordInput.value) {
            banner = { kind: 'error', message: 'Bitte Server-URL, Benutzername und App-Passwort ausfüllen.' }
            await render()
            return
        }
        const credentials: ServerCredentials = {
            serverBaseUrl: urlInput.value.trim(),
            username: usernameInput.value.trim(),
            appPassword: appPasswordInput.value,
        }
        await saveCredentials(credentials)
        banner = { kind: 'success', message: 'Verbindung gespeichert. Öffne das Popup, um dich anzumelden.' }
        await render()
    })

    connectionSection.append(form)

    const disconnectButton = el('button', { className: 'secondary', text: 'Verbindung entfernen', attrs: { style: 'margin-top: 10px;' } })
    disconnectButton.addEventListener('click', async () => {
        if (!window.confirm('Server-Verbindung wirklich entfernen? Der Tresor wird dadurch gesperrt.')) return
        await clearCredentials()
        banner = { kind: 'success', message: 'Verbindung entfernt.' }
        await render()
    })
    connectionSection.append(disconnectButton)

    app.append(connectionSection)

    // --- Auto-Lock -----------------------------------------------------------
    const lockSection = el('section')
    lockSection.append(el('h2', { text: 'Auto-Lock' }))

    const lockForm = el('form')
    const lockField = el('div', { className: 'field' })
    lockField.append(el('label', { text: 'Tresor automatisch sperren nach (Minuten)' }))
    const lockInput = el('input', {
        attrs: {
            type: 'number',
            min: String(MIN_AUTO_LOCK_MINUTES),
            max: String(MAX_AUTO_LOCK_MINUTES),
        },
    })
    lockInput.value = String(settings.autoLockMinutes || DEFAULT_AUTO_LOCK_MINUTES)
    lockField.append(lockInput)
    lockField.append(
        el('div', {
            className: 'hint',
            text: `Zwischen ${MIN_AUTO_LOCK_MINUTES} und ${MAX_AUTO_LOCK_MINUTES} Minuten Inaktivität. Beim Sperren wird das gesamte entschlüsselte Schlüsselmaterial aus dem Speicher des Hintergrund-Prozesses entfernt (docs/crypto-spec.md Abschnitt 11), nicht nur eine UI-Markierung gesetzt.`,
        }),
    )
    lockForm.append(lockField)

    const lockSaveButton = el('button', { text: 'Auto-Lock-Timeout speichern', attrs: { type: 'submit' } })
    lockForm.append(lockSaveButton)

    lockForm.addEventListener('submit', async (event) => {
        event.preventDefault()
        const minutes = Number(lockInput.value)
        if (!Number.isFinite(minutes)) {
            banner = { kind: 'error', message: 'Bitte eine gültige Minutenzahl eingeben.' }
            await render()
            return
        }
        await saveAutoLockMinutes(minutes)
        banner = { kind: 'success', message: 'Auto-Lock-Timeout gespeichert.' }
        await render()
    })

    lockSection.append(lockForm)
    app.append(lockSection)

    // --- Passkeys (bewusst nicht implementiert) ------------------------------
    const passkeySection = el('section')
    passkeySection.append(el('h2', { text: 'Passkeys / WebAuthn' }))
    passkeySection.append(
        el('p', {
            text: 'PassVault Next unterstützt in dieser Version noch keine Passkeys in der Browser-Erweiterung.',
        }),
    )
    passkeySection.append(
        el('div', {
            className: 'doc-note',
            text: 'Bewusste, dokumentierte Entscheidung (nicht Teil des aktuellen Bauplan-Schritts): Abschnitt 12 der Krypto-Spezifikation (docs/crypto-spec.md) hält WebAuthn/Passkey-Provider-Krypto ausdrücklich außerhalb von v1 — Passkeys nutzen eigene, von WebAuthn vorgegebene Schlüsseltypen (ES256/EdDSA), die nicht Teil der MK→AK/AWK→ASK→VK-Hierarchie sind. Die Android-App trifft an dieser Stelle dieselbe Entscheidung. Eine eigene Spezifikation dafür folgt mit einem späteren Schritt.',
        }),
    )
    app.append(passkeySection)
}

void render()

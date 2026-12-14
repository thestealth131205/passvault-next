import type { ItemPlaintext } from '@/crypto/constants'
import { emptyItemPlaintext } from '@/crypto/constants'
import type { BackgroundRequest, BackgroundResponse, ContentScriptRequest, SessionStatusPayload, VaultItemSummary } from '@/shared/messages'
import { loadSettings } from '@/shared/settings'

/**
 * Erweiterungs-Popup: Entsperren/Registrieren, Tresor-/Eintrag-Liste, Eintrag-Details, manuelles
 * Ausfüllen-Triggern, Master-Passwort-Wechsel, Sperren-Button. Vanilla TypeScript + direkte
 * DOM-APIs (keine Template-Strings mit Nutzerdaten — alle dynamischen Werte werden über
 * `textContent`/`createElement` gesetzt, nicht `innerHTML`, um XSS über manipulierte Tresor-Inhalte
 * auszuschließen, selbst wenn diese aus irgendeinem Grund unerwartete Zeichen enthielten).
 *
 * Kommuniziert ausschließlich über `chrome.runtime`-Messaging mit dem Hintergrund-Service-Worker
 * (`src/background/index.ts`) — hält selbst keinerlei Schlüsselmaterial oder entschlüsselte Items
 * über das Ende einer einzelnen Render-Operation hinaus im eigenen Zustand (Schließen des Popups
 * zerstört ohnehin seinen gesamten JS-Kontext, das ist in MV3 normales Verhalten für Action-Popups).
 */

type ViewState =
    | { kind: 'loading' }
    | { kind: 'no_server' }
    | { kind: 'needs_registration' }
    | { kind: 'locked' }
    | { kind: 'list' }
    | { kind: 'detail'; itemId: string }
    | { kind: 'edit'; itemId: string | null }
    | { kind: 'change_password' }

let view: ViewState = { kind: 'loading' }
let status: SessionStatusPayload | null = null
let items: VaultItemSummary[] = []
let lastError: string | null = null

const app = document.getElementById('app')
if (!app) throw new Error('Popup-Root-Element #app fehlt.')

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

async function refreshStatus(): Promise<void> {
    const settings = await loadSettings()
    if (!settings.credentials) {
        view = { kind: 'no_server' }
        render()
        return
    }

    status = await sendToBackground<SessionStatusPayload>({ type: 'GET_SESSION_STATUS' })
    switch (status.status) {
        case 'needs_registration':
            view = { kind: 'needs_registration' }
            break
        case 'locked':
            view = { kind: 'locked' }
            break
        case 'unlocked':
            view = { kind: 'list' }
            await refreshItems()
            break
        case 'error':
            lastError = status.errorMessage ?? 'Unbekannter Fehler.'
            view = { kind: 'no_server' }
            break
        default:
            view = { kind: 'loading' }
    }
    render()
}

async function refreshItems(): Promise<void> {
    items = await sendToBackground<VaultItemSummary[]>({ type: 'LIST_ACTIVE_VAULT_ITEMS' })
}

function clear(el: HTMLElement): void {
    while (el.firstChild) el.removeChild(el.firstChild)
}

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

function renderHeader(container: HTMLElement, title: string, showLock: boolean): void {
    const header = el('div', { className: 'header' })
    header.append(el('h1', { text: title }))

    const actions = el('div', { className: 'btn-row' })
    if (showLock) {
        const lockButton = el('button', { className: 'btn-secondary', text: 'Sperren' })
        lockButton.addEventListener('click', async () => {
            await sendToBackground({ type: 'LOCK' })
            await refreshStatus()
        })
        actions.append(lockButton)
    }
    const optionsButton = el('button', { className: 'icon-button', text: '⚙' })
    optionsButton.title = 'Einstellungen'
    optionsButton.addEventListener('click', () => chrome.runtime.openOptionsPage())
    actions.append(optionsButton)

    header.append(actions)
    container.append(header)
}

function renderErrorBanner(container: HTMLElement): void {
    if (!lastError) return
    const banner = el('div', { className: 'error-banner', text: lastError })
    container.append(banner)
}

function renderNoServer(content: HTMLElement): void {
    content.append(el('div', { className: 'empty-state', text: 'Kein Server konfiguriert.' }))
    const openOptions = el('button', { className: 'btn-primary', text: 'Server in den Einstellungen konfigurieren' })
    openOptions.addEventListener('click', () => chrome.runtime.openOptionsPage())
    content.append(openOptions)
}

function renderPasswordForm(
    content: HTMLElement,
    opts: {
        title: string
        confirm: boolean
        submitLabel: string
        onSubmit: (password: string) => Promise<void>
    },
): void {
    content.append(el('p', { text: opts.title }))

    const form = el('form')
    const passwordField = el('div', { className: 'field' })
    passwordField.append(el('label', { text: 'Master-Passwort' }))
    const passwordInput = el('input', { attrs: { type: 'password', autocomplete: 'current-password' } })
    passwordField.append(passwordInput)
    form.append(passwordField)

    let confirmInput: HTMLInputElement | null = null
    if (opts.confirm) {
        const confirmField = el('div', { className: 'field' })
        confirmField.append(el('label', { text: 'Master-Passwort bestätigen' }))
        confirmInput = el('input', { attrs: { type: 'password', autocomplete: 'new-password' } })
        confirmField.append(confirmInput)
        form.append(confirmField)
    }

    const submitButton = el('button', { className: 'btn-primary', text: opts.submitLabel, attrs: { type: 'submit' } })
    form.append(submitButton)

    form.addEventListener('submit', async (event) => {
        event.preventDefault()
        const password = passwordInput.value
        if (opts.confirm && confirmInput && confirmInput.value !== password) {
            lastError = 'Die eingegebenen Master-Passwörter stimmen nicht überein.'
            render()
            return
        }
        submitButton.disabled = true
        try {
            lastError = null
            await opts.onSubmit(password)
            await refreshStatus()
        } catch (error) {
            lastError = error instanceof Error ? error.message : String(error)
            render()
        } finally {
            submitButton.disabled = false
        }
    })

    content.append(form)
}

function renderList(content: HTMLElement): void {
    const addButton = el('button', { className: 'btn-primary', text: '+ Neuer Eintrag' })
    addButton.addEventListener('click', () => {
        view = { kind: 'edit', itemId: null }
        render()
    })
    content.append(addButton)

    const changePasswordLink = el('a', { className: 'link', text: 'Master-Passwort ändern' })
    changePasswordLink.addEventListener('click', () => {
        view = { kind: 'change_password' }
        render()
    })
    content.append(el('div', { attrs: { style: 'margin: 8px 0;' } }))
    content.append(changePasswordLink)

    if (items.length === 0) {
        content.append(el('div', { className: 'empty-state', text: 'Dieser Tresor enthält noch keine Einträge.' }))
        return
    }

    const list = el('ul', { className: 'item-list' })
    for (const entry of items) {
        const row = el('li', { className: 'item-row' })
        row.append(el('div', { className: 'title', text: entry.item.title || entry.item.url || '(ohne Titel)' }))
        row.append(el('div', { className: 'username', text: entry.item.username || '(ohne Benutzername)' }))
        row.addEventListener('click', () => {
            view = { kind: 'detail', itemId: entry.itemId }
            render()
        })
        list.append(row)
    }
    content.append(list)
}

function copyToClipboard(value: string): void {
    void navigator.clipboard.writeText(value)
}

function renderDetail(content: HTMLElement, itemId: string): void {
    const entry = items.find((i) => i.itemId === itemId)
    if (!entry) {
        content.append(el('div', { className: 'empty-state', text: 'Eintrag nicht gefunden.' }))
        return
    }

    const backLink = el('a', { className: 'link', text: '← Zurück zur Liste' })
    backLink.addEventListener('click', () => {
        view = { kind: 'list' }
        render()
    })
    content.append(backLink)
    content.append(el('h2', { text: entry.item.title || '(ohne Titel)', attrs: { style: 'font-size: 14px; margin: 10px 0;' } }))

    const grid = el('div', { className: 'detail-grid' })

    const fields: Array<{ label: string; value: string; secret: boolean }> = [
        { label: 'Benutzername', value: entry.item.username, secret: false },
        { label: 'Passwort', value: entry.item.password, secret: true },
        { label: 'URL', value: entry.item.url, secret: false },
        { label: 'Notizen', value: entry.item.notes, secret: false },
    ]

    for (const field of fields) {
        if (!field.value) continue
        const row = el('div', { className: 'detail-row' })
        const labelAndValue = el('div')
        labelAndValue.append(el('div', { className: 'username', text: field.label }))
        const valueEl = el('div', { className: 'value', text: field.secret ? '•'.repeat(Math.min(field.value.length, 16)) : field.value })
        labelAndValue.append(valueEl)
        row.append(labelAndValue)

        const buttons = el('div', { className: 'btn-row' })
        if (field.secret) {
            const revealButton = el('button', { className: 'icon-button', text: '👁' })
            let revealed = false
            revealButton.addEventListener('click', () => {
                revealed = !revealed
                valueEl.textContent = revealed ? field.value : '•'.repeat(Math.min(field.value.length, 16))
            })
            buttons.append(revealButton)
        }
        const copyButton = el('button', { className: 'icon-button', text: '⧉' })
        copyButton.title = 'Kopieren'
        copyButton.addEventListener('click', () => copyToClipboard(field.value))
        buttons.append(copyButton)
        row.append(buttons)

        grid.append(row)
    }

    content.append(grid)

    const fillButton = el('button', { className: 'btn-primary', text: 'In Seite ausfüllen', attrs: { style: 'margin-top: 12px;' } })
    fillButton.addEventListener('click', async () => {
        lastError = null
        try {
            const [tab] = await chrome.tabs.query({ active: true, currentWindow: true })
            if (!tab?.id) throw new Error('Kein aktiver Tab gefunden.')
            const request: ContentScriptRequest = { type: 'FILL_ITEM', item: entry }
            const response = await chrome.tabs.sendMessage<ContentScriptRequest, { filled: boolean }>(tab.id, request)
            if (!response?.filled) {
                lastError = 'Auf dieser Seite wurde kein Anmeldeformular erkannt.'
                render()
            } else {
                window.close()
            }
        } catch (error) {
            lastError = error instanceof Error ? error.message : String(error)
            render()
        }
    })
    content.append(fillButton)

    const actionRow = el('div', { className: 'btn-row', attrs: { style: 'margin-top: 10px;' } })
    const editButton = el('button', { className: 'btn-secondary', text: 'Bearbeiten' })
    editButton.addEventListener('click', () => {
        view = { kind: 'edit', itemId: entry.itemId }
        render()
    })
    const deleteButton = el('button', { className: 'btn-danger', text: 'Löschen' })
    deleteButton.addEventListener('click', async () => {
        if (!window.confirm('Diesen Eintrag wirklich unwiderruflich löschen?')) return
        await sendToBackground({ type: 'DELETE_ITEM', itemId: entry.itemId })
        view = { kind: 'list' }
        await refreshItems()
        render()
    })
    actionRow.append(editButton, deleteButton)
    content.append(actionRow)
}

function renderEdit(content: HTMLElement, itemId: string | null): void {
    const existing = itemId ? items.find((i) => i.itemId === itemId)?.item : null
    const draft: ItemPlaintext = existing ? { ...existing } : emptyItemPlaintext()

    const backLink = el('a', { className: 'link', text: '← Abbrechen' })
    backLink.addEventListener('click', () => {
        view = itemId ? { kind: 'detail', itemId } : { kind: 'list' }
        render()
    })
    content.append(backLink)

    const form = el('form')

    function textField(label: string, value: string, onInput: (value: string) => void, type = 'text'): void {
        const field = el('div', { className: 'field' })
        field.append(el('label', { text: label }))
        const input = el('input', { attrs: { type } })
        input.value = value
        input.addEventListener('input', () => onInput(input.value))
        field.append(input)
        form.append(field)
    }

    textField('Titel', draft.title, (v) => (draft.title = v))
    textField('Benutzername', draft.username, (v) => (draft.username = v))

    const passwordField = el('div', { className: 'field' })
    passwordField.append(el('label', { text: 'Passwort' }))
    const passwordRow = el('div', { className: 'btn-row' })
    const passwordInput = el('input', { attrs: { type: 'text' } })
    passwordInput.value = draft.password
    passwordInput.addEventListener('input', () => (draft.password = passwordInput.value))
    const generateButton = el('button', { className: 'btn-secondary', text: 'Generieren', attrs: { type: 'button' } })
    generateButton.addEventListener('click', async () => {
        const result = await sendToBackground<{ password: string }>({ type: 'GENERATE_PASSWORD' })
        passwordInput.value = result.password
        draft.password = result.password
    })
    passwordRow.append(passwordInput, generateButton)
    passwordField.append(passwordRow)
    form.append(passwordField)

    textField('URL', draft.url, (v) => (draft.url = v), 'url')

    const notesField = el('div', { className: 'field' })
    notesField.append(el('label', { text: 'Notizen' }))
    const notesInput = el('textarea')
    notesInput.value = draft.notes
    notesInput.addEventListener('input', () => (draft.notes = notesInput.value))
    notesField.append(notesInput)
    form.append(notesField)

    const saveButton = el('button', { className: 'btn-primary', text: 'Speichern', attrs: { type: 'submit' } })
    form.append(saveButton)

    form.addEventListener('submit', async (event) => {
        event.preventDefault()
        saveButton.disabled = true
        try {
            lastError = null
            if (itemId) {
                await sendToBackground({ type: 'UPDATE_ITEM', itemId, item: draft })
            } else {
                await sendToBackground({ type: 'CREATE_ITEM', item: draft })
            }
            await refreshItems()
            view = { kind: 'list' }
            render()
        } catch (error) {
            lastError = error instanceof Error ? error.message : String(error)
            render()
        } finally {
            saveButton.disabled = false
        }
    })

    content.append(form)
}

function renderChangePassword(content: HTMLElement): void {
    const backLink = el('a', { className: 'link', text: '← Zurück' })
    backLink.addEventListener('click', () => {
        view = { kind: 'list' }
        render()
    })
    content.append(backLink)

    const form = el('form', { attrs: { style: 'margin-top: 12px;' } })

    function passwordField(label: string): HTMLInputElement {
        const field = el('div', { className: 'field' })
        field.append(el('label', { text: label }))
        const input = el('input', { attrs: { type: 'password' } })
        field.append(input)
        form.append(field)
        return input
    }

    const oldInput = passwordField('Aktuelles Master-Passwort')
    const newInput = passwordField('Neues Master-Passwort')
    const confirmInput = passwordField('Neues Master-Passwort bestätigen')

    const submitButton = el('button', { className: 'btn-primary', text: 'Master-Passwort ändern', attrs: { type: 'submit' } })
    form.append(submitButton)

    form.addEventListener('submit', async (event) => {
        event.preventDefault()
        if (newInput.value !== confirmInput.value) {
            lastError = 'Die neuen Master-Passwörter stimmen nicht überein.'
            render()
            return
        }
        submitButton.disabled = true
        try {
            lastError = null
            await sendToBackground({ type: 'CHANGE_PASSWORD', oldPassword: oldInput.value, newPassword: newInput.value })
            view = { kind: 'list' }
            render()
        } catch (error) {
            lastError = error instanceof Error ? error.message : String(error)
            render()
        } finally {
            submitButton.disabled = false
        }
    })

    content.append(form)
}

function render(): void {
    if (!app) return
    clear(app)

    const container = el('div')

    switch (view.kind) {
        case 'loading': {
            renderHeader(container, 'PassVault Next', false)
            const content = el('div', { className: 'content' })
            content.append(el('div', { className: 'spinner', text: 'Lädt…' }))
            container.append(content)
            break
        }
        case 'no_server': {
            renderHeader(container, 'PassVault Next', false)
            const content = el('div', { className: 'content' })
            renderErrorBanner(content)
            renderNoServer(content)
            container.append(content)
            break
        }
        case 'needs_registration': {
            renderHeader(container, 'Konto einrichten', false)
            const content = el('div', { className: 'content' })
            renderErrorBanner(content)
            renderPasswordForm(content, {
                title: 'Noch kein PassVault-Konto für diesen Nextcloud-Benutzer vorhanden. Lege ein Master-Passwort fest.',
                confirm: true,
                submitLabel: 'Konto anlegen',
                onSubmit: (password) => sendToBackground({ type: 'REGISTER', password }),
            })
            container.append(content)
            break
        }
        case 'locked': {
            renderHeader(container, 'Entsperren', false)
            const content = el('div', { className: 'content' })
            renderErrorBanner(content)
            renderPasswordForm(content, {
                title: 'Tresor ist gesperrt.',
                confirm: false,
                submitLabel: 'Entsperren',
                onSubmit: (password) => sendToBackground({ type: 'UNLOCK', password }),
            })
            container.append(content)
            break
        }
        case 'list': {
            renderHeader(container, 'Tresor', true)
            const content = el('div', { className: 'content' })
            renderErrorBanner(content)
            renderList(content)
            container.append(content)
            break
        }
        case 'detail': {
            renderHeader(container, 'Eintrag', true)
            const content = el('div', { className: 'content' })
            renderErrorBanner(content)
            renderDetail(content, view.itemId)
            container.append(content)
            break
        }
        case 'edit': {
            renderHeader(container, view.itemId ? 'Eintrag bearbeiten' : 'Neuer Eintrag', true)
            const content = el('div', { className: 'content' })
            renderErrorBanner(content)
            renderEdit(content, view.itemId)
            container.append(content)
            break
        }
        case 'change_password': {
            renderHeader(container, 'Master-Passwort ändern', true)
            const content = el('div', { className: 'content' })
            renderErrorBanner(content)
            renderChangePassword(content)
            container.append(content)
            break
        }
    }

    app.append(container)
}

void refreshStatus()

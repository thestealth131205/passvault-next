import type { ItemCategory, ItemPlaintext } from '@/crypto/constants'
import { emptyItemPlaintext, isAutofillCandidate, resolveItemCategory } from '@/crypto/constants'
import { CATEGORY_META, CATEGORY_ORDER } from '@/shared/categoryMeta'
import type { BackgroundBroadcast, BackgroundRequest, BackgroundResponse, ContentScriptRequest, PasskeyMetadataForRp, SessionStatusPayload, VaultItemSummary } from '@/shared/messages'
import { loadSettings, saveBiometricUnlock, type ExtensionSettings } from '@/shared/settings'
import {
    BiometricUnlockUnavailableError,
    enrollBiometricUnlock,
    isPlatformAuthenticatorAvailable,
    unlockWithBiometrics,
} from '@/crypto/biometricUnlock'
import { RELEASES_URL, type UpdateStatus } from '@/shared/updateCheck'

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
    | { kind: 'edit'; itemId: string | null; category: ItemCategory }
    | { kind: 'change_password' }
    | { kind: 'passkeys' }
    | { kind: 'biometric_setup' }

let view: ViewState = { kind: 'loading' }
let status: SessionStatusPayload | null = null
let items: VaultItemSummary[] = []
/** Echte WebAuthn-Passkeys dieses Kontos (Abschnitt 12) — unabhängig von Einträgen der Kategorie „Passkeys" (Abschnitt 7.1), die nur Notizen sind. */
let passkeys: PasskeyMetadataForRp[] = []
let lastError: string | null = null
/** Aktiver Kategorie-Filter der Liste (`null` = alle) — Abschnitt 7.1. */
let listCategory: ItemCategory | null = null
let settings: ExtensionSettings | null = null
/** Einmal pro Popup-Start geprüft (ändert sich nicht während der Laufzeit eines Geräts). */
let biometricHardwareAvailable = false
let updateStatus: UpdateStatus | null = null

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
    settings = await loadSettings()
    if (!biometricHardwareAvailable) {
        biometricHardwareAvailable = await isPlatformAuthenticatorAvailable()
    }
    void sendToBackground<UpdateStatus>({ type: 'GET_UPDATE_STATUS' }).then((result) => {
        updateStatus = result
        render()
    })
    if (!settings.credentials) {
        view = { kind: 'no_server' }
        render()
        return
    }

    status = await sendToBackground<SessionStatusPayload>({ type: 'GET_SESSION_STATUS' })
    await applyStatus(status)
}

/** Nur anwenden, solange das Popup noch auf einen Verbindungs-/Entsperr-Status wartet — eine schon
 * laufende Listen-/Bearbeitungsansicht darf ein verspäteter Broadcast nicht unterbrechen. */
function isWaitingView(): boolean {
    return view.kind === 'loading' || view.kind === 'no_server' || view.kind === 'needs_registration' || view.kind === 'locked'
}

async function applyStatus(next: SessionStatusPayload): Promise<void> {
    status = next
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

chrome.runtime.onMessage.addListener((message: BackgroundBroadcast) => {
    if (message.type === 'UPDATE_STATUS_CHANGED') {
        updateStatus = message.status
        render()
        return
    }
    if (message.type !== 'SESSION_STATUS_CHANGED') return
    if (!isWaitingView()) return
    void applyStatus(message.status)
})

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

/**
 * Automatische Update-Benachrichtigung (siehe `src/shared/updateCheck.ts`): Die Erweiterung wird
 * manuell aus einer GitHub-Release-ZIP installiert, ein stilles Update ist nicht möglich — dieser
 * Banner ist daher ein Hinweis mit Link zur Release-Seite, kein Fortschrittsbalken.
 */
function renderUpdateBanner(container: HTMLElement): void {
    if (!updateStatus?.updateAvailable || !updateStatus.latestVersion) return
    const banner = el('div', { className: 'update-banner' })
    banner.append(el('span', {
        text: `Update verfügbar: ${updateStatus.installedVersion} → ${updateStatus.latestVersion}`,
    }))
    const link = el('a', { className: 'link', text: 'Release-Seite öffnen' })
    link.addEventListener('click', () => chrome.tabs.create({ url: RELEASES_URL }))
    banner.append(link)
    container.append(banner)
}

function renderNoServer(content: HTMLElement): void {
    content.append(el('div', { className: 'empty-state', text: 'Kein Server konfiguriert.' }))
    const openOptions = el('button', { className: 'btn-primary', text: 'Server in den Einstellungen konfigurieren' })
    openOptions.addEventListener('click', () => chrome.runtime.openOptionsPage())
    content.append(openOptions)
}

/**
 * Zeigt den „Mit Biometrie entsperren"-Knopf im Entsperr-Bildschirm, aber nur wenn das Gerät
 * einen Plattform-Authenticator hat UND zuvor eine biometrische Entsperrung eingerichtet wurde
 * (Abschnitt 11, Pendant zu `BiometricUnlockManager.kt` in Android). Bricht der Nutzer den
 * Biometrie-Dialog ab oder schlägt die Prüfung fehl, bleibt einfach die normale
 * Passwort-Eingabe darunter bestehen — kein Zwang, kein Datenverlust.
 */
function renderBiometricUnlockButton(content: HTMLElement): void {
    const record = settings?.biometricUnlock
    if (!record || !biometricHardwareAvailable) return

    const button = el('button', { className: 'btn-primary', text: '🔒 Mit Biometrie entsperren', attrs: { type: 'button', style: 'margin-bottom: 10px;' } })
    button.addEventListener('click', async () => {
        button.disabled = true
        try {
            lastError = null
            const password = await unlockWithBiometrics(record)
            await sendToBackground({ type: 'UNLOCK', password })
            await refreshStatus()
        } catch (error) {
            lastError = error instanceof BiometricUnlockUnavailableError
                ? error.message
                : error instanceof Error ? error.message : String(error)
            render()
        } finally {
            button.disabled = false
        }
    })
    content.append(button)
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

/**
 * Plus-Button mit Kategorie-Auswahl (Abschnitt 7.1) — klappt ein Menü mit allen fünf Kategorien
 * auf, analog zum „+ Neu"-Menü im Nextcloud-Frontend und zum Plus-Button der Android-App.
 */
function renderNewItemMenu(content: HTMLElement): void {
    const wrapper = el('div', { className: 'new-item-menu' })
    const addButton = el('button', { className: 'btn-primary', text: '+ Neuer Eintrag' })
    const menu = el('div', { className: 'category-menu' })
    menu.hidden = true
    for (const category of CATEGORY_ORDER) {
        const meta = CATEGORY_META[category]
        const option = el('button', { className: 'btn-secondary', text: `${meta.icon} ${meta.singular}`, attrs: { type: 'button' } })
        option.addEventListener('click', () => {
            view = { kind: 'edit', itemId: null, category }
            render()
        })
        menu.append(option)
    }
    addButton.addEventListener('click', () => {
        menu.hidden = !menu.hidden
    })
    wrapper.append(addButton, menu)
    content.append(wrapper)
}

/**
 * Zweite Zeile je Kategorie: Benutzername/URL für Logins, erstes sichtbares Zusatzfeld bzw. erste
 * Textzeile für Pins und Notizen. Verdeckte Feldwerte werden nie angezeigt (wie Android).
 */
function itemSubtitle(item: ItemPlaintext): string {
    const category = resolveItemCategory(item)
    if (category === 'pin' || category === 'note') {
        const visibleField = item.customFields.find((f) => !f.sensitive && f.value)
        if (visibleField) return `${visibleField.label}: ${visibleField.value}`
        return (item.notes.split('\n')[0] ?? '').slice(0, 80)
    }
    return item.username || item.url
}

function renderList(content: HTMLElement): void {
    renderNewItemMenu(content)

    const linkRow = el('div', { className: 'btn-row', attrs: { style: 'margin: 8px 0;' } })
    const passkeysLink = el('a', { className: 'link', text: 'Passkeys verwalten' })
    passkeysLink.addEventListener('click', async () => {
        lastError = null
        try {
            passkeys = await sendToBackground<PasskeyMetadataForRp[]>({ type: 'PASSKEY_LIST_ALL' })
            view = { kind: 'passkeys' }
        } catch (error) {
            lastError = error instanceof Error ? error.message : String(error)
        }
        render()
    })
    const changePasswordLink = el('a', { className: 'link', text: 'Master-Passwort ändern' })
    changePasswordLink.addEventListener('click', () => {
        view = { kind: 'change_password' }
        render()
    })
    linkRow.append(passkeysLink, changePasswordLink)
    if (biometricHardwareAvailable) {
        const biometricLink = el('a', { className: 'link', text: 'Biometrische Entsperrung' })
        biometricLink.addEventListener('click', () => {
            view = { kind: 'biometric_setup' }
            render()
        })
        linkRow.append(biometricLink)
    }
    content.append(linkRow)

    if (items.length === 0) {
        content.append(el('div', { className: 'empty-state', text: 'Dieser Tresor enthält noch keine Einträge.' }))
        return
    }

    const counts = new Map<ItemCategory, number>()
    for (const entry of items) {
        const category = resolveItemCategory(entry.item)
        counts.set(category, (counts.get(category) ?? 0) + 1)
    }

    const filterRow = el('div', { className: 'category-filter' })
    const allChip = el('button', {
        className: listCategory === null ? 'chip chip-active' : 'chip',
        text: `Alle (${items.length})`,
        attrs: { type: 'button' },
    })
    allChip.addEventListener('click', () => {
        listCategory = null
        render()
    })
    filterRow.append(allChip)
    for (const category of CATEGORY_ORDER) {
        const meta = CATEGORY_META[category]
        const chip = el('button', {
            className: listCategory === category ? 'chip chip-active' : 'chip',
            text: `${meta.icon} ${meta.label} (${counts.get(category) ?? 0})`,
            attrs: { type: 'button' },
        })
        chip.addEventListener('click', () => {
            listCategory = listCategory === category ? null : category
            render()
        })
        filterRow.append(chip)
    }
    content.append(filterRow)

    const visibleItems = listCategory === null ? items : items.filter((entry) => resolveItemCategory(entry.item) === listCategory)
    if (visibleItems.length === 0) {
        content.append(el('div', { className: 'empty-state', text: `Keine Einträge in „${CATEGORY_META[listCategory ?? 'website'].label}".` }))
        return
    }

    const list = el('ul', { className: 'item-list' })
    for (const entry of visibleItems) {
        const meta = CATEGORY_META[resolveItemCategory(entry.item)]
        const row = el('li', { className: 'item-row' })
        row.append(el('div', { className: 'title', text: `${meta.icon} ${entry.item.title || entry.item.url || '(ohne Titel)'}` }))
        row.append(el('div', { className: 'username', text: itemSubtitle(entry.item) || '—' }))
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
    const category = resolveItemCategory(entry.item)
    const meta = CATEGORY_META[category]
    content.append(el('h2', { text: `${meta.icon} ${entry.item.title || '(ohne Titel)'}`, attrs: { style: 'font-size: 14px; margin: 10px 0;' } }))
    content.append(el('div', { className: 'username', text: meta.singular }))

    const grid = el('div', { className: 'detail-grid' })

    // Felder werden auch dann angezeigt, wenn die Kategorie sie im Editor ausblendet, aber Werte
    // vorhanden sind (z. B. nach einem Kategoriewechsel) — es darf nie ein Wert unsichtbar werden.
    const fields: Array<{ label: string; value: string; secret: boolean }> = [
        { label: meta.usernameLabel, value: entry.item.username, secret: false },
        { label: meta.passwordLabel, value: entry.item.password, secret: true },
        { label: meta.urlLabel, value: entry.item.url, secret: false },
        ...entry.item.customFields.map((f) => ({ label: f.label || 'Feld', value: f.value, secret: f.sensitive })),
        { label: meta.notesLabel, value: entry.item.notes, secret: false },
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

    // Nur Logins (Apps/Webseiten) lassen sich in Seiten ausfüllen (Abschnitt 7.1).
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
    if (isAutofillCandidate(entry.item)) {
        content.append(fillButton)
    }

    const actionRow = el('div', { className: 'btn-row', attrs: { style: 'margin-top: 10px;' } })
    const editButton = el('button', { className: 'btn-secondary', text: 'Bearbeiten' })
    editButton.addEventListener('click', () => {
        view = { kind: 'edit', itemId: entry.itemId, category }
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

/**
 * Entwurf des aktuell bearbeiteten Eintrags — überlebt das Neu-Rendern beim Kategoriewechsel bzw.
 * beim Hinzufügen/Entfernen von Zusatzfeldern. Wird beim Verlassen des Editors verworfen.
 */
let editDraft: { itemId: string | null; item: ItemPlaintext } | null = null

function renderEdit(content: HTMLElement, itemId: string | null, category: ItemCategory): void {
    if (!editDraft || editDraft.itemId !== itemId) {
        const existing = itemId ? items.find((i) => i.itemId === itemId)?.item : null
        const initial = existing ? { ...existing, customFields: existing.customFields.map((f) => ({ ...f })) } : emptyItemPlaintext()
        editDraft = { itemId, item: initial }
    }
    const draft = editDraft.item
    draft.category = category
    const meta = CATEGORY_META[category]

    function leaveEditor(): void {
        editDraft = null
    }

    const backLink = el('a', { className: 'link', text: '← Abbrechen' })
    backLink.addEventListener('click', () => {
        leaveEditor()
        view = itemId ? { kind: 'detail', itemId } : { kind: 'list' }
        render()
    })
    content.append(backLink)

    const form = el('form', { attrs: { style: 'margin-top: 10px;' } })

    const categoryField = el('div', { className: 'field' })
    categoryField.append(el('label', { text: 'Kategorie' }))
    const categorySelect = el('select')
    for (const option of CATEGORY_ORDER) {
        const optionEl = el('option', { text: `${CATEGORY_META[option].icon} ${CATEGORY_META[option].singular}`, attrs: { value: option } })
        if (option === category) optionEl.selected = true
        categorySelect.append(optionEl)
    }
    categorySelect.addEventListener('change', () => {
        view = { kind: 'edit', itemId, category: categorySelect.value as ItemCategory }
        render()
    })
    categoryField.append(categorySelect)
    form.append(categoryField)

    function textField(label: string, value: string, onInput: (value: string) => void, type = 'text', placeholder = ''): void {
        const field = el('div', { className: 'field' })
        field.append(el('label', { text: label }))
        const input = el('input', { attrs: { type, placeholder } })
        input.value = value
        input.addEventListener('input', () => onInput(input.value))
        field.append(input)
        form.append(field)
    }

    textField('Titel', draft.title, (v) => (draft.title = v))
    if (meta.showUsername) {
        textField(meta.usernameLabel, draft.username, (v) => (draft.username = v))
    }

    if (meta.showPassword) {
        const passwordField = el('div', { className: 'field' })
        passwordField.append(el('label', { text: meta.passwordLabel }))
        const passwordRow = el('div', { className: 'btn-row' })
        const passwordInput = el('input', { attrs: { type: 'text', inputmode: category === 'pin' ? 'numeric' : 'text' } })
        passwordInput.value = draft.password
        passwordInput.addEventListener('input', () => (draft.password = passwordInput.value))
        passwordRow.append(passwordInput)
        if (category !== 'pin') {
            const generateButton = el('button', { className: 'btn-secondary', text: 'Generieren', attrs: { type: 'button' } })
            generateButton.addEventListener('click', async () => {
                const result = await sendToBackground<{ password: string }>({ type: 'GENERATE_PASSWORD' })
                passwordInput.value = result.password
                draft.password = result.password
            })
            passwordRow.append(generateButton)
        }
        passwordField.append(passwordRow)
        form.append(passwordField)
    }

    if (meta.showUrl) {
        textField(meta.urlLabel, draft.url, (v) => (draft.url = v), category === 'app' ? 'text' : 'url', meta.urlPlaceholder)
    }

    // Benutzerdefinierte Felder (Abschnitt 7: `customFields`) — z. B. Bankname, IBAN, Telefonnummer.
    const customSection = el('div', { className: 'field' })
    customSection.append(el('label', { text: 'Zusatzfelder' }))
    draft.customFields.forEach((customField, index) => {
        const row = el('div', { className: 'custom-field-row' })
        const labelInput = el('input', { attrs: { type: 'text', placeholder: 'Bezeichnung' } })
        labelInput.value = customField.label
        labelInput.addEventListener('input', () => (customField.label = labelInput.value))
        const valueInput = el('input', { attrs: { type: customField.sensitive ? 'password' : 'text', placeholder: 'Wert' } })
        valueInput.value = customField.value
        valueInput.addEventListener('input', () => (customField.value = valueInput.value))
        const sensitiveButton = el('button', {
            className: 'icon-button',
            text: customField.sensitive ? '🔒' : '🔓',
            attrs: { type: 'button', title: customField.sensitive ? 'Verdeckt — klicken zum Anzeigen' : 'Sichtbar — klicken zum Verdecken' },
        })
        sensitiveButton.addEventListener('click', () => {
            customField.sensitive = !customField.sensitive
            render()
        })
        const removeButton = el('button', { className: 'icon-button', text: '✕', attrs: { type: 'button', title: 'Feld entfernen' } })
        removeButton.addEventListener('click', () => {
            draft.customFields.splice(index, 1)
            render()
        })
        row.append(labelInput, valueInput, sensitiveButton, removeButton)
        customSection.append(row)
    })
    const templateRow = el('div', { className: 'template-row' })
    for (const template of meta.fieldTemplates) {
        const templateButton = el('button', { className: 'chip', text: `+ ${template.label}`, attrs: { type: 'button' } })
        templateButton.addEventListener('click', () => {
            draft.customFields.push({ label: template.label, value: '', sensitive: template.sensitive })
            render()
        })
        templateRow.append(templateButton)
    }
    const addFieldButton = el('button', { className: 'chip', text: '+ Feld', attrs: { type: 'button' } })
    addFieldButton.addEventListener('click', () => {
        draft.customFields.push({ label: '', value: '', sensitive: false })
        render()
    })
    templateRow.append(addFieldButton)
    customSection.append(templateRow)
    form.append(customSection)

    const notesField = el('div', { className: 'field' })
    notesField.append(el('label', { text: meta.notesLabel }))
    const notesInput = el('textarea', { attrs: { rows: String(meta.notesRows) } })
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
            const item: ItemPlaintext = {
                ...draft,
                category,
                customFields: draft.customFields.filter((f) => f.label.trim() !== '' || f.value !== ''),
            }
            if (itemId) {
                await sendToBackground({ type: 'UPDATE_ITEM', itemId, item })
            } else {
                await sendToBackground({ type: 'CREATE_ITEM', item })
            }
            leaveEditor()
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

/**
 * Verwaltungsansicht für echte WebAuthn-Passkeys (Abschnitt 12.6, analog zur Kategorie „Passkeys"
 * in der Android-App): zeigt Webseite, Benutzer und Anlegedatum jedes Passkeys dieses Kontos.
 * Anlegen geht nur über den eigentlichen WebAuthn-Vorgang auf der jeweiligen Webseite — hier wird
 * nur verwaltet/gelöscht, nicht neu erzeugt.
 */
function renderPasskeys(content: HTMLElement): void {
    const backLink = el('a', { className: 'link', text: '← Zurück zur Liste' })
    backLink.addEventListener('click', () => {
        view = { kind: 'list' }
        render()
    })
    content.append(backLink)

    content.append(
        el('p', {
            text: 'Echte Passkeys entstehen nur, wenn du auf einer Webseite „Passkey erstellen" wählst und dabei PassVault Next als Anbieter auswählst. Von Google oder anderen Diensten importierte Passkeys gibt es nicht — deren private Schlüssel geben diese Dienste nicht heraus.',
            attrs: { style: 'margin: 10px 0; font-size: 12px; color: var(--muted, #888);' },
        }),
    )

    if (passkeys.length === 0) {
        content.append(el('div', { className: 'empty-state', text: 'Noch keine Passkeys in diesem Konto.' }))
        return
    }

    const list = el('ul', { className: 'item-list' })
    for (const passkey of passkeys) {
        const row = el('li', { className: 'item-row' })
        row.append(el('div', { className: 'title', text: `🔑 ${passkey.rpId}` }))
        const created = new Date(passkey.createdAt)
        const createdLabel = Number.isNaN(created.getTime()) ? passkey.createdAt : created.toLocaleString('de-DE')
        row.append(el('div', { className: 'username', text: `${passkey.userName || passkey.userDisplayName || '—'} · angelegt am ${createdLabel}` }))

        const deleteButton = el('button', { className: 'btn-danger', text: 'Löschen', attrs: { type: 'button', style: 'margin-top: 6px;' } })
        deleteButton.addEventListener('click', async (event) => {
            event.stopPropagation()
            if (!window.confirm(`Passkey für „${passkey.rpId}" wirklich löschen? Du kannst dich dort danach nicht mehr per Passkey anmelden.`)) return
            lastError = null
            try {
                await sendToBackground({ type: 'PASSKEY_DELETE', credentialIdB64u: passkey.credentialIdB64u })
                passkeys = await sendToBackground<PasskeyMetadataForRp[]>({ type: 'PASSKEY_LIST_ALL' })
            } catch (error) {
                lastError = error instanceof Error ? error.message : String(error)
            }
            render()
        })
        row.append(deleteButton)
        list.append(row)
    }
    content.append(list)
}

/**
 * Einrichtung/Deaktivierung der biometrischen Entsperrung (Abschnitt 11). Einrichten verlangt
 * einmalig das aktuelle Master-Passwort — nicht, weil es hier geprüft würde (das würde einen
 * echten Login-Versuch brauchen), sondern weil genau dieses Passwort hinterher per Biometrie statt
 * per Tippen freigegeben werden soll. Ein falsch eingetipptes Passwort würde erst beim nächsten
 * biometrischen Entsperren aussehen wie ein normaler Login-Fehler, kein Sicherheitsproblem, nur
 * ein nutzloser Eintrag, den man dann neu einrichten müsste.
 */
function renderBiometricSetup(content: HTMLElement): void {
    const backLink = el('a', { className: 'link', text: '← Zurück zur Liste' })
    backLink.addEventListener('click', () => {
        view = { kind: 'list' }
        render()
    })
    content.append(backLink)

    const record = settings?.biometricUnlock
    if (record) {
        content.append(el('p', { text: 'Biometrische Entsperrung ist für dieses Konto eingerichtet.', attrs: { style: 'margin: 10px 0;' } }))
        const disableButton = el('button', { className: 'btn-danger', text: 'Deaktivieren', attrs: { type: 'button' } })
        disableButton.addEventListener('click', async () => {
            await saveBiometricUnlock(null)
            if (settings) settings.biometricUnlock = null
            render()
        })
        content.append(disableButton)
        return
    }

    content.append(el('p', {
        text: 'Lege dein Master-Passwort einmal fest, um es künftig per Fingerabdruck, Gesichtserkennung oder Geräte-PIN freizugeben, statt es jedes Mal einzutippen. Diese Erweiterung speichert dabei nie dein Passwort im Klartext — nur eine Version davon, die ohne erneute Biometrie-Bestätigung nicht lesbar ist.',
        attrs: { style: 'margin: 10px 0; font-size: 12px; color: var(--muted, #888);' },
    }))

    const form = el('form', { attrs: { style: 'margin-top: 12px;' } })
    const field = el('div', { className: 'field' })
    field.append(el('label', { text: 'Aktuelles Master-Passwort' }))
    const input = el('input', { attrs: { type: 'password', autocomplete: 'current-password' } })
    field.append(input)
    form.append(field)
    const submitButton = el('button', { className: 'btn-primary', text: 'Biometrie aktivieren', attrs: { type: 'submit' } })
    form.append(submitButton)

    form.addEventListener('submit', async (event) => {
        event.preventDefault()
        const userId = status?.userId
        if (!userId) {
            lastError = 'Kein Konto erkannt — bitte Popup neu öffnen.'
            render()
            return
        }
        submitButton.disabled = true
        try {
            lastError = null
            const enrolled = await enrollBiometricUnlock(userId, input.value)
            await saveBiometricUnlock(enrolled)
            if (settings) settings.biometricUnlock = enrolled
            view = { kind: 'list' }
            render()
        } catch (error) {
            lastError = error instanceof BiometricUnlockUnavailableError
                ? error.message
                : error instanceof Error ? error.message : String(error)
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
    // Ein Editor-Entwurf gilt nur, solange der Editor offen ist — sonst würde ein späteres
    // „+ Neuer Eintrag" Werte eines abgebrochenen Entwurfs wieder anzeigen.
    if (view.kind !== 'edit') editDraft = null

    const container = el('div')
    renderUpdateBanner(container)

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
            renderBiometricUnlockButton(content)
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
            renderEdit(content, view.itemId, view.category)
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
        case 'passkeys': {
            renderHeader(container, 'Passkeys', true)
            const content = el('div', { className: 'content' })
            renderErrorBanner(content)
            renderPasskeys(content)
            container.append(content)
            break
        }
        case 'biometric_setup': {
            renderHeader(container, 'Biometrische Entsperrung', true)
            const content = el('div', { className: 'content' })
            renderErrorBanner(content)
            renderBiometricSetup(content)
            container.append(content)
            break
        }
    }

    app.append(container)
}

void refreshStatus()

import {
    DEFAULT_AUTO_LOCK_MINUTES,
    MAX_AUTO_LOCK_MINUTES,
    MIN_AUTO_LOCK_MINUTES,
    clearCredentials,
    loadSettings,
    saveAlwaysOfferPasswords,
    saveAutoLockMinutes,
    saveCredentials,
    type ServerCredentials,
} from '@/shared/settings'
import type {
    AttachmentMetaDto,
    BackgroundRequest,
    BackgroundResponse,
    DownloadedAttachment,
    SessionStatusPayload,
    VaultItemSummary,
} from '@/shared/messages'
import { parseImportCsv, type ImportRowResult } from '@/import/mapping'
import { loadUpdateStatus, RELEASES_URL, type UpdateStatus } from '@/shared/updateCheck'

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

/**
 * Tresor-Einträge, Anhänge (Abschnitt 7) und CSV-Import (Schritt 5) teilen sich mit Popup und
 * Content-Script denselben Hintergrund-Service-Worker (`src/background/index.ts`) — er hält
 * ausschließlich das entschlüsselte Schlüsselmaterial im Prozessspeicher (Abschnitt 11). Die
 * Optionsseite fragt hier lediglich den bereits laufenden Sitzungszustand ab und nimmt dem Nutzer
 * nie selbst das Master-Passwort ab (siehe Kommentar oben zur Server-Verbindung) — ist der Tresor
 * noch gesperrt, zeigen beide neuen Abschnitte unten nur einen Hinweis, zuerst im Popup zu
 * entsperren.
 */
let sessionStatus: SessionStatusPayload | null = null
let vaultItems: VaultItemSummary[] = []
let expandedItemId: string | null = null
let attachmentsByItem = new Map<string, AttachmentMetaDto[]>()
let itemsBusy = false

interface ImportState {
    fileName: string | null
    parsed: ImportRowResult[]
    skippedRows: number
    importing: boolean
    importedCount: number
    failedRows: Array<{ rowIndex: number; message: string }>
    done: boolean
}

let importState: ImportState = {
    fileName: null,
    parsed: [],
    skippedRows: 0,
    importing: false,
    importedCount: 0,
    failedRows: [],
    done: false,
}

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

async function refreshSessionStatus(): Promise<void> {
    const settings = await loadSettings()
    if (!settings.credentials) {
        sessionStatus = null
        vaultItems = []
        return
    }
    try {
        sessionStatus = await sendToBackground<SessionStatusPayload>({ type: 'GET_SESSION_STATUS' })
        if (sessionStatus.status === 'unlocked') {
            vaultItems = await sendToBackground<VaultItemSummary[]>({ type: 'LIST_ACTIVE_VAULT_ITEMS' })
        } else {
            vaultItems = []
        }
    } catch {
        sessionStatus = null
        vaultItems = []
    }
}

async function loadAttachmentsFor(itemId: string): Promise<void> {
    const attachments = await sendToBackground<AttachmentMetaDto[]>({ type: 'LOAD_ATTACHMENTS', itemId })
    attachmentsByItem.set(itemId, attachments)
}

function formatBytes(size: number): string {
    if (size < 1024) return `${size} B`
    if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`
    return `${(size / (1024 * 1024)).toFixed(1)} MB`
}

function fileToBase64(file: File): Promise<string> {
    return new Promise((resolve, reject) => {
        const reader = new FileReader()
        reader.onload = () => {
            const result = reader.result as string
            // data:<mime>;base64,<payload> — nur der Payload-Teil wird weitergereicht.
            const commaIndex = result.indexOf(',')
            resolve(commaIndex !== -1 ? result.slice(commaIndex + 1) : result)
        }
        reader.onerror = () => reject(reader.error ?? new Error('Datei konnte nicht gelesen werden.'))
        reader.readAsDataURL(file)
    })
}

function base64ToBlob(dataBase64: string, mimeType: string): Blob {
    const binary = atob(dataBase64)
    const bytes = new Uint8Array(binary.length)
    for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i)
    return new Blob([bytes], { type: mimeType || 'application/octet-stream' })
}

function triggerBrowserDownload(attachment: DownloadedAttachment): void {
    const blob = base64ToBlob(attachment.dataBase64, attachment.mimeType)
    const url = URL.createObjectURL(blob)
    const link = el('a', { attrs: { href: url, download: attachment.fileName || 'anhang' } })
    document.body.append(link)
    link.click()
    link.remove()
    // Erst nach dem Klick widerrufen, damit der Browser die Blob-URL noch auflösen kann.
    setTimeout(() => URL.revokeObjectURL(url), 10_000)
}

function renderItemsAndAttachmentsSection(app: HTMLElement): void {
    const section = el('section')
    section.append(el('h2', { text: 'Tresor-Einträge & Anhänge' }))

    if (!sessionStatus) {
        section.append(
            el('p', {
                className: 'hint',
                text: 'Keine Server-Verbindung konfiguriert — zuerst oben Server-URL und Zugangsdaten eintragen.',
            }),
        )
        app.append(section)
        return
    }

    if (sessionStatus.status !== 'unlocked') {
        section.append(
            el('p', {
                className: 'hint',
                text: 'Tresor ist gesperrt. Bitte zuerst im Erweiterungs-Popup mit dem Master-Passwort entsperren — Anhänge und Einträge lassen sich erst danach hier verwalten (das Master-Passwort wird in den Einstellungen bewusst nie abgefragt).',
            }),
        )
        app.append(section)
        return
    }

    if (vaultItems.length === 0) {
        section.append(el('p', { className: 'hint', text: 'Dieser Tresor enthält noch keine Einträge.' }))
        app.append(section)
        return
    }

    const list = el('div', { className: 'item-attachment-list' })
    for (const entry of vaultItems) {
        const row = el('div', { className: 'item-attachment-row' })

        const header = el('div', { className: 'item-attachment-header' })
        header.append(
            el('div', {
                className: 'item-attachment-title',
                text: `${entry.item.title || '(ohne Titel)'} — ${entry.item.username || '(ohne Benutzername)'}`,
            }),
        )
        const toggleButton = el('button', {
            className: 'secondary',
            text: expandedItemId === entry.itemId ? 'Anhänge ausblenden' : 'Anhänge verwalten',
        })
        toggleButton.disabled = itemsBusy
        toggleButton.addEventListener('click', async () => {
            if (expandedItemId === entry.itemId) {
                expandedItemId = null
                await render()
                return
            }
            expandedItemId = entry.itemId
            itemsBusy = true
            await render()
            try {
                await loadAttachmentsFor(entry.itemId)
            } catch (error) {
                banner = { kind: 'error', message: error instanceof Error ? error.message : String(error) }
            } finally {
                itemsBusy = false
                await render()
            }
        })
        header.append(toggleButton)
        row.append(header)

        if (expandedItemId === entry.itemId) {
            row.append(renderAttachmentPanel(entry.itemId))
        }

        list.append(row)
    }
    section.append(list)
    app.append(section)
}

function renderAttachmentPanel(itemId: string): HTMLElement {
    const panel = el('div', { className: 'attachment-panel' })
    const attachments = attachmentsByItem.get(itemId) ?? []

    if (attachments.length === 0) {
        panel.append(el('p', { className: 'hint', text: 'Noch keine Anhänge für diesen Eintrag.' }))
    } else {
        const table = el('div', { className: 'attachment-table' })
        for (const attachment of attachments) {
            const attachmentRow = el('div', { className: 'attachment-row' })
            attachmentRow.append(
                el('div', { className: 'attachment-size', text: formatBytes(attachment.size) }),
            )
            attachmentRow.append(
                el('div', {
                    className: 'attachment-meta',
                    text: new Date(attachment.updatedAt * 1000).toLocaleString('de-DE'),
                }),
            )

            const actions = el('div', { className: 'btn-row' })
            const downloadButton = el('button', { className: 'secondary', text: 'Herunterladen' })
            downloadButton.disabled = itemsBusy
            downloadButton.addEventListener('click', async () => {
                itemsBusy = true
                await render()
                try {
                    const downloaded = await sendToBackground<DownloadedAttachment>({
                        type: 'DOWNLOAD_ATTACHMENT',
                        attachmentId: attachment.attachmentId,
                        itemId,
                    })
                    triggerBrowserDownload(downloaded)
                } catch (error) {
                    banner = { kind: 'error', message: error instanceof Error ? error.message : String(error) }
                } finally {
                    itemsBusy = false
                    await render()
                }
            })
            actions.append(downloadButton)

            const deleteButton = el('button', { className: 'secondary danger', text: 'Löschen' })
            deleteButton.disabled = itemsBusy
            deleteButton.addEventListener('click', async () => {
                if (!window.confirm('Diesen Anhang wirklich unwiderruflich löschen?')) return
                itemsBusy = true
                await render()
                try {
                    await sendToBackground({ type: 'DELETE_ATTACHMENT', attachmentId: attachment.attachmentId, itemId })
                    await loadAttachmentsFor(itemId)
                } catch (error) {
                    banner = { kind: 'error', message: error instanceof Error ? error.message : String(error) }
                } finally {
                    itemsBusy = false
                    await render()
                }
            })
            actions.append(deleteButton)
            attachmentRow.append(actions)

            table.append(attachmentRow)
        }
        panel.append(table)
    }

    const uploadField = el('div', { className: 'field' })
    uploadField.append(el('label', { text: 'Neuen Anhang hochladen' }))
    const fileInput = el('input', { attrs: { type: 'file' } })
    fileInput.disabled = itemsBusy
    fileInput.addEventListener('change', async () => {
        const file = fileInput.files?.[0]
        if (!file) return
        itemsBusy = true
        await render()
        try {
            const dataBase64 = await fileToBase64(file)
            await sendToBackground({
                type: 'UPLOAD_ATTACHMENT',
                itemId,
                fileName: file.name,
                mimeType: file.type || 'application/octet-stream',
                dataBase64,
            })
            await loadAttachmentsFor(itemId)
            banner = { kind: 'success', message: `Anhang „${file.name}" hochgeladen.` }
        } catch (error) {
            banner = { kind: 'error', message: error instanceof Error ? error.message : String(error) }
        } finally {
            itemsBusy = false
            await render()
        }
    })
    uploadField.append(fileInput)
    uploadField.append(
        el('div', {
            className: 'hint',
            text: 'Der Anhang wird vor dem Hochladen vollständig im Browser mit dem Vault Key des aktiven Tresors verschlüsselt (Abschnitt 7) — der Server sieht nur den fertigen Envelope.',
        }),
    )
    panel.append(uploadField)

    return panel
}

function renderImportSection(app: HTMLElement): void {
    const section = el('section')
    section.append(el('h2', { text: 'CSV-Import' }))

    if (!sessionStatus || sessionStatus.status !== 'unlocked') {
        section.append(
            el('p', {
                className: 'hint',
                text: 'Import ist erst nach dem Entsperren des Tresors im Popup möglich.',
            }),
        )
        app.append(section)
        return
    }

    section.append(
        el('p', {
            className: 'intro',
            text: 'Generischer CSV-Import (Chrome-, Bitwarden- und 1Password-Exporte sowie generische CSVs) — erkennt die Spalten title/name, username/login_username/user, password/login_password, url/login_uri/website und notes/note/extra automatisch (Groß-/Kleinschreibung egal). Es wird kein neues npm-Paket dafür verwendet, der Parser ist Teil dieser Erweiterung.',
        }),
    )

    const fileField = el('div', { className: 'field' })
    fileField.append(el('label', { text: 'CSV-Datei auswählen' }))
    const fileInput = el('input', { attrs: { type: 'file', accept: '.csv,text/csv' } })
    fileInput.disabled = importState.importing
    fileInput.addEventListener('change', async () => {
        const file = fileInput.files?.[0]
        if (!file) return
        const text = await file.text()
        const result = parseImportCsv(text)
        importState = {
            fileName: file.name,
            parsed: result.items,
            skippedRows: result.skippedRows,
            importing: false,
            importedCount: 0,
            failedRows: [],
            done: false,
        }
        await render()
    })
    fileField.append(fileInput)
    section.append(fileField)

    if (importState.fileName) {
        section.append(
            el('p', {
                className: 'hint',
                text: `„${importState.fileName}": ${importState.parsed.length} erkannte Einträge, ${importState.skippedRows} übersprungene Zeile(n) ohne Titel.`,
            }),
        )

        if (importState.parsed.length > 0 && !importState.done) {
            const preview = el('div', { className: 'import-preview' })
            const header = el('div', { className: 'import-preview-row import-preview-header' })
            header.append(el('div', { text: 'Titel' }))
            header.append(el('div', { text: 'Benutzername' }))
            header.append(el('div', { text: 'URL' }))
            preview.append(header)

            for (const row of importState.parsed.slice(0, 50)) {
                const previewRow = el('div', { className: 'import-preview-row' })
                previewRow.append(el('div', { text: row.item.title }))
                previewRow.append(el('div', { text: row.item.username }))
                previewRow.append(el('div', { text: row.item.url }))
                preview.append(previewRow)
            }
            if (importState.parsed.length > 50) {
                preview.append(
                    el('div', { className: 'hint', text: `… und ${importState.parsed.length - 50} weitere.` }),
                )
            }
            section.append(preview)

            const confirmButton = el('button', {
                text: importState.importing
                    ? 'Importiere…'
                    : `${importState.parsed.length} Einträge jetzt importieren`,
            })
            confirmButton.disabled = importState.importing
            confirmButton.addEventListener('click', async () => {
                importState.importing = true
                importState.importedCount = 0
                importState.failedRows = []
                await render()

                for (const row of importState.parsed) {
                    try {
                        await sendToBackground({ type: 'CREATE_ITEM', item: row.item })
                        importState.importedCount++
                    } catch (error) {
                        importState.failedRows.push({
                            rowIndex: row.rowIndex,
                            message: error instanceof Error ? error.message : String(error),
                        })
                    }
                }

                importState.importing = false
                importState.done = true
                await refreshSessionStatus()
                await render()
            })
            section.append(confirmButton)
        }

        if (importState.done) {
            section.append(
                el('div', {
                    className: `status-banner ${importState.failedRows.length === 0 ? 'success' : 'error'}`,
                    text: `${importState.importedCount} von ${importState.parsed.length} Einträgen erfolgreich importiert.${
                        importState.failedRows.length > 0
                            ? ` ${importState.failedRows.length} fehlgeschlagen (z. B. Zeile ${importState.failedRows[0]?.rowIndex}: ${importState.failedRows[0]?.message}).`
                            : ''
                    }`,
                }),
            )
            const resetButton = el('button', { className: 'secondary', text: 'Neuen Import starten' })
            resetButton.addEventListener('click', async () => {
                importState = {
                    fileName: null,
                    parsed: [],
                    skippedRows: 0,
                    importing: false,
                    importedCount: 0,
                    failedRows: [],
                    done: false,
                }
                await render()
            })
            section.append(resetButton)
        }
    }

    app.append(section)
}

/**
 * Zeigt die installierte Version, das Ergebnis der letzten automatischen Prüfung (siehe
 * `src/shared/updateCheck.ts` und den `UPDATE_CHECK_ALARM_NAME`-Alarm in `src/background/
 * index.ts`) und einen Knopf zum sofortigen erneuten Prüfen. Ein echtes automatisches
 * Nachinstallieren ist für eine manuell aus einer GitHub-Release-ZIP geladene Erweiterung nicht
 * möglich — "Update-Möglichkeit" heißt hier: zuverlässig erkennen und mit einem Klick zur
 * Release-Seite verzweigen, von der aus die neue ZIP geladen und die Erweiterung neu geladen wird.
 */
async function renderUpdateSection(app: HTMLElement): Promise<void> {
    const section = el('section')
    section.append(el('h2', { text: 'Updates' }))

    const status = await loadUpdateStatus()
    const body = el('div')
    section.append(body)
    app.append(section)

    function renderBody(current: UpdateStatus): void {
        while (body.firstChild) body.removeChild(body.firstChild)

        body.append(el('p', { text: `Installierte Version: ${current.installedVersion}` }))
        if (current.checkedAt) {
            const checked = new Date(current.checkedAt).toLocaleString('de-DE')
            body.append(el('p', { className: 'hint', text: `Zuletzt geprüft: ${checked}` }))
        } else {
            body.append(el('p', { className: 'hint', text: 'Noch nicht geprüft.' }))
        }
        if (current.lastError) {
            body.append(el('p', { className: 'hint', text: `Letzte Prüfung fehlgeschlagen: ${current.lastError}` }))
        }

        if (current.updateAvailable && current.latestVersion) {
            body.append(el('p', { text: `Update verfügbar: ${current.latestVersion}` }))
            const link = el('a', { className: 'link', text: 'Release-Seite öffnen (ZIP herunterladen)' })
            link.addEventListener('click', () => chrome.tabs.create({ url: RELEASES_URL }))
            body.append(link)
            body.append(
                el('div', {
                    className: 'hint',
                    text: 'Diese Erweiterung wird manuell aus einer GitHub-Release-ZIP installiert, ein automatisches Nachinstallieren ist dafür nicht möglich. Nach dem Herunterladen die alte Erweiterung in den Browser-Einstellungen entfernen und die neue ZIP erneut als entpackte Erweiterung laden.',
                }),
            )
        } else {
            body.append(el('p', { text: 'Du nutzt die neueste Version.' }))
        }

        const checkButton = el('button', { className: 'secondary', text: 'Jetzt nach Updates suchen', attrs: { type: 'button', style: 'margin-top: 8px;' } })
        checkButton.addEventListener('click', async () => {
            checkButton.disabled = true
            try {
                const fresh = await sendToBackground<UpdateStatus>({ type: 'CHECK_FOR_UPDATE' })
                renderBody(fresh)
            } finally {
                checkButton.disabled = false
            }
        })
        body.append(checkButton)
    }

    renderBody(status)
}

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

    // --- Passwörter immer bereitstellen (Abschnitt 14) ------------------------
    const alwaysOfferSection = el('section')
    alwaysOfferSection.append(el('h2', { text: 'Passwörter immer bereitstellen' }))
    alwaysOfferSection.append(
        el('p', {
            text: 'Standardmäßig zeigt das PassVault-Symbol neben Anmeldefeldern erst nach dem Entsperren an, ob ein passender Eintrag existiert. Aktivierst du diese Option, erkennt die Erweiterung auch im gesperrten Zustand, ob ein Eintrag für die aktuelle Seite vorhanden ist ("Eintrag gefunden — entsperren" statt "keine Treffer") — das Passwort selbst bleibt weiterhin erst nach dem Entsperren sichtbar.',
        }),
    )
    alwaysOfferSection.append(
        el('div', {
            className: 'doc-note',
            text: 'Trade-off (docs/crypto-spec.md Abschnitt 14): Dazu speichert der Server zusätzlich die Domain jedes Eintrags unverschlüsselt (`plainUrl`) — niemals Titel, Benutzername, Passwort, Notizen oder TOTP-Secret. Wer Datenbankzugriff auf den Server hat, erfährt dadurch, für welche Domains du Einträge besitzt. Bleibt die Option deaktiviert, bleibt die URL wie bisher ausschließlich im verschlüsselten Blob.',
        }),
    )

    const alwaysOfferField = el('div', { className: 'field field-checkbox' })
    const alwaysOfferCheckbox = el('input', { attrs: { type: 'checkbox', id: 'always-offer-passwords' } }) as HTMLInputElement
    alwaysOfferCheckbox.checked = settings.alwaysOfferPasswords
    const alwaysOfferLabel = el('label', { text: 'Passwörter immer bereitstellen (Domain unverschlüsselt speichern)' })
    alwaysOfferLabel.setAttribute('for', 'always-offer-passwords')
    alwaysOfferField.append(alwaysOfferCheckbox, alwaysOfferLabel)
    alwaysOfferSection.append(alwaysOfferField)

    alwaysOfferCheckbox.addEventListener('change', async () => {
        await saveAlwaysOfferPasswords(alwaysOfferCheckbox.checked)
        banner = {
            kind: 'success',
            message: alwaysOfferCheckbox.checked
                ? 'Aktiviert. Neu gespeicherte/geänderte Einträge spiegeln ihre Domain künftig unverschlüsselt.'
                : 'Deaktiviert. Bereits gespeicherte Domains werden erst beim nächsten Speichern eines Eintrags wieder entfernt.',
        }
        await render()
    })

    app.append(alwaysOfferSection)

    // --- Updates ---------------------------------------------------------------
    await renderUpdateSection(app)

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

    // --- Tresor-Einträge & Anhänge --------------------------------------------
    await refreshSessionStatus()
    renderItemsAndAttachmentsSection(app)

    // --- CSV-Import ------------------------------------------------------------
    renderImportSection(app)
}

void render()

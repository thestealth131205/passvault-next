import { mdiApplication, mdiDialpad, mdiKeyVariant, mdiNoteTextOutline, mdiWeb } from '@mdi/js'
import type { ItemCategory } from '../crypto/constants'

/**
 * Darstellungs-Metadaten je Eintrags-Kategorie (Abschnitt 7.1): Icon, welche Standardfelder der
 * Editor zeigt, wie sie beschriftet sind und welche benutzerdefinierten Felder als Vorlage
 * angeboten werden. Reine UI-Konfiguration — das verschlüsselte Klartext-Schema ist für alle
 * Kategorien identisch.
 */
export interface CategoryMeta {
    icon: string
    showUsername: boolean
    showPassword: boolean
    showUrl: boolean
    showTotp: boolean
    usernameLabel: string
    passwordLabel: string
    urlLabel: string
    urlPlaceholder: string
    /** Zeilenanzahl des Notizen-Felds — Pins/Notizen bekommen deutlich mehr Platz. */
    notesRows: number
    notesLabel: string
    /** Vorschläge für benutzerdefinierte Felder (Schnell-Hinzufügen-Buttons). */
    fieldTemplates: Array<{ label: string; sensitive: boolean }>
}

export const CATEGORY_META: Record<ItemCategory, CategoryMeta> = {
    app: {
        icon: mdiApplication,
        showUsername: true,
        showPassword: true,
        showUrl: true,
        showTotp: true,
        usernameLabel: 'Benutzername',
        passwordLabel: 'Passwort',
        urlLabel: 'App-Paket',
        urlPlaceholder: 'androidapp://com.beispiel.app',
        notesRows: 4,
        notesLabel: 'Notizen',
        fieldTemplates: [],
    },
    website: {
        icon: mdiWeb,
        showUsername: true,
        showPassword: true,
        showUrl: true,
        showTotp: true,
        usernameLabel: 'Benutzername',
        passwordLabel: 'Passwort',
        urlLabel: 'URL',
        urlPlaceholder: 'https://example.com/login',
        notesRows: 4,
        notesLabel: 'Notizen',
        fieldTemplates: [],
    },
    passkey: {
        icon: mdiKeyVariant,
        showUsername: true,
        showPassword: false,
        showUrl: true,
        showTotp: false,
        usernameLabel: 'Benutzername / Konto',
        passwordLabel: 'Passwort',
        urlLabel: 'Webseite (Relying Party)',
        urlPlaceholder: 'https://example.com',
        notesRows: 4,
        notesLabel: 'Notizen',
        fieldTemplates: [{ label: 'Gerät', sensitive: false }],
    },
    pin: {
        icon: mdiDialpad,
        showUsername: false,
        showPassword: true,
        showUrl: false,
        showTotp: false,
        usernameLabel: 'Benutzername',
        passwordLabel: 'PIN',
        urlLabel: 'URL',
        urlPlaceholder: '',
        notesRows: 10,
        notesLabel: 'Notizen',
        fieldTemplates: [
            { label: 'Bankname', sensitive: false },
            { label: 'Kontonummer', sensitive: true },
            { label: 'IBAN', sensitive: true },
            { label: 'BIC', sensitive: false },
            { label: 'Kartennummer', sensitive: true },
            { label: 'PUK', sensitive: true },
            { label: 'Telefonnummer', sensitive: false },
        ],
    },
    note: {
        icon: mdiNoteTextOutline,
        showUsername: false,
        showPassword: false,
        showUrl: false,
        showTotp: false,
        usernameLabel: 'Benutzername',
        passwordLabel: 'Passwort',
        urlLabel: 'URL',
        urlPlaceholder: '',
        notesRows: 16,
        notesLabel: 'Text',
        fieldTemplates: [
            { label: 'Telefonnummer', sensitive: false },
            { label: 'Bankname', sensitive: false },
            { label: 'Kontonummer', sensitive: true },
            { label: 'IBAN', sensitive: true },
            { label: 'Adresse', sensitive: false },
            { label: 'E-Mail', sensitive: false },
        ],
    },
}

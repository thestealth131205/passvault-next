import type { ItemCategory } from '@/crypto/constants'

/**
 * Darstellungs-Metadaten je Eintrags-Kategorie (docs/crypto-spec.md Abschnitt 7.1) — Spiegel von
 * nextcloud-passvault-next/src/components/categoryMeta.ts und ui/CategoryUi.kt (Android). Reine
 * UI-Konfiguration: das verschlüsselte Klartext-Schema ist für alle Kategorien identisch. Icons
 * als Unicode-Zeichen, da das Popup bewusst ohne Icon-Bibliothek auskommt.
 */
export interface CategoryMeta {
    label: string
    singular: string
    icon: string
    showUsername: boolean
    showPassword: boolean
    showUrl: boolean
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

/** Feste Reihenfolge für Menüs/Filter — identisch zu Vue und Android. */
export const CATEGORY_ORDER: readonly ItemCategory[] = ['app', 'website', 'passkey', 'pin', 'note']

export const CATEGORY_META: Record<ItemCategory, CategoryMeta> = {
    app: {
        label: 'Apps',
        singular: 'App',
        icon: '📱',
        showUsername: true,
        showPassword: true,
        showUrl: true,
        usernameLabel: 'Benutzername',
        passwordLabel: 'Passwort',
        urlLabel: 'App-Paket',
        urlPlaceholder: 'androidapp://com.beispiel.app',
        notesRows: 3,
        notesLabel: 'Notizen',
        fieldTemplates: [],
    },
    website: {
        label: 'Webseiten',
        singular: 'Webseite',
        icon: '🌐',
        showUsername: true,
        showPassword: true,
        showUrl: true,
        usernameLabel: 'Benutzername',
        passwordLabel: 'Passwort',
        urlLabel: 'URL',
        urlPlaceholder: 'https://example.com/login',
        notesRows: 3,
        notesLabel: 'Notizen',
        fieldTemplates: [],
    },
    passkey: {
        label: 'Passkeys',
        singular: 'Passkey',
        icon: '🔑',
        showUsername: true,
        showPassword: false,
        showUrl: true,
        usernameLabel: 'Benutzername / Konto',
        passwordLabel: 'Passwort',
        urlLabel: 'Webseite (Relying Party)',
        urlPlaceholder: 'https://example.com',
        notesRows: 3,
        notesLabel: 'Notizen',
        fieldTemplates: [{ label: 'Gerät', sensitive: false }],
    },
    pin: {
        label: 'Pins',
        singular: 'Pin',
        icon: '🔢',
        showUsername: false,
        showPassword: true,
        showUrl: false,
        usernameLabel: 'Benutzername',
        passwordLabel: 'PIN',
        urlLabel: 'URL',
        urlPlaceholder: '',
        notesRows: 8,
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
        label: 'Notizen',
        singular: 'Notiz',
        icon: '📝',
        showUsername: false,
        showPassword: false,
        showUrl: false,
        usernameLabel: 'Benutzername',
        passwordLabel: 'Passwort',
        urlLabel: 'URL',
        urlPlaceholder: '',
        notesRows: 12,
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

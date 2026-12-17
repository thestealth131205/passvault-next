package de.letheapp.passvaultnext.crypto

import kotlinx.serialization.Serializable

/** Klartext-Struktur eines Tresor-Eintrags nach docs/crypto-spec.md Abschnitt 7. */
@Serializable
data class ItemCustomField(
    val label: String,
    val value: String,
    val sensitive: Boolean,
)

/**
 * Kategorie eines Eintrags (docs/crypto-spec.md Abschnitt 7.1). Der [wireValue] steht im
 * verschlüsselten Klartext-JSON im Feld `category` — identisch zu Vue (`ItemCategory`) und
 * Browser-Erweiterung.
 */
enum class ItemCategory(val wireValue: String, val label: String, val singular: String) {
    APP("app", "Apps", "App"),
    WEBSITE("website", "Webseiten", "Webseite"),
    PASSKEY("passkey", "Passkeys", "Passkey"),
    PIN("pin", "Pins", "Pin"),
    NOTE("note", "Notizen", "Notiz"),
    ;

    /** Nur Logins (Apps/Webseiten) werden per Autofill angeboten (Abschnitt 7.1). */
    val isAutofillCandidate: Boolean get() = this == APP || this == WEBSITE

    companion object {
        const val ANDROID_APP_URL_PREFIX = "androidapp://"

        fun fromWireValue(value: String?): ItemCategory? = entries.firstOrNull { it.wireValue == value }
    }
}

@Serializable
data class ItemPlaintext(
    val schemaVersion: Int = Constants.ITEM_SCHEMA_VERSION,
    /**
     * Abschnitt 7.1 — leer bei Einträgen aus der Zeit vor den Kategorien; dann leitet
     * [resolvedCategory] sie ab. Muss beim Aktualisieren immer mitgeschrieben werden.
     */
    val category: String = "",
    val title: String,
    val username: String,
    val password: String,
    val url: String,
    val notes: String,
    val totpSecret: String,
    val customFields: List<ItemCustomField> = emptyList(),
) {
    /**
     * Gültiges `category`-Feld gewinnt, sonst `androidapp://…` → App, alles andere → Webseite
     * (identisch zu `resolveItemCategory()` im Vue-Frontend).
     */
    val resolvedCategory: ItemCategory
        get() = ItemCategory.fromWireValue(category)
            ?: if (url.startsWith(ItemCategory.ANDROID_APP_URL_PREFIX, ignoreCase = true)) ItemCategory.APP else ItemCategory.WEBSITE
}

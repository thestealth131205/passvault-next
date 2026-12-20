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

        /** Format, in dem Google/Chrome/Brave App-Logins exportieren: `android://<Zertifikats-Hash>@<paket>/`. */
        const val GOOGLE_ANDROID_URL_PREFIX = "android://"

        /**
         * Paketname eines App-Eintrags oder `null`, wenn die URL keine App bezeichnet. Versteht das
         * eigene Format `androidapp://<paket>` und Googles Exportformat `android://<hash>@<paket>/`
         * (Spec 7.1/17) — identisch zu `androidPackageFromUrl()` in Vue und Browser-Erweiterung.
         */
        fun androidPackageFromUrl(url: String): String? {
            val raw = url.trim().lowercase()
            val rest = when {
                raw.startsWith(ANDROID_APP_URL_PREFIX) -> raw.removePrefix(ANDROID_APP_URL_PREFIX)
                raw.startsWith(GOOGLE_ANDROID_URL_PREFIX) ->
                    raw.removePrefix(GOOGLE_ANDROID_URL_PREFIX).substringAfterLast('@')
                else -> return null
            }
            val packageName = rest.substringBefore('/').substringBefore('?').substringBefore('#').trim()
            return packageName.ifEmpty { null }
        }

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
    /**
     * Abschnitt 7/18.1 — Anlege- und letzter Änderungszeitpunkt als Unix-Zeit in Millisekunden,
     * verschlüsselt im Eintrag. `0` = unbekannt (Einträge aus der Zeit davor); dann gelten die
     * Server-Zeitstempel, siehe [de.letheapp.passvaultnext.data.VaultState.timestampsOf].
     * Gesetzt werden sie ausschließlich in [de.letheapp.passvaultnext.data.VaultRepository].
     */
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
) {
    /**
     * Gültiges `category`-Feld gewinnt, sonst `androidapp://…` bzw. Googles `android://…@paket`
     * → App, alles andere → Webseite (identisch zu `resolveItemCategory()` im Vue-Frontend).
     */
    val resolvedCategory: ItemCategory
        get() = ItemCategory.fromWireValue(category)
            ?: if (ItemCategory.androidPackageFromUrl(url) != null) ItemCategory.APP else ItemCategory.WEBSITE
}

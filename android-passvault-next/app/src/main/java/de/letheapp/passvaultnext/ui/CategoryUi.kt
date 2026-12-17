package de.letheapp.passvaultnext.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBox
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Phone
import androidx.compose.ui.graphics.vector.ImageVector
import de.letheapp.passvaultnext.crypto.ItemCategory

/**
 * Darstellungs-Metadaten je Eintrags-Kategorie (docs/crypto-spec.md Abschnitt 7.1) — Spiegel von
 * nextcloud-passvault-next/src/components/categoryMeta.ts. Reine UI-Konfiguration: das
 * verschlüsselte Klartext-Schema ist für alle Kategorien identisch.
 */
data class CategoryUi(
    val icon: ImageVector,
    val showUsername: Boolean,
    val showPassword: Boolean,
    val showUrl: Boolean,
    val showTotp: Boolean,
    val usernameLabel: String,
    val passwordLabel: String,
    val urlLabel: String,
    val urlPlaceholder: String,
    /** Mindestzeilen des Notizen-Felds — Pins/Notizen bekommen deutlich mehr Platz. */
    val notesMinLines: Int,
    val notesLabel: String,
    /** Vorschläge für benutzerdefinierte Felder: Feldname + ob der Wert verdeckt angezeigt wird. */
    val fieldTemplates: List<Pair<String, Boolean>>,
)

val ItemCategory.ui: CategoryUi
    get() = when (this) {
        ItemCategory.APP -> CategoryUi(
            icon = Icons.Filled.Phone,
            showUsername = true,
            showPassword = true,
            showUrl = true,
            showTotp = true,
            usernameLabel = "Benutzername",
            passwordLabel = "Passwort",
            urlLabel = "App-Paket",
            urlPlaceholder = "androidapp://com.beispiel.app",
            notesMinLines = 3,
            notesLabel = "Notizen",
            fieldTemplates = emptyList(),
        )
        ItemCategory.WEBSITE -> CategoryUi(
            icon = Icons.Filled.AccountBox,
            showUsername = true,
            showPassword = true,
            showUrl = true,
            showTotp = true,
            usernameLabel = "Benutzername",
            passwordLabel = "Passwort",
            urlLabel = "URL",
            urlPlaceholder = "https://example.com/login",
            notesMinLines = 3,
            notesLabel = "Notizen",
            fieldTemplates = emptyList(),
        )
        ItemCategory.PASSKEY -> CategoryUi(
            icon = Icons.Filled.Face,
            showUsername = true,
            showPassword = false,
            showUrl = true,
            showTotp = false,
            usernameLabel = "Benutzername / Konto",
            passwordLabel = "Passwort",
            urlLabel = "Webseite (Relying Party)",
            urlPlaceholder = "https://example.com",
            notesMinLines = 3,
            notesLabel = "Notizen",
            fieldTemplates = listOf("Gerät" to false),
        )
        ItemCategory.PIN -> CategoryUi(
            icon = Icons.Filled.Lock,
            showUsername = false,
            showPassword = true,
            showUrl = false,
            showTotp = false,
            usernameLabel = "Benutzername",
            passwordLabel = "PIN",
            urlLabel = "URL",
            urlPlaceholder = "",
            notesMinLines = 8,
            notesLabel = "Notizen",
            fieldTemplates = listOf(
                "Bankname" to false,
                "Kontonummer" to true,
                "IBAN" to true,
                "BIC" to false,
                "Kartennummer" to true,
                "PUK" to true,
                "Telefonnummer" to false,
            ),
        )
        ItemCategory.NOTE -> CategoryUi(
            icon = Icons.Filled.Create,
            showUsername = false,
            showPassword = false,
            showUrl = false,
            showTotp = false,
            usernameLabel = "Benutzername",
            passwordLabel = "Passwort",
            urlLabel = "URL",
            urlPlaceholder = "",
            notesMinLines = 14,
            notesLabel = "Text",
            fieldTemplates = listOf(
                "Telefonnummer" to false,
                "Bankname" to false,
                "Kontonummer" to true,
                "IBAN" to true,
                "Adresse" to false,
                "E-Mail" to false,
            ),
        )
    }

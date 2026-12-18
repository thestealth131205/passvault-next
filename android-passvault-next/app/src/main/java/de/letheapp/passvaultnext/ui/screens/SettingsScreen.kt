package de.letheapp.passvaultnext.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Einstellungsseite für Autofill-/Credential-Manager-Verhalten ([de.letheapp.passvaultnext.data.SettingsStore]).
 * Erreichbar über das 3-Punkte-Menü in [OverviewScreen]/[VaultListScreen] sowie — über
 * `ui/SettingsActivity.kt` und `res/xml/autofill_service_config.xml`s `settingsActivity` — direkt
 * aus den Android-Systemeinstellungen unter Passwörter/Passkeys, wenn der Nutzer dort auf
 * „PassVault Next" tippt.
 *
 * Bewusst ohne „Passwort-Warnungen" (würde einen Online-Abgleich mit Leak-Datenbanken bedeuten,
 * was dem Zero-Knowledge-Modell widerspricht) — anders als bei Google Password Manager, an dessen
 * Layout sich diese Seite optisch orientiert.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    offerToSavePasswords: Boolean,
    autoCreatePasskeys: Boolean,
    autoSignIn: Boolean,
    onOfferToSavePasswordsChange: (Boolean) -> Unit,
    onAutoCreatePasskeysChange: (Boolean) -> Unit,
    onAutoSignInChange: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Einstellungen") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Zurück")
                    }
                },
            )
        },
    ) { paddingValues ->
        Column(modifier = Modifier.fillMaxSize().padding(paddingValues).verticalScroll(rememberScrollState())) {
            SettingsSwitchRow(
                title = "Speichern von Passwörtern anbieten",
                description = "Zeigt nach der Eingabe neuer Zugangsdaten in Apps und auf Websites ein Fenster an, um sie in PassVault Next zu speichern.",
                checked = offerToSavePasswords,
                onCheckedChange = onOfferToSavePasswordsChange,
            )
            HorizontalDivider()
            SettingsSwitchRow(
                title = "Für schnellere Anmeldung automatisch Passkey erstellen",
                description = "Websites und Apps können bestehende Konten automatisch auf die Verwendung von Passkeys umstellen.",
                checked = autoCreatePasskeys,
                onCheckedChange = onAutoCreatePasskeysChange,
            )
            HorizontalDivider()
            SettingsSwitchRow(
                title = "Automatische Anmeldung",
                description = "Mit gespeicherten Anmeldedaten automatisch auf Websites und in Apps anmelden. Ist diese Funktion deaktiviert, wirst du vor jeder Anmeldung um Bestätigung gebeten.",
                checked = autoSignIn,
                onCheckedChange = onAutoSignInChange,
            )
            HorizontalDivider()
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

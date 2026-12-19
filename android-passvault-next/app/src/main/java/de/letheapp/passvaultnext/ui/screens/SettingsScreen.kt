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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import de.letheapp.passvaultnext.crypto.SecureBytes
import kotlinx.coroutines.launch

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
 *
 * Zusätzlich: „Tresor dauerhaft entsperrt halten" (docs/crypto-spec.md Abschnitt 16) und
 * „Biometrie für Passkeys" — Letzteres hinterlegt das Master-Passwort biometrisch gebunden
 * ([de.letheapp.passvaultnext.data.BiometricUnlockManager]), was jede Passkey-Nutzung voraussetzt.
 * Einrichtbar auch ohne den Entsperr-Bildschirm, den man bei dauerhafter Entsperrung kaum noch sieht.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    offerToSavePasswords: Boolean,
    autoCreatePasskeys: Boolean,
    autoSignIn: Boolean,
    keepUnlocked: Boolean,
    biometricAvailable: Boolean,
    passkeyBiometricEnabled: Boolean,
    onOfferToSavePasswordsChange: (Boolean) -> Unit,
    onAutoCreatePasskeysChange: (Boolean) -> Unit,
    onAutoSignInChange: (Boolean) -> Unit,
    onKeepUnlockedChange: (Boolean) -> Unit,
    onEnablePasskeyBiometric: suspend (CharArray) -> Result<Unit>,
    onDisablePasskeyBiometric: () -> Unit,
    onBack: () -> Unit,
) {
    var showPasswordDialog by remember { mutableStateOf(false) }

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
            SettingsSwitchRow(
                title = "Tresor dauerhaft entsperrt halten",
                description = "Autofill bietet gespeicherte Zugangsdaten jederzeit an, auch nach einem Neustart der App, ohne erneute Eingabe des Master-Passworts. " +
                    "Die Schlüssel liegen dafür im Android-Schlüsselspeicher dieses Geräts. Neue Einträge speichern und Passkeys verwenden erfordert weiterhin Biometrie. " +
                    "„Sperren“ in der App hebt die dauerhafte Entsperrung auf.",
                checked = keepUnlocked,
                onCheckedChange = onKeepUnlockedChange,
            )
            HorizontalDivider()
            SettingsSwitchRow(
                title = "Biometrie für Passkeys",
                description = if (biometricAvailable) {
                    "Jede Anmeldung mit einem Passkey und jedes Anlegen eines Passkeys wird per Finger- oder Gesichtserkennung bestätigt. " +
                        "Zum Einrichten wird das Master-Passwort einmal abgefragt."
                } else {
                    "Auf diesem Gerät ist keine starke Biometrie (Fingerabdruck/Gesicht) eingerichtet."
                },
                checked = passkeyBiometricEnabled,
                onCheckedChange = { enabled ->
                    if (enabled) {
                        if (biometricAvailable) showPasswordDialog = true
                    } else {
                        onDisablePasskeyBiometric()
                    }
                },
            )
            HorizontalDivider()
        }
    }

    if (showPasswordDialog) {
        MasterPasswordDialog(
            onConfirm = onEnablePasskeyBiometric,
            onDismiss = { showPasswordDialog = false },
        )
    }
}

/** Fragt das Master-Passwort ab, prüft es über [onConfirm] und schließt sich nur bei Erfolg. */
@Composable
private fun MasterPasswordDialog(
    onConfirm: suspend (CharArray) -> Result<Unit>,
    onDismiss: () -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Biometrie für Passkeys einrichten") },
        text = {
            Column {
                Text("Master-Passwort eingeben. Es wird danach nur biometrisch geschützt auf diesem Gerät hinterlegt.")
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Master-Passwort") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                )
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && password.isNotEmpty(),
                onClick = {
                    busy = true
                    error = null
                    val chars = password.toCharArray()
                    scope.launch {
                        val result = onConfirm(chars)
                        SecureBytes.wipe(chars)
                        busy = false
                        result.onSuccess {
                            password = ""
                            onDismiss()
                        }
                        result.onFailure { error = it.message ?: "Einrichten fehlgeschlagen." }
                    }
                },
            ) { Text("Weiter") }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text("Abbrechen") }
        },
    )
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

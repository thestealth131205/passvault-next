package de.letheapp.passvaultnext.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import de.letheapp.passvaultnext.importer.ImportMapping
import de.letheapp.passvaultnext.importer.ImportParseResult
import kotlinx.coroutines.launch

/**
 * CSV-Import-Bildschirm (Schritt 5 des Bauplans): Datei-Picker, clientseitiges Parsing/Mapping
 * über [ImportMapping] (keine Daten verlassen das Gerät vor Bestätigung), Vorschau, sequentielle
 * Anlage der Einträge über [onImportItem] (das intern dieselbe VK-Rotation-Retry-Logik wie jeder
 * andere Schreibvorgang durchläuft, siehe `VaultRepository.createItem`/`writeWithRotationRetry`).
 * Entspricht nextcloud-passvault-next/src/components/ImportDialog.vue.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportScreen(
    onImportItem: suspend (de.letheapp.passvaultnext.crypto.ItemPlaintext) -> Unit,
    onFinished: () -> Unit,
    onCancel: () -> Unit,
) {
    var parsed by remember { mutableStateOf<ImportParseResult?>(null) }
    var parseError by remember { mutableStateOf("") }
    var importing by remember { mutableStateOf(false) }
    var importProgress by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val pickFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        parseError = ""
        parsed = null
        if (uri == null) {
            return@rememberLauncherForActivityResult
        }
        try {
            val text = context.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() }
                ?: throw IllegalStateException("Datei konnte nicht gelesen werden.")
            val result = ImportMapping.parseImportCsv(text)
            parsed = result
            if (result.items.isEmpty()) {
                parseError = "Es konnten keine Einträge mit erkennbarem Titel in dieser Datei gefunden werden."
            }
        } catch (e: Exception) {
            parseError = e.message ?: "Datei konnte nicht gelesen werden."
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Einträge importieren") },
                navigationIcon = {
                    TextButton(onClick = onCancel, enabled = !importing) { Text("Abbrechen") }
                },
            )
        },
    ) { paddingValues ->
        Column(modifier = Modifier.fillMaxSize().padding(paddingValues).padding(16.dp)) {
            Text(
                text = "Generische CSV-Exports werden unterstützt (z. B. aus Chrome, Bitwarden oder 1Password). " +
                    "Erkannte Spalten: Titel, Benutzername, Passwort, URL, Notizen. Nichts wird an den Server " +
                    "übertragen, bevor es hier clientseitig geprüft und bestätigt wurde.",
                style = MaterialTheme.typography.bodyMedium,
            )

            Button(
                onClick = { pickFileLauncher.launch("text/*") },
                enabled = !importing,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            ) {
                Text("CSV-Datei auswählen")
            }

            if (parseError.isNotBlank()) {
                Text(
                    text = parseError,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            val currentParsed = parsed
            if (currentParsed != null) {
                val skippedHint = if (currentParsed.skippedRows > 0) {
                    " (${currentParsed.skippedRows} Zeile(n) ohne Titel übersprungen)"
                } else {
                    ""
                }
                Text(
                    text = "${currentParsed.items.size} Eintrag/Einträge erkannt$skippedHint.",
                    modifier = Modifier.padding(top = 12.dp),
                )

                LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp)) {
                    items(currentParsed.items.take(50), key = { it.rowIndex }) { row ->
                        Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                                Text(text = row.item.title.ifBlank { "(Ohne Titel)" }, style = MaterialTheme.typography.titleSmall)
                                Row {
                                    Text(text = row.item.username, style = MaterialTheme.typography.bodySmall)
                                }
                                if (row.item.url.isNotBlank()) {
                                    Text(text = row.item.url, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
                if (currentParsed.items.size > 50) {
                    Text(
                        text = "… und ${currentParsed.items.size - 50} weitere.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                if (importProgress.isNotBlank()) {
                    Text(text = importProgress, modifier = Modifier.padding(top = 8.dp))
                }
                if (importError.isNotBlank()) {
                    Text(
                        text = importError,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }

                Button(
                    onClick = {
                        val toImport = currentParsed.items
                        importing = true
                        importError = ""
                        scope.launch {
                            var imported = 0
                            try {
                                for ((index, row) in toImport.withIndex()) {
                                    importProgress = "Importiere ${index + 1} von ${toImport.size} …"
                                    onImportItem(row.item)
                                    imported++
                                }
                                onFinished()
                            } catch (e: Exception) {
                                val message = e.message ?: "Import fehlgeschlagen."
                                importError = "$message ($imported von ${toImport.size} Einträgen erfolgreich importiert)"
                            } finally {
                                importing = false
                                importProgress = ""
                            }
                        }
                    },
                    enabled = !importing && currentParsed.items.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                ) {
                    Text(if (importing) "Importiere …" else "${currentParsed.items.size} Einträge importieren")
                }
            }
        }
    }
}

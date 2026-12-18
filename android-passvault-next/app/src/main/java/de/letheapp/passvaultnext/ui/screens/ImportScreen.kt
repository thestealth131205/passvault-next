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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import de.letheapp.passvaultnext.crypto.ItemPlaintext
import de.letheapp.passvaultnext.data.local.ImportQueueCrypto
import de.letheapp.passvaultnext.data.local.PassVaultLocalDatabase
import de.letheapp.passvaultnext.data.local.PendingImportItemEntity
import de.letheapp.passvaultnext.importer.ImportMapping
import de.letheapp.passvaultnext.importer.ImportParseResult
import de.letheapp.passvaultnext.importer.ImportQueueScheduler
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * CSV-Import-Bildschirm (Schritt 5 des Bauplans): Datei-Picker, clientseitiges Parsing/Mapping
 * über [ImportMapping] (keine Daten verlassen das Gerät vor Bestätigung). Bestätigte Einträge
 * werden nicht mehr direkt und sequentiell an den Server gesendet — stattdessen schreibt dieser
 * Screen sie sofort, verschlüsselt mit [ImportQueueCrypto] (Android Keystore), in die lokale
 * Warteschlange ([PassVaultLocalDatabase]) und stößt [ImportQueueScheduler] an. Die eigentliche
 * Übertragung läuft danach unabhängig vom Screen im Hintergrund per [de.letheapp.passvaultnext.importer.ImportSyncWorker]
 * weiter — netzabhängig und mit Fortsetzungspunkt, falls die Verbindung mittendrin abbricht.
 * Entspricht nextcloud-passvault-next/src/components/ImportDialog.vue.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportScreen(
    vaultId: String,
    onFinished: () -> Unit,
    onCancel: () -> Unit,
) {
    var parsed by remember { mutableStateOf<ImportParseResult?>(null) }
    var parseError by remember { mutableStateOf("") }
    var queueing by remember { mutableStateOf(false) }
    var queuedCount by remember { mutableStateOf(0) }
    var queueError by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val dao = remember { PassVaultLocalDatabase.getInstance(context).pendingImportItemDao() }

    val pendingCount by remember(vaultId) { dao.observePendingCount(vaultId) }.collectAsState(initial = 0)
    val failedCount by remember(vaultId) { dao.observeFailedCount(vaultId) }.collectAsState(initial = 0)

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
                    TextButton(onClick = onCancel, enabled = !queueing) { Text("Abbrechen") }
                },
            )
        },
    ) { paddingValues ->
        Column(modifier = Modifier.fillMaxSize().padding(paddingValues).padding(16.dp)) {
            Text(
                text = "Generische CSV-Exports werden unterstützt (z. B. aus Chrome, Brave, Google Passwort-Manager, " +
                    "Bitwarden oder 1Password). Erkannte Spalten: Titel, Benutzername, Passwort, URL, Notizen. Nichts " +
                    "wird an den Server übertragen, bevor es hier clientseitig geprüft und bestätigt wurde.",
                style = MaterialTheme.typography.bodyMedium,
            )

            Button(
                onClick = { pickFileLauncher.launch("text/*") },
                enabled = !queueing && queuedCount == 0,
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
            if (currentParsed != null && queuedCount == 0) {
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

                if (queueError.isNotBlank()) {
                    Text(
                        text = queueError,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }

                Button(
                    onClick = {
                        val toImport = currentParsed.items
                        queueing = true
                        queueError = ""
                        scope.launch {
                            try {
                                val now = System.currentTimeMillis()
                                val entities = toImport.mapIndexed { index, row ->
                                    val json = Json.encodeToString(ItemPlaintext.serializer(), row.item)
                                    val encrypted = ImportQueueCrypto.encrypt(json.encodeToByteArray())
                                    PendingImportItemEntity(
                                        itemId = UUID.randomUUID().toString(),
                                        vaultId = vaultId,
                                        ciphertext = encrypted.ciphertext,
                                        nonce = encrypted.nonce,
                                        sortOrder = index.toLong(),
                                        createdAt = now,
                                    )
                                }
                                dao.insertAll(entities)
                                ImportQueueScheduler.enqueue(context)
                                queuedCount = entities.size
                            } catch (e: Exception) {
                                queueError = e.message ?: "Import konnte nicht lokal gespeichert werden."
                            } finally {
                                queueing = false
                            }
                        }
                    },
                    enabled = !queueing && currentParsed.items.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                ) {
                    Text(if (queueing) "Speichere lokal …" else "${currentParsed.items.size} Einträge importieren")
                }
            }

            if (queuedCount > 0) {
                Column(modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
                    if (pendingCount > 0) {
                        Row(modifier = Modifier.padding(bottom = 8.dp)) {
                            CircularProgressIndicator(modifier = Modifier.padding(end = 12.dp))
                            Text(
                                text = "$pendingCount von $queuedCount Einträgen werden noch an den Server " +
                                    "übertragen — läuft im Hintergrund weiter, auch wenn du diesen Bildschirm " +
                                    "verlässt. Bei fehlender Verbindung wird automatisch fortgesetzt, sobald " +
                                    "wieder eine besteht.",
                            )
                        }
                    } else {
                        Text(
                            text = "Alle $queuedCount Einträge wurden erfolgreich übertragen.",
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                    if (failedCount > 0) {
                        Text(
                            text = "$failedCount Eintrag/Einträge wurden vom Server dauerhaft abgelehnt und " +
                                "konnten nicht übertragen werden.",
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                    Button(onClick = onFinished, modifier = Modifier.fillMaxWidth()) {
                        Text("Fertig")
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        // Falls diese Vault-ID bereits eine laufende/unterbrochene Warteschlange aus einem
        // vorherigen Import hat (App wurde mittendrin beendet), direkt den Fortschritt anzeigen.
        val existing = dao.getPendingForVault(vaultId)
        if (existing.isNotEmpty()) {
            queuedCount = existing.size
        }
    }
}

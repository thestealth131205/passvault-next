package de.letheapp.passvaultnext.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * CSV-Export-Bildschirm (Gegenstück zu [ImportScreen]): fordert über [onExport] die vom
 * Repository entschlüsselte und als CSV zusammengebaute Zeichenkette an (alle Tresore) und
 * schreibt sie über [onWriteFile] in den öffentlichen Documents-Ordner. Beide Schritte sind
 * getrennt, damit diese Oberfläche selbst keinen Zugriff auf Schlüsselmaterial oder den
 * Datei-I/O-Mechanismus braucht — sie sieht nur den fertigen CSV-Text bzw. den resultierenden
 * Pfad/Fehler.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportScreen(
    onExport: suspend () -> String,
    onWriteFile: (String) -> String,
    onCancel: () -> Unit,
) {
    var exporting by remember { mutableStateOf(false) }
    var resultPath by remember { mutableStateOf("") }
    var exportError by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Einträge exportieren") },
                navigationIcon = {
                    TextButton(onClick = onCancel, enabled = !exporting) { Text("Schließen") }
                },
            )
        },
    ) { paddingValues ->
        Column(modifier = Modifier.fillMaxSize().padding(paddingValues).padding(16.dp)) {
            Text(
                text = "Exportiert alle entschlüsselten Einträge aus allen Tresoren als CSV-Datei " +
                    "(Spalten: name, url, username, password, note — kompatibel mit Google Password " +
                    "Manager / Brave und mit dem CSV-Import dieser App). Die Datei wird unverschlüsselt " +
                    "im öffentlichen Ordner \"Dokumente/PassVaultNext\" abgelegt und verlässt das Gerät " +
                    "nicht über das Netzwerk — sie liegt danach aber für jede App mit Speicherzugriff " +
                    "lesbar auf dem Gerät.",
                style = MaterialTheme.typography.bodyMedium,
            )

            Button(
                onClick = {
                    exporting = true
                    exportError = ""
                    resultPath = ""
                    scope.launch {
                        try {
                            val csv = onExport()
                            resultPath = onWriteFile(csv)
                        } catch (e: Exception) {
                            exportError = e.message ?: "Export fehlgeschlagen."
                        } finally {
                            exporting = false
                        }
                    }
                },
                enabled = !exporting,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            ) {
                Text(if (exporting) "Exportiere …" else "Jetzt exportieren")
            }

            if (exporting) {
                CircularProgressIndicator(modifier = Modifier.padding(top = 16.dp))
            }

            if (resultPath.isNotBlank()) {
                Text(
                    text = "Export erfolgreich: $resultPath",
                    modifier = Modifier.padding(top = 16.dp),
                )
            }

            if (exportError.isNotBlank()) {
                Text(
                    text = exportError,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
        }
    }
}

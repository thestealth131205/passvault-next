package de.letheapp.passvaultnext.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.letheapp.passvaultnext.importer.ImportDrainResult
import kotlinx.coroutines.launch

/**
 * Manueller Abgleich mit dem Server (Abschnitt 16.2), erreichbar über das ⋮-Menü der Eintragsliste.
 *
 * „Vom Server laden" lädt Tresore, Einträge und Passkeys neu und ersetzt damit nur den lokalen
 * Stand je `itemId`/`credentialId` — es entstehen nie Dubletten, weil der Server die einzige
 * Quelle der Wahrheit ist und jeder Eintrag darin genau einmal vorkommt.
 *
 * „Zum Server hochladen" hat nur dann etwas zu tun, wenn noch Zeilen aus einem unterbrochenen
 * CSV-Import lokal auf die Übertragung warten ([pendingPushCount]) — ein in der App direkt
 * angelegter oder geänderter Eintrag wird immer sofort beim Speichern an den Server geschickt, es
 * gibt also keinen weiteren lokalen „nur auf diesem Gerät"-Bestand, den dieser Knopf noch
 * übertragen müsste.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncScreen(
    pendingPushCount: Int,
    onBack: () -> Unit,
    onPull: suspend () -> Unit,
    onPush: suspend () -> ImportDrainResult,
) {
    var pulling by remember { mutableStateOf(false) }
    var pushing by remember { mutableStateOf(false) }
    var pullMessage by remember { mutableStateOf<String?>(null) }
    var pushMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val busy = pulling || pushing

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Synchronisieren") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Zurück")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            Text("Vom Server laden", style = MaterialTheme.typography.titleMedium)
            Text(
                text = "Lädt alle Tresore, Einträge und Passkeys erneut vom Server. Der Server ist die einzige " +
                    "Quelle der Wahrheit — bereits vorhandene Einträge werden dabei nie doppelt angelegt, sondern " +
                    "nur auf den neuesten Stand gebracht.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
            )
            Button(
                onClick = {
                    scope.launch {
                        pulling = true
                        errorMessage = null
                        pullMessage = null
                        runCatching { onPull() }
                            .onSuccess { pullMessage = "Server-Stand übernommen." }
                            .onFailure { errorMessage = it.message ?: "Laden fehlgeschlagen." }
                        pulling = false
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (pulling) {
                    CircularProgressIndicator(modifier = Modifier.padding(end = 8.dp))
                }
                Text("Vom Server laden")
            }
            pullMessage?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
            }

            Text(
                text = "Zum Server hochladen",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 24.dp),
            )
            Text(
                text = if (pendingPushCount > 0) {
                    "$pendingPushCount Zeile(n) aus einem unterbrochenen CSV-Import warten noch auf die Übertragung " +
                        "an den Server. Direkt in der App angelegte oder geänderte Einträge werden immer sofort beim " +
                        "Speichern übertragen, dafür ist hier nichts zu tun."
                } else {
                    "Gerade nichts zu übertragen: Jeder in der App angelegte oder geänderte Eintrag wird sofort beim " +
                        "Speichern an den Server geschickt. Dieser Knopf überträgt nur noch offene Zeilen aus einem " +
                        "unterbrochenen CSV-Import."
                },
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
            )
            Button(
                onClick = {
                    scope.launch {
                        pushing = true
                        errorMessage = null
                        pushMessage = null
                        runCatching { onPush() }
                            .onSuccess { result -> pushMessage = describe(result) }
                            .onFailure { errorMessage = it.message ?: "Hochladen fehlgeschlagen." }
                        pushing = false
                    }
                },
                enabled = !busy && pendingPushCount > 0,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (pushing) {
                    CircularProgressIndicator(modifier = Modifier.padding(end = 8.dp))
                }
                Text("Zum Server hochladen")
            }
            pushMessage?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
            }
            errorMessage?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

private fun describe(result: ImportDrainResult): String = buildString {
    append("${result.uploaded} hochgeladen")
    if (result.failed > 0) append(", ${result.failed} fehlgeschlagen")
    if (result.interrupted) {
        append(" — unterbrochen (Tresor gesperrt oder keine Verbindung), wird beim nächsten Entsperren fortgesetzt.")
    } else if (result.remaining > 0) {
        append(", ${result.remaining} verbleiben.")
    } else {
        append(".")
    }
}

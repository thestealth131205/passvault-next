package de.letheapp.passvaultnext.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.letheapp.passvaultnext.crypto.ItemPlaintext
import de.letheapp.passvaultnext.ui.TotpCountdownRing
import de.letheapp.passvaultnext.ui.copySensitiveToClipboard
import de.letheapp.passvaultnext.ui.rememberTotpCode

/**
 * Eigene, von allen anderen Feldern befreite Liste aller Authenticator-Codes (Abschnitt 19) —
 * jede Zeile zeigt nur den laufenden 6-stelligen Code (groß) und darunter den zugehörigen
 * Eintrags-/App-Namen bzw. die URL, rechts einen Kreis, der mit dem Ablauf des Codes leerer wird.
 * Tippen auf eine Zeile kopiert den aktuellen Code.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TotpCodesScreen(
    totpItems: List<Pair<String, ItemPlaintext>>,
    vaultNameOf: (String) -> String?,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Authenticator-Codes") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Zurück")
                    }
                },
            )
        },
    ) { paddingValues ->
        Box(modifier = Modifier.fillMaxSize().padding(paddingValues)) {
            if (totpItems.isEmpty()) {
                Text(
                    text = "Noch kein Eintrag hat einen Zwei-Faktor-Code hinterlegt. Lege einen über " +
                        "„TOTP erstellen" im Plus-Menü an oder trage den Schlüssel im Eintrags-Editor ein.",
                    modifier = Modifier.padding(32.dp),
                )
            } else {
                LazyColumn(modifier = Modifier.fillMaxWidth()) {
                    items(totpItems, key = { it.first }) { (itemId, item) ->
                        TotpCodeRow(itemId = itemId, item = item, vaultNameOf = vaultNameOf)
                    }
                }
            }
        }
    }
}

@Composable
private fun TotpCodeRow(itemId: String, item: ItemPlaintext, vaultNameOf: (String) -> String?) {
    val code = rememberTotpCode(item.totpSecret) ?: return
    val context = LocalContext.current
    val subtitle = item.title.ifBlank { item.url.ifBlank { item.username } }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clickable { copySensitiveToClipboard(context, "TOTP-Code", code.code) },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = code.grouped,
                    style = MaterialTheme.typography.headlineMedium,
                    fontFamily = FontFamily.Monospace,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                vaultNameOf(itemId)?.let { vaultName ->
                    Text(
                        text = vaultName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            TotpCountdownRing(code = code, modifier = Modifier.padding(start = 12.dp))
        }
    }
}

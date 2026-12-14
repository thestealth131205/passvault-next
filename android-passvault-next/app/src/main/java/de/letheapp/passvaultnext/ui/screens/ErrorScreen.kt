package de.letheapp.passvaultnext.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Zeigt einen Verbindungs-/Ladefehler an (z. B. beim Laden der KDF-Parameter) mit Option, die Server-Verbindung zu trennen. */
@Composable
fun ErrorScreen(message: String, onDisconnect: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(text = "Verbindungsfehler", style = MaterialTheme.typography.headlineSmall)
        Text(
            text = message.ifBlank { "Unbekannter Fehler beim Laden der Konto-Parameter." },
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(top = 8.dp),
        )
        Button(onClick = onDisconnect, modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
            Text("Server-Verbindung trennen")
        }
    }
}

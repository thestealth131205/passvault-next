package de.letheapp.passvaultnext.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * Erster Bildschirm nach einem frischen App-Start: Server-URL der Nextcloud-Instanz sowie
 * Benutzername + App-Passwort (Nextcloud-eigene Authentifizierungsschicht, siehe
 * `data/CredentialsStore.kt` — unabhängig vom PassVault-Master-Passwort). Nach erfolgreichem
 * Verbindungsaufbau validiert [onConnect] die Zugangsdaten über `GET auth/params` — erst danach
 * werden sie dauerhaft (verschlüsselt) gespeichert.
 */
@Composable
fun ServerSetupScreen(onConnect: suspend (serverUrl: String, username: String, appPassword: String) -> Result<Unit>) {
    var serverUrl by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var appPassword by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(text = "PassVault Next mit Nextcloud verbinden", style = MaterialTheme.typography.headlineSmall)

        OutlinedTextField(
            value = serverUrl,
            onValueChange = { serverUrl = it },
            label = { Text("Server-URL (z. B. https://cloud.example.com)") },
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            singleLine = true,
        )
        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text("Nextcloud-Benutzername") },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            singleLine = true,
        )
        OutlinedTextField(
            value = appPassword,
            onValueChange = { appPassword = it },
            label = { Text("App-Passwort") },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
        )

        errorMessage?.let {
            Text(text = it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
        }

        Button(
            onClick = {
                errorMessage = null
                isLoading = true
                scope.launch {
                    val result = onConnect(serverUrl.trim(), username.trim(), appPassword)
                    isLoading = false
                    result.onFailure { errorMessage = it.message ?: "Verbindung fehlgeschlagen." }
                }
            },
            enabled = !isLoading && serverUrl.isNotBlank() && username.isNotBlank() && appPassword.isNotBlank(),
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
        ) {
            if (isLoading) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp))
            } else {
                Text("Verbinden")
            }
        }
    }
}

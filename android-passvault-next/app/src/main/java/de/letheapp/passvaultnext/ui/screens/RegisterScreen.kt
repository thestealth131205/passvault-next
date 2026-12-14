package de.letheapp.passvaultnext.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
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
 * Wird gezeigt, wenn `SessionStatus.NEEDS_REGISTRATION` festgestellt wurde (noch kein
 * PassVault-Konto für diesen Nextcloud-Benutzer, Abschnitt 4). Nimmt das Master-Passwort einmal
 * mit Bestätigung entgegen — es gibt keinen Server, der es prüfen könnte, ein Tippfehler hier
 * würde sonst beim nächsten Entsperren zu einem dauerhaft unentschlüsselbaren Tresor führen.
 */
@Composable
fun RegisterScreen(onRegister: suspend (password: CharArray) -> Result<Unit>) {
    var password by remember { mutableStateOf("") }
    var passwordConfirm by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(text = "Master-Passwort festlegen", style = MaterialTheme.typography.headlineSmall)
        Text(
            text = "Dieses Passwort verlässt nie dein Gerät und kann bei Verlust nicht zurückgesetzt werden.",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
        )

        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Master-Passwort") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
        )
        OutlinedTextField(
            value = passwordConfirm,
            onValueChange = { passwordConfirm = it },
            label = { Text("Master-Passwort bestätigen") },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
        )

        errorMessage?.let {
            Text(text = it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
        }

        Button(
            onClick = {
                if (password != passwordConfirm) {
                    errorMessage = "Die Passwörter stimmen nicht überein."
                    return@Button
                }
                errorMessage = null
                isLoading = true
                scope.launch {
                    val result = onRegister(password.toCharArray())
                    isLoading = false
                    result.onFailure { errorMessage = it.message ?: "Registrierung fehlgeschlagen." }
                }
            },
            enabled = !isLoading && password.isNotEmpty() && passwordConfirm.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
        ) {
            Text("Tresor erstellen")
        }
    }
}

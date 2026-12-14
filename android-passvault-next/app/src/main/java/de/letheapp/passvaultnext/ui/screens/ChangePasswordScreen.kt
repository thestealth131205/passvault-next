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
import androidx.compose.material3.TextButton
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

/** Master-Passwort-Wechsel nach Abschnitt 6 — VK/Items bleiben serverseitig unangetastet. */
@Composable
fun ChangePasswordScreen(onChangePassword: suspend (old: CharArray, new: CharArray) -> Result<Unit>, onCancel: () -> Unit) {
    var oldPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var newPasswordConfirm by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(text = "Master-Passwort ändern", style = MaterialTheme.typography.headlineSmall)

        OutlinedTextField(
            value = oldPassword,
            onValueChange = { oldPassword = it },
            label = { Text("Aktuelles Master-Passwort") },
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
        )
        OutlinedTextField(
            value = newPassword,
            onValueChange = { newPassword = it },
            label = { Text("Neues Master-Passwort") },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
        )
        OutlinedTextField(
            value = newPasswordConfirm,
            onValueChange = { newPasswordConfirm = it },
            label = { Text("Neues Master-Passwort bestätigen") },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
        )

        errorMessage?.let {
            Text(text = it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
        }

        Button(
            onClick = {
                if (newPassword != newPasswordConfirm) {
                    errorMessage = "Die neuen Passwörter stimmen nicht überein."
                    return@Button
                }
                errorMessage = null
                isLoading = true
                scope.launch {
                    val result = onChangePassword(oldPassword.toCharArray(), newPassword.toCharArray())
                    isLoading = false
                    result.onFailure { errorMessage = it.message ?: "Passwort-Wechsel fehlgeschlagen." }
                    result.onSuccess { onCancel() }
                }
            },
            enabled = !isLoading && oldPassword.isNotEmpty() && newPassword.isNotEmpty() && newPasswordConfirm.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
        ) {
            Text("Ändern")
        }
        TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Text("Abbrechen")
        }
    }
}

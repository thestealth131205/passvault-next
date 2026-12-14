package de.letheapp.passvaultnext.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import de.letheapp.passvaultnext.crypto.ItemPlaintext
import de.letheapp.passvaultnext.crypto.PasswordGenerator
import kotlinx.coroutines.launch

/**
 * Erstellt oder bearbeitet einen Tresor-Eintrag (Abschnitt 7-Klartextschema). `existingItem ==
 * null` bedeutet Neuanlage. Der hier bearbeitete Klartext verlässt diesen Bildschirm nur über
 * [onSave], das ihn an [VaultRepository.createItem]/`updateItem()` weiterreicht — dort wird er
 * vor dem Senden mit dem aktiven VK verschlüsselt, nie vorher.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemEditorScreen(
    existingItem: ItemPlaintext?,
    onSave: suspend (ItemPlaintext) -> Unit,
    onCancel: () -> Unit,
) {
    var title by remember { mutableStateOf(existingItem?.title ?: "") }
    var username by remember { mutableStateOf(existingItem?.username ?: "") }
    var password by remember { mutableStateOf(existingItem?.password ?: "") }
    var url by remember { mutableStateOf(existingItem?.url ?: "") }
    var notes by remember { mutableStateOf(existingItem?.notes ?: "") }
    var totpSecret by remember { mutableStateOf(existingItem?.totpSecret ?: "") }
    var isSaving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (existingItem == null) "Neuer Eintrag" else "Eintrag bearbeiten") },
                navigationIcon = {
                    TextButton(onClick = onCancel) { Text("Abbrechen") }
                },
            )
        },
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("Titel") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text("Benutzername") },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                singleLine = true,
            )
            Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Passwort") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                )
                TextButton(onClick = { password = PasswordGenerator.generate(PasswordGenerator.Options(length = 20)) }) {
                    Text("Generieren")
                }
            }
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text("URL") },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                singleLine = true,
            )
            OutlinedTextField(
                value = totpSecret,
                onValueChange = { totpSecret = it },
                label = { Text("TOTP-Secret (optional)") },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                singleLine = true,
            )
            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                label = { Text("Notizen") },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                minLines = 3,
            )

            Button(
                onClick = {
                    isSaving = true
                    scope.launch {
                        onSave(
                            ItemPlaintext(
                                title = title,
                                username = username,
                                password = password,
                                url = url,
                                notes = notes,
                                totpSecret = totpSecret,
                                customFields = existingItem?.customFields ?: emptyList(),
                            ),
                        )
                        isSaving = false
                    }
                },
                enabled = !isSaving && title.isNotBlank(),
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            ) {
                Text("Speichern")
            }
        }
    }
}

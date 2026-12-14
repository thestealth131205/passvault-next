package de.letheapp.passvaultnext.ui.screens

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import de.letheapp.passvaultnext.api.AttachmentMetaDto
import de.letheapp.passvaultnext.crypto.ItemPlaintext
import de.letheapp.passvaultnext.crypto.PasswordGenerator
import de.letheapp.passvaultnext.data.DecryptedAttachment
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Erstellt oder bearbeitet einen Tresor-Eintrag (Abschnitt 7-Klartextschema). `existingItem ==
 * null` bedeutet Neuanlage. Der hier bearbeitete Klartext verlässt diesen Bildschirm nur über
 * [onSave], das ihn an [VaultRepository.createItem]/`updateItem()` weiterreicht — dort wird er
 * vor dem Senden mit dem aktiven VK verschlüsselt, nie vorher.
 *
 * Die Anhänge-Sektion ist nur für bereits gespeicherte Einträge sichtbar ([existingItemId] !=
 * null) — ein neuer, noch nicht gespeicherter Eintrag hat keine `itemId`, gegen die ein Anhang
 * verschlüsselt (AAD enthält `itemId`, Abschnitt 7) werden könnte.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemEditorScreen(
    existingItemId: String?,
    existingItem: ItemPlaintext?,
    attachments: List<AttachmentMetaDto>,
    onSave: suspend (ItemPlaintext) -> Unit,
    onCancel: () -> Unit,
    onLoadAttachments: suspend () -> Unit,
    onUploadAttachment: suspend (fileName: String, mimeType: String, bytes: ByteArray) -> Unit,
    onDownloadAttachment: suspend (attachmentId: String) -> DecryptedAttachment,
    onDeleteAttachment: suspend (attachmentId: String) -> Unit,
) {
    var title by remember { mutableStateOf(existingItem?.title ?: "") }
    var username by remember { mutableStateOf(existingItem?.username ?: "") }
    var password by remember { mutableStateOf(existingItem?.password ?: "") }
    var url by remember { mutableStateOf(existingItem?.url ?: "") }
    var notes by remember { mutableStateOf(existingItem?.notes ?: "") }
    var totpSecret by remember { mutableStateOf(existingItem?.totpSecret ?: "") }
    var isSaving by remember { mutableStateOf(false) }
    var isUploading by remember { mutableStateOf(false) }
    var attachmentError by remember { mutableStateOf("") }
    var pendingDownload by remember { mutableStateOf<DecryptedAttachment?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    LaunchedEffect(existingItemId) {
        if (existingItemId != null) {
            onLoadAttachments()
        }
    }

    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*"),
    ) { uri ->
        val download = pendingDownload
        pendingDownload = null
        if (uri != null && download != null) {
            context.contentResolver.openOutputStream(uri)?.use { stream -> stream.write(download.bytes) }
        }
    }

    val pickFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri == null || existingItemId == null) {
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            isUploading = true
            attachmentError = ""
            try {
                val mimeType = context.contentResolver.getType(uri) ?: "application/octet-stream"
                var fileName = uri.lastPathSegment ?: "anhang"
                context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex >= 0 && cursor.moveToFirst()) {
                        fileName = cursor.getString(nameIndex) ?: fileName
                    }
                }
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException("Datei konnte nicht gelesen werden.")
                onUploadAttachment(fileName, mimeType, bytes)
            } catch (e: Exception) {
                attachmentError = e.message ?: "Hochladen fehlgeschlagen."
            } finally {
                isUploading = false
            }
        }
    }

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

            if (existingItemId != null) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 24.dp))
                Text(text = "Anhänge", style = MaterialTheme.typography.titleMedium)

                if (attachmentError.isNotBlank()) {
                    Text(
                        text = attachmentError,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }

                if (attachments.isEmpty()) {
                    Text(
                        text = "Noch keine Anhänge.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        items(attachments, key = { it.attachmentId }) { attachment ->
                            AttachmentRow(
                                attachment = attachment,
                                onDownload = {
                                    scope.launch {
                                        attachmentError = ""
                                        try {
                                            val decrypted = onDownloadAttachment(attachment.attachmentId)
                                            pendingDownload = decrypted
                                            createDocumentLauncher.launch(decrypted.fileName)
                                        } catch (e: Exception) {
                                            attachmentError = e.message ?: "Herunterladen fehlgeschlagen."
                                        }
                                    }
                                },
                                onDelete = {
                                    scope.launch {
                                        attachmentError = ""
                                        try {
                                            onDeleteAttachment(attachment.attachmentId)
                                        } catch (e: Exception) {
                                            attachmentError = e.message ?: "Löschen fehlgeschlagen."
                                        }
                                    }
                                },
                            )
                        }
                    }
                }

                Button(
                    onClick = { pickFileLauncher.launch("*/*") },
                    enabled = !isUploading,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                ) {
                    Text(if (isUploading) "Lädt hoch …" else "Datei anhängen")
                }
            }
        }
    }
}

@Composable
private fun AttachmentRow(attachment: AttachmentMetaDto, onDownload: () -> Unit, onDelete: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = formatAttachmentSize(attachment.size), style = MaterialTheme.typography.bodyMedium)
            }
            Row {
                TextButton(onClick = onDownload) { Text("Herunterladen") }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Filled.Delete, contentDescription = "Löschen")
                }
            }
        }
    }
}

/** Formatiert die (verschlüsselte, also etwas größere) Envelope-Größe menschenlesbar. */
private fun formatAttachmentSize(bytes: Long): String {
    if (bytes < 1024) {
        return "$bytes B"
    }
    val kib = bytes / 1024.0
    if (kib < 1024) {
        return String.format(Locale.GERMANY, "%.1f KiB", kib)
    }
    val mib = kib / 1024.0
    return String.format(Locale.GERMANY, "%.1f MiB", mib)
}

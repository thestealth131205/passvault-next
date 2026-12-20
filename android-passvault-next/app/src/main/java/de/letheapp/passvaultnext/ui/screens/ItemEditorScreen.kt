package de.letheapp.passvaultnext.ui.screens

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import de.letheapp.passvaultnext.api.AttachmentMetaDto
import de.letheapp.passvaultnext.crypto.ItemCategory
import de.letheapp.passvaultnext.crypto.ItemCustomField
import de.letheapp.passvaultnext.crypto.ItemPlaintext
import de.letheapp.passvaultnext.crypto.PasswordGenerator
import de.letheapp.passvaultnext.crypto.SecureBytes
import de.letheapp.passvaultnext.crypto.Totp
import de.letheapp.passvaultnext.crypto.TotpFormatException
import de.letheapp.passvaultnext.data.DecryptedAttachment
import de.letheapp.passvaultnext.data.ItemTimestamps
import de.letheapp.passvaultnext.ui.TotpCodeCard
import de.letheapp.passvaultnext.ui.decodeQrCodeFromImage
import de.letheapp.passvaultnext.ui.rememberTotpCode
import de.letheapp.passvaultnext.ui.ui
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
 *
 * Die angezeigten Felder richten sich nach der Kategorie (Abschnitt 7.1, siehe [ui]): Pins und
 * Notizen haben kein URL-Feld, dafür ein großes Textfeld und Vorlagen für Zusatzfelder wie
 * Telefonnummer, Bankname oder Kontonummer. Ausgeblendete Felder behalten ihren Wert.
 *
 * Logins (Apps/Webseiten) haben einen TOTP-Bereich (Abschnitt 19): Schlüssel eintippen/einfügen
 * oder QR-Code aus einem Bild lesen, darunter der laufend erzeugte Code zum Kopieren. Gespeichert
 * wird der Schlüssel verschlüsselt im Feld `totpSecret` des Eintrags, nie der Code selbst.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemEditorScreen(
    existingItemId: String?,
    existingItem: ItemPlaintext?,
    /** Anlege-/Änderungszeitpunkt eines bestehenden Eintrags (Abschnitt 18.1), `null` bei Neuanlagen. */
    timestamps: ItemTimestamps?,
    /** Kategorie für Neuanlagen (Auswahl aus dem Plus-Menü). */
    initialCategory: ItemCategory?,
    attachments: List<AttachmentMetaDto>,
    /** Session-weites Freigabe-Flag (Abschnitt „Augen-Symbol") — bleibt bis zum Sperren/Beenden der App bestehen. */
    revealUnlocked: Boolean,
    /** Ob biometrisches Entsperren aktiviert ist und somit als Alternative zum Tresor-Passwort angeboten werden kann. */
    biometricRevealAvailable: Boolean,
    /** Prüft das eingegebene Tresor-Passwort gegen den Server und setzt bei Erfolg [revealUnlocked]. */
    onVerifyMasterPasswordForReveal: suspend (CharArray) -> Result<Unit>,
    /** Zeigt den System-Biometrie-Dialog; setzt bei Erfolg [revealUnlocked]. */
    onRequestBiometricReveal: (onResult: (Result<Unit>) -> Unit) -> Unit,
    onSave: suspend (ItemPlaintext) -> Unit,
    onCancel: () -> Unit,
    onLoadAttachments: suspend () -> Unit,
    onUploadAttachment: suspend (fileName: String, mimeType: String, bytes: ByteArray) -> Unit,
    onDownloadAttachment: suspend (attachmentId: String) -> DecryptedAttachment,
    onDeleteAttachment: suspend (attachmentId: String) -> Unit,
) {
    var category by remember {
        mutableStateOf(existingItem?.resolvedCategory ?: initialCategory ?: ItemCategory.WEBSITE)
    }
    val customFields = remember {
        mutableStateListOf<ItemCustomField>().apply { addAll(existingItem?.customFields ?: emptyList()) }
    }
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
    var saveError by remember { mutableStateOf("") }
    var showRevealDialog by remember { mutableStateOf(false) }
    var isReadingQr by remember { mutableStateOf(false) }
    var totpInfo by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val ui = category.ui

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

    val pickQrImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri == null) {
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            isReadingQr = true
            totpInfo = ""
            try {
                val text = decodeQrCodeFromImage(context, uri)
                when {
                    text == null -> totpInfo = "Im Bild wurde kein QR-Code gefunden. Tipp: QR-Code möglichst groß und vollständig im Screenshot."
                    !Totp.isUri(text) -> totpInfo = "Der QR-Code enthält keinen TOTP-Schlüssel (otpauth://totp/…)."
                    else -> {
                        val parameters = Totp.parse(text)
                        SecureBytes.wipe(parameters.secret)
                        totpSecret = text.trim()
                        // Leere Felder aus dem Link vorbelegen, vorhandene Eingaben bleiben unberührt.
                        if (title.isBlank()) parameters.issuer?.let { title = it }
                        if (username.isBlank()) parameters.accountName?.let { username = it }
                        totpInfo = "QR-Code übernommen" +
                            (parameters.issuer?.let { " ($it)" } ?: "") +
                            " — zum Übernehmen in den Tresor „Speichern“ tippen."
                    }
                }
            } catch (e: TotpFormatException) {
                totpInfo = e.message ?: "Der QR-Code enthält keinen gültigen TOTP-Schlüssel."
            } catch (e: Exception) {
                totpInfo = "Bild konnte nicht gelesen werden: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                isReadingQr = false
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (existingItem == null) "Neu: ${category.singular}" else "${category.singular} bearbeiten") },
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
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (option in ItemCategory.entries) {
                    FilterChip(
                        selected = category == option,
                        onClick = { category = option },
                        label = { Text(option.singular) },
                        leadingIcon = { Icon(option.ui.icon, contentDescription = null) },
                    )
                }
            }
            if (timestamps != null) {
                Text(
                    text = "Angelegt: ${formatItemTimestamp(timestamps.createdAt)}\n" +
                        "Zuletzt geändert: ${formatItemTimestamp(timestamps.updatedAt)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("Titel") },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                singleLine = true,
            )
            if (ui.showUsername) {
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text(ui.usernameLabel) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    singleLine = true,
                )
            }
            if (ui.showPassword) {
                Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text(ui.passwordLabel) },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        visualTransformation = if (revealUnlocked) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = if (category == ItemCategory.PIN) {
                            KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
                        } else {
                            KeyboardOptions(keyboardType = KeyboardType.Password)
                        },
                        trailingIcon = {
                            if (!revealUnlocked) {
                                IconButton(onClick = { showRevealDialog = true }) {
                                    Text("👁")
                                }
                            }
                        },
                    )
                    if (category != ItemCategory.PIN) {
                        TextButton(onClick = { password = PasswordGenerator.generate(PasswordGenerator.Options(length = 20)) }) {
                            Text("Generieren")
                        }
                    }
                }
            }
            if (ui.showUrl) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text(ui.urlLabel) },
                    placeholder = { Text(ui.urlPlaceholder) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    singleLine = true,
                )
            }
            if (ui.showTotp) {
                TotpSection(
                    totpSecret = totpSecret,
                    onTotpSecretChange = {
                        totpSecret = it
                        totpInfo = ""
                    },
                    revealUnlocked = revealUnlocked,
                    onRequestReveal = { showRevealDialog = true },
                    isReadingQr = isReadingQr,
                    onPickQrImage = { pickQrImageLauncher.launch("image/*") },
                    info = totpInfo,
                )
            }
            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                label = { Text(ui.notesLabel) },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                minLines = ui.notesMinLines,
            )

            Text(
                text = "Zusätzliche Felder",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 16.dp),
            )
            customFields.forEachIndexed { index, field ->
                CustomFieldRow(
                    field = field,
                    onChange = { customFields[index] = it },
                    onRemove = { customFields.removeAt(index) },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for ((label, sensitive) in ui.fieldTemplates) {
                    OutlinedButton(onClick = { customFields.add(ItemCustomField(label = label, value = "", sensitive = sensitive)) }) {
                        Text("+ $label")
                    }
                }
                TextButton(onClick = { customFields.add(ItemCustomField(label = "", value = "", sensitive = false)) }) {
                    Text("+ Eigenes Feld")
                }
            }

            if (saveError.isNotBlank()) {
                Text(
                    text = saveError,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            Button(
                onClick = {
                    isSaving = true
                    saveError = ""
                    scope.launch {
                        try {
                            // Ein TOTP-Schlüssel wird nur gültig und in Speicherform übernommen
                            // (Abschnitt 19) — ein Tippfehler darf nicht unbemerkt gespeichert werden.
                            val storedTotpSecret = if (ui.showTotp) {
                                try {
                                    Totp.normalize(totpSecret)
                                } catch (e: TotpFormatException) {
                                    throw IllegalArgumentException("TOTP-Schlüssel ungültig: ${e.message}")
                                }
                            } else {
                                totpSecret
                            }
                            onSave(
                                ItemPlaintext(
                                    category = category.wireValue,
                                    title = title,
                                    username = username,
                                    password = password,
                                    url = url,
                                    notes = notes,
                                    totpSecret = storedTotpSecret,
                                    customFields = customFields.toList(),
                                    // Anlegezeitpunkt mitschreiben; `updatedAt` setzt VaultRepository (Abschnitt 18.1).
                                    createdAt = existingItem?.createdAt ?: 0L,
                                ),
                            )
                        } catch (e: Exception) {
                            saveError = e.message ?: "Speichern fehlgeschlagen."
                        } finally {
                            isSaving = false
                        }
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
                    // Kein LazyColumn: verschachtelt in verticalScroll würde es mit unendlicher
                    // Höhe gemessen und abstürzen.
                    Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        for (attachment in attachments) {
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

    if (showRevealDialog) {
        RevealAuthDialog(
            biometricAvailable = biometricRevealAvailable,
            onVerifyMasterPassword = onVerifyMasterPasswordForReveal,
            onRequestBiometricReveal = onRequestBiometricReveal,
            onDismiss = { showRevealDialog = false },
        )
    }
}

/**
 * TOTP-Bereich des Editors (Abschnitt 19): Eingabefeld für Schlüssel oder `otpauth://`-Link,
 * „QR-Code aus Bild lesen" und — sobald der Schlüssel gültig ist — der aktuelle Code mit
 * Restlaufzeit. Der Schlüssel ist ein Geheimnis wie ein Passwort und wird bis zur Freigabe
 * (Augen-Symbol) verdeckt angezeigt; der Code selbst ist immer sichtbar.
 */
@Composable
private fun TotpSection(
    totpSecret: String,
    onTotpSecretChange: (String) -> Unit,
    revealUnlocked: Boolean,
    onRequestReveal: () -> Unit,
    isReadingQr: Boolean,
    onPickQrImage: () -> Unit,
    info: String,
) {
    val code = rememberTotpCode(totpSecret)
    val validationError = remember(totpSecret) {
        if (totpSecret.isBlank()) {
            null
        } else {
            try {
                val parameters = Totp.parse(totpSecret)
                SecureBytes.wipe(parameters.secret)
                null
            } catch (e: TotpFormatException) {
                e.message
            }
        }
    }
    val caption = remember(totpSecret, validationError) {
        if (validationError != null || totpSecret.isBlank()) {
            null
        } else {
            val parameters = Totp.parse(totpSecret)
            SecureBytes.wipe(parameters.secret)
            listOfNotNull(parameters.issuer, parameters.accountName).joinToString(" · ").ifBlank { null }
        }
    }

    Text(
        text = "Zwei-Faktor-Code (TOTP)",
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 16.dp),
    )
    OutlinedTextField(
        value = totpSecret,
        onValueChange = onTotpSecretChange,
        label = { Text("TOTP-Schlüssel (optional)") },
        placeholder = { Text("z. B. JBSW Y3DP EHPK 3PXP") },
        supportingText = {
            Text(validationError ?: "Schlüssel von der Webseite („manuell eingeben“) oder otpauth://-Link")
        },
        isError = validationError != null,
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        singleLine = true,
        visualTransformation = if (revealUnlocked || totpSecret.isEmpty()) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = {
            if (!revealUnlocked && totpSecret.isNotEmpty()) {
                IconButton(onClick = onRequestReveal) {
                    Text("👁")
                }
            }
        },
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = onPickQrImage, enabled = !isReadingQr) {
            Text(if (isReadingQr) "Lese QR-Code …" else "QR-Code aus Bild lesen")
        }
        if (isReadingQr) {
            CircularProgressIndicator(modifier = Modifier.padding(start = 12.dp))
        }
    }
    if (info.isNotBlank()) {
        Text(
            text = info,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
    if (code != null) {
        TotpCodeCard(code = code, caption = caption, modifier = Modifier.padding(top = 8.dp))
    }
}

/**
 * Fragt vor dem Klartext-Anzeigen von Passwörtern eine erneute Bestätigung ab — entweder per
 * Tresor-Passwort oder, falls aktiviert, per Biometrie. Erfolgreiche Bestätigung setzt das
 * session-weite Freigabe-Flag in [de.letheapp.passvaultnext.data.SessionManager], nicht nur für
 * diesen einen Eintrag.
 */
@Composable
private fun RevealAuthDialog(
    biometricAvailable: Boolean,
    onVerifyMasterPassword: suspend (CharArray) -> Result<Unit>,
    onRequestBiometricReveal: (onResult: (Result<Unit>) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var isChecking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Passwörter anzeigen") },
        text = {
            Column {
                Text("Zum Anzeigen der Klartext-Passwörter bitte das Tresor-Passwort eingeben oder biometrisch bestätigen.")
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Tresor-Passwort") },
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                )
                if (error.isNotBlank()) {
                    Text(
                        text = error,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                if (biometricAvailable) {
                    TextButton(
                        onClick = {
                            error = ""
                            onRequestBiometricReveal { result ->
                                result.fold(
                                    onSuccess = { onDismiss() },
                                    onFailure = { e -> error = e.message ?: "Biometrische Bestätigung fehlgeschlagen." },
                                )
                            }
                        },
                        modifier = Modifier.padding(top = 8.dp),
                    ) {
                        Text("Mit Biometrie bestätigen")
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isChecking && password.isNotBlank(),
                onClick = {
                    isChecking = true
                    error = ""
                    scope.launch {
                        val result = onVerifyMasterPassword(password.toCharArray())
                        isChecking = false
                        result.fold(
                            onSuccess = { onDismiss() },
                            onFailure = { e -> error = e.message ?: "Tresor-Passwort ist falsch." },
                        )
                    }
                },
            ) {
                Text(if (isChecking) "Prüfe …" else "Entsperren")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Abbrechen") }
        },
    )
}

@Composable
private fun CustomFieldRow(field: ItemCustomField, onChange: (ItemCustomField) -> Unit, onRemove: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            OutlinedTextField(
                value = field.label,
                onValueChange = { onChange(field.copy(label = it)) },
                label = { Text("Feldname") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            OutlinedTextField(
                value = field.value,
                onValueChange = { onChange(field.copy(value = it)) },
                label = { Text("Wert") },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                visualTransformation = if (field.sensitive) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                singleLine = field.sensitive,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = field.sensitive, onCheckedChange = { onChange(field.copy(sensitive = it)) })
                Text("Verdeckt", modifier = Modifier.weight(1f))
                IconButton(onClick = onRemove) {
                    Icon(Icons.Filled.Delete, contentDescription = "Feld entfernen")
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

private val itemTimestampFormat: java.time.format.DateTimeFormatter =
    java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm", Locale.GERMANY)

/** `20.12.2026, 03:49` in der Zeitzone des Geräts — oder „unbekannt" für 0 (Abschnitt 18.1). */
internal fun formatItemTimestamp(millis: Long): String =
    if (millis <= 0) {
        "unbekannt"
    } else {
        java.time.Instant.ofEpochMilli(millis).atZone(java.time.ZoneId.systemDefault()).format(itemTimestampFormat)
    }

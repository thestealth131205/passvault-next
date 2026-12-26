package de.letheapp.passvaultnext.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import de.letheapp.passvaultnext.crypto.SecureBytes
import de.letheapp.passvaultnext.data.BiometricUnlockManager
import kotlinx.coroutines.launch

/**
 * Entsperr-Bildschirm nach Abschnitt 5: fragt das Master-Passwort ab und leitet `AK` zum Login ab.
 * Nach einem erfolgreichen manuellen Login fragt ein Dialog, ob die Zugangsdaten gespeichert werden
 * sollen; bestätigt wird per Biometrie (Finger-/Gesichtserkennung). Danach entsperrt die Biometrie
 * das lokal verschlüsselte Master-Passwort (siehe [BiometricUnlockManager]) — die
 * MK→AWK→ASK-Ableitung durchläuft [onUnlock] in beiden Fällen identisch.
 */
@Composable
fun UnlockScreen(
    activity: FragmentActivity,
    biometricManager: BiometricUnlockManager,
    onUnlock: suspend (password: CharArray) -> Result<Unit>,
    onUnlocked: () -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    // Master-Passwort des gerade erfolgreichen Logins, solange der „Zugangsdaten speichern?"-Dialog offen ist.
    var pendingSavePassword by remember { mutableStateOf<CharArray?>(null) }
    var biometricEnabled by remember { mutableStateOf(biometricManager.isEnabled()) }
    val biometricAvailable = remember { biometricManager.isHardwareAvailable() }
    val scope = rememberCoroutineScope()

    fun authenticateWithBiometrics() {
        biometricManager.authenticate(activity) { result ->
            result.onSuccess { biometricPassword ->
                isLoading = true
                errorMessage = null
                scope.launch {
                    val unlockResult = onUnlock(biometricPassword)
                    SecureBytes.wipe(biometricPassword)
                    isLoading = false
                    unlockResult.onFailure { errorMessage = it.message ?: "Entsperren fehlgeschlagen." }
                    unlockResult.onSuccess { onUnlocked() }
                }
            }
            result.onFailure { errorMessage = it.message ?: "Biometrische Entsperrung fehlgeschlagen." }
        }
    }

    fun finishPendingSave() {
        pendingSavePassword?.let { SecureBytes.wipe(it) }
        pendingSavePassword = null
        onUnlocked()
    }

    pendingSavePassword?.let { savePassword ->
        AlertDialog(
            onDismissRequest = { finishPendingSave() },
            title = { Text("Zugangsdaten speichern?") },
            text = {
                Text(
                    "PassVault Next kann dein Master-Passwort auf diesem Gerät verschlüsselt speichern. " +
                        "Beim nächsten Login reicht dann dein Fingerabdruck oder deine Gesichtserkennung. " +
                        "Das Passwort verlässt dabei nie das Gerät.",
                )
            },
            confirmButton = {
                Button(onClick = {
                    // Navigation und Wipe erst nach dem Biometrie-Prompt — enable() braucht das
                    // Passwort noch im onAuthenticated-Callback.
                    biometricManager.enable(activity, savePassword) { enableResult ->
                        enableResult.onFailure {
                            errorMessage = "Zugangsdaten konnten nicht gespeichert werden: ${it.message}"
                        }
                        finishPendingSave()
                    }
                }) { Text("Speichern") }
            },
            dismissButton = {
                Column {
                    TextButton(onClick = { finishPendingSave() }) { Text("Nicht jetzt") }
                    TextButton(onClick = {
                        biometricManager.declineEnrollmentOffer()
                        finishPendingSave()
                    }) { Text("Nicht mehr fragen") }
                }
            },
        )
    }

    // Biometrie-Dialog direkt beim Betreten des Bildschirms anbieten, falls bereits eingerichtet —
    // manuelle Passwort-Eingabe bleibt jederzeit als Fallback möglich.
    LaunchedEffect(biometricEnabled) {
        if (biometricEnabled && biometricAvailable) {
            authenticateWithBiometrics()
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(text = "Tresor entsperren", style = MaterialTheme.typography.headlineSmall)

        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Master-Passwort") },
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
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
                    val passwordChars = password.toCharArray()
                    val result = onUnlock(passwordChars)
                    isLoading = false
                    result.onFailure { errorMessage = it.message ?: "Entsperren fehlgeschlagen." }
                    result.onSuccess {
                        password = ""
                        if (biometricManager.shouldOfferEnrollment()) {
                            // Dialog übernimmt passwordChars und wiped es beim Schließen.
                            pendingSavePassword = passwordChars
                        } else {
                            SecureBytes.wipe(passwordChars)
                            onUnlocked()
                        }
                    }
                }
            },
            enabled = !isLoading && pendingSavePassword == null && password.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
        ) {
            Text("Entsperren")
        }

        if (biometricAvailable && biometricEnabled) {
            OutlinedButton(
                onClick = { authenticateWithBiometrics() },
                enabled = !isLoading,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            ) {
                Text("Mit Biometrie entsperren")
            }
            TextButton(
                onClick = {
                    biometricManager.disable()
                    biometricEnabled = false
                },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            ) {
                Text("Gespeicherte Zugangsdaten löschen")
            }
        }
    }
}

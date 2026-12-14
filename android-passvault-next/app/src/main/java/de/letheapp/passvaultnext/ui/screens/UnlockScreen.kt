package de.letheapp.passvaultnext.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import de.letheapp.passvaultnext.crypto.SecureBytes
import de.letheapp.passvaultnext.data.BiometricUnlockManager
import kotlinx.coroutines.launch

/**
 * Entsperr-Bildschirm nach Abschnitt 5: fragt das Master-Passwort ab und leitet `AK` zum Login ab.
 * Bietet zusätzlich optional Biometrie (Finger-/Gesichtserkennung) als Schnellzugriff an, die das
 * Master-Passwort lediglich lokal verschlüsselt entsperrt (siehe [BiometricUnlockManager]) — die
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
    var enableBiometricChecked by remember { mutableStateOf(false) }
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

        if (biometricAvailable && !biometricEnabled) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = enableBiometricChecked, onCheckedChange = { enableBiometricChecked = it })
                Text("Biometrische Entsperrung (Finger-/Gesichtserkennung) aktivieren")
            }
        }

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
                        if (enableBiometricChecked && biometricAvailable && !biometricEnabled) {
                            // Wipe und Navigation erst nach Abschluss des Prompts — enable() braucht
                            // passwordChars noch im onAuthenticated-Callback, der erst nach der
                            // Bio-Bestätigung feuert, und wir wollen nicht mittendrin wegnavigieren.
                            biometricManager.enable(activity, passwordChars) { enableResult ->
                                SecureBytes.wipe(passwordChars)
                                enableResult.onSuccess { biometricEnabled = true }
                                enableResult.onFailure {
                                    errorMessage = "Biometrie konnte nicht aktiviert werden: ${it.message}"
                                }
                                onUnlocked()
                            }
                        } else {
                            SecureBytes.wipe(passwordChars)
                            onUnlocked()
                        }
                    }
                }
            },
            enabled = !isLoading && password.isNotEmpty(),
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
                Text("Biometrische Entsperrung deaktivieren")
            }
        }
    }
}

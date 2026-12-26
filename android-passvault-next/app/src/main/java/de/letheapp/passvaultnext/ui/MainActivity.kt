package de.letheapp.passvaultnext.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import de.letheapp.passvaultnext.PassVaultApplication
import de.letheapp.passvaultnext.ui.theme.PassVaultNextTheme

/**
 * Haupt-Activity für den Entsperr-/Tresor-Navigationsgraphen ([PassVaultNavHost]). Die
 * Autofill-/Credential-Manager-Einstellungen (Speichern anbieten/Auto-Passkey/Automatische
 * Anmeldung) leben separat in [SettingsActivity], erreichbar über das 3-Punkte-Menü oder direkt
 * aus den Android-Systemeinstellungen (siehe `res/xml/autofill_service_config.xml`).
 *
 * Muss `FragmentActivity` sein, nicht nur `ComponentActivity`: `BiometricUnlockManager`/`UnlockScreen`
 * casten den Host-Context zwingend auf `FragmentActivity` (von `androidx.biometric.BiometricPrompt` vorgeschrieben).
 */
class MainActivity : FragmentActivity() {
    // Von außen (QR-Scanner, „Öffnen mit …") per otpauth://-Link gestartet (siehe AndroidManifest.xml) —
    // wird von PassVaultNavHost konsumiert, sobald der Tresor entsperrt ist, und öffnet dann direkt
    // „TOTP erstellen" mit vorausgefülltem Schlüssel.
    private var pendingTotpLink by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = PassVaultApplication.from(this)
        pendingTotpLink = extractTotpLink(intent)

        setContent {
            PassVaultNextTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    PassVaultNavHost(
                        app = app,
                        pendingTotpLink = pendingTotpLink,
                        onConsumePendingTotpLink = { pendingTotpLink = null },
                    )
                }
            }
        }
    }

    // launchMode="singleTask": Ist die App schon offen, kommt ein neuer otpauth://-Link hier an,
    // nicht in onCreate.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractTotpLink(intent)?.let { pendingTotpLink = it }
    }

    private fun extractTotpLink(intent: Intent?): String? =
        intent?.data?.toString()?.takeIf { it.startsWith("otpauth://", ignoreCase = true) }
}

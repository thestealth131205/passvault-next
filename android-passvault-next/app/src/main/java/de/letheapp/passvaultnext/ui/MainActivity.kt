package de.letheapp.passvaultnext.ui

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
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
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = PassVaultApplication.from(this)

        setContent {
            PassVaultNextTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    PassVaultNavHost(app)
                }
            }
        }
    }
}

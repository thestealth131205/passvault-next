package de.letheapp.passvaultnext.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import de.letheapp.passvaultnext.PassVaultApplication
import de.letheapp.passvaultnext.ui.theme.PassVaultNextTheme

/**
 * Einziger Activity-Einstiegspunkt der App. Dient zugleich als „Einstellungs-Activity" für den
 * Autofill-Dienst (`autofill_service_config.xml`) — es gibt bewusst keine separate
 * Einstellungs-UI, der Entsperr-/Tresor-Bildschirm ist bereits alles, was zur Einrichtung nötig ist.
 */
class MainActivity : ComponentActivity() {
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

package de.letheapp.passvaultnext.credentials

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.credentials.CreatePasswordRequest
import androidx.credentials.CreatePasswordResponse
import androidx.credentials.provider.PendingIntentHandler
import androidx.lifecycle.lifecycleScope
import de.letheapp.passvaultnext.PassVaultApplication
import de.letheapp.passvaultnext.crypto.ItemPlaintext
import kotlinx.coroutines.launch

/**
 * Unsichtbare Hilfs-Activity für den "Passwort speichern?"-Eintrag aus
 * [PassVaultCredentialProviderService.onBeginCreateCredentialRequest]. Verschlüsselt das neue
 * Credential sofort über [de.letheapp.passvaultnext.data.VaultRepository.createItem] (Abschnitt 7
 * — der Klartext verlässt diese Activity nie unverschlüsselt Richtung Server) und bestätigt dem
 * Credential-Manager-Client danach den Abschluss über [PendingIntentHandler].
 */
class CreatePasswordCredentialActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val request = PendingIntentHandler.retrieveProviderCreateCredentialRequest(intent)
        val callingRequest = request?.callingRequest

        if (callingRequest !is CreatePasswordRequest) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }

        val app = PassVaultApplication.from(this)
        val vaultRepository = app.vaultRepository

        if (vaultRepository?.state?.value?.activeVaultId == null) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }

        lifecycleScope.launch {
            try {
                vaultRepository.createItem(
                    ItemPlaintext(
                        title = callingRequest.id,
                        username = callingRequest.id,
                        password = callingRequest.password,
                        url = "",
                        notes = "",
                        totpSecret = "",
                    ),
                )

                val resultIntent = Intent()
                PendingIntentHandler.setCreateCredentialResponse(resultIntent, CreatePasswordResponse())
                setResult(RESULT_OK, resultIntent)
            } catch (e: Exception) {
                setResult(RESULT_CANCELED)
            } finally {
                finish()
            }
        }
    }

    companion object {
        fun buildPendingIntent(context: Context): PendingIntent {
            val intent = Intent(context, CreatePasswordCredentialActivity::class.java)
            return PendingIntent.getActivity(
                context,
                0,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
    }
}

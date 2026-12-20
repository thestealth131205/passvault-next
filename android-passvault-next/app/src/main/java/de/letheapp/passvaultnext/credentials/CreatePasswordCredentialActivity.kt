package de.letheapp.passvaultnext.credentials

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.credentials.CreatePasswordRequest
import androidx.credentials.CreatePasswordResponse
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.provider.PendingIntentHandler
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import de.letheapp.passvaultnext.PassVaultApplication
import de.letheapp.passvaultnext.crypto.ItemPlaintext
import de.letheapp.passvaultnext.data.BiometricConfirmation
import kotlinx.coroutines.launch

/**
 * Unsichtbare Hilfs-Activity für den "Passwort speichern?"-Eintrag aus
 * [PassVaultCredentialProviderService.onBeginCreateCredentialRequest]. Verschlüsselt das neue
 * Credential sofort über [de.letheapp.passvaultnext.data.VaultRepository.createItem] (Abschnitt 7
 * — der Klartext verlässt diese Activity nie unverschlüsselt Richtung Server) und bestätigt dem
 * Credential-Manager-Client danach den Abschluss über [PendingIntentHandler].
 *
 * Vor dem Hochladen verlangt die Activity eine Biometrie-Bestätigung ([BiometricConfirmation],
 * docs/crypto-spec.md Abschnitt 16) — daher `FragmentActivity` statt `ComponentActivity`.
 */
class CreatePasswordCredentialActivity : FragmentActivity() {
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

        if (vaultRepository == null || app.sessionManager?.state?.value?.isUnlocked != true) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }

        BiometricConfirmation.confirm(this, "Passwort in PassVault Next speichern", callingRequest.id) { confirmation ->
            if (confirmation.isFailure) {
                val message = confirmation.exceptionOrNull()?.message ?: "Bestätigung abgebrochen."
                Toast.makeText(this, "Nicht gespeichert: $message", Toast.LENGTH_LONG).show()
                val resultIntent = Intent()
                PendingIntentHandler.setCreateCredentialException(resultIntent, CreateCredentialCancellationException(message))
                setResult(RESULT_OK, resultIntent)
                finish()
                return@confirm
            }
            saveCredential(vaultRepository, callingRequest)
        }
    }

    private fun saveCredential(
        vaultRepository: de.letheapp.passvaultnext.data.VaultRepository,
        callingRequest: CreatePasswordRequest,
    ) {
        lifecycleScope.launch {
            try {
                val state = vaultRepository.state.value
                if (state.activeVaultId == null) {
                    val firstVault = state.vaults.firstOrNull()?.vaultId
                        ?: throw IllegalStateException("Kein Tresor vorhanden.")
                    vaultRepository.selectVault(firstVault)
                }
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
                // MUTABLE ist Pflicht: Der Credential Manager hängt die eigentliche Anfrage
                // (ProviderCreate-/ProviderGetCredentialRequest) beim Start per fillIn an dieses
                // Intent an. Bei FLAG_IMMUTABLE fehlt sie, PendingIntentHandler liefert null und
                // die Activity bricht ab — Android zeigt dann wieder seinen Auswahldialog.
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
    }
}

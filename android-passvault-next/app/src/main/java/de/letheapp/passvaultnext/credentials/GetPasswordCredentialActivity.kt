package de.letheapp.passvaultnext.credentials

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.credentials.PasswordCredential
import androidx.credentials.provider.PendingIntentHandler
import androidx.credentials.GetCredentialResponse
import de.letheapp.passvaultnext.PassVaultApplication
import de.letheapp.passvaultnext.data.SessionStatus

/**
 * Unsichtbare Hilfs-Activity, die der Credential-Manager-Systemdialog per [PendingIntent] startet,
 * sobald der Nutzer einen von [PassVaultCredentialProviderService.onBeginGetCredentialRequest]
 * angebotenen Eintrag ausgewählt hat. Liest den bereits entschlüsselten Tresor-Eintrag (Abschnitt
 * 5/7 — Entschlüsselung ist zu diesem Zeitpunkt längst erfolgt) anhand der mitgegebenen `itemId`
 * und liefert ihn über [PendingIntentHandler] an den aufrufenden Credential-Manager-Client zurück.
 */
class GetPasswordCredentialActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val itemId = intent.getStringExtra(EXTRA_ITEM_ID)
        val app = PassVaultApplication.from(this)
        val session = app.sessionManager
        val vaultRepository = app.vaultRepository
        val item = itemId?.let { vaultRepository?.state?.value?.decryptedItems?.get(it) }

        val resultIntent = Intent()
        if (session?.state?.value?.status == SessionStatus.UNLOCKED && item != null) {
            val response = GetCredentialResponse(PasswordCredential(item.username, item.password))
            PendingIntentHandler.setGetCredentialResponse(resultIntent, response)
            setResult(RESULT_OK, resultIntent)
        } else {
            setResult(RESULT_CANCELED, resultIntent)
        }
        finish()
    }

    companion object {
        private const val EXTRA_ITEM_ID = "item_id"
        private var requestCounter = 0

        fun buildPendingIntent(context: Context, itemId: String): PendingIntent {
            val intent = Intent(context, GetPasswordCredentialActivity::class.java).apply {
                putExtra(EXTRA_ITEM_ID, itemId)
            }
            return PendingIntent.getActivity(
                context,
                requestCounter++,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
    }
}

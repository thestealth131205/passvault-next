package de.letheapp.passvaultnext.autofill

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import de.letheapp.passvaultnext.PassVaultApplication
import de.letheapp.passvaultnext.crypto.ItemPlaintext
import de.letheapp.passvaultnext.data.BiometricConfirmation
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Bestätigungsschritt für den Autofill-„In PassVault speichern?"-Dialog: Android ruft
 * [PassVaultAutofillService.onSaveRequest] erst NACH der Zustimmung im System-Dialog auf; dort
 * kann der Dienst selbst keine UI zeigen. Er legt die neuen Zugangsdaten daher nur im
 * Prozessspeicher ab ([PendingSaves], nie in Intent-Extras, damit das Passwort nicht durch
 * `system_server` läuft) und startet diese Activity, die vor dem Hochladen eine
 * Biometrie-Bestätigung verlangt (docs/crypto-spec.md Abschnitt 16).
 */
class AutofillSaveActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val token = intent.getStringExtra(EXTRA_TOKEN)
        val item = token?.let { PendingSaves.take(it) }
        if (item == null) {
            finish()
            return
        }

        val app = PassVaultApplication.from(this)
        val vaultRepository = app.vaultRepository
        val session = app.sessionManager
        if (vaultRepository == null || session?.state?.value?.isUnlocked != true) {
            Toast.makeText(this, "PassVault Next ist gesperrt — Eintrag wurde nicht gespeichert.", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        BiometricConfirmation.confirm(this, "In PassVault Next speichern", item.username.ifBlank { item.title }) { result ->
            if (result.isFailure) {
                Toast.makeText(
                    this,
                    "Nicht gespeichert: ${result.exceptionOrNull()?.message ?: "Bestätigung abgebrochen."}",
                    Toast.LENGTH_LONG,
                ).show()
                finish()
                return@confirm
            }

            lifecycleScope.launch {
                try {
                    val state = vaultRepository.state.value
                    if (state.activeVaultId == null) {
                        val firstVault = state.vaults.firstOrNull()?.vaultId
                            ?: throw IllegalStateException("Kein Tresor vorhanden.")
                        vaultRepository.selectVault(firstVault)
                    }
                    vaultRepository.createItem(item)
                    Toast.makeText(this@AutofillSaveActivity, "In PassVault Next gespeichert.", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(
                        this@AutofillSaveActivity,
                        "Speichern fehlgeschlagen: ${e.message ?: e.javaClass.simpleName}",
                        Toast.LENGTH_LONG,
                    ).show()
                } finally {
                    finish()
                }
            }
        }
    }

    /** Kurzlebiger Zwischenspeicher im RAM — Einträge werden beim Abholen sofort entfernt. */
    object PendingSaves {
        private val items = ConcurrentHashMap<String, ItemPlaintext>()

        fun put(item: ItemPlaintext): String {
            val token = UUID.randomUUID().toString()
            items[token] = item
            return token
        }

        fun take(token: String): ItemPlaintext? = items.remove(token)
    }

    companion object {
        private const val EXTRA_TOKEN = "pending_save_token"

        fun buildIntent(context: Context, token: String): Intent =
            Intent(context, AutofillSaveActivity::class.java).putExtra(EXTRA_TOKEN, token)

        fun buildPendingIntent(context: Context, token: String): PendingIntent =
            PendingIntent.getActivity(
                context,
                token.hashCode(),
                buildIntent(context, token),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
    }
}

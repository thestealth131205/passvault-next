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
import de.letheapp.passvaultnext.data.VaultState
import de.letheapp.passvaultnext.matching.DomainMatcher
import de.letheapp.passvaultnext.matching.MatchTarget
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
        val pending = token?.let { PendingSaves.take(it) }
        if (pending == null) {
            finish()
            return
        }
        val item = pending.item

        val app = PassVaultApplication.from(this)
        val vaultRepository = app.vaultRepository
        val session = app.sessionManager
        if (vaultRepository == null || session?.state?.value?.isUnlocked != true) {
            Toast.makeText(this, "PassVault Next ist gesperrt — Eintrag wurde nicht gespeichert.", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        // Gibt es für diese Seite/App schon einen Login mit demselben Benutzernamen, wird dieser
        // aktualisiert statt eine Dublette anzulegen (docs/crypto-spec.md Abschnitt 18.3).
        val existing = findExistingLogin(vaultRepository.state.value, pending)
        if (existing != null && existing.second.password == item.password) {
            Toast.makeText(this, "Bereits in PassVault Next gespeichert.", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val promptTitle = if (existing != null) "Passwort in PassVault Next aktualisieren" else "In PassVault Next speichern"
        BiometricConfirmation.confirm(this, promptTitle, item.username.ifBlank { item.title }) { result ->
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
                    if (existing != null) {
                        val (itemId, oldItem) = existing
                        vaultRepository.updateItem(itemId, oldItem.copy(password = item.password))
                        Toast.makeText(this@AutofillSaveActivity, "Passwort in PassVault Next aktualisiert.", Toast.LENGTH_SHORT).show()
                    } else {
                        val state = vaultRepository.state.value
                        if (state.activeVaultId == null) {
                            val firstVault = state.vaults.firstOrNull()?.vaultId
                                ?: throw IllegalStateException("Kein Tresor vorhanden.")
                            vaultRepository.selectVault(firstVault)
                        }
                        vaultRepository.createItem(item)
                        Toast.makeText(this@AutofillSaveActivity, "In PassVault Next gespeichert.", Toast.LENGTH_SHORT).show()
                    }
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

    /**
     * Bestehender Login (App/Webseite), der nach Abschnitt 17 zur Seite bzw. App passt und
     * denselben Benutzernamen hat (ohne Leerzeichen am Rand und Groß-/Kleinschreibung) — dieselbe
     * Regel wie in der Browser-Erweiterung und der Dubletten-Erkennung. Bei mehreren Treffern
     * gewinnt der nächstgelegene (Abschnitt 17.4), bei gleicher Nähe der neueste.
     */
    private fun findExistingLogin(state: VaultState, pending: PendingSave): Pair<String, ItemPlaintext>? {
        val username = pending.item.username.trim().lowercase()
        return state.allItemsNewestFirst
            .filter { (_, candidate) ->
                candidate.resolvedCategory.isAutofillCandidate && candidate.username.trim().lowercase() == username
            }
            .map { entry -> entry to DomainMatcher.closenessRank(entry.second, pending.target) }
            .filter { (_, rank) -> rank >= 0 }
            .maxByOrNull { (_, rank) -> rank }
            ?.first
    }

    /** Zu speichernder Eintrag samt dem Ziel, für das er erfasst wurde (Abgleich nach Abschnitt 17). */
    data class PendingSave(val item: ItemPlaintext, val target: MatchTarget)

    /** Kurzlebiger Zwischenspeicher im RAM — Einträge werden beim Abholen sofort entfernt. */
    object PendingSaves {
        private val items = ConcurrentHashMap<String, PendingSave>()

        fun put(save: PendingSave): String {
            val token = UUID.randomUUID().toString()
            items[token] = save
            return token
        }

        fun take(token: String): PendingSave? = items.remove(token)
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

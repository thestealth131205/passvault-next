package de.letheapp.passvaultnext.importer

import android.content.Context
import de.letheapp.passvaultnext.api.ApiException
import de.letheapp.passvaultnext.crypto.ItemPlaintext
import de.letheapp.passvaultnext.data.SessionManager
import de.letheapp.passvaultnext.data.VaultRepository
import de.letheapp.passvaultnext.data.local.ImportQueueCrypto
import de.letheapp.passvaultnext.data.local.PassVaultLocalDatabase
import kotlinx.serialization.json.Json
import java.io.IOException

/**
 * Ergebnis eines Durchlaufs der lokalen CSV-Import-Warteschlange. [interrupted] = true, wenn der
 * Lauf wegen Verbindungsverlust oder eines gerade gesperrten Tresors vorzeitig abgebrochen wurde
 * ([remaining] bleibt dann > 0, sofern noch Zeilen offen waren).
 */
data class ImportDrainResult(val uploaded: Int, val failed: Int, val remaining: Int, val interrupted: Boolean)

/**
 * Gemeinsame Logik für [ImportSyncWorker] (netzabhängiger Hintergrundlauf über WorkManager) und den
 * manuellen „Zum Server hochladen"-Knopf im Sync-Bildschirm (Abschnitt 16.2): Einträge werden
 * Tresor für Tresor in ursprünglicher CSV-Reihenfolge abgearbeitet, über
 * [VaultRepository.createItemForVault] idempotent angelegt (ein erneuter Lauf mit bereits
 * übertragenen Zeilen legt nichts doppelt an) und erst nach Erfolg aus der lokalen Datenbank
 * gelöscht.
 */
object ImportQueueDrainer {
    suspend fun drain(context: Context, vaultRepository: VaultRepository, session: SessionManager): ImportDrainResult {
        val dao = PassVaultLocalDatabase.getInstance(context).pendingImportItemDao()
        val pending = dao.getAllPending()
        var uploaded = 0
        var failed = 0

        for (row in pending) {
            if (!session.state.value.isUnlocked || !session.state.value.vaultKeys.containsKey(row.vaultId)) {
                return ImportDrainResult(uploaded, failed, dao.getAllPending().size, interrupted = true)
            }

            try {
                val itemJson = ImportQueueCrypto.decrypt(row.ciphertext, row.nonce).decodeToString()
                val item = Json.decodeFromString(ItemPlaintext.serializer(), itemJson)
                vaultRepository.createItemForVault(row.vaultId, row.itemId, item)
                dao.delete(row.itemId)
                uploaded++
            } catch (e: ApiException) {
                dao.markFailed(row.itemId, e.code)
                failed++
            } catch (e: IOException) {
                return ImportDrainResult(uploaded, failed, dao.getAllPending().size, interrupted = true)
            }
        }

        return ImportDrainResult(uploaded, failed, dao.getAllPending().size, interrupted = false)
    }
}

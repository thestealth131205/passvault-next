package de.letheapp.passvaultnext.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface PendingImportItemDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<PendingImportItemEntity>)

    /** Für [de.letheapp.passvaultnext.importer.ImportSyncWorker]: alle ausstehenden Zeilen, Tresor für Tresor in Originalreihenfolge. */
    @Query("SELECT * FROM pending_import_items ORDER BY vaultId ASC, sortOrder ASC")
    suspend fun getAllPending(): List<PendingImportItemEntity>

    @Query("SELECT * FROM pending_import_items WHERE vaultId = :vaultId ORDER BY sortOrder ASC")
    suspend fun getPendingForVault(vaultId: String): List<PendingImportItemEntity>

    @Query("DELETE FROM pending_import_items WHERE itemId = :itemId")
    suspend fun delete(itemId: String)

    @Query("UPDATE pending_import_items SET lastError = :error WHERE itemId = :itemId")
    suspend fun markFailed(itemId: String, error: String)

    /** Für die UI: Live-Fortschritt eines laufenden/fortgesetzten Imports je Tresor. */
    @Query("SELECT COUNT(*) FROM pending_import_items WHERE vaultId = :vaultId")
    fun observePendingCount(vaultId: String): Flow<Int>

    /** Für den Fortschrittsbalken auf dem Hauptbildschirm: ausstehende Zeilen über alle Tresore. */
    @Query("SELECT COUNT(*) FROM pending_import_items")
    fun observeTotalPendingCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM pending_import_items WHERE vaultId = :vaultId AND lastError IS NOT NULL")
    fun observeFailedCount(vaultId: String): Flow<Int>
}

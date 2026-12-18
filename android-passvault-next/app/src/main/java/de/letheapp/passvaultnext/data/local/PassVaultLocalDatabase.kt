package de.letheapp.passvaultnext.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Rein lokale Datenbank für die CSV-Import-Warteschlange (Fortsetzungspunkt bei Unterbrechung,
 * siehe [de.letheapp.passvaultnext.importer.ImportSyncWorker]). Enthält bewusst keine
 * Tresor-/Eintrags-Spiegelung — [de.letheapp.passvaultnext.data.VaultRepository] hält den
 * entschlüsselten Zustand weiterhin nur im RAM (Abschnitt 11 der Krypto-Spezifikation).
 */
@Database(entities = [PendingImportItemEntity::class], version = 1, exportSchema = false)
abstract class PassVaultLocalDatabase : RoomDatabase() {
    abstract fun pendingImportItemDao(): PendingImportItemDao

    companion object {
        @Volatile
        private var instance: PassVaultLocalDatabase? = null

        fun getInstance(context: Context): PassVaultLocalDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    PassVaultLocalDatabase::class.java,
                    "passvault_next_local.db",
                ).build().also { instance = it }
            }
    }
}

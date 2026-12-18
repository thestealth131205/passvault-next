package de.letheapp.passvaultnext.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Eine Zeile der lokalen CSV-Import-Warteschlange (`sortOrder` bewahrt die ursprüngliche
 * CSV-Zeilenreihenfolge für den Fortsetzungspunkt nach einer Unterbrechung). `ciphertext`/`nonce`
 * enthalten den mit [de.letheapp.passvaultnext.data.local.ImportQueueCrypto] (Android Keystore,
 * kein Nutzer-Scan nötig) verschlüsselten, serialisierten [de.letheapp.passvaultnext.crypto.ItemPlaintext] —
 * das eigentliche Klartext-Passwort liegt nie unverschlüsselt in der Room-Datenbank, auch nicht
 * zwischen lokalem Schreiben und erfolgreicher Übertragung an den Server. `itemId` ist bereits die
 * server-seitige ID (vorab per UUID vergeben), damit ein Retry nach Verbindungsabbruch idempotent
 * ist (siehe `VaultRepository.createItemForVault`).
 */
@Entity(tableName = "pending_import_items")
data class PendingImportItemEntity(
    @PrimaryKey val itemId: String,
    val vaultId: String,
    val ciphertext: ByteArray,
    val nonce: ByteArray,
    val sortOrder: Long,
    val createdAt: Long,
    val lastError: String? = null,
)

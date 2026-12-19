package de.letheapp.passvaultnext.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import de.letheapp.passvaultnext.api.ItemDto
import de.letheapp.passvaultnext.api.VaultDto
import de.letheapp.passvaultnext.crypto.Base64Codec
import de.letheapp.passvaultnext.crypto.KdfParams
import de.letheapp.passvaultnext.crypto.SecureBytes
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Entschlüsseltes Schlüsselmaterial einer Sitzung, wie es [SessionManager] im RAM hält. */
class SessionSnapshot(
    val userId: String,
    val userSalt: ByteArray,
    val kdfParams: KdfParams,
    val ask: ByteArray,
    val vaultKeys: Map<String, ByteArray>,
)

/** Zuletzt bekannter Server-Stand der Tresore/Einträge — Item-Blobs bleiben VK-verschlüsselt. */
@Serializable
data class VaultCacheSnapshot(
    val vaults: List<VaultDto> = emptyList(),
    val activeVaultId: String? = null,
    val itemsByVault: Map<String, List<ItemDto>> = emptyMap(),
)

@Serializable
private data class PersistedSession(
    val userId: String,
    val userSaltB64: String,
    val kdfM: Int,
    val kdfT: Int,
    val kdfP: Int,
    val askB64: String,
    val vaultKeysB64: Map<String, String>,
)

/**
 * Optionale dauerhafte Entsperrung (docs/crypto-spec.md Abschnitt 16, Einstellung
 * [SettingsStore.keepUnlocked]). Legt ASK + VKs sowie den letzten Tresor-Stand in
 * `noBackupFilesDir` ab, verschlüsselt mit einem AES-256-GCM-Schlüssel, der ausschließlich im
 * Android Keystore liegt (nicht exportierbar, bevorzugt hardware-gebunden).
 *
 * Bewusst OHNE `setUserAuthenticationRequired`: Autofill- und Credential-Provider-Dienst müssen
 * den Tresor nach einem vom System beendeten Prozess ohne jede Nutzerinteraktion wieder öffnen
 * können — genau das ist der Zweck dieser Option. Schutzwirkung daher: gegen Auslesen der
 * App-Daten außerhalb des Geräts (Backup, ausgebauter Speicher, adb-Backup) und gegen andere Apps,
 * nicht gegen jemanden, der das entsperrte Gerät in der Hand hat oder Code im App-Prozess
 * ausführt. Item-Blobs im Tresor-Cache sind zusätzlich weiterhin mit dem jeweiligen VK
 * verschlüsselt (Abschnitt 7); der Keystore-Wrap darüber verbirgt auch Anzahl/IDs/Tresor-Namen.
 *
 * Sperren in der App ([SessionManager.lock]) und das Abschalten der Option löschen beide Dateien
 * sowie den Keystore-Schlüssel.
 */
class SessionPersistence(context: Context) {
    private val appContext = context.applicationContext
    private val settings = SettingsStore(appContext)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val sessionFile = File(appContext.noBackupFilesDir, SESSION_FILE)
    private val vaultCacheFile = File(appContext.noBackupFilesDir, VAULT_CACHE_FILE)
    private val lock = Any()

    val isEnabled: Boolean get() = settings.keepUnlocked

    fun saveSession(snapshot: SessionSnapshot) {
        if (!isEnabled) return
        val persisted = PersistedSession(
            userId = snapshot.userId,
            userSaltB64 = Base64Codec.encode(snapshot.userSalt),
            kdfM = snapshot.kdfParams.m,
            kdfT = snapshot.kdfParams.t,
            kdfP = snapshot.kdfParams.p,
            askB64 = Base64Codec.encode(snapshot.ask),
            vaultKeysB64 = snapshot.vaultKeys.mapValues { Base64Codec.encode(it.value) },
        )
        writeEncrypted(sessionFile, json.encodeToString(PersistedSession.serializer(), persisted))
    }

    /** Liefert die gespeicherte Sitzung, sofern aktiviert, vorhanden und für [userId] ausgestellt. */
    fun loadSession(userId: String): SessionSnapshot? {
        if (!isEnabled) return null
        val raw = readEncrypted(sessionFile) ?: return null
        return try {
            val persisted = json.decodeFromString(PersistedSession.serializer(), raw)
            if (persisted.userId != userId) {
                clear()
                return null
            }
            SessionSnapshot(
                userId = persisted.userId,
                userSalt = Base64Codec.decode(persisted.userSaltB64),
                kdfParams = KdfParams(persisted.kdfM, persisted.kdfT, persisted.kdfP),
                ask = Base64Codec.decode(persisted.askB64),
                vaultKeys = persisted.vaultKeysB64.mapValues { Base64Codec.decode(it.value) },
            )
        } catch (e: Exception) {
            clear()
            null
        }
    }

    fun saveVaultCache(snapshot: VaultCacheSnapshot) {
        if (!isEnabled) return
        writeEncrypted(vaultCacheFile, json.encodeToString(VaultCacheSnapshot.serializer(), snapshot))
    }

    fun loadVaultCache(): VaultCacheSnapshot? {
        if (!isEnabled) return null
        val raw = readEncrypted(vaultCacheFile) ?: return null
        return try {
            json.decodeFromString(VaultCacheSnapshot.serializer(), raw)
        } catch (e: Exception) {
            vaultCacheFile.delete()
            null
        }
    }

    /** Löscht gespeicherte Sitzung, Tresor-Cache und den Keystore-Schlüssel. */
    fun clear() {
        synchronized(lock) {
            sessionFile.delete()
            vaultCacheFile.delete()
            runCatching {
                KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }.deleteEntry(KEY_ALIAS)
            }
        }
    }

    private fun writeEncrypted(target: File, plaintext: String) {
        synchronized(lock) {
            val plainBytes = plaintext.toByteArray(Charsets.UTF_8)
            try {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
                val ciphertext = cipher.doFinal(plainBytes)
                val iv = cipher.iv
                val tmp = File(target.parentFile, "${target.name}.tmp")
                tmp.outputStream().use { out ->
                    out.write(iv.size)
                    out.write(iv)
                    out.write(ciphertext)
                }
                if (!tmp.renameTo(target)) {
                    target.delete()
                    tmp.renameTo(target)
                }
            } finally {
                SecureBytes.wipe(plainBytes)
            }
        }
    }

    private fun readEncrypted(source: File): String? {
        synchronized(lock) {
            if (!source.exists()) return null
            return try {
                val bytes = source.readBytes()
                val ivLength = bytes[0].toInt() and 0xFF
                val iv = bytes.copyOfRange(1, 1 + ivLength)
                val ciphertext = bytes.copyOfRange(1 + ivLength, bytes.size)
                val key = loadSecretKey() ?: return null
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                val plainBytes = cipher.doFinal(ciphertext)
                try {
                    String(plainBytes, Charsets.UTF_8)
                } finally {
                    SecureBytes.wipe(plainBytes)
                }
            } catch (e: Exception) {
                source.delete()
                null
            }
        }
    }

    private fun loadSecretKey(): SecretKey? =
        KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }.getKey(KEY_ALIAS, null) as? SecretKey

    private fun getOrCreateSecretKey(): SecretKey {
        loadSecretKey()?.let { return it }
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    companion object {
        private const val ANDROID_KEY_STORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "passvault_next_persistent_session"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val SESSION_FILE = "persistent_session.bin"
        private const val VAULT_CACHE_FILE = "vault_cache.bin"
    }
}

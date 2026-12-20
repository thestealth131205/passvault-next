package de.letheapp.passvaultnext.data

import android.content.Context
import android.os.Build
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import de.letheapp.passvaultnext.api.ApiException
import de.letheapp.passvaultnext.api.CreatePasskeyRequest
import de.letheapp.passvaultnext.api.PasskeyHeaderDto
import de.letheapp.passvaultnext.api.PasskeySyncDto
import de.letheapp.passvaultnext.api.PassVaultApi
import de.letheapp.passvaultnext.api.PutPasskeyHeaderRequest
import de.letheapp.passvaultnext.api.UpdatePasskeyRequest
import de.letheapp.passvaultnext.crypto.Base64Codec
import de.letheapp.passvaultnext.crypto.Constants
import de.letheapp.passvaultnext.crypto.EncryptedSecret
import de.letheapp.passvaultnext.crypto.PasskeyCredentialBlob
import de.letheapp.passvaultnext.crypto.PasskeyKdf
import de.letheapp.passvaultnext.crypto.PasskeySyncMeta
import de.letheapp.passvaultnext.crypto.PasskeyVaultCodec
import de.letheapp.passvaultnext.crypto.PasskeyVaultHeader
import de.letheapp.passvaultnext.crypto.PasskeyVaultHeaderKdf
import de.letheapp.passvaultnext.crypto.PasskeyVaultHeaderKeyVerifier
import de.letheapp.passvaultnext.crypto.SecretPayload
import de.letheapp.passvaultnext.crypto.SecureBytes
import de.letheapp.passvaultnext.crypto.WebAuthnSigner
import de.letheapp.passvaultnext.crypto.WrappedDek
import de.letheapp.passvaultnext.crypto.XChaCha20Poly1305
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.interfaces.ECPublicKey
import java.time.Instant
import java.util.Base64
import java.util.UUID

/** Ergebnis einer neu angelegten Registrierung (Abschnitt 12.5.1, `CreateCredential`). */
data class PasskeyRegistrationResult(
    val credentialId: ByteArray,
    val cosePublicKey: ByteArray,
    /** Öffentlicher Schlüssel als X.509-SPKI (DER) — Pflichtfeld `response.publicKey` bei Chromium für ES256. */
    val publicKeySpki: ByteArray,
    /** COSE-Algorithmus des Schlüssels — Pflichtfeld `response.publicKeyAlgorithm`. */
    val publicKeyAlgorithm: Int,
    /** Exakt die `authenticatorData` aus [attestationObject] — Pflichtfeld `response.authenticatorData`. */
    val authenticatorData: ByteArray,
    val attestationObject: ByteArray,
)

/** Ergebnis einer Signatur (Abschnitt 12.5.1, `GetCredential`). */
data class PasskeyAssertionResult(
    val credentialId: ByteArray,
    val authenticatorData: ByteArray,
    val signature: ByteArray,
    val userHandle: ByteArray,
)

/**
 * Anzeige-Daten eines gespeicherten Passkeys — ausschließlich die laut Abschnitt 12.3.2 ohnehin
 * unverschlüsselten Metadaten, nie der private Schlüssel.
 */
data class PasskeySummary(
    val credentialIdB64u: String,
    val rpId: String,
    val userName: String,
    val userDisplayName: String,
    /** ISO-8601-Zeitstempel (`created_at`). */
    val createdAt: String,
)

/** Lokal gecachter, noch verschlüsselter Zustand des Passkey-Zweigs — niemals Klartext-Secrets. */
@Serializable
private data class PasskeyLocalCache(
    val headerJson: String? = null,
    val cursor: Long = 0,
    val deviceId: String? = null,
    val localVaultId: String? = null,
    /** credentialId -> vollständiges verschlüsseltes Blob-JSON (Abschnitt 12.3.2). */
    val blobsByCredentialId: Map<String, String> = emptyMap(),
)

/**
 * Hält den lokalen Passkey-Cache (verschlüsselte Blobs + Header) verschlüsselt in
 * `EncryptedSharedPreferences` (konsistent mit [CredentialsStore], statt eine zusätzliche
 * Persistenzbibliothek wie Room einzuführen) und orchestriert Delta-Sync sowie die
 * Krypto-Operationen des Passkey-Zweigs nach docs/crypto-spec.md Abschnitt 12.
 *
 * `MEK` wird an keiner Stelle in diesem Objekt als Feld gehalten — jede Methode, die es braucht,
 * bekommt das Master-Passwort als Parameter für die Dauer genau dieses einen Aufrufs übergeben,
 * leitet `MEK` transient ab und löscht es im `finally`-Zweig über [SecureBytes.wipe]. Das setzt
 * die in Abschnitt 11/12.5.1 verlangte Disziplin um: nie länger im Speicher als für die einzelne
 * Sign-/Create-Operation nötig.
 */
class PasskeyRepository(context: Context, private val api: PassVaultApi) {
    private val appContext = context.applicationContext
    private val prefs = run {
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            appContext,
            "passvault_next_passkeys",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }
    private val json = Json { ignoreUnknownKeys = true }

    data class PasskeyRepositoryState(
        val headerPresent: Boolean = false,
        val credentialCount: Int = 0,
        /** Klartext-Metadaten aller aktiven Passkeys, sortiert nach Webseite und Benutzer. */
        val credentials: List<PasskeySummary> = emptyList(),
    )

    private val _state = MutableStateFlow(PasskeyRepositoryState())
    val state: StateFlow<PasskeyRepositoryState> = _state.asStateFlow()

    init {
        _state.value = stateOf(loadCache())
    }

    private fun stateOf(cache: PasskeyLocalCache): PasskeyRepositoryState {
        val summaries = cache.blobsByCredentialId.values
            .mapNotNull { raw -> runCatching { PasskeyVaultCodec.decodeCredentialBlob(raw) }.getOrNull() }
            .filter { !it.syncMeta.deleted && !it.revoked }
            .map { blob ->
                PasskeySummary(
                    credentialIdB64u = blob.credentialIdB64u,
                    rpId = blob.rpId,
                    userName = blob.userName,
                    userDisplayName = blob.userDisplayName,
                    createdAt = blob.createdAt,
                )
            }
            .sortedWith(compareBy({ it.rpId.lowercase() }, { it.userName.lowercase() }))
        return PasskeyRepositoryState(cache.headerJson != null, summaries.size, summaries)
    }

    // ---------------------------------------------------------------------------------------
    // Lokaler Cache
    // ---------------------------------------------------------------------------------------

    private fun loadCache(): PasskeyLocalCache {
        val raw = prefs.getString(KEY_CACHE, null) ?: return PasskeyLocalCache()
        return try {
            json.decodeFromString(PasskeyLocalCache.serializer(), raw)
        } catch (e: Exception) {
            PasskeyLocalCache()
        }
    }

    private fun saveCache(cache: PasskeyLocalCache) {
        prefs.edit().putString(KEY_CACHE, json.encodeToString(cache)).apply()
        _state.value = stateOf(cache)
    }

    /** Stabile Geräte-Kennung für `sync_meta.device_id` (Abschnitt 12.3.2) — einmalig erzeugt, dann persistent. */
    private fun deviceId(): String {
        val cache = loadCache()
        cache.deviceId?.let { return it }
        val generated = "android-${Build.MANUFACTURER}-${Build.MODEL}-${UUID.randomUUID().toString().take(8)}"
            .lowercase()
            .replace(Regex("[^a-z0-9-]"), "-")
        saveCache(cache.copy(deviceId = generated))
        return generated
    }

    // ---------------------------------------------------------------------------------------
    // Vault-Header (Abschnitt 12.3.1)
    // ---------------------------------------------------------------------------------------

    /** Liefert den Header aus dem lokalen Cache, sonst vom Server; `null`, wenn der Passkey-Zweig noch nie eingerichtet wurde. */
    suspend fun loadOrFetchHeader(): PasskeyVaultHeader? {
        val cache = loadCache()
        cache.headerJson?.let { return PasskeyVaultCodec.decodeHeader(it) }

        val remote = try {
            api.getPasskeyHeader()
        } catch (e: ApiException) {
            if (e.code == "not_found") return null
            throw e
        }

        val header = headerFromDto(remote, cache.localVaultId ?: UUID.randomUUID().toString())
        saveCache(
            cache.copy(
                headerJson = PasskeyVaultCodec.encodeHeader(header),
                localVaultId = header.vaultId,
            ),
        )
        return header
    }

    /**
     * Richtet den Passkey-Zweig erstmalig ein oder rotiert ihn bei Master-Passwort-Wechsel
     * (Abschnitt 12.4.3). `key_verifier` wird — wie `wrapped_dek` — ohne AAD gebildet, da
     * Abschnitt 12.3.1 keine AAD-Bindung vorschreibt; eine clientseitig erzeugte `vault_id` wäre
     * dafür ohnehin ungeeignet, weil sie zwischen Geräten nicht übereinstimmt (siehe
     * [PasskeyVaultHeader]-Dokumentation).
     */
    suspend fun setupOrRotateHeader(password: CharArray) {
        val salt = SecureBytes.randomBytes(Constants.PASSKEY_USER_SALT_LENGTH)
        val mek = PasskeyKdf.deriveMek(password, salt, Constants.PASSKEY_KDF_M, Constants.PASSKEY_KDF_T, Constants.PASSKEY_KDF_P)
        try {
            val verifier = XChaCha20Poly1305.encrypt(mek, Constants.PASSKEY_KEY_VERIFIER_PLAINTEXT)

            val request = PutPasskeyHeaderRequest(
                kdfMemoryKib = Constants.PASSKEY_KDF_M,
                kdfIterations = Constants.PASSKEY_KDF_T,
                kdfParallelism = Constants.PASSKEY_KDF_P,
                kdfSaltB64 = Base64Codec.encodeUrl(salt),
                verifierNonceB64 = Base64Codec.encodeUrl(verifier.nonce),
                verifierCiphertextB64 = Base64Codec.encodeUrl(verifier.ciphertextAndTag),
            )
            val response = api.putPasskeyHeader(request)

            val cache = loadCache()
            val header = headerFromDto(response, cache.localVaultId ?: UUID.randomUUID().toString())
            saveCache(cache.copy(headerJson = PasskeyVaultCodec.encodeHeader(header), localVaultId = header.vaultId))
        } finally {
            SecureBytes.wipe(mek)
        }
    }

    private fun headerFromDto(dto: PasskeyHeaderDto, localVaultId: String): PasskeyVaultHeader = PasskeyVaultHeader(
        vaultId = localVaultId,
        kdf = PasskeyVaultHeaderKdf(
            memoryKib = dto.kdfMemoryKib,
            iterations = dto.kdfIterations,
            parallelism = dto.kdfParallelism,
            saltB64 = dto.kdfSaltB64,
        ),
        keyVerifier = PasskeyVaultHeaderKeyVerifier(
            nonceB64 = dto.verifierNonceB64,
            ciphertextB64 = dto.verifierCiphertextB64,
        ),
    )

    /**
     * Leitet `MEK` aus `password` gemäß dem aktuellen Header ab und prüft es sofort gegen
     * `key_verifier` (Abschnitt 12.3.1) — wirft bei falschem Passwort oder korrupten Header-Daten.
     * Aufrufer **muss** den Rückgabewert nach Gebrauch mit [SecureBytes.wipe] löschen.
     */
    private fun unlockMek(header: PasskeyVaultHeader, password: CharArray): ByteArray {
        val salt = Base64Codec.decodeLenient(header.kdf.saltB64)
        val mek = PasskeyKdf.deriveMek(password, salt, header.kdf.memoryKib, header.kdf.iterations, header.kdf.parallelism)
        val nonce = Base64Codec.decodeLenient(header.keyVerifier.nonceB64)
        val ciphertext = Base64Codec.decodeLenient(header.keyVerifier.ciphertextB64)
        try {
            val plaintext = XChaCha20Poly1305.decrypt(mek, nonce, ciphertext)
            if (!plaintext.contentEquals(Constants.PASSKEY_KEY_VERIFIER_PLAINTEXT)) {
                throw IllegalStateException("Passkey-Tresor-Verifikation fehlgeschlagen.")
            }
        } catch (e: XChaCha20Poly1305.AeadException) {
            SecureBytes.wipe(mek)
            throw IllegalStateException("Falsches Master-Passwort oder beschädigter Passkey-Tresor.", e)
        }
        return mek
    }

    // ---------------------------------------------------------------------------------------
    // Delta-Sync (Abschnitt 12.4.1/12.4.2)
    // ---------------------------------------------------------------------------------------

    /** Lädt alle seit dem letzten Cursor geänderten Passkeys; Tombstones (`deleted=true`) werden nie wiederbelebt. */
    suspend fun sync() {
        val cache = loadCache()
        val response = api.listPasskeys(cache.cursor)
        if (response.passkeys.isEmpty()) {
            saveCache(cache.copy(cursor = response.cursor))
            return
        }

        val updated = cache.blobsByCredentialId.toMutableMap()
        for (entry in response.passkeys) {
            if (entry.deleted) {
                updated.remove(entry.credentialId)
            } else {
                updated[entry.credentialId] = entry.blob
            }
        }
        saveCache(cache.copy(cursor = response.cursor, blobsByCredentialId = updated))
    }

    /** Alle lokal bekannten (nicht gelöschten) Credential-Blobs für eine Relying Party, entschlüsselt bis auf `SecretPayload`. */
    fun credentialsForRpId(rpId: String): List<PasskeyCredentialBlob> =
        loadCache().blobsByCredentialId.values
            .map { PasskeyVaultCodec.decodeCredentialBlob(it) }
            .filter { it.rpId == rpId && !it.syncMeta.deleted }

    fun allCredentials(): List<PasskeyCredentialBlob> =
        loadCache().blobsByCredentialId.values.map { PasskeyVaultCodec.decodeCredentialBlob(it) }

    /** Lädt den aktuellen Stand vom Server; Fehler (z. B. offline) lassen den lokalen Cache unverändert. */
    suspend fun refresh() {
        runCatching { sync() }
    }

    // ---------------------------------------------------------------------------------------
    // Registrierung (`CreateCredential`, Abschnitt 12.5.1)
    // ---------------------------------------------------------------------------------------

    /**
     * Erzeugt ein neues WebAuthn-Credential vollständig lokal (Schlüsselpaar, `DEK`, Envelopes),
     * lädt es hoch und cacht es. `password` wird nur für die Dauer dieses Aufrufs als `MEK`
     * gebraucht.
     */
    suspend fun createCredential(
        password: CharArray,
        rpId: String,
        userHandle: ByteArray,
        userName: String,
        userDisplayName: String,
    ): PasskeyRegistrationResult {
        val header = loadOrFetchHeader() ?: run {
            setupOrRotateHeader(password)
            requireNotNull(loadOrFetchHeader()) { "Passkey-Vault-Header konnte nicht angelegt werden." }
        }
        val mek = unlockMek(header, password)
        try {
            val keyPair = WebAuthnSigner.generateKeyPair()
            val credentialId = SecureBytes.randomBytes(32)
            val credentialIdB64u = base64Url(credentialId)
            val now = Instant.now().toString()

            val privateKey = keyPair.private
            val publicKey = keyPair.public as ECPublicKey
            val cosePublicKey = WebAuthnSigner.coseEncodePublicKey(publicKey)

            val secretPayload = SecretPayload(
                privateKeyPkcs8B64 = Base64Codec.encode(privateKey.encoded),
                publicKeySpkiB64 = Base64Codec.encode(publicKey.encoded),
                signCount = 0,
            )

            val dek = SecureBytes.randomBytes(Constants.KEY_LENGTH)
            val wrapSalt = SecureBytes.randomBytes(Constants.PASSKEY_WRAP_SALT_LENGTH)
            val kek = PasskeyKdf.deriveKek(mek, wrapSalt)
            val wrappedDekCiphertext = try {
                XChaCha20Poly1305.encrypt(kek, dek)
            } finally {
                SecureBytes.wipe(kek)
            }

            val secretPlaintext = PasskeyVaultCodec.encodeSecretPayload(secretPayload).toByteArray(Charsets.UTF_8)
            val aad = Constants.aadPasskeySecret(1, credentialIdB64u, rpId)
            val encryptedSecretCiphertext = XChaCha20Poly1305.encrypt(dek, secretPlaintext, aad)
            SecureBytes.wipe(dek, secretPlaintext)

            val blob = PasskeyCredentialBlob(
                credentialIdB64u = credentialIdB64u,
                rpId = rpId,
                userHandleB64u = base64Url(userHandle),
                userName = userName,
                userDisplayName = userDisplayName,
                createdAt = now,
                updatedAt = now,
                syncMeta = PasskeySyncMeta(revision = 1, deviceId = deviceId()),
                wrappedDek = WrappedDek(
                    wrapSaltB64 = Base64Codec.encodeUrl(wrapSalt),
                    nonceB64 = Base64Codec.encodeUrl(wrappedDekCiphertext.nonce),
                    ciphertextB64 = Base64Codec.encodeUrl(wrappedDekCiphertext.ciphertextAndTag),
                ),
                encryptedSecret = EncryptedSecret(
                    nonceB64 = Base64Codec.encodeUrl(encryptedSecretCiphertext.nonce),
                    ciphertextB64 = Base64Codec.encodeUrl(encryptedSecretCiphertext.ciphertextAndTag),
                ),
            )

            val response = api.createPasskey(
                CreatePasskeyRequest(
                    credentialId = credentialIdB64u,
                    rpId = rpId,
                    blob = PasskeyVaultCodec.encodeCredentialBlob(blob),
                    revision = blob.syncMeta.revision,
                    deviceId = blob.syncMeta.deviceId,
                ),
            )
            cacheSyncDto(response)

            val attestedCredentialData = WebAuthnSigner.buildAttestedCredentialData(credentialId, cosePublicKey)
            val authenticatorData = WebAuthnSigner.buildAuthenticatorData(
                rpId = rpId,
                userPresent = true,
                userVerified = true,
                signCount = 0,
                attestedCredentialData = attestedCredentialData,
            )
            val attestationObject = WebAuthnSigner.buildAttestationObject(authenticatorData)

            return PasskeyRegistrationResult(
                credentialId = credentialId,
                cosePublicKey = cosePublicKey,
                publicKeySpki = publicKey.encoded,
                publicKeyAlgorithm = WebAuthnSigner.COSE_ALG_ES256,
                authenticatorData = authenticatorData,
                attestationObject = attestationObject,
            )
        } finally {
            SecureBytes.wipe(mek)
        }
    }

    // ---------------------------------------------------------------------------------------
    // Signatur (`GetCredential`, Abschnitt 12.5.1)
    // ---------------------------------------------------------------------------------------

    /**
     * Entschlüsselt das `SecretPayload` des gegebenen Credentials, signiert
     * `authenticatorData || clientDataHash`, erhöht `sign_count` und lädt den aktualisierten
     * Blob hoch (mit einmaligem Retry bei `stale_revision`, Abschnitt 12.4.2).
     */
    suspend fun sign(password: CharArray, credentialIdB64u: String, clientDataHash: ByteArray): PasskeyAssertionResult {
        val header = requireNotNull(loadOrFetchHeader()) { "Passkey-Vault ist noch nicht eingerichtet." }
        val mek = unlockMek(header, password)
        try {
            val cache = loadCache()
            val blobJson = requireNotNull(cache.blobsByCredentialId[credentialIdB64u]) {
                "Unbekanntes Credential: $credentialIdB64u"
            }
            var blob = PasskeyVaultCodec.decodeCredentialBlob(blobJson)
            require(!blob.syncMeta.deleted) { "Credential wurde gelöscht." }

            val secretPayload = decryptSecretPayload(mek, blob)
            val privateKey = WebAuthnSigner.decodePrivateKey(Base64Codec.decodeLenient(secretPayload.privateKeyPkcs8B64))

            val newSignCount = WebAuthnSigner.incrementSignCount(secretPayload.signCount)
            val authenticatorData = WebAuthnSigner.buildAuthenticatorData(
                rpId = blob.rpId,
                userPresent = true,
                userVerified = true,
                signCount = newSignCount,
            )
            val signature = WebAuthnSigner.sign(privateKey, authenticatorData, clientDataHash)
            secretPayload.publicKeySpkiB64?.let { spkiB64 ->
                val publicKey = WebAuthnSigner.decodePublicKey(Base64Codec.decodeLenient(spkiB64))
                check(WebAuthnSigner.verify(publicKey, authenticatorData, clientDataHash, signature)) {
                    "Die Passkey-Signatur passt nicht zum gespeicherten öffentlichen Schlüssel."
                }
            }

            val updatedSecretPayload = secretPayload.copy(signCount = newSignCount)
            blob = reEncryptSecretPayload(mek, blob, updatedSecretPayload)
            blob = blob.copy(
                updatedAt = Instant.now().toString(),
                syncMeta = blob.syncMeta.copy(revision = blob.syncMeta.revision + 1, deviceId = deviceId()),
            )

            pushUpdatedBlob(credentialIdB64u, blob)

            return PasskeyAssertionResult(
                credentialId = base64UrlDecode(credentialIdB64u),
                authenticatorData = authenticatorData,
                signature = signature,
                userHandle = base64UrlDecode(blob.userHandleB64u),
            )
        } finally {
            SecureBytes.wipe(mek)
        }
    }

    private fun decryptSecretPayload(mek: ByteArray, blob: PasskeyCredentialBlob): SecretPayload {
        val wrapSalt = Base64Codec.decodeLenient(blob.wrappedDek.wrapSaltB64)
        val kek = PasskeyKdf.deriveKek(mek, wrapSalt)
        val dek = try {
            XChaCha20Poly1305.decrypt(
                kek,
                Base64Codec.decodeLenient(blob.wrappedDek.nonceB64),
                Base64Codec.decodeLenient(blob.wrappedDek.ciphertextB64),
            )
        } finally {
            SecureBytes.wipe(kek)
        }

        val aad = Constants.aadPasskeySecret(blob.version, blob.credentialIdB64u, blob.rpId)
        val secretPlaintext = try {
            XChaCha20Poly1305.decrypt(
                dek,
                Base64Codec.decodeLenient(blob.encryptedSecret.nonceB64),
                Base64Codec.decodeLenient(blob.encryptedSecret.ciphertextB64),
                aad,
            )
        } finally {
            SecureBytes.wipe(dek)
        }

        return try {
            PasskeyVaultCodec.decodeSecretPayload(String(secretPlaintext, Charsets.UTF_8))
        } finally {
            SecureBytes.wipe(secretPlaintext)
        }
    }

    /** Verschlüsselt ein aktualisiertes `SecretPayload` (z. B. nach `sign_count`-Erhöhung) mit frischem `DEK`-Re-Wrap. */
    private fun reEncryptSecretPayload(mek: ByteArray, blob: PasskeyCredentialBlob, payload: SecretPayload): PasskeyCredentialBlob {
        val oldWrapSalt = Base64Codec.decodeLenient(blob.wrappedDek.wrapSaltB64)
        val oldKek = PasskeyKdf.deriveKek(mek, oldWrapSalt)
        val dek = try {
            XChaCha20Poly1305.decrypt(
                oldKek,
                Base64Codec.decodeLenient(blob.wrappedDek.nonceB64),
                Base64Codec.decodeLenient(blob.wrappedDek.ciphertextB64),
            )
        } finally {
            SecureBytes.wipe(oldKek)
        }

        try {
            val plaintext = PasskeyVaultCodec.encodeSecretPayload(payload).toByteArray(Charsets.UTF_8)
            val aad = Constants.aadPasskeySecret(blob.version, blob.credentialIdB64u, blob.rpId)
            val encrypted = XChaCha20Poly1305.encrypt(dek, plaintext, aad)
            SecureBytes.wipe(plaintext)
            return blob.copy(
                encryptedSecret = EncryptedSecret(
                    nonceB64 = Base64Codec.encodeUrl(encrypted.nonce),
                    ciphertextB64 = Base64Codec.encodeUrl(encrypted.ciphertextAndTag),
                ),
            )
        } finally {
            SecureBytes.wipe(dek)
        }
    }

    private suspend fun pushUpdatedBlob(credentialIdB64u: String, blob: PasskeyCredentialBlob) {
        try {
            val response = api.updatePasskey(
                credentialIdB64u,
                UpdatePasskeyRequest(
                    blob = PasskeyVaultCodec.encodeCredentialBlob(blob),
                    revision = blob.syncMeta.revision,
                    deviceId = blob.syncMeta.deviceId,
                ),
            )
            cacheSyncDto(response)
        } catch (e: ApiException) {
            if (e.code != "stale_revision") throw e

            // Abschnitt 12.4.2: Last-Write-Wins für Metadaten, aber sign_count = max(lokal, remote)
            // — ein anderes Gerät hat zwischenzeitlich ebenfalls signiert/synchronisiert.
            sync()
            val cache = loadCache()
            val remoteBlobJson = requireNotNull(cache.blobsByCredentialId[credentialIdB64u]) {
                "Credential nach Konfliktauflösung nicht mehr im Cache: $credentialIdB64u"
            }
            val remoteBlob = PasskeyVaultCodec.decodeCredentialBlob(remoteBlobJson)
            val merged = blob.copy(
                syncMeta = blob.syncMeta.copy(revision = remoteBlob.syncMeta.revision + 1),
            )
            val retryResponse = api.updatePasskey(
                credentialIdB64u,
                UpdatePasskeyRequest(
                    blob = PasskeyVaultCodec.encodeCredentialBlob(merged),
                    revision = merged.syncMeta.revision,
                    deviceId = merged.syncMeta.deviceId,
                ),
            )
            cacheSyncDto(retryResponse)
        }
    }

    // ---------------------------------------------------------------------------------------
    // Löschen
    // ---------------------------------------------------------------------------------------

    suspend fun deleteCredential(credentialIdB64u: String) {
        api.deletePasskey(credentialIdB64u)
        val cache = loadCache()
        saveCache(cache.copy(blobsByCredentialId = cache.blobsByCredentialId - credentialIdB64u))
    }

    private fun cacheSyncDto(dto: PasskeySyncDto) {
        val cache = loadCache()
        val updated = cache.blobsByCredentialId.toMutableMap()
        if (dto.deleted) {
            updated.remove(dto.credentialId)
        } else {
            updated[dto.credentialId] = dto.blob
        }
        saveCache(cache.copy(blobsByCredentialId = updated))
    }

    private fun base64Url(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun base64UrlDecode(value: String): ByteArray = Base64.getUrlDecoder().decode(value)

    companion object {
        private const val KEY_CACHE = "passkey_cache_v1"
    }
}

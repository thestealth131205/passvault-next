package de.letheapp.passvaultnext.crypto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Wire-Formate des Passkey-Zweigs nach docs/crypto-spec.md Abschnitt 12.3 — Feldnamen sind
 * bewusst `snake_case`, exakt wie in der Spezifikation vorgegeben (das JSON landet 1:1 so im
 * `blob`-Feld der Sync-API bzw. im `key_verifier`-Teil des Vault-Headers; jede Abweichung würde
 * die Kompatibilität mit der Browser-Extension brechen, sobald diese denselben Formatvertrag
 * implementiert).
 */
@Serializable
data class PasskeyVaultHeaderKdf(
    val alg: String = "argon2id",
    @SerialName("memory_kib") val memoryKib: Int,
    val iterations: Int,
    val parallelism: Int,
    @SerialName("salt_b64") val saltB64: String,
)

@Serializable
data class PasskeyVaultHeaderKeyVerifier(
    val alg: String = "xchacha20-poly1305",
    @SerialName("nonce_b64") val nonceB64: String,
    @SerialName("ciphertext_b64") val ciphertextB64: String,
)

/**
 * Abschnitt 12.3.1. `vault_id` ist hier bewusst ein rein lokales, nicht synchronisiertes Feld:
 * Die bereits gebaute Server-API (`PasskeyController`) transportiert nur die flachen
 * KDF-/Verifier-Spalten, keine eigene `vault_id` — sie würde daher auf jedem Gerät unterschiedlich
 * neu erzeugt. Da `vault_id` an keiner Stelle in die AAD-Bildung einfließt (siehe
 * [Constants.aadPasskeySecret], das ausschließlich an `credential_id`/`rp_id` bindet), bleibt
 * dieser Unterschied zwischen Geräten folgenlos — er ist reine Metadaten-Deko für künftige
 * Diagnose-/Export-Zwecke.
 */
@Serializable
data class PasskeyVaultHeader(
    @SerialName("spec_version") val specVersion: Int = 1,
    @SerialName("vault_id") val vaultId: String,
    val kdf: PasskeyVaultHeaderKdf,
    @SerialName("key_verifier") val keyVerifier: PasskeyVaultHeaderKeyVerifier,
)

@Serializable
data class WrappedDek(
    val alg: String = "xchacha20-poly1305",
    @SerialName("wrap_salt_b64") val wrapSaltB64: String,
    @SerialName("nonce_b64") val nonceB64: String,
    @SerialName("ciphertext_b64") val ciphertextB64: String,
)

@Serializable
data class EncryptedSecret(
    val alg: String = "xchacha20-poly1305",
    @SerialName("nonce_b64") val nonceB64: String,
    @SerialName("ciphertext_b64") val ciphertextB64: String,
)

@Serializable
data class PasskeySyncMeta(
    val revision: Long,
    @SerialName("device_id") val deviceId: String,
    val deleted: Boolean = false,
)

/** Abschnitt 12.3.2 — das vollständige, verschlüsselte Sync-Objekt pro Credential. */
@Serializable
data class PasskeyCredentialBlob(
    val version: Int = 1,
    @SerialName("credential_id_b64u") val credentialIdB64u: String,
    @SerialName("rp_id") val rpId: String,
    @SerialName("user_handle_b64u") val userHandleB64u: String,
    @SerialName("user_name") val userName: String,
    @SerialName("user_display_name") val userDisplayName: String,
    val alg: Int = WebAuthnSigner.COSE_ALG_ES256,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
    val revoked: Boolean = false,
    @SerialName("sync_meta") val syncMeta: PasskeySyncMeta,
    @SerialName("wrapped_dek") val wrappedDek: WrappedDek,
    @SerialName("encrypted_secret") val encryptedSecret: EncryptedSecret,
)

/** Abschnitt 12.3.3 — ausschließlich im RAM während einer Sign-/Create-Operation, nie persistiert. */
@Serializable
data class SecretPayload(
    @SerialName("private_key_pkcs8_b64") val privateKeyPkcs8B64: String,
    @SerialName("public_key_spki_b64") val publicKeySpkiB64: String? = null,
    @SerialName("sign_count") val signCount: Long,
    @SerialName("backup_eligible") val backupEligible: Boolean = true,
    @SerialName("backup_state") val backupState: Boolean = true,
)

/** Serialisierung/Deserialisierung der obigen Strukturen (Abschnitt 12.6: `crypto/vault_codec.kt`). */
object PasskeyVaultCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encodeHeader(header: PasskeyVaultHeader): String = json.encodeToString(header)
    fun decodeHeader(raw: String): PasskeyVaultHeader = json.decodeFromString(PasskeyVaultHeader.serializer(), raw)

    fun encodeCredentialBlob(blob: PasskeyCredentialBlob): String = json.encodeToString(blob)
    fun decodeCredentialBlob(raw: String): PasskeyCredentialBlob =
        json.decodeFromString(PasskeyCredentialBlob.serializer(), raw)

    fun encodeSecretPayload(payload: SecretPayload): String = json.encodeToString(payload)
    fun decodeSecretPayload(raw: String): SecretPayload =
        json.decodeFromString(SecretPayload.serializer(), raw)
}

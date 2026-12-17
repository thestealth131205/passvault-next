package de.letheapp.passvaultnext.crypto

/**
 * Zentrale Konstanten aus docs/crypto-spec.md (v1, kdfVersion = 1).
 *
 * Jeder Wert hier referenziert den Abschnitt der Spezifikation, aus dem er stammt — Abweichungen
 * zwischen Nextcloud-Frontend, Android und Browser-Erweiterung sind laut Spezifikation ein Bug,
 * daher keine lokalen Default-Überschreibungen außerhalb dieser Datei. Siehe
 * nextcloud-passvault-next/src/crypto/constants.ts für das TypeScript-Äquivalent.
 */
object Constants {
    /** Abschnitt 2: Argon2id-Parameter für kdfVersion = 1. */
    const val KDF_VERSION_1 = 1
    const val KDF_M = 65536
    const val KDF_T = 3
    const val KDF_P = 4

    /** Abschnitt 2: feste Byte-Längen. */
    const val USER_SALT_LENGTH = 16
    const val SERVER_SALT_LENGTH = 16
    const val KEY_LENGTH = 32 // AK, AWK, MK, ASK, VK
    const val NONCE_LENGTH = 12
    const val TAG_LENGTH = 16

    /** Abschnitt 7: Envelope-Version und -Aufbau (Version-Byte || Nonce || Ciphertext || Tag). */
    const val ENVELOPE_VERSION: Byte = 0x01
    const val ENVELOPE_OVERHEAD = 1 + NONCE_LENGTH + TAG_LENGTH

    /** Abschnitt 3: HKDF-Info-Strings — versioniert, niemals stillschweigend geändert. */
    const val HKDF_INFO_AUTH_KEY_V1 = "passvault-next/auth-key/v1"
    const val HKDF_INFO_WRAP_KEY_V1 = "passvault-next/wrap-key/v1"

    /** Abschnitt 7: AAD-Präfixe je Blob-Typ. */
    fun aadAccountKey(userId: String): ByteArray = "account-key|v1|$userId".toByteArray(Charsets.UTF_8)

    fun aadVaultKey(vaultId: String): ByteArray = "vault-key|v1|$vaultId".toByteArray(Charsets.UTF_8)

    fun aadItem(vaultId: String, itemId: String): ByteArray =
        "item|v1|$vaultId|$itemId".toByteArray(Charsets.UTF_8)

    fun aadAttachment(vaultId: String, itemId: String, attachmentId: String): ByteArray =
        "attachment|v1|$vaultId|$itemId|$attachmentId".toByteArray(Charsets.UTF_8)

    /** Abschnitt 15: AAD für den ASK-verschlüsselten Tresor-Namen. */
    fun aadVaultName(vaultId: String): ByteArray = "vault-name|v1|$vaultId".toByteArray(Charsets.UTF_8)

    /** Abschnitt 15: maximale Länge eines Tresor-Namens in Zeichen. */
    const val VAULT_NAME_MAX_LENGTH = 200

    /** Abschnitt 8: harte Obergrenze an Verschlüsselungsvorgängen je VK, bevor rotiert werden muss. */
    const val VK_ENCRYPTION_LIMIT = 1 shl 20

    /** Abschnitt 7: Klartext-Schema-Version eines Tresor-Eintrags. */
    const val ITEM_SCHEMA_VERSION = 1

    /** Abschnitt 7: Klartext-Schema-Version eines Dateianhangs. */
    const val ATTACHMENT_SCHEMA_VERSION = 1

    /**
     * Abschnitt 12.2.1: Argon2id-Parameter-Richtwerte für den Passkey-`MEK`. Eigenständige
     * Konstanten (nicht identisch mit [KDF_M]/[KDF_T]/[KDF_P] wiederverwendet, obwohl die
     * Zahlenwerte aktuell übereinstimmen) — die Spezifikation verlangt ausdrücklich getrennt
     * konfigurierbare Parameter je Vault-Header, damit künftige Anpassungen (z. B. höhere
     * `memory_kib` nur für Passkeys) nicht versehentlich den Haupttresor mit verändern.
     */
    const val PASSKEY_KDF_M = 65536
    const val PASSKEY_KDF_T = 3
    const val PASSKEY_KDF_P = 4

    /** Abschnitt 12.2.1/12.3.1: Byte-Länge des Argon2id-Salts im Passkey-Vault-Header. */
    const val PASSKEY_USER_SALT_LENGTH = 16

    /** Abschnitt 12.2.2: Byte-Länge von `wrap_salt` (frisch pro Credential-Wrap). */
    const val PASSKEY_WRAP_SALT_LENGTH = 16

    /** Abschnitt 12.2.2: HKDF-Info-String für die KEK-Ableitung aus dem `MEK`. */
    const val HKDF_INFO_PASSKEY_DEK_WRAP_V1 = "passkey-vault:v1:dek-wrap"

    /** Abschnitt 12.3.1: bekannter Klartext-Konstante, mit der `key_verifier` gebildet wird. */
    val PASSKEY_KEY_VERIFIER_PLAINTEXT: ByteArray = "PASSKEY_VAULT_V1_OK".toByteArray(Charsets.UTF_8)

    /**
     * Abschnitt 12.3.4: AAD für `encrypted_secret`. Bindet den Chiffretext unveränderlich an
     * `version`, `credential_id_b64u` und `rp_id`, damit kein Secret-Blob zwischen Credentials
     * oder Relying Parties untergeschoben werden kann.
     */
    fun aadPasskeySecret(version: Int, credentialIdB64u: String, rpId: String): ByteArray =
        "passkey-secret:v1|$version|$credentialIdB64u|$rpId".toByteArray(Charsets.UTF_8)
}

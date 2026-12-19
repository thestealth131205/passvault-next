package de.letheapp.passvaultnext.crypto

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** KDF-Kostenparameter, wie sie serverseitig pro Benutzerkonto gespeichert werden (Abschnitt 2/9). */
data class KdfParams(val m: Int, val t: Int, val p: Int) {
    companion object {
        val V1 = KdfParams(Constants.KDF_M, Constants.KDF_T, Constants.KDF_P)
    }
}

data class LoginKeys(val mk: ByteArray, val ak: ByteArray, val awk: ByteArray) {
    fun wipe() = SecureBytes.wipe(mk, ak, awk)
}

data class RegistrationResult(
    val userSalt: ByteArray,
    val kdfVersion: Int,
    val kdfParams: KdfParams,
    val ak: ByteArray,
    val askBlob: ByteArray,
    val defaultVaultId: String,
    val vkBlob: ByteArray,
    val ask: ByteArray,
    val defaultVaultKey: ByteArray,
)

data class PasswordChangeResult(
    val oldAk: ByteArray,
    val newUserSalt: ByteArray,
    val newKdfVersion: Int,
    val newKdfParams: KdfParams,
    val newAk: ByteArray,
    val newAskBlob: ByteArray,
)

data class VaultRotationResult(
    val newVk: ByteArray,
    val newVkBlob: ByteArray,
    val items: List<Pair<String, ByteArray>>,
    val attachments: List<Pair<String, ByteArray>>,
)

/** Ein Anhang-Blob zusammen mit seinem Eltern-Item, wie er bei einer VK-Rotation eingesammelt wird. */
data class RotationAttachmentInput(val attachmentId: String, val itemId: String, val blob: ByteArray)

/**
 * Schlüssel-Hierarchie nach docs/crypto-spec.md Abschnitt 3-8. Entspricht
 * nextcloud-passvault-next/src/crypto/keyHierarchy.ts — jede Funktion hier hat dort ein direktes
 * Gegenstück mit identischer Semantik (Byte-Layout, AAD, Info-Strings).
 */
object KeyHierarchy {
    /**
     * `encodeDefaults = true`: Felder mit Default-Wert (`schemaVersion`, `category`,
     * `customFields`) müssen trotzdem im Klartext-JSON stehen — Vue und Browser-Erweiterung
     * erwarten das vollständige Schema aus Abschnitt 7.
     */
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /** Leitet `MK`, `AK`, `AWK` aus Passwort und `userSalt` ab (Abschnitt 3/4, Schritte 2-4). */
    fun deriveLoginKeys(password: CharArray, userSalt: ByteArray, kdfParams: KdfParams): LoginKeys {
        val mk = Argon2.deriveMasterKey(password, userSalt, kdfParams.m, kdfParams.t, kdfParams.p)
        val ak = Hkdf.expand(mk, Constants.HKDF_INFO_AUTH_KEY_V1, Constants.KEY_LENGTH)
        val awk = Hkdf.expand(mk, Constants.HKDF_INFO_WRAP_KEY_V1, Constants.KEY_LENGTH)
        return LoginKeys(mk, ak, awk)
    }

    /** Baut den vollständigen Registrierungs-Zustand nach Abschnitt 4 zusammen. */
    fun buildRegistration(userId: String, password: CharArray, defaultVaultId: String): RegistrationResult {
        val userSalt = SecureBytes.randomBytes(Constants.USER_SALT_LENGTH)
        val loginKeys = deriveLoginKeys(password, userSalt, KdfParams.V1)

        val ask = SecureBytes.randomBytes(Constants.KEY_LENGTH)
        val askBlob = AesGcm.encryptToEnvelope(loginKeys.awk, ask, Constants.aadAccountKey(userId))

        val vk = SecureBytes.randomBytes(Constants.KEY_LENGTH)
        val vkBlob = AesGcm.encryptToEnvelope(ask, vk, Constants.aadVaultKey(defaultVaultId))

        SecureBytes.wipe(loginKeys.mk, loginKeys.awk)

        return RegistrationResult(
            userSalt = userSalt,
            kdfVersion = Constants.KDF_VERSION_1,
            kdfParams = KdfParams.V1,
            ak = loginKeys.ak,
            askBlob = askBlob,
            defaultVaultId = defaultVaultId,
            vkBlob = vkBlob,
            ask = ask,
            defaultVaultKey = vk,
        )
    }

    /** Entschlüsselt nach erfolgreichem Login ASK- und alle VK-Blobs (Abschnitt 5, Schritt 6). */
    fun unwrapAccountAndVaultKeys(
        userId: String,
        awk: ByteArray,
        askBlob: ByteArray,
        vaults: List<Pair<String, ByteArray>>,
    ): Pair<ByteArray, Map<String, ByteArray>> {
        val ask = AesGcm.decryptEnvelope(awk, askBlob, Constants.aadAccountKey(userId))

        val vaultKeys = mutableMapOf<String, ByteArray>()
        for ((vaultId, vkBlob) in vaults) {
            vaultKeys[vaultId] = AesGcm.decryptEnvelope(ask, vkBlob, Constants.aadVaultKey(vaultId))
        }
        return ask to vaultKeys
    }

    /** Entpackt einen einzelnen VK mit dem ASK (Abschnitt 5) — z. B. für anderswo angelegte oder rotierte Tresore. */
    fun unwrapVaultKey(ask: ByteArray, vaultId: String, vkBlob: ByteArray): ByteArray =
        AesGcm.decryptEnvelope(ask, vkBlob, Constants.aadVaultKey(vaultId))

    /** Baut den Request für den Master-Passwort-Wechsel (Abschnitt 6): ASK bleibt unverändert. */
    fun buildPasswordChange(
        userId: String,
        oldPassword: CharArray,
        oldUserSalt: ByteArray,
        oldKdfParams: KdfParams,
        newPassword: CharArray,
        ask: ByteArray,
    ): PasswordChangeResult {
        val oldKeys = deriveLoginKeys(oldPassword, oldUserSalt, oldKdfParams)

        val newUserSalt = SecureBytes.randomBytes(Constants.USER_SALT_LENGTH)
        val newKeys = deriveLoginKeys(newPassword, newUserSalt, KdfParams.V1)
        val newAskBlob = AesGcm.encryptToEnvelope(newKeys.awk, ask, Constants.aadAccountKey(userId))

        val result = PasswordChangeResult(
            oldAk = oldKeys.ak,
            newUserSalt = newUserSalt,
            newKdfVersion = Constants.KDF_VERSION_1,
            newKdfParams = KdfParams.V1,
            newAk = newKeys.ak,
            newAskBlob = newAskBlob,
        )

        SecureBytes.wipe(oldKeys.mk, oldKeys.awk, newKeys.mk, newKeys.awk)
        return result
    }

    /** Verschlüsselt einen neuen Tresor (Abschnitt 3/7) mit einem frischen VK, verpackt mit `ask`. */
    fun buildNewVault(ask: ByteArray, vaultId: String): Pair<ByteArray, ByteArray> {
        val vk = SecureBytes.randomBytes(Constants.KEY_LENGTH)
        val vkBlob = AesGcm.encryptToEnvelope(ask, vk, Constants.aadVaultKey(vaultId))
        return vkBlob to vk
    }

    /**
     * Verschlüsselt den Anzeigenamen eines Tresors (Abschnitt 15) mit `ask`. Klartext ist der
     * UTF-8-kodierte Name, die AAD bindet den Blob an die unveränderliche `vaultId`.
     */
    fun encryptVaultName(ask: ByteArray, vaultId: String, name: String): ByteArray =
        AesGcm.encryptToEnvelope(ask, name.toByteArray(Charsets.UTF_8), Constants.aadVaultName(vaultId))

    /** Entschlüsselt einen Tresor-Namen-Blob (Abschnitt 15). */
    fun decryptVaultName(ask: ByteArray, vaultId: String, nameBlob: ByteArray): String {
        val plaintext = AesGcm.decryptEnvelope(ask, nameBlob, Constants.aadVaultName(vaultId))
        return String(plaintext, Charsets.UTF_8)
    }

    /** Verschlüsselt einen Tresor-Eintrag (Abschnitt 7) als JSON-Klartext mit `vk`. */
    fun encryptItem(vk: ByteArray, vaultId: String, itemId: String, item: ItemPlaintext): ByteArray {
        val plaintext = json.encodeToString(item).toByteArray(Charsets.UTF_8)
        return AesGcm.encryptToEnvelope(vk, plaintext, Constants.aadItem(vaultId, itemId))
    }

    /** Entschlüsselt einen Tresor-Eintrag-Blob (Abschnitt 7) zurück zum Klartext-Objekt. */
    fun decryptItem(vk: ByteArray, vaultId: String, itemId: String, blob: ByteArray): ItemPlaintext {
        val plaintext = AesGcm.decryptEnvelope(vk, blob, Constants.aadItem(vaultId, itemId))
        return json.decodeFromString(ItemPlaintext.serializer(), String(plaintext, Charsets.UTF_8))
    }

    /** Verschlüsselt einen Dateianhang (Abschnitt 7) als JSON-Klartext mit `vk`. */
    fun encryptAttachment(
        vk: ByteArray,
        vaultId: String,
        itemId: String,
        attachmentId: String,
        attachment: AttachmentPlaintext,
    ): ByteArray {
        val plaintext = json.encodeToString(attachment).toByteArray(Charsets.UTF_8)
        return AesGcm.encryptToEnvelope(vk, plaintext, Constants.aadAttachment(vaultId, itemId, attachmentId))
    }

    /** Entschlüsselt einen Dateianhang-Blob (Abschnitt 7) zurück zum Klartext-Objekt. */
    fun decryptAttachment(
        vk: ByteArray,
        vaultId: String,
        itemId: String,
        attachmentId: String,
        blob: ByteArray,
    ): AttachmentPlaintext {
        val plaintext = AesGcm.decryptEnvelope(vk, blob, Constants.aadAttachment(vaultId, itemId, attachmentId))
        return json.decodeFromString(AttachmentPlaintext.serializer(), String(plaintext, Charsets.UTF_8))
    }

    /**
     * VK-Rotation (Abschnitt 8): entschlüsselt alle übergebenen Items und Anhänge mit dem alten
     * VK, erzeugt einen neuen VK, verschlüsselt den neuen VK-Blob sowie alle Items und Anhänge
     * neu. `attachments` muss exakt die vorhandenen Anhänge des Tresors widerspiegeln (der Server
     * prüft das in `VaultController::rotateKey()` und lehnt sonst mit `attachment_set_mismatch`
     * ab).
     */
    fun rotateVaultKey(
        ask: ByteArray,
        vaultId: String,
        oldVk: ByteArray,
        items: List<Pair<String, ByteArray>>,
        attachments: List<RotationAttachmentInput> = emptyList(),
    ): VaultRotationResult {
        val newVk = SecureBytes.randomBytes(Constants.KEY_LENGTH)
        val newVkBlob = AesGcm.encryptToEnvelope(ask, newVk, Constants.aadVaultKey(vaultId))

        val reencrypted = items.map { (itemId, blob) ->
            val plaintext = decryptItem(oldVk, vaultId, itemId, blob)
            itemId to encryptItem(newVk, vaultId, itemId, plaintext)
        }

        val reencryptedAttachments = attachments.map { attachment ->
            val plaintext = decryptAttachment(oldVk, vaultId, attachment.itemId, attachment.attachmentId, attachment.blob)
            val blob = encryptAttachment(newVk, vaultId, attachment.itemId, attachment.attachmentId, plaintext)
            attachment.attachmentId to blob
        }

        return VaultRotationResult(newVk, newVkBlob, reencrypted, reencryptedAttachments)
    }
}

package de.letheapp.passvaultnext.api

import kotlinx.serialization.Serializable

/** DTOs der Nextcloud-API, exakt nach den Controllern in nextcloud-passvault-next/lib/Controller/. */

@Serializable
data class KdfParamsDto(val m: Int, val t: Int, val p: Int)

@Serializable
data class AuthParamsResponse(
    val registered: Boolean,
    val userSalt: String? = null,
    val kdfVersion: Int? = null,
    val kdfParams: KdfParamsDto? = null,
)

@Serializable
data class VaultRefDto(val vaultId: String, val vkBlob: String, val nameBlob: String? = null)

@Serializable
data class RegisterRequest(
    val userSalt: String,
    val kdfVersion: Int,
    val kdfParams: KdfParamsDto,
    val ak: String,
    val askBlob: String,
    val vault: VaultRefDto,
)

@Serializable
data class RegisterResponse(val registered: Boolean, val createdAt: Long)

@Serializable
data class LoginRequest(val ak: String)

@Serializable
data class LoginResponse(val askBlob: String, val vaults: List<VaultRefDto>)

@Serializable
data class ChangePasswordRequest(
    val oldAk: String,
    val newUserSalt: String,
    val newKdfVersion: Int,
    val newKdfParams: KdfParamsDto,
    val newAk: String,
    val newAskBlob: String,
)

@Serializable
data class ChangePasswordResponse(val changed: Boolean)

@Serializable
data class VaultDto(
    val vaultId: String,
    val vkBlob: String,
    /** Abschnitt 15: ASK-verschlüsselter Anzeigename, `null` = kein Name vergeben. */
    val nameBlob: String? = null,
    val encCount: Int,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class VaultListResponse(val vaults: List<VaultDto>)

@Serializable
data class CreateVaultRequest(val vaultId: String, val vkBlob: String, val nameBlob: String? = null)

/** Abschnitt 15: Umbenennen — nur der verschlüsselte Name ändert sich, `vaultId` bleibt. */
@Serializable
data class RenameVaultRequest(val nameBlob: String)

@Serializable
data class RenameVaultResponse(val vaultId: String, val nameBlob: String? = null, val updatedAt: Long)

@Serializable
data class CreateVaultResponse(val vaultId: String, val createdAt: Long)

@Serializable
data class DeleteVaultResponse(val deleted: Boolean)

@Serializable
data class RotateKeyItemDto(val itemId: String, val blob: String)

@Serializable
data class RotateKeyAttachmentDto(val attachmentId: String, val blob: String)

@Serializable
data class RotateKeyRequest(
    val newVkBlob: String,
    val items: List<RotateKeyItemDto>,
    val attachments: List<RotateKeyAttachmentDto> = emptyList(),
)

@Serializable
data class RotateKeyResponse(val rotated: Boolean, val vaultId: String, val encCount: Int)

@Serializable
data class ItemDto(
    val itemId: String,
    val vaultId: String,
    val blob: String,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class ItemListResponse(val items: List<ItemDto>)

@Serializable
data class CreateItemRequest(val itemId: String, val blob: String)

@Serializable
data class CreateItemResponse(val itemId: String, val createdAt: Long)

@Serializable
data class UpdateItemRequest(val blob: String)

@Serializable
data class UpdateItemResponse(val itemId: String, val updatedAt: Long)

@Serializable
data class DeleteItemResponse(val deleted: Boolean)

/** DTOs für nextcloud-passvault-next/lib/Controller/AttachmentController.php. */
@Serializable
data class AttachmentMetaDto(
    val attachmentId: String,
    val itemId: String,
    val vaultId: String,
    val envelopeVersion: Int,
    val size: Long,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class AttachmentListResponse(val attachments: List<AttachmentMetaDto>)

@Serializable
data class AttachmentDto(
    val attachmentId: String,
    val itemId: String,
    val vaultId: String,
    val envelopeVersion: Int,
    val blob: String,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class CreateAttachmentRequest(val attachmentId: String, val blob: String)

@Serializable
data class CreateAttachmentResponse(val attachmentId: String, val createdAt: Long)

@Serializable
data class DeleteAttachmentResponse(val deleted: Boolean)

@Serializable
data class ApiErrorBody(val error: String, val message: String? = null)

/** DTOs für nextcloud-passvault-next/lib/Controller/PasskeyController.php (docs/crypto-spec.md Abschnitt 12.3/12.4). */
@Serializable
data class PasskeyHeaderDto(
    val kdfMemoryKib: Int,
    val kdfIterations: Int,
    val kdfParallelism: Int,
    val kdfSaltB64: String,
    val verifierNonceB64: String,
    val verifierCiphertextB64: String,
    val updatedAt: Long = 0,
)

@Serializable
data class PutPasskeyHeaderRequest(
    val kdfMemoryKib: Int,
    val kdfIterations: Int,
    val kdfParallelism: Int,
    val kdfSaltB64: String,
    val verifierNonceB64: String,
    val verifierCiphertextB64: String,
)

@Serializable
data class PasskeySyncDto(
    val credentialId: String,
    val rpId: String,
    val blob: String,
    val revision: Long,
    val deviceId: String,
    val deleted: Boolean = false,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

@Serializable
data class PasskeyListResponse(val passkeys: List<PasskeySyncDto>, val cursor: Long)

@Serializable
data class CreatePasskeyRequest(
    val credentialId: String,
    val rpId: String,
    val blob: String,
    val revision: Long,
    val deviceId: String,
)

@Serializable
data class UpdatePasskeyRequest(val blob: String, val revision: Long, val deviceId: String)

@Serializable
data class DeletePasskeyResponse(val deleted: Boolean)

package de.letheapp.passvaultnext.api

import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * Retrofit-Interface der Nextcloud-PassVault-API, exakt nach
 * nextcloud-passvault-next/appinfo/routes.php. Basis-URL (`<server>/index.php/apps/passvault_next/`)
 * wird von [ApiClient] gesetzt, HTTP-Basic-Auth (Nextcloud-Benutzername + App-Passwort) über einen
 * OkHttp-Interceptor, nicht hier. `userId` kommt serverseitig aus der authentifizierten Session,
 * nicht aus dem Request — siehe AuthController::requireUserId().
 */
interface PassVaultApi {
    @GET("api/v1/auth/params")
    suspend fun authParams(): AuthParamsResponse

    @POST("api/v1/auth/register")
    suspend fun register(@Body body: RegisterRequest): RegisterResponse

    @POST("api/v1/auth/login")
    suspend fun login(@Body body: LoginRequest): LoginResponse

    @POST("api/v1/auth/change-password")
    suspend fun changePassword(@Body body: ChangePasswordRequest): ChangePasswordResponse

    @GET("api/v1/vaults")
    suspend fun listVaults(): VaultListResponse

    @POST("api/v1/vaults")
    suspend fun createVault(@Body body: CreateVaultRequest): CreateVaultResponse

    @PUT("api/v1/vaults/{vaultId}")
    suspend fun renameVault(@Path("vaultId") vaultId: String, @Body body: RenameVaultRequest): RenameVaultResponse

    @DELETE("api/v1/vaults/{vaultId}")
    suspend fun deleteVault(@Path("vaultId") vaultId: String): DeleteVaultResponse

    @POST("api/v1/vaults/{vaultId}/rotate-key")
    suspend fun rotateVaultKey(@Path("vaultId") vaultId: String, @Body body: RotateKeyRequest): RotateKeyResponse

    @GET("api/v1/vaults/{vaultId}/items")
    suspend fun listItems(@Path("vaultId") vaultId: String): ItemListResponse

    @POST("api/v1/vaults/{vaultId}/items")
    suspend fun createItem(@Path("vaultId") vaultId: String, @Body body: CreateItemRequest): CreateItemResponse

    @PUT("api/v1/items/{itemId}")
    suspend fun updateItem(@Path("itemId") itemId: String, @Body body: UpdateItemRequest): UpdateItemResponse

    @DELETE("api/v1/items/{itemId}")
    suspend fun deleteItem(@Path("itemId") itemId: String): DeleteItemResponse

    @GET("api/v1/items/{itemId}/attachments")
    suspend fun listAttachments(@Path("itemId") itemId: String): AttachmentListResponse

    @POST("api/v1/items/{itemId}/attachments")
    suspend fun createAttachment(
        @Path("itemId") itemId: String,
        @Body body: CreateAttachmentRequest,
    ): CreateAttachmentResponse

    @GET("api/v1/attachments/{attachmentId}")
    suspend fun getAttachment(@Path("attachmentId") attachmentId: String): AttachmentDto

    @DELETE("api/v1/attachments/{attachmentId}")
    suspend fun deleteAttachment(@Path("attachmentId") attachmentId: String): DeleteAttachmentResponse

    /** Abschnitt 12.3.1 — wirft bei noch nicht initialisiertem Passkey-Zweig [ApiException] mit `code == "not_found"`. */
    @GET("api/v1/passkeys/header")
    suspend fun getPasskeyHeader(): PasskeyHeaderDto

    /** Legt den Passkey-Vault-Header an oder rotiert ihn (Masterpasswort-Wechsel, Abschnitt 12.4.3). */
    @PUT("api/v1/passkeys/header")
    suspend fun putPasskeyHeader(@Body body: PutPasskeyHeaderRequest): PasskeyHeaderDto

    /** Delta-Sync nach Abschnitt 12.4.1 — `since = 0` bedeutet vollständige Synchronisation. */
    @GET("api/v1/passkeys")
    suspend fun listPasskeys(@Query("since") since: Long): PasskeyListResponse

    /** Wirft bei Kollision [ApiException] mit `code == "credential_already_exists"` (Status 409). */
    @POST("api/v1/passkeys")
    suspend fun createPasskey(@Body body: CreatePasskeyRequest): PasskeySyncDto

    /** Wirft bei veralteter `revision` [ApiException] mit `code == "stale_revision"` (Status 409, Abschnitt 12.4.2). */
    @PUT("api/v1/passkeys/{credentialId}")
    suspend fun updatePasskey(@Path("credentialId") credentialId: String, @Body body: UpdatePasskeyRequest): PasskeySyncDto

    /** Server-seitiger Soft-Tombstone (`deleted = true`), keine Hard-Delete. */
    @DELETE("api/v1/passkeys/{credentialId}")
    suspend fun deletePasskey(@Path("credentialId") credentialId: String): DeletePasskeyResponse
}

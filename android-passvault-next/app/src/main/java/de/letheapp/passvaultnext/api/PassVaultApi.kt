package de.letheapp.passvaultnext.api

import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path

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
}

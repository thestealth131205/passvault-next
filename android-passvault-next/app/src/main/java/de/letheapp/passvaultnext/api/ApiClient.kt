package de.letheapp.passvaultnext.api

import kotlinx.serialization.json.Json
import okhttp3.Credentials
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Response
import com.jakewharton.retrofit2.converter.kotlinx.serialization.KotlinSerializationConverterFactory
import retrofit2.Retrofit
import retrofit2.create

/**
 * Baut den [PassVaultApi]-Client gegen eine konkrete Nextcloud-Instanz. Authentifizierung läuft
 * über HTTP-Basic-Auth mit Nextcloud-Benutzername + App-Passwort (vom Nutzer in den
 * Server-Einstellungen hinterlegt, siehe `data/CredentialsStore.kt`) — das ist die vom Server
 * ohnehin verlangte Nextcloud-Session-/App-Password-Schicht aus routes.php, unabhängig von der
 * PassVault-eigenen Master-Passwort-Prüfung.
 */
object ApiClient {
    private val json = Json { ignoreUnknownKeys = true }

    fun create(serverBaseUrl: String, username: String, appPassword: String): PassVaultApi {
        val normalizedBaseUrl = serverBaseUrl.trimEnd('/') + "/index.php/apps/passvault_next/"

        val okHttpClient = OkHttpClient.Builder()
            .addInterceptor(BasicAuthInterceptor(username, appPassword))
            .addInterceptor(ErrorMappingInterceptor())
            .build()

        val contentType = "application/json".toMediaType()
        val retrofit = Retrofit.Builder()
            .baseUrl(normalizedBaseUrl)
            .client(okHttpClient)
            .addConverterFactory(KotlinSerializationConverterFactory.create(json, contentType))
            .build()

        return retrofit.create()
    }

    private class BasicAuthInterceptor(
        private val username: String,
        private val appPassword: String,
    ) : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val credential = Credentials.basic(username, appPassword)
            val request = chain.request().newBuilder()
                .header("Authorization", credential)
                .header("OCS-APIRequest", "true")
                .build()
            return chain.proceed(request)
        }
    }

    /** Übersetzt Nicht-2xx-Antworten in [ApiException] anhand des `{error, message}`-Bodys der API. */
    private class ErrorMappingInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val response = chain.proceed(chain.request())
            if (response.isSuccessful) {
                return response
            }

            val bodyString = response.peekBody(8 * 1024).string()
            val errorBody = try {
                json.decodeFromString(ApiErrorBody.serializer(), bodyString)
            } catch (e: Exception) {
                null
            }

            response.close()
            throw ApiException(
                status = response.code,
                code = errorBody?.error ?: "unknown_error",
                message = errorBody?.message,
            )
        }
    }
}

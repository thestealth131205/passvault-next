package de.letheapp.passvaultnext.data

import de.letheapp.passvaultnext.api.ApiException
import de.letheapp.passvaultnext.api.AuthParamsResponse
import de.letheapp.passvaultnext.api.ChangePasswordRequest
import de.letheapp.passvaultnext.api.KdfParamsDto
import de.letheapp.passvaultnext.api.LoginRequest
import de.letheapp.passvaultnext.api.PassVaultApi
import de.letheapp.passvaultnext.api.RegisterRequest
import de.letheapp.passvaultnext.api.VaultRefDto
import de.letheapp.passvaultnext.crypto.Base64Codec
import de.letheapp.passvaultnext.crypto.KdfParams
import de.letheapp.passvaultnext.crypto.KeyHierarchy
import de.letheapp.passvaultnext.crypto.SecureBytes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

enum class SessionStatus { LOADING, NEEDS_REGISTRATION, LOCKED, UNLOCKED, ERROR }

data class SessionState(
    val status: SessionStatus = SessionStatus.LOADING,
    val userId: String = "",
    val userSalt: ByteArray? = null,
    val kdfParams: KdfParams? = null,
    val ask: ByteArray? = null,
    val vaultKeys: Map<String, ByteArray> = emptyMap(),
    val errorMessage: String = "",
    /**
     * Reine UI-Anzeigesperre für Klartext-Passwörter im Editor (Augen-Symbol) — unabhängig von
     * [ask]/[vaultKeys]. Die Einträge sind nach dem Entsperren ohnehin bereits im Klartext im
     * Speicher; dieses Flag steuert nur, ob sie im UI maskiert dargestellt werden, bis der Nutzer
     * sich per Tresor-Passwort oder Biometrie erneut bestätigt hat. Wird beim Sperren zurückgesetzt.
     */
    val revealUnlocked: Boolean = false,
) {
    val isUnlocked: Boolean get() = status == SessionStatus.UNLOCKED && ask != null
}

/**
 * Hält den gesamten PassVault-Sitzungszustand inklusive des nach Entsperren entschlüsselten
 * Schlüsselmaterials (ASK, VK je Tresor) ausschließlich im Prozessspeicher (kein Disk-Cache) —
 * nach Prozess-Tod ist der Tresor wieder gesperrt, wie von docs/crypto-spec.md Abschnitt 11
 * verlangt. `MK`/`AK`/`AWK` werden hier absichtlich gar nicht erst im State gehalten, nur
 * transient innerhalb der jeweiligen Aktion, und per [SecureBytes.wipe] überschrieben, sobald sie
 * nicht mehr gebraucht werden. Entspricht nextcloud-passvault-next/src/stores/session.ts.
 */
class SessionManager(private val api: PassVaultApi) {
    private val _state = MutableStateFlow(SessionState())
    val state: StateFlow<SessionState> = _state.asStateFlow()

    /** Lädt beim App-Start die KDF-Parameter des aktuellen Nextcloud-Benutzers. */
    suspend fun init(userId: String) {
        _state.value = _state.value.copy(userId = userId)
        try {
            val params: AuthParamsResponse = api.authParams()
            if (!params.registered || params.userSalt == null || params.kdfVersion == null || params.kdfParams == null) {
                _state.value = _state.value.copy(status = SessionStatus.NEEDS_REGISTRATION)
                return
            }
            _state.value = _state.value.copy(
                userSalt = Base64Codec.decode(params.userSalt),
                kdfParams = KdfParams(params.kdfParams.m, params.kdfParams.t, params.kdfParams.p),
                status = SessionStatus.LOCKED,
            )
        } catch (e: Exception) {
            _state.value = _state.value.copy(
                status = SessionStatus.ERROR,
                errorMessage = e.message ?: "Unbekannter Fehler beim Laden der Konto-Parameter.",
            )
        }
    }

    /** Registrierung nach Abschnitt 4 inkl. initialem Default-Tresor. */
    suspend fun registerAccount(password: CharArray) {
        val userId = _state.value.userId
        val defaultVaultId = UUID.randomUUID().toString()
        val built = KeyHierarchy.buildRegistration(userId, password, defaultVaultId)

        api.register(
            RegisterRequest(
                userSalt = Base64Codec.encode(built.userSalt),
                kdfVersion = built.kdfVersion,
                kdfParams = KdfParamsDto(built.kdfParams.m, built.kdfParams.t, built.kdfParams.p),
                ak = Base64Codec.encode(built.ak),
                askBlob = Base64Codec.encode(built.askBlob),
                vault = VaultRefDto(defaultVaultId, Base64Codec.encode(built.vkBlob)),
            ),
        )

        _state.value = _state.value.copy(
            userSalt = built.userSalt,
            kdfParams = built.kdfParams,
            ask = built.ask,
            vaultKeys = mapOf(defaultVaultId to built.defaultVaultKey),
            status = SessionStatus.UNLOCKED,
        )
        SecureBytes.wipe(built.ak)
    }

    /** Login/Entsperren nach Abschnitt 5. */
    suspend fun unlock(password: CharArray) {
        val userSalt = _state.value.userSalt
        val kdfParams = _state.value.kdfParams
        requireNotNull(userSalt) { "KDF-Parameter wurden noch nicht geladen." }
        requireNotNull(kdfParams) { "KDF-Parameter wurden noch nicht geladen." }

        val loginKeys = KeyHierarchy.deriveLoginKeys(password, userSalt, kdfParams)
        try {
            val response = api.login(LoginRequest(Base64Codec.encode(loginKeys.ak)))
            val vaults = response.vaults.map { it.vaultId to Base64Codec.decode(it.vkBlob) }
            val (ask, vaultKeys) = KeyHierarchy.unwrapAccountAndVaultKeys(
                _state.value.userId,
                loginKeys.awk,
                Base64Codec.decode(response.askBlob),
                vaults,
            )
            _state.value = _state.value.copy(ask = ask, vaultKeys = vaultKeys, status = SessionStatus.UNLOCKED)
        } finally {
            loginKeys.wipe()
        }
    }

    /** Sperrt den Tresor wieder: löscht ASK/VK aus dem Speicher, KDF-Parameter bleiben erhalten. */
    fun lock() {
        val current = _state.value
        SecureBytes.wipe(current.ask)
        current.vaultKeys.values.forEach { SecureBytes.wipe(it) }
        _state.value = current.copy(
            ask = null,
            vaultKeys = emptyMap(),
            status = SessionStatus.LOCKED,
            revealUnlocked = false,
        )
    }

    /**
     * Gibt die Klartext-Anzeige von Passwörtern im Editor für den Rest dieser Sitzung frei —
     * aufgerufen, nachdem sich der Nutzer per Tresor-Passwort ([unlock]) oder Biometrie erneut
     * bestätigt hat. Setzt kein neues Schlüsselmaterial, sondern nur die UI-Anzeigesperre zurück.
     */
    fun unlockReveal() {
        _state.value = _state.value.copy(revealUnlocked = true)
    }

    fun registerVaultKey(vaultId: String, vk: ByteArray) {
        _state.value = _state.value.copy(vaultKeys = _state.value.vaultKeys + (vaultId to vk))
    }

    fun vaultKeyOrThrow(vaultId: String): ByteArray =
        _state.value.vaultKeys[vaultId]
            ?: throw IllegalStateException("Kein Vault Key für Tresor $vaultId im Speicher — bitte erneut entsperren.")

    fun askOrThrow(): ByteArray = _state.value.ask ?: throw IllegalStateException("Tresor ist nicht entsperrt.")

    /** Master-Passwort-Wechsel nach Abschnitt 6 — VK/Items bleiben unangetastet. */
    suspend fun changePassword(oldPassword: CharArray, newPassword: CharArray) {
        val current = _state.value
        val userSalt = current.userSalt
        val kdfParams = current.kdfParams
        val ask = current.ask
        requireNotNull(userSalt) { "Tresor ist nicht entsperrt." }
        requireNotNull(kdfParams) { "Tresor ist nicht entsperrt." }
        requireNotNull(ask) { "Tresor ist nicht entsperrt." }

        val result = KeyHierarchy.buildPasswordChange(current.userId, oldPassword, userSalt, kdfParams, newPassword, ask)
        try {
            api.changePassword(
                ChangePasswordRequest(
                    oldAk = Base64Codec.encode(result.oldAk),
                    newUserSalt = Base64Codec.encode(result.newUserSalt),
                    newKdfVersion = result.newKdfVersion,
                    newKdfParams = KdfParamsDto(result.newKdfParams.m, result.newKdfParams.t, result.newKdfParams.p),
                    newAk = Base64Codec.encode(result.newAk),
                    newAskBlob = Base64Codec.encode(result.newAskBlob),
                ),
            )
        } catch (e: ApiException) {
            if (e.code == "invalid_credentials") {
                throw IllegalStateException("Das aktuelle Master-Passwort ist falsch.")
            }
            throw e
        } finally {
            SecureBytes.wipe(result.oldAk, result.newAk)
        }

        _state.value = current.copy(userSalt = result.newUserSalt, kdfParams = result.newKdfParams)
    }
}

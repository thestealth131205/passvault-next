import { getCurrentUser } from '@nextcloud/auth'
import { defineStore } from 'pinia'
import * as authApi from '../api/authApi'
import { ApiError } from '../api/httpClient'
import { base64ToBytes, bytesToBase64 } from '../crypto/encoding'
import { buildPasswordChange, buildRegistration, deriveLoginKeys, unwrapAccountAndVaultKeys } from '../crypto/keyHierarchy'
import type { KdfParams } from '../crypto/keyHierarchy'
import { wipe } from '../crypto/memory'

export type SessionStatus = 'loading' | 'needs-registration' | 'locked' | 'unlocked' | 'error'

interface SessionState {
    status: SessionStatus
    userId: string
    userSalt: Uint8Array<ArrayBuffer> | null
    kdfParams: KdfParams | null
    ask: Uint8Array<ArrayBuffer> | null
    vaultKeys: Record<string, Uint8Array<ArrayBuffer>>
    errorMessage: string
}

/**
 * Hält den gesamten PassVault-Sitzungszustand inklusive des nach Entsperren entschlüsselten
 * Schlüsselmaterials (ASK, VK je Tresor) ausschließlich im Arbeitsspeicher (Pinia-Store, kein
 * `localStorage`/`sessionStorage`) — nach einem Tab-Reload ist der Tresor wieder gesperrt, wie
 * von docs/crypto-spec.md Abschnitt 11 verlangt (Schlüsselmaterial verlässt den Prozessspeicher
 * nie dauerhaft persistiert). `MK`/`AK`/`AWK` werden hier absichtlich gar nicht erst im State
 * gehalten, nur transient innerhalb der jeweiligen Aktion, und per `wipe()` überschrieben, sobald
 * sie nicht mehr gebraucht werden.
 */
export const useSessionStore = defineStore('session', {
    state: (): SessionState => ({
        status: 'loading',
        userId: '',
        userSalt: null,
        kdfParams: null,
        ask: null,
        vaultKeys: {},
        errorMessage: '',
    }),

    getters: {
        isUnlocked: (state): boolean => state.status === 'unlocked' && state.ask !== null,
    },

    actions: {
        /** Lädt beim App-Start die KDF-Parameter des aktuellen Nextcloud-Benutzers. */
        async init(): Promise<void> {
            const user = getCurrentUser()
            if (!user) {
                this.status = 'error'
                this.errorMessage = 'Keine aktive Nextcloud-Session gefunden.'
                return
            }
            this.userId = user.uid

            try {
                const params = await authApi.fetchAuthParams()
                if (!params.registered || !params.userSalt || !params.kdfVersion || !params.kdfParams) {
                    this.status = 'needs-registration'
                    return
                }
                this.userSalt = base64ToBytes(params.userSalt)
                this.kdfParams = params.kdfParams
                this.status = 'locked'
            } catch (error) {
                this.status = 'error'
                this.errorMessage = error instanceof Error ? error.message : 'Unbekannter Fehler beim Laden der Konto-Parameter.'
            }
        },

        /** Registrierung nach Abschnitt 4 inkl. initialem Default-Tresor. */
        async registerAccount(password: string): Promise<void> {
            const defaultVaultId = crypto.randomUUID()
            const built = await buildRegistration(this.userId, password, defaultVaultId)

            await authApi.register(built.request)

            this.userSalt = base64ToBytes(built.request.userSalt)
            this.kdfParams = built.request.kdfParams
            this.ask = built.ask
            this.vaultKeys = built.vaultKeys
            this.status = 'unlocked'
        },

        /** Login/Entsperren nach Abschnitt 5. */
        async unlock(password: string): Promise<void> {
            if (!this.userSalt || !this.kdfParams) {
                throw new Error('KDF-Parameter wurden noch nicht geladen.')
            }

            const { ak, awk, mk } = await deriveLoginKeys(password, this.userSalt, this.kdfParams)
            try {
                const response = await authApi.login({ ak: bytesToBase64(ak) })
                const unwrapped = await unwrapAccountAndVaultKeys(this.userId, awk, response.askBlob, response.vaults)
                this.ask = unwrapped.ask
                this.vaultKeys = unwrapped.vaultKeys
                this.status = 'unlocked'
            } finally {
                wipe(mk, ak, awk)
            }
        },

        /** Sperrt den Tresor wieder: löscht ASK/VK aus dem Speicher, KDF-Parameter bleiben erhalten. */
        lock(): void {
            wipe(this.ask, ...Object.values(this.vaultKeys))
            this.ask = null
            this.vaultKeys = {}
            this.status = 'locked'
        },

        registerVaultKey(vaultId: string, vk: Uint8Array<ArrayBuffer>): void {
            this.vaultKeys[vaultId] = vk
        },

        /** Master-Passwort-Wechsel nach Abschnitt 6 — VK/Items bleiben unangetastet. */
        async changePassword(oldPassword: string, newPassword: string): Promise<void> {
            if (!this.userSalt || !this.kdfParams || !this.ask) {
                throw new Error('Tresor ist nicht entsperrt.')
            }

            const body = await buildPasswordChange(this.userId, oldPassword, this.userSalt, this.kdfParams, newPassword, this.ask)
            try {
                await authApi.changePassword(body)
            } catch (error) {
                if (error instanceof ApiError && error.code === 'invalid_credentials') {
                    throw new Error('Das aktuelle Master-Passwort ist falsch.')
                }
                throw error
            }

            this.userSalt = base64ToBytes(body.newUserSalt)
            this.kdfParams = body.newKdfParams
        },
    },
})

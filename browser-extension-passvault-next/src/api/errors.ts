/**
 * Wirft die Nextcloud-API einen Fehler (nicht 2xx), wird er hierher als typisierte Exception
 * übersetzt — Pendant zu `android-passvault-next/.../api/ApiException.kt`. `code` ist der
 * maschinenlesbare `error`-Wert aus dem `{error, message}`-Response-Body (z. B.
 * `vk_rotation_required`, `invalid_credentials`, `not_found`), `message` die optionale
 * menschenlesbare Detailmeldung.
 */
export class ApiException extends Error {
    public readonly status: number
    public readonly code: string

    constructor(status: number, code: string, message?: string) {
        super(message ?? code)
        this.status = status
        this.code = code
        this.name = 'ApiException'
    }
}

/** Netzwerkfehler (kein HTTP-Response erhalten — Server nicht erreichbar, DNS, CORS o. ä.). */
export class NetworkException extends Error {
    constructor(message: string) {
        super(message)
        this.name = 'NetworkException'
    }
}

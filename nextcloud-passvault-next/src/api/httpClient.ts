import axios, { AxiosError } from '@nextcloud/axios'
import { generateUrl } from '@nextcloud/router'
import type { ApiErrorBody } from './types'

/**
 * HTTP-Client für die PassVault-Next-API. `@nextcloud/axios` setzt automatisch den
 * CSRF-`requesttoken`-Header und sendet Cookies der laufenden Nextcloud-Session mit — die
 * eigentliche Authentifizierung läuft also bereits über die normale Nextcloud-Session
 * (siehe routes.php-Kommentar), PassVault-eigenes Master-Passwort kommt in den jeweiligen
 * Request-Bodies oben drauf.
 */

export class ApiError extends Error {
    constructor(
        public readonly status: number,
        public readonly code: string,
        message?: string,
    ) {
        super(message ?? code)
    }
}

function apiUrl(path: string): string {
    return generateUrl(`/apps/passvault_next/api/v1${path}`)
}

export async function apiGet<T>(path: string): Promise<T> {
    return request<T>('get', path)
}

export async function apiPost<T>(path: string, body?: unknown): Promise<T> {
    return request<T>('post', path, body)
}

export async function apiPut<T>(path: string, body?: unknown): Promise<T> {
    return request<T>('put', path, body)
}

export async function apiDelete<T>(path: string): Promise<T> {
    return request<T>('delete', path)
}

async function request<T>(method: 'get' | 'post' | 'put' | 'delete', path: string, data?: unknown): Promise<T> {
    try {
        const response = await axios.request<T>({
            method,
            url: apiUrl(path),
            data,
        })
        return response.data
    } catch (error) {
        if (error instanceof AxiosError && error.response) {
            const body = error.response.data as ApiErrorBody
            throw new ApiError(error.response.status, body?.error ?? 'unknown_error', body?.message)
        }
        throw error
    }
}

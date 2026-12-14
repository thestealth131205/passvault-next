import { apiGet, apiPost } from './httpClient'
import type { AuthParamsResponse, ChangePasswordRequest, LoginRequest, LoginResponse, RegisterRequest, RegisterResponse } from './types'

export function fetchAuthParams(): Promise<AuthParamsResponse> {
    return apiGet<AuthParamsResponse>('/auth/params')
}

export function register(body: RegisterRequest): Promise<RegisterResponse> {
    return apiPost<RegisterResponse>('/auth/register', body)
}

export function login(body: LoginRequest): Promise<LoginResponse> {
    return apiPost<LoginResponse>('/auth/login', body)
}

export function changePassword(body: ChangePasswordRequest): Promise<{ changed: true }> {
    return apiPost<{ changed: true }>('/auth/change-password', body)
}

import { apiDelete, apiGet, apiPost } from './httpClient'
import type { VaultDto } from './types'

export function listVaults(): Promise<{ vaults: VaultDto[] }> {
    return apiGet<{ vaults: VaultDto[] }>('/vaults')
}

export function createVault(vaultId: string, vkBlob: string): Promise<{ vaultId: string; createdAt: number }> {
    return apiPost('/vaults', { vaultId, vkBlob })
}

export function deleteVault(vaultId: string): Promise<{ deleted: true }> {
    return apiDelete(`/vaults/${encodeURIComponent(vaultId)}`)
}

export function rotateVaultKey(
    vaultId: string,
    newVkBlob: string,
    items: Array<{ itemId: string; blob: string }>,
    attachments: Array<{ attachmentId: string; blob: string }>,
): Promise<{ rotated: true; vaultId: string; encCount: number }> {
    return apiPost(`/vaults/${encodeURIComponent(vaultId)}/rotate-key`, { newVkBlob, items, attachments })
}

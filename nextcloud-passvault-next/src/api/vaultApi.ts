import { apiDelete, apiGet, apiPost, apiPut } from './httpClient'
import type { VaultDto } from './types'

export function listVaults(): Promise<{ vaults: VaultDto[] }> {
    return apiGet<{ vaults: VaultDto[] }>('/vaults')
}

export function createVault(vaultId: string, vkBlob: string, nameBlob?: string): Promise<{ vaultId: string; createdAt: number }> {
    return apiPost('/vaults', nameBlob ? { vaultId, vkBlob, nameBlob } : { vaultId, vkBlob })
}

/** Benennt einen Tresor um (Abschnitt 15) — `vaultId` bleibt unverändert. */
export function renameVault(vaultId: string, nameBlob: string): Promise<{ vaultId: string; nameBlob: string | null; updatedAt: number }> {
    return apiPut(`/vaults/${encodeURIComponent(vaultId)}`, { nameBlob })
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

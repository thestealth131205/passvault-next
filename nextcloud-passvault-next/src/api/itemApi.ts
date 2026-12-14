import { apiDelete, apiGet, apiPost, apiPut } from './httpClient'
import type { ItemDto } from './types'

export function listItems(vaultId: string): Promise<{ items: ItemDto[] }> {
    return apiGet<{ items: ItemDto[] }>(`/vaults/${encodeURIComponent(vaultId)}/items`)
}

export function createItem(vaultId: string, itemId: string, blob: string): Promise<{ itemId: string; createdAt: number }> {
    return apiPost(`/vaults/${encodeURIComponent(vaultId)}/items`, { itemId, blob })
}

export function updateItem(itemId: string, blob: string): Promise<{ itemId: string; updatedAt: number }> {
    return apiPut(`/items/${encodeURIComponent(itemId)}`, { blob })
}

export function deleteItem(itemId: string): Promise<{ deleted: true }> {
    return apiDelete(`/items/${encodeURIComponent(itemId)}`)
}

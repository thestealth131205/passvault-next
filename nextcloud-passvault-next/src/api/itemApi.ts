import { apiDelete, apiGet, apiPost, apiPut } from './httpClient'
import type { BatchDeleteItemsResponse, ItemDto } from './types'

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

/** Höchstzahl an IDs pro Sammel-Löschen-Aufruf (`ItemController::BATCH_DELETE_MAX_ITEMS`). */
export const BATCH_DELETE_MAX_ITEMS = 1000

/** Sammel-Löschen (Abschnitt 18.2) — höchstens [BATCH_DELETE_MAX_ITEMS] IDs pro Aufruf. */
export function batchDeleteItems(itemIds: string[]): Promise<BatchDeleteItemsResponse> {
    return apiPost('/items/batch-delete', { itemIds })
}

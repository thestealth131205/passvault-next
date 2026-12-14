import { apiDelete, apiGet, apiPost } from './httpClient'
import type { AttachmentDto, AttachmentMetaDto } from './types'

export function listAttachments(itemId: string): Promise<{ attachments: AttachmentMetaDto[] }> {
    return apiGet<{ attachments: AttachmentMetaDto[] }>(`/items/${encodeURIComponent(itemId)}/attachments`)
}

export function getAttachment(attachmentId: string): Promise<AttachmentDto> {
    return apiGet<AttachmentDto>(`/attachments/${encodeURIComponent(attachmentId)}`)
}

export function createAttachment(
    itemId: string,
    attachmentId: string,
    blob: string,
): Promise<{ attachmentId: string; createdAt: number }> {
    return apiPost(`/items/${encodeURIComponent(itemId)}/attachments`, { attachmentId, blob })
}

export function deleteAttachment(attachmentId: string): Promise<{ deleted: true }> {
    return apiDelete(`/attachments/${encodeURIComponent(attachmentId)}`)
}

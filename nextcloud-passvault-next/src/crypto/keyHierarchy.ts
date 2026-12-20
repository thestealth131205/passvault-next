import { decryptEnvelope, encryptToEnvelope } from './aesgcm'
import {
    aadAccountKey,
    aadAttachment,
    aadItem,
    aadVaultKey,
    aadVaultName,
    HKDF_INFO_AUTH_KEY_V1,
    HKDF_INFO_WRAP_KEY_V1,
    ITEM_SCHEMA_VERSION,
    KDF_VERSION_1,
    KEY_LENGTH,
    USER_SALT_LENGTH,
} from './constants'
import type { AttachmentPlaintext, ItemPlaintext } from './constants'
import { base64ToBytes, bytesToBase64, bytesToUtf8, utf8ToBytes } from './encoding'
import { deriveMasterKey } from './argon2'
import { hkdfExpand } from './hkdf'
import { randomBytes } from './random'

export interface KdfParams {
    m: number
    t: number
    p: number
}

/**
 * Leitet aus Master-Passwort und `userSalt` nacheinander `MK`, `AK` und `AWK` ab
 * (docs/crypto-spec.md Abschnitt 3/4, Schritte 2-4). Wird sowohl bei Registrierung als auch bei
 * Login/Passwort-Wechsel benötigt — daher hier als einzelne, wiederverwendete Funktion statt an
 * mehreren Stellen dupliziert.
 */
export async function deriveLoginKeys(
    password: string,
    userSalt: Uint8Array<ArrayBuffer>,
    kdfParams: KdfParams,
): Promise<{ mk: Uint8Array<ArrayBuffer>; ak: Uint8Array<ArrayBuffer>; awk: Uint8Array<ArrayBuffer> }> {
    const mk = await deriveMasterKey(password, userSalt, kdfParams)
    const ak = await hkdfExpand(mk, HKDF_INFO_AUTH_KEY_V1, KEY_LENGTH)
    const awk = await hkdfExpand(mk, HKDF_INFO_WRAP_KEY_V1, KEY_LENGTH)
    return { mk, ak, awk }
}

/**
 * Baut den vollständigen Registrierungs-Request-Body nach Abschnitt 4 zusammen: neuer
 * `userSalt`, `AK`, verschlüsselter ASK-Blob, neuer Default-Tresor mit verschlüsseltem VK-Blob.
 * Gibt zusätzlich `ask` und den Default-`vaultId`/`vk` zurück, damit der Aufrufer sie direkt in
 * die laufende Session übernehmen kann, ohne ein zweites Mal zu entschlüsseln.
 */
export async function buildRegistration(
    userId: string,
    password: string,
    defaultVaultId: string,
): Promise<{
    request: {
        userSalt: string
        kdfVersion: number
        kdfParams: KdfParams
        ak: string
        askBlob: string
        vault: { vaultId: string; vkBlob: string }
    }
    ask: Uint8Array<ArrayBuffer>
    vaultKeys: Record<string, Uint8Array<ArrayBuffer>>
}> {
    const userSalt = randomBytes(USER_SALT_LENGTH)
    const { ak, awk } = await deriveLoginKeys(password, userSalt, KDF_VERSION_1)

    const ask = randomBytes(KEY_LENGTH)
    const askEnvelope = await encryptToEnvelope(awk, ask, aadAccountKey(userId))

    const vk = randomBytes(KEY_LENGTH)
    const vkEnvelope = await encryptToEnvelope(ask, vk, aadVaultKey(defaultVaultId))

    return {
        request: {
            userSalt: bytesToBase64(userSalt),
            kdfVersion: KDF_VERSION_1.version,
            kdfParams: { m: KDF_VERSION_1.m, t: KDF_VERSION_1.t, p: KDF_VERSION_1.p },
            ak: bytesToBase64(ak),
            askBlob: bytesToBase64(askEnvelope),
            vault: { vaultId: defaultVaultId, vkBlob: bytesToBase64(vkEnvelope) },
        },
        ask,
        vaultKeys: { [defaultVaultId]: vk },
    }
}

/**
 * Entschlüsselt nach einem erfolgreichen Login den ASK-Blob und alle VK-Blobs (Abschnitt 5,
 * Schritt 6). `awk` muss zuvor aus dem eingegebenen Passwort via `deriveLoginKeys()` abgeleitet
 * worden sein.
 */
export async function unwrapAccountAndVaultKeys(
    userId: string,
    awk: Uint8Array<ArrayBuffer>,
    askBlobBase64: string,
    vaults: Array<{ vaultId: string; vkBlob: string }>,
): Promise<{ ask: Uint8Array<ArrayBuffer>; vaultKeys: Record<string, Uint8Array<ArrayBuffer>> }> {
    const askEnvelope = base64ToBytes(askBlobBase64)
    const ask = await decryptEnvelope(awk, askEnvelope, aadAccountKey(userId))

    const vaultKeys: Record<string, Uint8Array<ArrayBuffer>> = {}
    for (const vault of vaults) {
        const vkEnvelope = base64ToBytes(vault.vkBlob)
        vaultKeys[vault.vaultId] = await decryptEnvelope(ask, vkEnvelope, aadVaultKey(vault.vaultId))
    }

    return { ask, vaultKeys }
}

/**
 * Baut den Request-Body für den Master-Passwort-Wechsel (Abschnitt 6): leitet mit dem neuen
 * Passwort `MK_new`/`AK_new`/`AWK_new` ab (immer mit frischem `userSalt`, wie empfohlen) und
 * verpackt den unveränderten `ask` neu. VK-Blobs und Tresor-Einträge bleiben unangetastet.
 */
export async function buildPasswordChange(
    userId: string,
    oldPassword: string,
    oldUserSalt: Uint8Array<ArrayBuffer>,
    oldKdfParams: KdfParams,
    newPassword: string,
    ask: Uint8Array<ArrayBuffer>,
): Promise<{
    oldAk: string
    newUserSalt: string
    newKdfVersion: number
    newKdfParams: KdfParams
    newAk: string
    newAskBlob: string
}> {
    const { ak: oldAk } = await deriveLoginKeys(oldPassword, oldUserSalt, oldKdfParams)

    const newUserSalt = randomBytes(USER_SALT_LENGTH)
    const { ak: newAk, awk: newAwk } = await deriveLoginKeys(newPassword, newUserSalt, KDF_VERSION_1)
    const newAskEnvelope = await encryptToEnvelope(newAwk, ask, aadAccountKey(userId))

    return {
        oldAk: bytesToBase64(oldAk),
        newUserSalt: bytesToBase64(newUserSalt),
        newKdfVersion: KDF_VERSION_1.version,
        newKdfParams: { m: KDF_VERSION_1.m, t: KDF_VERSION_1.t, p: KDF_VERSION_1.p },
        newAk: bytesToBase64(newAk),
        newAskBlob: bytesToBase64(newAskEnvelope),
    }
}

/** Verschlüsselt einen neuen Tresor (Abschnitt 3/7) mit einem frischen VK, verpackt mit `ask`. */
export async function buildNewVault(
    ask: Uint8Array<ArrayBuffer>,
    vaultId: string,
): Promise<{ vkBlob: string; vk: Uint8Array<ArrayBuffer> }> {
    const vk = randomBytes(KEY_LENGTH)
    const vkEnvelope = await encryptToEnvelope(ask, vk, aadVaultKey(vaultId))
    return { vkBlob: bytesToBase64(vkEnvelope), vk }
}

/**
 * Verschlüsselt den Anzeigenamen eines Tresors (Abschnitt 15) mit `ask`. Klartext ist der
 * UTF-8-kodierte Name; die AAD bindet den Blob an die unveränderliche `vaultId`.
 */
export async function encryptVaultName(ask: Uint8Array<ArrayBuffer>, vaultId: string, name: string): Promise<string> {
    const envelope = await encryptToEnvelope(ask, utf8ToBytes(name), aadVaultName(vaultId))
    return bytesToBase64(envelope)
}

/** Entschlüsselt einen Tresor-Namen-Blob (Abschnitt 15). */
export async function decryptVaultName(ask: Uint8Array<ArrayBuffer>, vaultId: string, nameBlobBase64: string): Promise<string> {
    const plaintext = await decryptEnvelope(ask, base64ToBytes(nameBlobBase64), aadVaultName(vaultId))
    return bytesToUtf8(plaintext)
}

/** Verschlüsselt einen Tresor-Eintrag (Abschnitt 7) als JSON-Klartext mit `vk`. */
export async function encryptItem(
    vk: Uint8Array<ArrayBuffer>,
    vaultId: string,
    itemId: string,
    item: ItemPlaintext,
): Promise<string> {
    const plaintext = utf8ToBytes(JSON.stringify(item))
    const envelope = await encryptToEnvelope(vk, plaintext, aadItem(vaultId, itemId))
    return bytesToBase64(envelope)
}

/** Entschlüsselt einen Tresor-Eintrag-Blob (Abschnitt 7) zurück zum JSON-Klartext-Objekt. */
export async function decryptItem(
    vk: Uint8Array<ArrayBuffer>,
    vaultId: string,
    itemId: string,
    blobBase64: string,
): Promise<ItemPlaintext> {
    const envelope = base64ToBytes(blobBase64)
    const plaintext = await decryptEnvelope(vk, envelope, aadItem(vaultId, itemId))
    return normalizeItemPlaintext(JSON.parse(bytesToUtf8(plaintext)) as Partial<ItemPlaintext>)
}

/**
 * Füllt fehlende Felder mit Defaults auf. Ältere Android-Versionen (< 0.4.0) haben Felder mit
 * Default-Wert (`schemaVersion`, `customFields`) nicht ins Klartext-JSON geschrieben — ohne diese
 * Normalisierung würden Suche/Editor an `undefined` scheitern. Unbekannte Felder bleiben erhalten.
 */
function normalizeItemPlaintext(raw: Partial<ItemPlaintext>): ItemPlaintext {
    const normalized: ItemPlaintext = {
        ...raw,
        schemaVersion: raw.schemaVersion ?? ITEM_SCHEMA_VERSION,
        title: raw.title ?? '',
        username: raw.username ?? '',
        password: raw.password ?? '',
        url: raw.url ?? '',
        notes: raw.notes ?? '',
        totpSecret: raw.totpSecret ?? '',
        customFields: Array.isArray(raw.customFields) ? raw.customFields : [],
    }
    // Zeitstempel (Abschnitt 18.1) nur übernehmen, wenn sie gültig sind — Android schreibt für
    // „unbekannt" 0, ältere Einträge haben gar keinen Wert.
    if (!isValidItemTimestamp(normalized.createdAt)) {
        delete normalized.createdAt
    }
    if (!isValidItemTimestamp(normalized.updatedAt)) {
        delete normalized.updatedAt
    }
    return normalized
}

/** Gültiger Eintrags-Zeitstempel (Abschnitt 18.1): endliche, positive Unix-Zeit in Millisekunden. */
export function isValidItemTimestamp(value: unknown): value is number {
    return typeof value === 'number' && Number.isFinite(value) && value > 0
}

/** Verschlüsselt einen Dateianhang (Abschnitt 7) als JSON-Klartext mit `vk`. */
export async function encryptAttachment(
    vk: Uint8Array<ArrayBuffer>,
    vaultId: string,
    itemId: string,
    attachmentId: string,
    attachment: AttachmentPlaintext,
): Promise<string> {
    const plaintext = utf8ToBytes(JSON.stringify(attachment))
    const envelope = await encryptToEnvelope(vk, plaintext, aadAttachment(vaultId, itemId, attachmentId))
    return bytesToBase64(envelope)
}

/** Entschlüsselt einen Dateianhang-Blob (Abschnitt 7) zurück zum JSON-Klartext-Objekt. */
export async function decryptAttachment(
    vk: Uint8Array<ArrayBuffer>,
    vaultId: string,
    itemId: string,
    attachmentId: string,
    blobBase64: string,
): Promise<AttachmentPlaintext> {
    const envelope = base64ToBytes(blobBase64)
    const plaintext = await decryptEnvelope(vk, envelope, aadAttachment(vaultId, itemId, attachmentId))
    return JSON.parse(bytesToUtf8(plaintext)) as AttachmentPlaintext
}

/**
 * VK-Rotation (Abschnitt 8): entschlüsselt alle übergebenen Items und Anhänge mit dem alten VK,
 * erzeugt einen neuen VK, verschlüsselt den neuen VK-Blob sowie alle Items und Anhänge neu. Gibt
 * den kompletten neuen Zustand zurück, den der Aufrufer unverändert an
 * `VaultController::rotateKey()` sendet (Items und Anhänge müssen dort exakt die vorhandenen
 * Mengen widerspiegeln, siehe `item_set_mismatch`/`attachment_set_mismatch`).
 */
export async function rotateVaultKey(
    ask: Uint8Array<ArrayBuffer>,
    vaultId: string,
    oldVk: Uint8Array<ArrayBuffer>,
    items: Array<{ itemId: string; blob: string }>,
    attachments: Array<{ attachmentId: string; itemId: string; blob: string }> = [],
): Promise<{
    newVk: Uint8Array<ArrayBuffer>
    newVkBlob: string
    items: Array<{ itemId: string; blob: string }>
    attachments: Array<{ attachmentId: string; blob: string }>
}> {
    const newVk = randomBytes(KEY_LENGTH)
    const newVkBlob = bytesToBase64(await encryptToEnvelope(ask, newVk, aadVaultKey(vaultId)))

    const reencrypted: Array<{ itemId: string; blob: string }> = []
    for (const item of items) {
        const plaintext = await decryptItem(oldVk, vaultId, item.itemId, item.blob)
        const blob = await encryptItem(newVk, vaultId, item.itemId, plaintext)
        reencrypted.push({ itemId: item.itemId, blob })
    }

    const reencryptedAttachments: Array<{ attachmentId: string; blob: string }> = []
    for (const attachment of attachments) {
        const plaintext = await decryptAttachment(oldVk, vaultId, attachment.itemId, attachment.attachmentId, attachment.blob)
        const blob = await encryptAttachment(newVk, vaultId, attachment.itemId, attachment.attachmentId, plaintext)
        reencryptedAttachments.push({ attachmentId: attachment.attachmentId, blob })
    }

    return { newVk, newVkBlob, items: reencrypted, attachments: reencryptedAttachments }
}

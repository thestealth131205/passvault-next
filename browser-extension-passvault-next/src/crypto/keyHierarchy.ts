import { decryptEnvelope, encryptToEnvelope } from './aesgcm'
import {
    aadAccountKey,
    aadAttachment,
    aadItem,
    aadVaultKey,
    HKDF_INFO_AUTH_KEY_V1,
    HKDF_INFO_WRAP_KEY_V1,
    isValidItemTimestamp,
    KDF_VERSION_1,
    KEY_LENGTH,
    USER_SALT_LENGTH,
} from './constants'
import type { AttachmentPlaintext, ItemPlaintext } from './constants'
import { base64ToBytes, bytesToBase64, bytesToUtf8, utf8ToBytes } from './encoding'
import { deriveMasterKey } from './argon2'
import { hkdfExpand } from './hkdf'
import { wipe } from './memory'
import { randomBytes } from './random'

export interface KdfParams {
    m: number
    t: number
    p: number
}

export interface LoginKeys {
    mk: Uint8Array
    ak: Uint8Array
    awk: Uint8Array
}

/** Überschreibt alle Rohschlüssel eines {@link LoginKeys}-Ergebnisses (Abschnitt 11). */
export function wipeLoginKeys(keys: LoginKeys): void {
    wipe(keys.mk, keys.ak, keys.awk)
}

/**
 * Leitet aus Master-Passwort und `userSalt` nacheinander `MK`, `AK` und `AWK` ab
 * (docs/crypto-spec.md Abschnitt 3/4, Schritte 2-4). Wird sowohl bei Registrierung als auch bei
 * Login/Passwort-Wechsel benötigt — daher hier als einzelne, wiederverwendete Funktion statt an
 * mehreren Stellen dupliziert.
 */
export async function deriveLoginKeys(
    password: string,
    userSalt: Uint8Array,
    kdfParams: KdfParams,
): Promise<LoginKeys> {
    const mk = await deriveMasterKey(password, userSalt, kdfParams)
    const ak = await hkdfExpand(mk, HKDF_INFO_AUTH_KEY_V1, KEY_LENGTH)
    const awk = await hkdfExpand(mk, HKDF_INFO_WRAP_KEY_V1, KEY_LENGTH)
    return { mk, ak, awk }
}

export interface RegistrationResult {
    request: {
        userSalt: string
        kdfVersion: number
        kdfParams: KdfParams
        ak: string
        askBlob: string
        vault: { vaultId: string; vkBlob: string }
    }
    ask: Uint8Array
    vaultKeys: Record<string, Uint8Array>
}

/**
 * Baut den vollständigen Registrierungs-Request-Body nach Abschnitt 4 zusammen: neuer `userSalt`,
 * `AK`, verschlüsselter ASK-Blob, neuer Default-Tresor mit verschlüsseltem VK-Blob. Gibt
 * zusätzlich `ask` und den Default-`vaultId`/`vk` zurück, damit der Aufrufer sie direkt in die
 * laufende Session übernehmen kann, ohne ein zweites Mal zu entschlüsseln.
 */
export async function buildRegistration(
    userId: string,
    password: string,
    defaultVaultId: string,
): Promise<RegistrationResult> {
    const userSalt = randomBytes(USER_SALT_LENGTH)
    const { mk, ak, awk } = await deriveLoginKeys(password, userSalt, KDF_VERSION_1)

    const ask = randomBytes(KEY_LENGTH)
    const askEnvelope = await encryptToEnvelope(awk, ask, aadAccountKey(userId))

    const vk = randomBytes(KEY_LENGTH)
    const vkEnvelope = await encryptToEnvelope(ask, vk, aadVaultKey(defaultVaultId))

    wipe(mk, awk)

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
    awk: Uint8Array,
    askBlobBase64: string,
    vaults: Array<{ vaultId: string; vkBlob: string }>,
): Promise<{ ask: Uint8Array; vaultKeys: Record<string, Uint8Array> }> {
    const askEnvelope = base64ToBytes(askBlobBase64)
    const ask = await decryptEnvelope(awk, askEnvelope, aadAccountKey(userId))

    const vaultKeys: Record<string, Uint8Array> = {}
    for (const vault of vaults) {
        const vkEnvelope = base64ToBytes(vault.vkBlob)
        vaultKeys[vault.vaultId] = await decryptEnvelope(ask, vkEnvelope, aadVaultKey(vault.vaultId))
    }

    return { ask, vaultKeys }
}

export interface PasswordChangeResult {
    oldAk: Uint8Array
    newUserSalt: Uint8Array
    newKdfVersion: number
    newKdfParams: KdfParams
    newAk: Uint8Array
    newAskBlob: Uint8Array
}

/**
 * Baut den Request-Body für den Master-Passwort-Wechsel (Abschnitt 6): leitet mit dem neuen
 * Passwort `MK_new`/`AK_new`/`AWK_new` ab (immer mit frischem `userSalt`, wie empfohlen) und
 * verpackt den unveränderten `ask` neu. VK-Blobs und Tresor-Einträge bleiben unangetastet.
 */
export async function buildPasswordChange(
    userId: string,
    oldPassword: string,
    oldUserSalt: Uint8Array,
    oldKdfParams: KdfParams,
    newPassword: string,
    ask: Uint8Array,
): Promise<PasswordChangeResult> {
    const oldKeys = await deriveLoginKeys(oldPassword, oldUserSalt, oldKdfParams)
    const oldAk = oldKeys.ak
    wipe(oldKeys.mk, oldKeys.awk)

    const newUserSalt = randomBytes(USER_SALT_LENGTH)
    const newKeys = await deriveLoginKeys(newPassword, newUserSalt, KDF_VERSION_1)
    const newAskEnvelope = await encryptToEnvelope(newKeys.awk, ask, aadAccountKey(userId))
    wipe(newKeys.mk, newKeys.awk)

    return {
        oldAk,
        newUserSalt,
        newKdfVersion: KDF_VERSION_1.version,
        newKdfParams: { m: KDF_VERSION_1.m, t: KDF_VERSION_1.t, p: KDF_VERSION_1.p },
        newAk: newKeys.ak,
        newAskBlob: newAskEnvelope,
    }
}

/** Verschlüsselt einen neuen Tresor (Abschnitt 3/7) mit einem frischen VK, verpackt mit `ask`. */
export async function buildNewVault(
    ask: Uint8Array,
    vaultId: string,
): Promise<{ vkBlob: Uint8Array; vk: Uint8Array }> {
    const vk = randomBytes(KEY_LENGTH)
    const vkEnvelope = await encryptToEnvelope(ask, vk, aadVaultKey(vaultId))
    return { vkBlob: vkEnvelope, vk }
}

/** Verschlüsselt einen Tresor-Eintrag (Abschnitt 7) als JSON-Klartext mit `vk`. */
export async function encryptItem(
    vk: Uint8Array,
    vaultId: string,
    itemId: string,
    item: ItemPlaintext,
): Promise<Uint8Array> {
    const plaintext = utf8ToBytes(JSON.stringify(item))
    return encryptToEnvelope(vk, plaintext, aadItem(vaultId, itemId))
}

/** Entschlüsselt einen Tresor-Eintrag-Blob (Abschnitt 7) zurück zum JSON-Klartext-Objekt. */
export async function decryptItem(
    vk: Uint8Array,
    vaultId: string,
    itemId: string,
    envelope: Uint8Array,
): Promise<ItemPlaintext> {
    const plaintext = await decryptEnvelope(vk, envelope, aadItem(vaultId, itemId))
    const item = JSON.parse(bytesToUtf8(plaintext)) as ItemPlaintext
    // Zeitstempel (Abschnitt 18.1) nur gültig übernehmen — Android schreibt für „unbekannt" 0.
    if (!isValidItemTimestamp(item.createdAt)) delete item.createdAt
    if (!isValidItemTimestamp(item.updatedAt)) delete item.updatedAt
    return item
}

/** Verschlüsselt einen Dateianhang (Abschnitt 7) als JSON-Klartext mit `vk`. */
export async function encryptAttachment(
    vk: Uint8Array,
    vaultId: string,
    itemId: string,
    attachmentId: string,
    attachment: AttachmentPlaintext,
): Promise<Uint8Array> {
    const plaintext = utf8ToBytes(JSON.stringify(attachment))
    return encryptToEnvelope(vk, plaintext, aadAttachment(vaultId, itemId, attachmentId))
}

/** Entschlüsselt einen Dateianhang-Blob (Abschnitt 7) zurück zum JSON-Klartext-Objekt. */
export async function decryptAttachment(
    vk: Uint8Array,
    vaultId: string,
    itemId: string,
    attachmentId: string,
    envelope: Uint8Array,
): Promise<AttachmentPlaintext> {
    const plaintext = await decryptEnvelope(vk, envelope, aadAttachment(vaultId, itemId, attachmentId))
    return JSON.parse(bytesToUtf8(plaintext)) as AttachmentPlaintext
}

export interface RotationResult {
    newVk: Uint8Array
    newVkBlob: Uint8Array
    items: Array<{ itemId: string; blob: Uint8Array }>
    attachments: Array<{ attachmentId: string; blob: Uint8Array }>
}

/**
 * VK-Rotation (Abschnitt 8): entschlüsselt alle übergebenen Items und Anhänge mit dem alten VK,
 * erzeugt einen neuen VK, verschlüsselt den neuen VK-Blob sowie alle Items und Anhänge neu. Gibt
 * den kompletten neuen Zustand zurück, den der Aufrufer unverändert an
 * `VaultController::rotateKey()` sendet (Items und Anhänge müssen dort exakt die vorhandenen
 * Mengen widerspiegeln, siehe `item_set_mismatch`/`attachment_set_mismatch`).
 */
export async function rotateVaultKey(
    ask: Uint8Array,
    vaultId: string,
    oldVk: Uint8Array,
    items: Array<{ itemId: string; blob: Uint8Array }>,
    attachments: Array<{ attachmentId: string; itemId: string; blob: Uint8Array }> = [],
): Promise<RotationResult> {
    const newVk = randomBytes(KEY_LENGTH)
    const newVkBlob = await encryptToEnvelope(ask, newVk, aadVaultKey(vaultId))

    const reencrypted: Array<{ itemId: string; blob: Uint8Array }> = []
    for (const item of items) {
        const plaintext = await decryptItem(oldVk, vaultId, item.itemId, item.blob)
        const blob = await encryptItem(newVk, vaultId, item.itemId, plaintext)
        reencrypted.push({ itemId: item.itemId, blob })
    }

    const reencryptedAttachments: Array<{ attachmentId: string; blob: Uint8Array }> = []
    for (const attachment of attachments) {
        const plaintext = await decryptAttachment(oldVk, vaultId, attachment.itemId, attachment.attachmentId, attachment.blob)
        const blob = await encryptAttachment(newVk, vaultId, attachment.itemId, attachment.attachmentId, plaintext)
        reencryptedAttachments.push({ attachmentId: attachment.attachmentId, blob })
    }

    return { newVk, newVkBlob, items: reencrypted, attachments: reencryptedAttachments }
}

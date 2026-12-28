import { base64ToBytes, base64UrlToBytes, bytesToBase64, bytesToBase64Url, bytesToUtf8, utf8ToBytes } from './encoding'
import { decryptEnvelope, encryptToEnvelope, EnvelopeError } from './aesgcm'
import { hkdfSha256 } from './hkdf'
import { randomBytes } from './random'

/**
 * Biometrische Entsperrung für die Browser-Erweiterung, analog zu
 * `android-passvault-next/.../data/BiometricUnlockManager.kt`: Statt des Master-Passworts
 * bestätigt der Nutzer nur noch die Plattform-Biometrie (Windows Hello / Touch ID / Android-
 * Fingerabdruck über einen gepaarten Chrome-Browser). Es gibt in der Web-Plattform kein zur
 * Android-Keystore-Hardware äquivalentes API, das beliebige Erweiterungsdaten direkt an eine
 * Biometrie-Prüfung bindet — der korrekte Web-Ersatz dafür ist die WebAuthn-`prf`-Extension
 * (CTAP2 `hmac-secret`): Ein über den Plattform-Authenticator angelegtes Credential liefert bei
 * jeder erfolgreichen (biometrisch verifizierten) Nutzung denselben, nur diesem Gerät/Credential
 * bekannten 32-Byte-Wert zurück ("PRF-Output"), aus dem hier per HKDF-SHA256 ein
 * AES-256-GCM-Schlüssel abgeleitet wird, der das Master-Passwort lokal verschlüsselt (nicht MK
 * selbst, da `unlock()` ohnehin ab dem Passwort neu startet — kein Krypto-Pfad muss dafür
 * geändert werden). Ohne erneute Biometrie-Bestätigung liefert der Authenticator nie denselben
 * PRF-Output zurück, der gespeicherte Envelope bleibt also ohne ihn unentschlüsselbar.
 *
 * Unterstützung ist nicht garantiert (ältere Betriebssysteme/Browser ohne `hmac-secret`) — wird
 * beim Einrichten erkannt (`prf.enabled` fehlt in den Extension-Ergebnissen) und dann klar
 * gemeldet, statt eine kaputte, immer fehlschlagende Entsperrung anzulegen.
 */

const RP_NAME = 'PassVault Next'
/** Fester Anwendungs-Salt für die PRF-Auswertung (keine geheime Komponente, nur Domain-Trennung). */
const PRF_EVAL_SALT = utf8ToBytes('passvault-next-ext-biometric-unlock:v1')
const HKDF_INFO = 'passvault-ext-biometric-unlock:v1'
const AAD_PREFIX = 'passvault-ext-biometric-unlock:v1|'

export interface BiometricUnlockRecord {
    credentialIdB64u: string
    /** Zufälliges HKDF-Salt (nicht geheim, nur Domain-Trennung zwischen Installationen). */
    hkdfSaltB64: string
    /** AES-256-GCM-Envelope (Version+Nonce+Ciphertext+Tag, Base64) des Master-Passworts. */
    envelopeB64: string
    userId: string
}

export class BiometricUnlockUnavailableError extends Error {}

/** Ob dieses Gerät/dieser Browser überhaupt einen Plattform-Authenticator (Biometrie/PIN) hat. */
export async function isPlatformAuthenticatorAvailable(): Promise<boolean> {
    if (typeof PublicKeyCredential === 'undefined') return false
    try {
        return await PublicKeyCredential.isUserVerifyingPlatformAuthenticatorAvailable()
    } catch {
        return false
    }
}

function extractPrfOutput(credential: PublicKeyCredential): Uint8Array {
    const extensionResults = credential.getClientExtensionResults() as {
        prf?: { enabled?: boolean; results?: { first?: ArrayBuffer } }
    }
    const first = extensionResults.prf?.results?.first
    if (!first) {
        throw new BiometricUnlockUnavailableError(
            'Dieses Gerät oder dieser Browser unterstützt die für die biometrische Entsperrung nötige WebAuthn-PRF-Erweiterung nicht.',
        )
    }
    return new Uint8Array(first)
}

async function derivePrfKey(prfOutput: Uint8Array, hkdfSalt: Uint8Array): Promise<Uint8Array> {
    return hkdfSha256(prfOutput, hkdfSalt, HKDF_INFO, 32)
}

/**
 * Legt ein neues Plattform-Authenticator-Credential an und verschlüsselt damit `password`.
 * Muss aus einem Popup-/Optionsseiten-Kontext mit echter Nutzer-Geste aufgerufen werden
 * (WebAuthn verlangt das) — nicht aus dem Hintergrund-Service-Worker (dort existiert `navigator.
 * credentials` nicht, kein DOM in einem MV3-Service-Worker).
 */
export async function enrollBiometricUnlock(userId: string, password: string): Promise<BiometricUnlockRecord> {
    const challenge = randomBytes(32)
    const userHandle = randomBytes(16)

    let credential: Credential | null
    try {
        credential = await navigator.credentials.create({
            publicKey: {
                rp: { name: RP_NAME },
                user: { id: userHandle as BufferSource, name: userId, displayName: userId },
                challenge: challenge as BufferSource,
                pubKeyCredParams: [
                    { type: 'public-key', alg: -7 }, // ES256
                    { type: 'public-key', alg: -257 }, // RS256
                ],
                authenticatorSelection: {
                    authenticatorAttachment: 'platform',
                    residentKey: 'required',
                    userVerification: 'required',
                },
                extensions: { prf: { eval: { first: PRF_EVAL_SALT } } } as AuthenticationExtensionsClientInputs,
                timeout: 60_000,
            },
        })
    } catch (error) {
        throw new BiometricUnlockUnavailableError(
            error instanceof Error ? error.message : 'Biometrisches Credential konnte nicht angelegt werden.',
        )
    }
    if (!credential || !('rawId' in credential)) {
        throw new BiometricUnlockUnavailableError('Biometrisches Credential konnte nicht angelegt werden.')
    }
    const publicKeyCredential = credential as PublicKeyCredential
    const prfOutput = extractPrfOutput(publicKeyCredential)

    const hkdfSalt = randomBytes(16)
    const key = await derivePrfKey(prfOutput, hkdfSalt)
    const aad = AAD_PREFIX + userId
    const envelope = await encryptToEnvelope(key, utf8ToBytes(password), aad)

    return {
        credentialIdB64u: bytesToBase64Url(new Uint8Array(publicKeyCredential.rawId)),
        hkdfSaltB64: bytesToBase64(hkdfSalt),
        envelopeB64: bytesToBase64(envelope),
        userId,
    }
}

/**
 * Fragt die Biometrie erneut ab und entschlüsselt das hinterlegte Master-Passwort. Wirft
 * {@link BiometricUnlockUnavailableError}, wenn der Nutzer abbricht oder die Prüfung fehlschlägt
 * — der Aufrufer fällt dann auf die normale Passwort-Eingabe zurück.
 */
export async function unlockWithBiometrics(record: BiometricUnlockRecord): Promise<string> {
    const challenge = randomBytes(32)

    let assertion: Credential | null
    try {
        assertion = await navigator.credentials.get({
            publicKey: {
                challenge: challenge as BufferSource,
                allowCredentials: [{ id: base64UrlToBytes(record.credentialIdB64u) as BufferSource, type: 'public-key' }],
                userVerification: 'required',
                extensions: { prf: { eval: { first: PRF_EVAL_SALT } } } as AuthenticationExtensionsClientInputs,
                timeout: 60_000,
            },
        })
    } catch (error) {
        throw new BiometricUnlockUnavailableError(
            error instanceof Error ? error.message : 'Biometrische Entsperrung wurde abgebrochen.',
        )
    }
    if (!assertion || !('getClientExtensionResults' in assertion)) {
        throw new BiometricUnlockUnavailableError('Biometrische Entsperrung ist fehlgeschlagen.')
    }
    const prfOutput = extractPrfOutput(assertion as PublicKeyCredential)

    const hkdfSalt = base64ToBytes(record.hkdfSaltB64)
    const key = await derivePrfKey(prfOutput, hkdfSalt)
    const aad = AAD_PREFIX + record.userId

    try {
        const plaintext = await decryptEnvelope(key, base64ToBytes(record.envelopeB64), aad)
        return bytesToUtf8(plaintext)
    } catch (error) {
        if (error instanceof EnvelopeError) {
            throw new BiometricUnlockUnavailableError('Biometrische Entsperrung ist fehlgeschlagen — bitte mit Master-Passwort entsperren.')
        }
        throw error
    }
}

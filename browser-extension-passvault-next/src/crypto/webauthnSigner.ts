import { cborEncode, type CborValue } from './cbor'
import { concatBytes } from './encoding'

/**
 * WebAuthn-Schlüsselerzeugung, COSE-Key-Encoding und Signaturerstellung nach
 * docs/crypto-spec.md Abschnitt 12.1/12.5.2: ES256 (COSE-Alg `-7`, ECDSA mit P-256/SHA-256) ist
 * der einzige in dieser Extension unterstützte Algorithmus (EdDSA ist auf Android vorgesehen,
 * siehe Abschnitt 12.6, aber für die Browser-Erweiterung bewusst nicht in Scope dieser
 * Implementierung — WebCrypto unterstützt in verbreiteten Browsern kein natives Ed25519 für
 * `sign`/`verify` ohne Flags, ES256 ist universell unterstützt und deckt die weit überwiegende
 * Mehrheit real existierender Relying-Party-Implementierungen ab).
 *
 * Schlüssel werden während der aktiven Nutzung (Signieren) als nicht-extrahierbare `CryptoKey`
 * importiert (Abschnitt 11) — extrahierbar ist der private Schlüssel nur für den einmaligen
 * Moment der Erzeugung, um ihn für die verschlüsselte Ablage als PKCS#8 zu exportieren (danach
 * wird der rohe Puffer gewiped, siehe `background/passkeySession.ts`).
 */

export const COSE_ALG_ES256 = -7

export interface GeneratedKeyPair {
    privateKeyPkcs8: Uint8Array
    publicKeySpki: Uint8Array
    publicKeyCose: Uint8Array
}

/** Erzeugt ein neues ES256/P-256-Schlüsselpaar und exportiert beide Teile (12.5.2, Registrierung). */
export async function generateEs256KeyPair(): Promise<GeneratedKeyPair> {
    const keyPair = await crypto.subtle.generateKey(
        { name: 'ECDSA', namedCurve: 'P-256' },
        true,
        ['sign', 'verify'],
    )
    const privateKeyPkcs8 = new Uint8Array(await crypto.subtle.exportKey('pkcs8', keyPair.privateKey))
    const publicKeySpki = new Uint8Array(await crypto.subtle.exportKey('spki', keyPair.publicKey))
    const publicKeyJwk = await crypto.subtle.exportKey('jwk', keyPair.publicKey)
    if (!publicKeyJwk.x || !publicKeyJwk.y) {
        throw new Error('Öffentlicher Schlüssel enthält keine EC-Koordinaten.')
    }
    const publicKeyCose = encodeCoseEc2PublicKey(base64UrlJwkToBytes(publicKeyJwk.x), base64UrlJwkToBytes(publicKeyJwk.y))
    return { privateKeyPkcs8, publicKeySpki, publicKeyCose }
}

function base64UrlJwkToBytes(value: string): Uint8Array {
    const padded = value.replace(/-/g, '+').replace(/_/g, '/')
    const padLength = (4 - (padded.length % 4)) % 4
    const binary = atob(padded + '='.repeat(padLength))
    const bytes = new Uint8Array(binary.length)
    for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i)
    return bytes
}

/** COSE_Key-Encoding (RFC 9053) für einen EC2/P-256-Public-Key, wie in `attestedCredentialData` benötigt. */
export function encodeCoseEc2PublicKey(x: Uint8Array, y: Uint8Array): Uint8Array {
    const coseKey = new Map<number | string, CborValue>([
        [1, 2], // kty: EC2
        [3, COSE_ALG_ES256], // alg: ES256
        [-1, 1], // crv: P-256
        [-2, x], // x-coordinate
        [-3, y], // y-coordinate
    ])
    return cborEncode(coseKey)
}

/** Importiert einen PKCS#8-Privatschlüssel nicht-extrahierbar, nur für `sign` (Abschnitt 11). */
export async function importPrivateKeyForSigning(pkcs8: Uint8Array): Promise<CryptoKey> {
    return crypto.subtle.importKey(
        'pkcs8',
        pkcs8 as BufferSource,
        { name: 'ECDSA', namedCurve: 'P-256' },
        false,
        ['sign'],
    )
}

export async function sha256(data: Uint8Array): Promise<Uint8Array> {
    return new Uint8Array(await crypto.subtle.digest('SHA-256', data as BufferSource))
}

const AUTH_DATA_FLAG_USER_PRESENT = 0x01
const AUTH_DATA_FLAG_USER_VERIFIED = 0x04
const AUTH_DATA_FLAG_ATTESTED_CREDENTIAL_DATA = 0x40

/** Eigene AAGUID für PassVault Next (12.5.2) — identifiziert den Authenticator-Typ, nicht das Gerät. */
export const PASSVAULT_NEXT_AAGUID = new Uint8Array([
    0x70, 0x76, 0x6e, 0x65, 0x78, 0x74, 0x30, 0x30, 0x62, 0x72, 0x6f, 0x77, 0x73, 0x65, 0x72, 0x31,
])

function signCountToBytes(signCount: number): Uint8Array {
    const buffer = new Uint8Array(4)
    new DataView(buffer.buffer).setUint32(0, signCount, false)
    return buffer
}

/**
 * Baut `authenticatorData` (WebAuthn Level 2, §6.1) für eine Registrierung (inkl.
 * `attestedCredentialData`) — `rpIdHash` ist SHA-256 über `rp_id` (UTF-8).
 */
export function buildAuthenticatorDataForCreation(
    rpIdHash: Uint8Array,
    signCount: number,
    credentialId: Uint8Array,
    publicKeyCose: Uint8Array,
): Uint8Array {
    const flags = new Uint8Array([
        AUTH_DATA_FLAG_USER_PRESENT | AUTH_DATA_FLAG_USER_VERIFIED | AUTH_DATA_FLAG_ATTESTED_CREDENTIAL_DATA,
    ])
    const credentialIdLength = new Uint8Array(2)
    new DataView(credentialIdLength.buffer).setUint16(0, credentialId.length, false)

    return concatBytes(
        rpIdHash,
        flags,
        signCountToBytes(signCount),
        PASSVAULT_NEXT_AAGUID,
        credentialIdLength,
        credentialId,
        publicKeyCose,
    )
}

/** Baut `authenticatorData` für eine Assertion (ohne `attestedCredentialData`). */
export function buildAuthenticatorDataForAssertion(rpIdHash: Uint8Array, signCount: number): Uint8Array {
    const flags = new Uint8Array([AUTH_DATA_FLAG_USER_PRESENT | AUTH_DATA_FLAG_USER_VERIFIED])
    return concatBytes(rpIdHash, flags, signCountToBytes(signCount))
}

/** Baut das `attestationObject` (CBOR, `fmt: "none"` — Selbst-Attestation, siehe Modul-Kommentar oben). */
export function buildNoneAttestationObject(authData: Uint8Array): Uint8Array {
    const attestationObject = new Map<number | string, CborValue>([
        ['fmt', 'none'],
        ['attStmt', new Map<number | string, CborValue>()],
        ['authData', authData],
    ])
    return cborEncode(attestationObject)
}

/**
 * Signiert `authenticatorData || clientDataHash` mit dem (nicht-extrahierbaren) privaten
 * ECDSA-Schlüssel und liefert die Signatur DER-kodiert (WebAuthn/ASN.1-Vorgabe) — WebCrypto liefert
 * ECDSA-Signaturen im `raw`-Format (r || s, je 32 Byte für P-256), das hier konvertiert wird.
 */
export async function signWebauthnData(privateKey: CryptoKey, authenticatorData: Uint8Array, clientDataHash: Uint8Array): Promise<Uint8Array> {
    const signedData = concatBytes(authenticatorData, clientDataHash)
    const rawSignature = new Uint8Array(
        await crypto.subtle.sign({ name: 'ECDSA', hash: 'SHA-256' }, privateKey, signedData as BufferSource),
    )
    return rawEcdsaSignatureToDer(rawSignature)
}

/** Entfernt führende Null-Bytes, behält aber ein führendes `0x00`, falls das höchste Bit sonst als negativ gelesen würde. */
function toUnsignedDerInteger(bytes: Uint8Array): Uint8Array {
    let offset = 0
    while (offset < bytes.length - 1 && bytes[offset] === 0) offset++
    const trimmed = bytes.slice(offset)
    if ((trimmed[0] ?? 0) & 0x80) {
        return concatBytes(new Uint8Array([0]), trimmed)
    }
    return trimmed
}

function derInteger(value: Uint8Array): Uint8Array {
    const content = toUnsignedDerInteger(value)
    return concatBytes(new Uint8Array([0x02, content.length]), content)
}

/** r || s (je 32 Byte, P-256) → ASN.1 DER `SEQUENCE { INTEGER r, INTEGER s }`. */
export function rawEcdsaSignatureToDer(rawSignature: Uint8Array): Uint8Array {
    const half = rawSignature.length / 2
    const r = rawSignature.slice(0, half)
    const s = rawSignature.slice(half)
    const body = concatBytes(derInteger(r), derInteger(s))
    return concatBytes(new Uint8Array([0x30, body.length]), body)
}

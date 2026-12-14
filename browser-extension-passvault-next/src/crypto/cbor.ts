import { concatBytes } from './encoding'

/**
 * Minimaler CBOR-Encoder (RFC 8949) — nur die Teilmenge, die für COSE-Keys (Abschnitt 12.5.2) und
 * WebAuthn-Attestation-Objekte benötigt wird: unsigned/negative Integer, Byte-Strings, Text-
 * Strings, Booleans, Arrays sowie Maps mit Integer- oder Text-Keys in der vom Aufrufer
 * vorgegebenen Reihenfolge (deterministisch, da WebAuthn/COSE keine CBOR-"canonical ordering"
 * über generische Encoder voraussetzt, solange Encoder und Decoder sich einig sind — hier reicht
 * das für unseren eigenen, selbst erzeugten und selbst gelesenen Blobs völlig aus; es handelt
 * sich nicht um einen allgemeinen CBOR-Encoder für Fremddaten).
 */

export type CborValue =
    | number
    | boolean
    | Uint8Array
    | string
    | CborValue[]
    | Map<number | string, CborValue>

function encodeHead(majorType: number, length: number): Uint8Array {
    if (length < 24) {
        return new Uint8Array([(majorType << 5) | length])
    }
    if (length < 0x100) {
        return new Uint8Array([(majorType << 5) | 24, length])
    }
    if (length < 0x10000) {
        return new Uint8Array([(majorType << 5) | 25, length >> 8, length & 0xff])
    }
    return new Uint8Array([
        (majorType << 5) | 26,
        (length >>> 24) & 0xff,
        (length >>> 16) & 0xff,
        (length >>> 8) & 0xff,
        length & 0xff,
    ])
}

export function cborEncode(value: CborValue): Uint8Array {
    if (typeof value === 'number') {
        if (Number.isInteger(value) && value >= 0) {
            return encodeHead(0, value)
        }
        if (Number.isInteger(value) && value < 0) {
            return encodeHead(1, -value - 1)
        }
        throw new Error('CBOR-Encoder unterstützt nur ganzzahlige Zahlen.')
    }
    if (typeof value === 'boolean') {
        return new Uint8Array([value ? 0xf5 : 0xf4])
    }
    if (value instanceof Uint8Array) {
        return concatBytes(encodeHead(2, value.length), value)
    }
    if (typeof value === 'string') {
        const bytes = new TextEncoder().encode(value)
        return concatBytes(encodeHead(3, bytes.length), bytes)
    }
    if (Array.isArray(value)) {
        const head = encodeHead(4, value.length)
        const items = value.map((entry) => cborEncode(entry))
        return concatBytes(head, ...items)
    }
    if (value instanceof Map) {
        const head = encodeHead(5, value.size)
        const entries: Uint8Array[] = []
        for (const [key, entryValue] of value.entries()) {
            entries.push(cborEncode(key), cborEncode(entryValue))
        }
        return concatBytes(head, ...entries)
    }
    throw new Error('CBOR-Encoder: nicht unterstützter Werttyp.')
}

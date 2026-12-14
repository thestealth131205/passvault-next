/**
 * Speicherhygiene nach docs/crypto-spec.md Abschnitt 11: Schlüsselmaterial wird als `Uint8Array`
 * gehalten (nicht als String, da JS-Strings unveränderlich und nicht gezielt überschreibbar sind)
 * und nach Gebrauch mit Nullen überschrieben, bevor die Referenz freigegeben wird. Best-Effort —
 * die JS-Engine kann Kopien angelegt haben, die davon nicht betroffen sind, aber das verkürzt das
 * Zeitfenster, in dem Schlüsselmaterial im Heap steht.
 *
 * Browser-Extension-spezifisch (Abschnitt 11, letzter Punkt): Wo immer möglich werden
 * AES-GCM-Schlüssel direkt beim Import als nicht-extrahierbare `CryptoKey`-Objekte
 * (`extractable: false`) gehalten — siehe `aesgcm.ts::importAesKey()`. Der rohe `Uint8Array` des
 * Schlüssels existiert dann nur für die kurze Dauer zwischen Ableitung/Entschlüsselung und dem
 * `importKey()`-Aufruf und wird direkt danach hier gewiped.
 */
export function wipe(...buffers: Array<Uint8Array | undefined | null>): void {
    for (const buffer of buffers) {
        if (buffer) {
            buffer.fill(0)
        }
    }
}

/**
 * Speicherhygiene nach docs/crypto-spec.md Abschnitt 11: Schlüsselmaterial wird als
 * `Uint8Array` gehalten (nicht als String, da JS-Strings unveränderlich und nicht gezielt
 * überschreibbar sind) und nach Gebrauch mit Nullen überschrieben, bevor die Referenz
 * freigegeben wird. Best-Effort — die JS-Engine kann Kopien angelegt haben, die davon nicht
 * betroffen sind, aber das verkürzt das Zeitfenster, in dem Schlüsselmaterial im Heap steht.
 */
export function wipe(...buffers: Array<Uint8Array | undefined | null>): void {
    for (const buffer of buffers) {
        if (buffer) {
            buffer.fill(0)
        }
    }
}

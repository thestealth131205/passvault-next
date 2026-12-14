import { readFileSync } from 'node:fs'
import { fileURLToPath, URL } from 'node:url'
import { defineConfig } from 'vite'
import webExtension from 'vite-plugin-web-extension'

const manifestPath = fileURLToPath(new URL('./manifest.json', import.meta.url))

/**
 * Vite-Setup für die PassVault-Next-Browser-Erweiterung (Manifest V3, Chrome/Brave/Edge).
 *
 * `vite-plugin-web-extension` liest `manifest.json` im Projekt-Root, bündelt den darin
 * referenzierten Service Worker (`src/background/index.ts`), das Content-Script
 * (`src/content/index.ts`) sowie die HTML-Einstiegspunkte für Popup und Optionsseite jeweils als
 * eigenständige ES-Module-Bundles — passend zu MV3, wo der Hintergrund-Kontext ausschließlich ein
 * Service Worker sein darf (kein persistenter Background-Page-Kontext wie unter Manifest V2 mehr).
 *
 * `hash-wasm` lädt sein WASM-Modul zur Laufzeit nach — die CSP in `manifest.json`
 * (`'wasm-unsafe-eval'`) ist dafür in MV3 explizit erforderlich, da WebAssembly.instantiate sonst
 * von der Standard-Extension-CSP blockiert wird.
 */
export default defineConfig({
    resolve: {
        alias: {
            '@': fileURLToPath(new URL('./src', import.meta.url)),
        },
    },
    plugins: [
        webExtension({
            manifest: () => JSON.parse(readFileSync(manifestPath, 'utf-8')),
            browser: 'chrome',
            watchFilePaths: ['manifest.json'],
        }),
    ],
    build: {
        outDir: 'dist',
        emptyOutDir: true,
        target: 'es2022',
        sourcemap: true,
    },
})

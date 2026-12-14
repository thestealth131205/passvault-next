# nextcloud-passvault-next

Nextcloud Server App (App-ID `passvault_next`), PHP/OCP-AppFramework.

## Aktueller Stand

### Backend (PHP)

Echte (keine Mock-)Endpunkte für Registrierung, Login, Master-Passwort-Wechsel, Tresor- und
Item-CRUD sowie VK-Rotation nach `docs/crypto-spec.md` Abschnitt 4–8, plus vollständigem
Datenbankschema nach Abschnitt 10:

- `appinfo/info.xml`, `appinfo/routes.php` — App-Metadaten und Routen (inkl. Seiten-Route `/`).
- `lib/AppInfo/Application.php` — Bootstrap-Klasse, registriert den Navigationseintrag.
- `lib/Controller/PageController.php` — liefert `templates/main.php` aus, mountet das Vue-Frontend.
- `lib/Controller/AuthController.php` — `GET /api/v1/auth/params`,
  `POST /api/v1/auth/register`, `POST /api/v1/auth/login`,
  `POST /api/v1/auth/change-password`.
- `lib/Controller/VaultController.php` — Tresore anlegen/auflisten/löschen, VK-Rotation.
- `lib/Controller/ItemController.php` — Tresor-Einträge anlegen/auflisten/aktualisieren/löschen.
- `lib/Service/CryptoService.php` — serverseitiger Argon2id-Hash über den Auth Key (AK) via
  `ext-sodium`, zentrale Envelope-Decoder.
- `lib/Db/` — `Account`/`Vault`/`Item` Entities + Mapper.
- `lib/Migration/Version000000Date20261214000000.php` — legt `passvault_accounts`,
  `passvault_vaults`, `passvault_items`, `passvault_attachments` an (Attachment-Endpunkte folgen
  mit dem Import-/Anhang-Flow).

Alle Endpunkte verlangen eine gültige Nextcloud-Authentifizierung (Session/App-Password) — die
PassVault-eigene Master-Passwort-Prüfung ist eine zusätzliche, unabhängige Sicherheitsschicht
darüber, kein Ersatz dafür.

### Frontend (Vue 3 + TypeScript)

Vollständiger clientseitiger Krypto-Stack und UI unter `src/`, alle Primitive exakt nach
`docs/crypto-spec.md` v1 implementiert — der Server sieht nie Master-Passwort, MK, AK (im
Klartext dauerhaft), AWK, ASK, VK oder Tresor-Inhalte:

- `src/crypto/` — `argon2.ts` (Argon2id via `hash-wasm`), `hkdf.ts` (WebCrypto HKDF-SHA256),
  `aesgcm.ts` (WebCrypto AES-256-GCM + Envelope-Kodierung Abschnitt 7), `keyHierarchy.ts`
  (High-Level-Operationen: Registrierung, Login-Entschlüsselung, Passwort-Wechsel, Item-
  Ver-/Entschlüsselung, VK-Rotation), `memory.ts` (Speicherhygiene Abschnitt 11),
  `passwordGenerator.ts` (CSPRNG-basierter Passwortgenerator für die UI).
- `src/api/` — typisierter HTTP-Client (`@nextcloud/axios`) gegen die PHP-Endpunkte oben.
- `src/stores/` — Pinia-Stores: `session.ts` (Registrierung/Entsperren/Sperren/Passwort-Wechsel,
  hält ASK/VK ausschließlich im Arbeitsspeicher, nie in `localStorage`), `vault.ts`
  (Tresor-/Item-CRUD inkl. automatischer VK-Rotation bei `vk_rotation_required`).
- `src/views/` — `RegisterView.vue`, `UnlockView.vue`, `VaultLayout.vue` (Tresor-Sidebar +
  Eintragsliste).
- `src/components/` — `ItemCard.vue`, `ItemEditorDialog.vue`, `ChangePasswordDialog.vue`.
- `templates/main.php` + `lib/Controller/PageController.php` — mounten `#passvault-next`.

Build-Tooling: Vite über `@nextcloud/vite-config`, Komponenten aus `@nextcloud/vue`.

Setup lokal:

```bash
composer dump-autoload   # PHP-Autoloader für OCA\PassvaultNext\
npm install               # Frontend-Abhängigkeiten (nicht automatisch ausgeführt)
npm run build              # nur auf explizite Anweisung, erzeugt js/ und css/
```

App-Ordner nach `nextcloud/apps/passvault_next` verlinken/kopieren, über
`occ app:enable passvault_next` aktivieren (führt die Migration automatisch aus).

Noch offen: Attachment-Endpunkte, Import-Flow. Android und Browser-Erweiterung sind eigene,
noch nicht begonnene Bauschritte.

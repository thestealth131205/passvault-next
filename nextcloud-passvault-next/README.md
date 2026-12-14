# nextcloud-passvault-next

Nextcloud Server App (App-ID `passvault_next`), PHP/OCP-AppFramework.

## Aktueller Stand

Grundgerüst mit echten (keine Mock-)Endpunkten für Registrierung, Login und
Master-Passwort-Wechsel nach `docs/crypto-spec.md` Abschnitt 4–6, plus vollständigem
Datenbankschema nach Abschnitt 10:

- `appinfo/info.xml`, `appinfo/routes.php` — App-Metadaten und Routen.
- `lib/AppInfo/Application.php` — Bootstrap-Klasse.
- `lib/Controller/AuthController.php` — `GET /api/v1/auth/params`,
  `POST /api/v1/auth/register`, `POST /api/v1/auth/login`,
  `POST /api/v1/auth/change-password`.
- `lib/Service/CryptoService.php` — serverseitiger Argon2id-Hash über den Auth Key (AK) via
  `ext-sodium`, Envelope-Längenprüfung.
- `lib/Db/` — `Account`/`AccountMapper`, `Vault`/`VaultMapper`.
- `lib/Migration/Version000000Date20261214000000.php` — legt `passvault_accounts`,
  `passvault_vaults`, `passvault_items`, `passvault_attachments` an (Items/Attachments bereits
  vollständig nach Abschnitt 10 geschemat, zugehörige CRUD-Endpunkte folgen mit dem Vault-/Item-
  und Import-Flow-Schritt).

Alle Endpunkte verlangen eine gültige Nextcloud-Authentifizierung (Session/App-Password) — die
PassVault-eigene Master-Passwort-Prüfung ist eine zusätzliche, unabhängige Sicherheitsschicht
darüber, kein Ersatz dafür.

Setup lokal: `composer dump-autoload` im Verzeichnis ausführen (kein Composer-Paket als
Abhängigkeit nötig, nur der Autoloader für `OCA\PassvaultNext\`), App-Ordner nach
`nextcloud/apps/passvault_next` verlinken/kopieren, über `occ app:enable passvault_next`
aktivieren (führt die Migration automatisch aus).

Noch offen: Vue3+TS-Frontend (`src/`), Vault-/Item-CRUD-Endpunkte, Import-Flow.

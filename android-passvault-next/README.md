# android-passvault-next

Android-App (Kotlin + Jetpack Compose) für PassVault Next.

## Struktur

- `crypto/` — Argon2id (`argon2kt`), HKDF-SHA256 (BouncyCastle), AES-256-GCM (`javax.crypto`),
  Envelope-Kodierung und Schlüssel-Hierarchie exakt nach `../docs/crypto-spec.md`. Spiegelt
  `nextcloud-passvault-next/src/crypto/` 1:1 in Kotlin.
- `api/` — Retrofit-Client gegen die Nextcloud-API (`nextcloud-passvault-next/appinfo/routes.php`),
  HTTP-Basic-Auth mit Nextcloud-Benutzername + App-Passwort.
- `data/` — `CredentialsStore` (verschlüsselte Ablage der Nextcloud-Zugangsdaten),
  `SessionManager` (Schlüsselmaterial nur im Prozessspeicher, Abschnitt 11 der Krypto-Spec),
  `VaultRepository` (Tresor-/Item-CRUD inkl. automatischer VK-Rotation).
- `ui/` — Jetpack-Compose-Bildschirme (Server-Setup, Registrierung, Entsperren, Tresor-Liste,
  Eintrag-Editor, Passwort-Wechsel) + Navigationsgraph.
- `autofill/` — System-Autofill-Service: erkennt Formularfelder, matched Domains ausschließlich
  clientseitig gegen bereits entschlüsselte Einträge.
- `credentials/` — Credential-Manager-Provider für Passwort-Credentials. Passkey-/WebAuthn-Krypto
  ist laut Abschnitt 12 der Krypto-Spezifikation ausdrücklich noch nicht Teil dieses Projekts.

## Bauen

Wird nur auf explizite Anweisung gebaut (`./gradlew assembleDebug`), nicht automatisch nach jeder
Änderung.

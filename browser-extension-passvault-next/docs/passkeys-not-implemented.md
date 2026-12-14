# Passkey-/WebAuthn-Unterstützung — bewusst noch nicht implementiert

Status: **dokumentierte Entscheidung, keine TODO-Lücke.**

Die Browser-Erweiterung (`browser-extension-passvault-next/`) enthält in dieser Version keinen
WebAuthn-Credential-Provider (kein `navigator.credentials` Override, kein
`PasswordCredential`/`PublicKeyCredential`-Interception, keine eigene WebAuthn-RP-Logik).

## Warum nicht einfach "mit implementieren"

`docs/crypto-spec.md`, Abschnitt 12, hält Passkey-Provider-Krypto ausdrücklich außerhalb der
Spezifikation v1:

> **Passkey-Provider-Krypto** (Android Credential Manager, WebAuthn in der Browser-Erweiterung) —
> nutzt eigene, von WebAuthn vorgegebene Schlüsseltypen (meist ES256/EdDSA), die nicht Teil dieser
> Master-Key-Hierarchie sind. Eigene Dokumentation folgt mit Schritt 3/4 des Bauplans.

Die in Abschnitt 3 beschriebene Schlüssel-Hierarchie (MK → AK/AWK → ASK → VK → Item) ist komplett
auf symmetrische AES-256-GCM-Envelopes zugeschnitten. Passkeys benötigen stattdessen asymmetrische
Schlüsselpaare (meist ES256 nach P-256 oder EdDSA), eine eigene Relying-Party-Bindung an Origin/RP
ID, eine Signatur-Counter-Semantik und ein eigenes Speicherformat für private Schlüssel — das sind
andere kryptografische Primitive und ein anderes Bedrohungsmodell als die Tresor-Verschlüsselung in
Abschnitt 7. Diese Dinge "schnell nebenbei" in die bestehende Hierarchie zu pressen, ohne sie
sauber zu spezifizieren (Schlüsselableitung, AAD-Bindung, Speicherformat, Rotation), würde exakt
der in `CLAUDE.md` verbotenen Praxis von unvollständigen Platzhalter-Implementierungen entsprechen.

## Was stattdessen vorbereitet ist

- Die Tresor-Eintrag-Struktur (`ItemPlaintext` in `src/crypto/constants.ts`) ist bewusst generisch
  genug, um später ein `passkey`-Feld pro Eintrag aufzunehmen, ohne das bestehende Schema zu
  brechen (additive Schema-Versionierung, siehe `schemaVersion`).
- Die MV3-`manifest.json` fordert aktuell keine Berechtigungen, die für einen
  WebAuthn-Credential-Provider nötig wären (z. B. `identity` oder plattformspezifische
  CredMan-Bridges) — das hält die angeforderten Rechte minimal, bis diese Funktion tatsächlich
  spezifiziert und gebaut wird.
- Die Android-App trifft an derselben Stelle (Android Credential Manager / Passkey-Provider) exakt
  dieselbe Entscheidung, aus denselben Gründen — siehe die entsprechende Dokumentation dort, sobald
  Schritt 3 des Bauplans (Android-App) umgesetzt wird.

## Wann das nachgezogen wird

Laut `CLAUDE.md`, Abschnitt "Geplante Reihenfolge", folgt eine eigene Krypto-Spezifikation für
Passkeys mit einem späteren Schritt, bevor hier Code dafür entsteht — nicht umgekehrt. Bis dahin
bleibt dieses Dokument der einzige Ort, der sich mit dem Thema befasst.

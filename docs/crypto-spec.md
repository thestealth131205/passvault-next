# Krypto-Spezifikation — PassVault Next

Status: **verbindlich, v1**. Diese Spezifikation ist die einzige Quelle der Wahrheit für alle
kryptografischen Operationen in PassVault Next. Alle drei Teilprojekte
(`nextcloud-passvault-next`, `android-passvault-next`, `browser-extension-passvault-next`)
implementieren exakt das hier beschriebene Verhalten — identische Parameter, identische
Byte-Layouts, identische Info-Strings. Abweichungen zwischen Plattformen sind ein Bug.

Änderungen an Parametern (Argon2id-Kosten, Schlüssellängen, Info-Strings) erfordern eine neue
Versionsnummer (siehe Abschnitt 9, Krypto-Agilität) und dürfen niemals bestehende, gespeicherte
Daten unlesbar machen.

## 0. Zero-Knowledge-Grundprinzip

Der Nextcloud-Server sieht zu keinem Zeitpunkt:

- das Master-Passwort im Klartext oder in einer Form, aus der es sich praktikabel ableiten ließe,
- den Master Key (MK) oder davon abgeleitete Verschlüsselungs-Schlüssel,
- Tresor-Inhalte (Zugangsdaten, Notizen, TOTP-Secrets, Dateianhänge) im Klartext.

Der Server speichert ausschließlich: Salt-Werte, KDF-Parameter, eine serverseitige
Authentifizierungs-Prüfsumme (kein Schlüsselmaterial) und verschlüsselte Blobs (Ciphertext +
Nonce + Tag + unverschlüsselte, nicht-sensitive Metadaten wie `item_id`, `vault_id`,
`updated_at`). Tabelle mit der vollständigen Aufstellung: Abschnitt 10.

Schlüsselrotation beim Passwort-Wechsel darf nie den gesamten Tresor neu verschlüsseln müssen —
das wird durch die in Abschnitt 3 beschriebene Schlüssel-Hierarchie (Key Wrapping) erreicht.

## 1. Primitive & Bibliotheken je Plattform

Um konsistentes Verhalten über PHP, Kotlin und TypeScript sicherzustellen, wird **libsodium**
als primäre Quelle für Argon2id vorgeschrieben (wo nativ verfügbar), AES-256-GCM wird über die
jeweilige **nativ in der Plattform eingebaute** AEAD-Implementierung bezogen (alle drei
Plattformen haben eine):

| Primitive | PHP (Nextcloud) | Kotlin (Android) | TypeScript (Browser-Extension) |
|---|---|---|---|
| Argon2id | `sodium_crypto_pwhash()` (ext-sodium, Core seit PHP 7.2) mit `SODIUM_CRYPTO_PWHASH_ALG_ARGON2ID13` | `argon2kt` (com.lambdapioneer.argon2kt) — Referenzimplementierung, Argon2id-Modus | `hash-wasm` (`argon2id()`) — WASM-Build der Argon2-Referenzimplementierung |
| AES-256-GCM | `openssl_encrypt`/`openssl_decrypt` mit `aes-256-gcm` (ext-openssl) | `javax.crypto.Cipher` mit `"AES/GCM/NoPadding"`, 256-Bit-Schlüssel | WebCrypto `SubtleCrypto.encrypt/decrypt` mit `{ name: "AES-GCM" }` |
| HKDF-SHA256 | `hash_hkdf()` (ext-hash, Core seit PHP 7.1.2) | BouncyCastle `HKDFBytesGenerator` (Digest SHA-256) — BC ist auf Android bereits Teil der Plattform-Crypto-Provider | WebCrypto `SubtleCrypto.deriveBits` mit `{ name: "HKDF", hash: "SHA-256" }` |
| CSPRNG | `random_bytes()` | `java.security.SecureRandom` | WebCrypto `crypto.getRandomValues()` |
| Konstant-Zeit-Vergleich | `hash_equals()` | `java.security.MessageDigest.isEqual()` | eigene Konstant-Zeit-Vergleichsfunktion (keine nativ in WebCrypto; einfache XOR-Akkumulation über gleich lange Byte-Arrays) |

Begründung: Keine Eigenimplementierung kryptografischer Primitive auf irgendeiner Plattform.
Jede Zeile oben referenziert eine extern geprüfte, breit eingesetzte Implementierung.

## 2. Parametertabelle (v1)

| Parameter | Wert |
|---|---|
| Argon2id — Speicher (`m`) | 65536 KiB (64 MiB) |
| Argon2id — Iterationen (`t`) | 3 |
| Argon2id — Parallelität (`p`) | 4 |
| Argon2id — Output-Länge | 32 Byte |
| Argon2id — Salt-Länge | 16 Byte, zufällig, pro Benutzerkonto einmalig erzeugt |
| HKDF — Hash | SHA-256 |
| HKDF — Output-Länge je Ableitung | 32 Byte |
| AES-256-GCM — Schlüssellänge | 32 Byte (256 Bit) |
| AES-256-GCM — Nonce-Länge | 12 Byte (96 Bit), pro Verschlüsselungsvorgang frisch per CSPRNG erzeugt, niemals wiederverwendet |
| AES-256-GCM — Tag-Länge | 16 Byte (128 Bit), vom AEAD-Primitive an den Ciphertext angehängt |
| Account Symmetric Key (ASK) | 32 Byte, zufällig, einmalig bei Registrierung erzeugt |
| Vault Key (VK) | 32 Byte, zufällig, einmalig je Tresor erzeugt |
| Recovery Key (RK) | 32 Byte, zufällig, einmalig bei Aktivierung der Account-Wiederherstellung erzeugt |

Diese Parameter gelten für `kdfVersion = 1`. Die Argon2id-Kosten (64 MiB / 3 Iterationen /
Parallelität 4) sind so gewählt, dass die Ableitung auf einem Mittelklasse-Android-Gerät unter
~1,5 s bleibt, während sie Offline-Angriffe gegen gestohlene Salt+Hash-Paare deutlich
verteuert. Die Parameter werden pro Benutzerkonto serverseitig mitgespeichert (nicht
hart-codiert), damit sie bei Bedarf pro Konto angehoben werden können, ohne bestehende Konten zu
brechen (siehe Abschnitt 9).

## 3. Schlüssel-Hierarchie

```
Master-Passwort (verlässt nie das Gerät)
        │
        │  Argon2id(password, user_salt, m=65536, t=3, p=4) → 32 Byte
        ▼
   Master Key (MK)                                   ── verlässt nie das Gerät
        │
        ├── HKDF-Expand(MK, info="passvault-next/auth-key/v1", L=32)
        │         ▼
        │   Auth Key (AK) ── an Server gesendet (über TLS) zum Login,
        │                     Server speichert NUR Argon2id(AK) (siehe Abschnitt 5)
        │
        └── HKDF-Expand(MK, info="passvault-next/wrap-key/v1", L=32)
                  ▼
           Account Wrap Key (AWK)
                  │  AES-256-GCM.encrypt(AWK, ASK, AAD="account-key|v1|<user_id>")
                  ▼
           verschlüsselter ASK-Blob ── beim Server gespeichert
                  │  (nach Entschlüsselung mit AWK auf dem Client)
                  ▼
           Account Symmetric Key (ASK) ── verlässt nie das Gerät
                  │  AES-256-GCM.encrypt(ASK, VK, AAD="vault-key|v1|<vault_id>")
                  ▼
           verschlüsselter VK-Blob je Tresor ── beim Server gespeichert
                  │
                  ▼
           Vault Key (VK) ── verlässt nie das Gerät
                  │  AES-256-GCM.encrypt(VK, item_plaintext, AAD="item|v1|<vault_id>|<item_id>")
                  ▼
           verschlüsselter Tresor-Eintrag ── beim Server gespeichert
```

Warum diese Indirektionsstufen (MK → AWK → ASK → VK → Item) statt direkter Verschlüsselung mit MK:

- **Passwort-Wechsel ohne Neuverschlüsselung des Tresors:** Ändert sich das Master-Passwort,
  ändert sich nur MK → AK → AWK. Es muss lediglich der ASK-Blob neu mit dem neuen AWK verpackt
  werden (ein einziger AES-GCM-Vorgang). VK und alle Tresor-Einträge bleiben unverändert.
- **Mehrere Tresore / zukünftiges Teilen:** ASK wrapt beliebig viele VKs. Ein einzelner Tresor
  kann perspektivisch für ein weiteres Konto freigegeben werden (VK wird zusätzlich mit dem ASK
  des Empfängers verpackt), ohne dass andere Tresore oder das Hauptkonto betroffen sind.
- **Kompromittierung eines Tresors begrenzt den Schaden:** Ein geleakter VK entschlüsselt nur
  dessen Einträge, nicht das gesamte Konto.

AK und AWK werden **nicht** aus derselben HKDF-Ableitung bezogen — unterschiedliche `info`-Strings
stellen sicher, dass aus dem serverseitig bekannten AK (siehe Abschnitt 5) kein Rückschluss auf
AWK möglich ist (HKDF mit unterschiedlichem `info` erzeugt kryptografisch unabhängige Outputs aus
demselben PRK).

## 4. Registrierung (Client-Ablauf)

1. Client erzeugt `user_salt` (16 Byte CSPRNG).
2. Client berechnet `MK = Argon2id(password, user_salt, m=65536, t=3, p=4, L=32)`.
3. Client berechnet `AK = HKDF-Expand(MK, "passvault-next/auth-key/v1", 32)`.
4. Client berechnet `AWK = HKDF-Expand(MK, "passvault-next/wrap-key/v1", 32)`.
5. Client erzeugt `ASK` (32 Byte CSPRNG) und `nonce_ask` (12 Byte CSPRNG).
6. Client verschlüsselt: `(ciphertext_ask, tag_ask) = AES-256-GCM.encrypt(AWK, nonce_ask, ASK, AAD="account-key|v1|<user_id>")`.
7. Client erzeugt einen initialen Default-Tresor: `VK` (32 Byte CSPRNG), `nonce_vk` (12 Byte
   CSPRNG), `(ciphertext_vk, tag_vk) = AES-256-GCM.encrypt(ASK, nonce_vk, VK, AAD="vault-key|v1|<vault_id>")`.
8. Client sendet an den Server (über TLS, einmalig bei Registrierung):
   `user_salt`, `kdfVersion=1`, `kdfParams={m:65536,t:3,p:4}`, `AK` (siehe Abschnitt 5 — der
   Server hasht `AK` serverseitig nochmal, bevor er es speichert), den verschlüsselten ASK-Blob
   (`nonce_ask || ciphertext_ask || tag_ask`, Base64), den verschlüsselten VK-Blob für den
   Default-Tresor.
9. `MK`, `AK` (im Klartext), `AWK`, `ASK`, `VK` verlassen den Client-Speicher nach Abschluss des
   Vorgangs (werden aus dem Speicher entfernt, sobald sie nicht mehr benötigt werden — siehe
   Abschnitt 11 zur Speicherhygiene).

## 5. Login

Der Server kennt `AK` serverseitig **nicht im Klartext**, sondern nur einen zweiten Hash davon
(„Double Hashing", analog zum Vorgehen etablierter Zero-Knowledge-Passwortmanager): Dadurch führt
selbst eine vollständige Kompromittierung der Server-Datenbank nicht direkt zu einem Wert, mit dem
sich ein Angreifer als Benutzer ausgeben könnte, ohne weiteres Offline-Cracking zu betreiben — und
dieser Wert ist dabei vollständig getrennt vom Schlüsselmaterial, das Tresordaten entschlüsseln
kann (AWK/ASK/VK sind aus `AK` wegen unterschiedlicher HKDF-`info`-Strings nicht ableitbar, selbst
wenn `AK` kompromittiert würde).

Server-seitig gespeichert wird: `server_auth_hash = Argon2id(AK, server_salt, m=65536, t=3, p=1,
L=32)` mit einem **separaten**, serverseitig erzeugten `server_salt` (nicht mit `user_salt`
identisch — andere Kostendimension, da Argon2id hier nur als generische Passwort-Hash-Funktion
für einen bereits hochentropischen 32-Byte-Wert dient; `p=1` reicht hierfür, der eigentliche
Offline-Schutz kommt bereits aus Schritt 2/3 clientseitig).

Ablauf:

1. Client fragt `user_salt`, `kdfVersion`, `kdfParams` für die eingegebene E-Mail/Benutzerkennung
   beim (unauthentifizierten) Endpunkt ab.
2. Client berechnet `MK` und `AK` wie in Abschnitt 4, Schritte 2–3.
3. Client sendet `AK` über TLS an den Login-Endpunkt.
4. Server berechnet `Argon2id(AK, server_salt, ...)` und vergleicht konstant-zeitig mit dem
   gespeicherten `server_auth_hash`. Bei Übereinstimmung: Session/Token ausstellen (siehe
   Nextcloud-OCP-Session-Mechanismen — Details dazu in der Nextcloud-App-Dokumentation, nicht Teil
   dieser Krypto-Spezifikation).
5. Server liefert dem Client die verschlüsselten Blobs (ASK-Blob, VK-Blobs aller Tresore des
   Benutzers, verschlüsselte Tresor-Einträge).
6. Client entschlüsselt lokal: `AWK` aus `MK` ableiten → `ASK` entschlüsseln → je Tresor `VK`
   entschlüsseln → Einträge entschlüsseln.

## 6. Master-Passwort-Wechsel

1. Client leitet mit dem **alten** Passwort `MK_old`, `AWK_old` ab und entschlüsselt damit den
   aktuell gespeicherten ASK-Blob → erhält `ASK` (bleibt unverändert).
2. Client leitet mit dem **neuen** Passwort `MK_new`, `AK_new`, `AWK_new` ab (ggf. mit neuem
   `user_salt`, falls das Passwort gewechselt statt nur rotiert wird — empfohlen: neuer Salt bei
   jedem Passwort-Wechsel).
3. Client verschlüsselt `ASK` neu mit `AWK_new` (neue Nonce!) → neuer ASK-Blob.
4. Client sendet `AK_new`, neuen `user_salt`, neuen ASK-Blob an den Server; Server ersetzt
   `server_auth_hash` durch `Argon2id(AK_new, server_salt_new, ...)` (ebenfalls neuer
   `server_salt`).
5. VK-Blobs und alle Tresor-Einträge bleiben **unverändert** — das ist der ganze Sinn der
   Indirektion aus Abschnitt 3.

Dieser Ablauf muss serverseitig atomar sein (ASK-Blob und `server_auth_hash` zusammen ersetzen,
nicht einzeln) — sonst entsteht ein inkonsistenter Zwischenzustand, in dem sich der Benutzer zwar
mit dem neuen Passwort anmelden könnte, aber den alten (jetzt unentschlüsselbaren) ASK-Blob
bekäme, oder umgekehrt. Transaktionale Umsetzung ist Aufgabe der Nextcloud-App
(Datenbank-Transaktion um beide Schreiboperationen), nicht dieser Spezifikation — hier nur als
Sicherheits-Invariante festgehalten.

## 7. Verschlüsselungsformat für Tresor-Einträge

Jeder verschlüsselte Blob (ASK-Blob, VK-Blob, Item-Blob, Dateianhang) wird in folgendem
binären Envelope kodiert, bevor er Base64-codiert in JSON-APIs transportiert bzw. in der
Datenbank gespeichert wird:

```
Byte 0           : Envelope-Version (0x01 für dieses Dokument, v1)
Byte 1..12       : Nonce (12 Byte)
Byte 13..N-16    : Ciphertext
Byte N-16..N     : GCM-Tag (16 Byte)
```

(„N" = Gesamtlänge des Envelopes. Viele AES-GCM-Implementierungen — WebCrypto, OpenSSL mit
`openssl_encrypt`/`$tag`-Parameter, `javax.crypto.Cipher` — hängen den Tag bereits intern an den
Ciphertext an bzw. liefern ihn getrennt; die Spezifikation schreibt vor, ihn **immer** an Position
`N-16..N` zu platzieren, unabhängig davon, wie die jeweilige Plattform-API ihn zurückgibt.)

Klartext-Struktur eines Tresor-Eintrags (vor Verschlüsselung, UTF-8-JSON):

```json
{
  "schemaVersion": 1,
  "title": "Beispiel GmbH",
  "username": "max.mustermann@example.com",
  "password": "…",
  "url": "https://example.com/login",
  "notes": "…",
  "totpSecret": "…",
  "customFields": [ { "label": "…", "value": "…", "sensitive": true } ]
}
```

Dieses JSON wird als Ganzes mit `VK` verschlüsselt — es gibt keine feldweise Verschlüsselung in
v1. Serverseitig unverschlüsselt bleiben ausschließlich: `item_id`, `vault_id`, `created_at`,
`updated_at`, Envelope-Version und Blob-Länge — niemals Titel, URL/Domain, Benutzername oder
Passwort. Folge: Domain-Matching für Autofill (Android Autofill-Service,
Browser-Extension-Formularerkennung) geschieht **ausschließlich clientseitig** nach
Entschlüsselung aller Einträge, nicht serverseitig — bewusster Trade-off zugunsten von
Zero-Knowledge gegenüber einem serverseitigen Index.

### Additional Authenticated Data (AAD)

Jede AES-256-GCM-Operation bindet über AAD den Kontext ein, in dem der Ciphertext gültig ist:

| Blob-Typ | AAD |
|---|---|
| ASK-Blob | `"account-key\|v1\|" + user_id` |
| VK-Blob | `"vault-key\|v1\|" + vault_id` |
| Tresor-Eintrag | `"item\|v1\|" + vault_id + "\|" + item_id` |
| Dateianhang | `"attachment\|v1\|" + vault_id + "\|" + item_id + "\|" + attachment_id` |

Die AAD wird nicht mitverschlüsselt, aber bei der Entschlüsselung geprüft — stimmt sie nicht mit
dem erwarteten Kontext überein (z. B. weil ein Blob aus einem anderen Tresor oder einem fremden
Konto untergeschoben wurde), schlägt die GCM-Authentifizierung fehl und die Entschlüsselung wird
verworfen. Das verhindert, dass ein Server (oder ein Angreifer mit Schreibzugriff auf die
Datenbank) einen gültig verschlüsselten Blob aus Kontext A in Kontext B einspielen kann, selbst
wenn (hypothetisch) derselbe Schlüssel beide Kontexte verschlüsseln würde.

## 8. Nonce-Disziplin

- Jede Verschlüsselung erzeugt eine **frische** 96-Bit-Nonce per CSPRNG — niemals Zähler,
  niemals Wiederverwendung über Updates eines Eintrags hinweg (jede Änderung eines Tresor-Eintrags
  erzeugt eine neue Nonce, auch wenn der Schlüssel VK gleich bleibt).
- Zufalls-Nonces mit 96 Bit unter demselben Schlüssel sind laut NIST SP 800-38D bis zu ca. 2^32
  Verschlüsselungen mit vernachlässigbarem Kollisionsrisiko sicher. Praktische Nutzung eines
  einzelnen VK (Einträge eines Tresors) bleibt um Größenordnungen darunter.
- Dennoch: Als harte Obergrenze gilt pro VK ein Limit von **2^20 Verschlüsselungsvorgängen**
  (konservativ, weit unter der kryptografischen Grenze). Die Nextcloud-App zählt
  Verschlüsselungsvorgänge je VK (Metadatenfeld, serverseitig als einfacher Zähler) und erzwingt
  bei Erreichen des Limits eine VK-Rotation (neuer VK wird erzeugt, alle Einträge des Tresors
  client-seitig mit dem neuen VK neu verschlüsselt, alter VK verworfen). In der Praxis bei
  privater Passwort-Tresor-Nutzung praktisch nie relevant, aber als Invariante festgehalten statt
  stillschweigend vorausgesetzt.

## 9. Krypto-Agilität / Versionierung

Jeder Benutzer hat serverseitig gespeichert: `kdfVersion` (aktuell `1`) und `kdfParams`
(`m`, `t`, `p` — erlaubt zukünftig pro Konto höhere Kosten ohne Breaking Change). Jeder Blob trägt
sein Envelope-Byte (Abschnitt 7) als Verschlüsselungs-Versionsnummer.

Erhöht sich `kdfVersion` künftig (z. B. v2 mit geänderten Argon2id-Parametern oder einem anderen
KDF), gilt:

- Bestehende Konten bleiben auf ihrer `kdfVersion`, bis der Benutzer sein Master-Passwort das
  nächste Mal ändert (Abschnitt 6) — dann wird automatisch auf die aktuell empfohlene Version
  migriert.
- Alle drei Clients (PHP-Server als Datenhalter, Android, Browser-Extension) müssen beim
  Lesen jede unterstützte `kdfVersion` korrekt verarbeiten können; es gibt keine globale
  Zwangs-Migration, die alle Benutzer gleichzeitig beträfe.
- Info-Strings (Abschnitt 3) enthalten explizit `/v1` — eine neue Ableitungs-Semantik bekommt
  einen neuen Info-String (`/v2`), niemals eine stille Änderung des bestehenden.

## 10. Was der Server speichert — vollständige Aufstellung

| Server speichert | Server speichert NICHT |
|---|---|
| `user_salt`, `server_salt`, `kdfVersion`, `kdfParams` | Master-Passwort in jeglicher Form, aus der es ableitbar wäre |
| `server_auth_hash` (= Argon2id über `AK`, niemals `AK` selbst dauerhaft) | `AK`, `MK`, `AWK`, `ASK`, `VK` — keines dieser Schlüsselmaterialien je dauerhaft, nur `AK` transient während der TLS-Session beim Login |
| ASK-Blob (verschlüsselt), VK-Blobs (verschlüsselt) | ASK, VK im Klartext |
| Tresor-Einträge als verschlüsselte Blobs | Titel, Benutzername, Passwort, URL, Notizen, TOTP-Secret im Klartext |
| `item_id`, `vault_id`, `created_at`, `updated_at`, Envelope-Version, Blob-Länge | Serverseitiger Such-/Domain-Index über Tresor-Inhalte |
| Dateianhänge als verschlüsselte Blobs | Dateianhänge im Klartext |

## 11. Speicherhygiene (clientseitig)

Alle Zwischenwerte (`MK`, `AK`, `AWK`, `ASK`, `VK`, entschlüsselte Klartexte) werden nach
Gebrauch aktiv aus dem Speicher entfernt, sobald die jeweilige Plattform das zulässt:

- **PHP**: Serverseitig existiert ohnehin keines dieser Werte dauerhaft (siehe Abschnitt 10) —
  `AK` liegt nur für die Dauer der Login-Request-Verarbeitung im Prozessspeicher und wird nicht
  geloggt (auch nicht in Fehler-/Debug-Logs — explizit beim Logging-Setup der Nextcloud-App zu
  beachten).
- **Android (Kotlin)**: Schlüsselmaterial in `ByteArray` halten (nicht `String`, da Strings im
  JVM-Heap nicht zuverlässig überschreibbar sind durch String-Interning/Immutabilität);
  nach Gebrauch `ByteArray` mit `java.util.Arrays.fill(array, 0)` überschreiben, bevor die
  Referenz freigegeben wird.
- **Browser-Extension (TypeScript)**: Schlüsselmaterial als `Uint8Array` halten, nicht als
  String; wo möglich `crypto.subtle`-`CryptoKey`-Objekte mit `extractable: false` verwenden,
  damit der private Schlüsselwert dem JS-Kontext gar nicht erst als auslesbarer Wert vorliegt
  (relevant v. a. für `AWK`/`ASK` während einer aktiven Session im Extension-Hintergrund-Worker).
  Nach `chrome.alarms`-gesteuertem Session-Timeout wird der komplette In-Memory-Schlüsselzustand
  verworfen, nicht nur als "gesperrt" markiert.

Dies ist eine Best-Effort-Maßnahme (Garbage Collection in JVM/JS-Engines lässt sich nicht
vollständig kontrollieren), aber reduziert das Zeitfenster, in dem Schlüsselmaterial im Speicher
durch einen Debugger, Core-Dump oder eine Speicher-Schwachstelle in einer anderen Komponente
derselben Plattform extrahierbar wäre.

## 12. Ausdrücklich außerhalb dieser Spezifikation

- **2FA/TOTP für den Login-Vorgang selbst** (nicht zu verwechseln mit TOTP-Secrets, die *als
  Tresor-Inhalt* nach Abschnitt 7 gespeichert werden) — eigene Dokumentation
  (`docs/security-and-2fa.md`, noch zu schreiben).
- **Passkey-Provider-Krypto** (Android Credential Manager, WebAuthn in der Browser-Extension) —
  nutzt eigene, von WebAuthn vorgegebene Schlüsseltypen (meist ES256/EdDSA), die nicht Teil
  dieser Master-Key-Hierarchie sind. Eigene Dokumentation folgt mit Schritt 3/4 des Bauplans.
- **Tresor-Freigabe zwischen mehreren Konten (Sharing)** — die Hierarchie in Abschnitt 3 ist
  dafür vorbereitet (VK kann an mehrere ASKs verpackt werden), die konkreten API-Abläufe dafür
  sind aber nicht Teil von v1.
- **Account-Wiederherstellung (Recovery Kit)** — grundsätzlich vorgesehen (ein zusätzlicher,
  einmalig angezeigter `Recovery Key`, der ASK alternativ zu AWK verpackt), aber Details (Format
  des Recovery-Codes, UX) werden erst beim Nextcloud-App-Grundgerüst (Schritt 2) ausgearbeitet,
  nicht hier vorab spezifiziert, um keine Annahmen zu treffen, die später zur API nicht passen.

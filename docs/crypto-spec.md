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
  "customFields": [ { "label": "…", "value": "…", "sensitive": true } ],
  "createdAt": 1797732540000,
  "updatedAt": 1797732540000
}
```

`createdAt`/`updatedAt` (Unix-Zeit in Millisekunden, optional) sind Anlege- und letzter
Änderungszeitpunkt des Eintrags, Einzelheiten in Abschnitt 18.1.

`totpSecret` ist der Schlüssel für Zwei-Faktor-Codes (Base32 oder `otpauth://totp/…`-Link,
leer = kein TOTP), Einzelheiten in Abschnitt 19.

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

### 7.1 Eintrags-Kategorien

Das Klartext-JSON eines Tresor-Eintrags trägt ein optionales Feld `category` mit einem der Werte
`"app"`, `"website"`, `"passkey"`, `"pin"`, `"note"`. Es ist — wie alle anderen Felder — Teil des
mit `VK` verschlüsselten Blobs; der Server erfährt die Kategorie eines Eintrags nicht.

- **Abwärtskompatibilität:** Fehlt `category` oder hat sie einen unbekannten Wert, leiten Clients
  sie ab: `url` beginnt mit `androidapp://` oder ist eine Google-Export-URL
  `android://<Zertifikats-Hash>@<paket>/` → `"app"`, sonst `"website"`. Bestandseinträge
  brauchen daher keine Migration, `schemaVersion` bleibt `1`.
- **CSV-Import:** Google-Export-URLs `android://<hash>@<paket>/` werden beim Import in
  `androidapp://<paket>` umgeschrieben (der Zertifikats-Hash wird verworfen; er wird für den
  Abgleich nach Abschnitt 17 nicht verwendet). Hat eine CSV-Zeile mehr Felder als die Kopfzeile
  (Google setzt App-Namen mit Komma nicht in Anführungszeichen), werden die überzähligen Felder
  wieder zum Titel zusammengefügt — genau so viele, bis an der URL-Position eine URL mit Schema
  (`xyz://`) steht; danach noch überzählige Felder gehören zur Notiz, sofern diese die letzte
  Spalte ist. Ist keine eindeutige Reparatur möglich, bleibt die Zeile unverändert.
- **Erhalt beim Schreiben:** Jeder Client, der einen Eintrag aktualisiert, muss `category`
  unverändert mitschreiben (kein stilles Verwerfen unbekannter/neuer Felder).
- **Pins und Notizen** nutzen dieselbe Struktur: `password` enthält bei `"pin"` die PIN,
  `notes` den (beliebig langen) Freitext, strukturierte Zusatzangaben wie Telefonnummer,
  Bankname, Kontonummer oder IBAN liegen in `customFields` (`sensitive: true` für Werte, die in
  der UI verdeckt angezeigt werden sollen). `url`/`username` bleiben dort in der Regel leer.
- **Autofill** (Android, Browser-Erweiterung) bietet ausschließlich Einträge der Kategorien
  `"app"` und `"website"` an.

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
  Referenz freigegeben wird. Ausnahme: Bei aktivierter dauerhafter Entsperrung werden `ASK`/`VK`
  zusätzlich Keystore-geschützt auf dem Gerät abgelegt (Abschnitt 16).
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

## 12. Passkey-Krypto-Spezifikation (Zero-Knowledge)

### 12.1 Ziel & Sicherheitsmodell

**Zero-Knowledge:** Server/Sync-Endpunkte speichern ausschließlich verschlüsselte Chiffretexte,
Nonces/Salts und unkritische Metadaten (z. B. `credential_id`, `rp_id`, Zeitstempel,
Versionszähler). Weder private Schlüssel noch das Master-Passwort/Recovery-Secret verlassen
unverschlüsselt das Endgerät.

**Domain Separation:** Jeder abgeleitete Schlüssel und jede AEAD-Verschlüsselung bindet den
Einsatzzweck (`info` bei HKDF sowie AAD bei AEAD) fest an den Kontext (`passkey-blob-v1`, `rp_id`,
`credential_id`).

**Kein unnötiger Klartext-Export:** Private Schlüssel werden im Speicher nur solange im Klartext
gehalten, wie für die Signatur (Assertion) oder Registrierung (Attestation/Key-Generierung)
zwingend nötig, und danach explizit genullt/verworfen (vgl. Abschnitt 11).

### 12.2 Schlüsselhierarchie & KDF

**12.2.1 Root-Schlüssel (Gerät/Benutzer).** Aus dem Master-Secret (Master-Passwort + User-Salt,
oder optionalem Recovery-Key) wird ein Master Encryption Key (`MEK`, 256 Bit) abgeleitet:

- Algorithmus: Argon2id (speicherhart, schützt gegen GPU/ASIC-Brute-Force).
- Parameter-Richtwerte (konfigurierbar über Felder im Vault-Header):
  - `memory_kib`: 65536 (64 MiB) bis 131072 (128 MiB), je nach Plattform, mit Timeout-Schutz
  - `iterations`: 3
  - `parallelism`: 4
  - `salt`: 16–32 Bytes CSPRNG-Zufallswert pro Vault/Account
  - `output_length`: 32 Bytes (256 Bit)

**12.2.2 Zweistufige Envelope-Verschlüsselung (empfohlen).** Statt alle Passkeys direkt mit dem
`MEK` zu verschlüsseln, nutzt jeder Passkey einen eigenen Per-Credential Data Encryption Key
(`DEK`, 256 Bit):

1. **DEK erzeugen:** Für jedes neue WebAuthn-Credential werden 32 Zufallsbytes (`DEK`) generiert.
2. **KEK ableiten:** Aus `MEK` wird per HKDF-SHA256 ein Key Encryption Key (`KEK`) abgeleitet
   (`IKM = MEK`, `salt = wrap_salt` [16 Bytes Zufall pro Credential-Wrap],
   `info = "passkey-vault:v1:dek-wrap"`).
3. **DEK verschlüsseln:** `DEK` wird mit `KEK` via XChaCha20-Poly1305 (192-Bit-Nonce, zufällig,
   kein Nonce-Reuse-Risiko) verschlüsselt. AES-256-GCM ist als Fallback zulässig, aber dann
   strikt einmaliger 96-Bit-Nonce pro Schlüssel (Zähler statt Zufall).
4. **Passkey-Payload verschlüsseln:** Das Credential-Objekt (inkl. privatem Schlüssel) wird mit
   dem `DEK` via XChaCha20-Poly1305 verschlüsselt.

Vorteil: Bei Metadaten-Updates oder Re-Wrapping muss nicht zwingend der gesamte
Credential-Inhalt neu ver-/entschlüsselt werden; einzelne Credentials lassen sich sauber
rotieren oder widerrufen.

### 12.3 Speicherformat (Vault & Credential-Blob)

**12.3.1 Vault-Header (Sync-Metadaten auf Account-/Vault-Ebene):**

```json
{
  "spec_version": 1,
  "vault_id": "uuid-v4",
  "kdf": {
    "alg": "argon2id",
    "memory_kib": 65536,
    "iterations": 3,
    "parallelism": 4,
    "salt_b64": "<16-32 bytes base64url>"
  },
  "key_verifier": {
    "alg": "xchacha20-poly1305",
    "nonce_b64": "<24 bytes base64url>",
    "ciphertext_b64": "<encrypted known constant 'PASSKEY_VAULT_V1_OK' + tag>"
  }
}
```

`key_verifier` ermöglicht sofortige Prüfung, ob das entsperrte `MEK` korrekt ist, ohne erst alle
Credentials durchprobieren zu müssen.

**12.3.2 Verschlüsseltes Passkey-Objekt (Sync-Einheit pro Credential):**

```json
{
  "version": 1,
  "credential_id_b64u": "<base64url WebAuthn credential id>",
  "rp_id": "example.com",
  "user_handle_b64u": "<base64url user.id>",
  "user_name": "user@example.com",
  "user_display_name": "Max Mustermann",
  "alg": -7,
  "created_at": "2026-12-14T20:00:00Z",
  "updated_at": "2026-12-14T20:00:00Z",
  "revoked": false,
  "sync_meta": {
    "revision": 1,
    "device_id": "android-pixel-9-pro",
    "deleted": false
  },
  "wrapped_dek": {
    "alg": "xchacha20-poly1305",
    "wrap_salt_b64": "<16 bytes base64url>",
    "nonce_b64": "<24 bytes base64url>",
    "ciphertext_b64": "<encrypted 32-byte DEK + auth tag>"
  },
  "encrypted_secret": {
    "alg": "xchacha20-poly1305",
    "nonce_b64": "<24 bytes base64url>",
    "ciphertext_b64": "<encrypted SecretPayload JSON + auth tag>"
  }
}
```

**12.3.3 Entschlüsselter `SecretPayload`** (nur im RAM während der Operation):

```json
{
  "private_key_pkcs8_b64": "<oder JWK/raw EC/EdDSA key material>",
  "public_key_spki_b64": "<optional für schnelle Verifikation/Anzeige>",
  "sign_count": 0,
  "backup_eligible": true,
  "backup_state": true
}
```

**12.3.4 Associated Additional Data (AAD).** Beim Ver-/Entschlüsseln von `encrypted_secret` wird
ein deterministischer AAD-Byte-String übergeben, damit kein Chiffretext zwischen `credential_id`
oder `rp_id` untergeschoben werden kann:

```
AAD = UTF8("passkey-secret:v1|" + version + "|" + credential_id_b64u + "|" + rp_id)
```

**12.3.5 Kodierung der `*_b64`-Felder.** `salt_b64`, `nonce_b64`, `ciphertext_b64` und
`wrap_salt_b64` (Vault-Header, `wrapped_dek`, `encrypted_secret`) werden als base64url nach
RFC 4648 §5 **ohne Padding** geschrieben. Leser müssen zusätzlich Standard-Base64 (mit/ohne
Padding) akzeptieren und dürfen dabei keine Zeichen stillschweigend überspringen — ein lückenhaft
dekodierter Wert (z. B. 23- statt 24-Byte-Nonce) muss als Fehler enden. Die Felder des
`SecretPayload` (`private_key_pkcs8_b64`, `public_key_spki_b64`) bleiben Standard-Base64.

### 12.4 Synchronisation, Konflikte & Recovery

**12.4.1 Sync-Ablauf:**

1. **Pull:** Client lädt geänderte/neue Encrypted-Passkey-Blobs ab `last_sync_cursor` (inkl.
   Tombstones `deleted: true`).
2. **Decrypt & Merge:** Client entsperrt `MEK` (aus Biometrie-/Session-Cache im RAM oder
   Passwort-Eingabe) und entschlüsselt betroffene Blobs.
3. **Push:** Neue/geänderte Credentials werden lokal verschlüsselt und als JSON-Blob hochgeladen.

**12.4.2 Konfliktbehandlung & `sign_count`:**

- Metadaten/Löschungen: Last-Write-Wins auf Basis von (`revision`, `updated_at`) mit Tombstone
  (`deleted: true`), damit gelöschte Passkeys auf anderen Geräten nicht als „Zombie-Einträge"
  wiederkehren.
- `sign_count` (WebAuthn Signature Counter): Bei Sync-Konflikten zwischen Android und
  Browser-Extension wird immer das Maximum (`max(local.sign_count, remote.sign_count)`)
  übernommen und vor dem nächsten Signieren erhöht, um falsche Clone-Warnungen durch
  synchronisierte Multi-Device-Nutzung zu vermeiden.

**12.4.3 Recovery-Key & Schlüsselrotation:**

- Recovery-Schlüssel: Zusätzlich zum Master-Passwort wird ein separater 256-Bit-Recovery-Key
  generiert, der ebenfalls ein `MEK` (bzw. einen Recovery-`KEK`) ableitet und die `DEK`s
  (bzw. `MEK`) abgesichert vorhält — konsistent mit dem in Abschnitt 12 offen gelassenen
  Recovery-Kit-Konzept.
- Passwortwechsel: Erzeugt neuen `salt` und `key_verifier` im Vault-Header und wrappt alle
  `DEK`s neu (`wrapped_dek`), ohne zwingend alle `encrypted_secret`-Payloads neu zu generieren.

### 12.5 Integration in Android & Browser-Extension

**12.5.1 Android (`CredentialProviderService`/Credential Manager):**

- Lokaler Cache: verschlüsselte Blobs lokal halten (Room/SQLite oder App-Storage); `MEK` nur
  zeitlich begrenzt/gesperrt im Speicher halten, geschützt durch Android Keystore +
  `BiometricPrompt` (`CryptoObject`/Auth-gebundener Schlüssel).
- Signieren (`GetCredential`): `rp_id` und `clientDataHash` prüfen, passenden Passkey anhand
  `rp_id`/`allowCredentials` auswählen, `SecretPayload` im RAM entschlüsseln,
  WebAuthn-Signatur (ES256/EdDSA, konfigurierter COSE-Algorithmus) erzeugen, sensiblen Puffer
  sofort überschreiben.
- Registrieren (`CreateCredential`): neues Schlüsselpaar erzeugen, Attestation/Response
  aufbauen, `DEK` erzeugen, `SecretPayload` verschlüsseln, lokal speichern, in Sync-Queue
  einreihen.
- **Wer fragt an?** Vor jeder Schlüsseloperation (und vor dem Biometrie-Scan) wird der Aufrufer
  bestimmt, nie aus dem Request-JSON übernommen:
  - *Browser*: Credential Manager liefert die Web-Origin nur, wenn Paketname **und**
    SHA-256-Fingerabdruck des Signaturzertifikats in der gebündelten Liste
    `res/raw/privileged_browsers.json` stehen (Kopie von Googles
    `https://www.gstatic.com/gpm-passkeys-privileged-apps/apps.json`; bei neuen Browsern
    aktualisieren). Danach gilt die WebAuthn-Regel: Host der Origin gleich `rp_id` oder
    Subdomain davon, nur `https`. Ein Browser baut `clientDataJSON` selbst und übergibt dessen
    Hash (`clientDataHash`) — signiert wird dann genau über diesen Hash. Die Antwort
    (Registrierung wie Anmeldung) enthält trotzdem immer ein `clientDataJSON`; Chromium ersetzt
    es durch sein eigenes Objekt. Vor dem Zurückgeben wird jede Signatur zusätzlich gegen
    `public_key_spki_b64` geprüft.
  - *Registrierungs-Antwort*: Chromium-Browser (Chrome, Brave, Edge) lesen die
    `RegistrationResponseJSON` mit `MakeCredentialResponseFromValue`
    (`components/webauthn/json/value_conversions.cc`). Pflicht sind dort neben `id`, `rawId`,
    `type`, `response.attestationObject`, `response.transports` und `clientExtensionResults`
    auch `response.authenticatorData` (byte-gleich mit der `authData` im `attestationObject`),
    `response.publicKeyAlgorithm` (gleich dem `alg` im COSE-Key, hier `-7`) und bei ES256/EdDSA
    `response.publicKey` (SPKI/DER, gleich dem aus dem COSE-Key berechneten Schlüssel). Fehlt
    eines oder weicht ab, verwirft Chromium die Antwort mit `NotReadableError` („An unknown error
    occurred while talking to the credential manager"). Googles androidx-Hilfsklasse
    `AuthenticatorAttestationResponse` liefert diese drei Felder nicht und reicht daher nicht.
  - *Native App*: Origin ist `android:apk-key-hash:<base64url(sha256(zertifikat))>`. Die App
    muss in `https://<rp_id>/.well-known/assetlinks.json` mit Paketname, Zertifikats-Fingerabdruck
    und der Relation `delegate_permission/common.get_login_creds` (oder `handle_all_urls`)
    eingetragen sein (Digital Asset Links). Ohne diesen Nachweis wird abgebrochen. Positive
    Prüfungen werden für die Laufzeit des Prozesses zwischengespeichert.
  - Unbekannte Browser (Origin gesetzt, aber nicht auf der Liste) werden abgelehnt.
- Passkeys werden immer **exakt** über `rp_id` gefunden, nicht über den Domain-Abgleich aus
  Abschnitt 17: Ein Passkey für `dhl.de` funktioniert per WebAuthn-Regel auf allen Subdomains,
  ein Passkey für `login.dhl.de` dagegen nur dort — das entscheidet die Webseite beim Anlegen.
- Passkeys aus anderen Passwort-Managern (Google-Passwortmanager, Brave) lassen sich **nicht**
  importieren: Deren CSV-Export enthält nur Passwörter, die privaten Schlüssel geben sie nicht
  heraus. Pro Webseite muss einmal ein neuer Passkey mit PassVault Next angelegt werden.
- Anzeige: Die Kategorie „Passkeys" der Android-App listet zusätzlich zu Einträgen der Kategorie
  `passkey` alle gespeicherten WebAuthn-Passkeys mit ihren Klartext-Metadaten (`rp_id`,
  `user_name`, `created_at` — Abschnitt 12.3.2), tresorübergreifend. Löschen setzt einen
  Tombstone (Abschnitt 12.4.2).

**12.5.2 Browser-Extension (WebAuthn-Interception):**

- Rolle: lokaler Vault-Client mit identischem `spec_version: 1`-Format, Sync gegen dieselbe
  Nextcloud-API wie Passwort-Items.
- Strikte `rp_id`-Bindung: Vor jeder Signatur/Erstellung wird die aufrufende Origin exakt gegen
  die WebAuthn-`rpId`-Regeln validiert, damit keine Signatur auf einer falschen Domain erfolgt.
- Schlüssel-Isolation: Entschlüsselung nur im flüchtigen Arbeitsspeicher des Service
  Workers/Background-Kontexts während der Signatur, niemals persistenter Klartext in
  `chrome.storage`.

### 12.6 Modulstruktur

- `crypto/kdf.ts` / `crypto/kdf.kt` — Argon2id + HKDF-SHA256 (bestehend, erweitert um
  `passkey-vault:v1:dek-wrap`-Info-String)
- `crypto/aead.ts` / `crypto/aead.kt` — XChaCha20-Poly1305 (neu) + AES-256-GCM (bestehend) +
  AAD-Builder
- `crypto/vault_codec.ts` / `crypto/vault_codec.kt` — Serialisierung/Deserialisierung von
  Vault-Header, `wrapped_dek`, `encrypted_secret`
- `crypto/webauthn_signer.ts` / `crypto/webauthn_signer.kt` — Schlüsselgenerierung,
  COSE-Key-Encoding, Signaturerstellung (`authData || clientDataHash`)
- `sync/vault_sync.ts` / `sync/vault_sync.kt` — Delta-Sync, Tombstones, `sign_count`-Merge

## 13. Ausdrücklich außerhalb dieser Spezifikation

- **2FA/TOTP für den Login-Vorgang selbst** (nicht zu verwechseln mit TOTP-Secrets, die *als
  Tresor-Inhalt* nach Abschnitt 7 gespeichert werden) — eigene Dokumentation
  (`docs/security-and-2fa.md`, noch zu schreiben).
- **Tresor-Freigabe zwischen mehreren Konten (Sharing)** — die Hierarchie in Abschnitt 3 ist
  dafür vorbereitet (VK kann an mehrere ASKs verpackt werden), die konkreten API-Abläufe dafür
  sind aber nicht Teil von v1.
- **Konkrete Server-API-Endpunkte für Passkey-Sync** (Tabellen-Schema, REST-Routen) — werden bei
  der Implementierung in `nextcloud-passvault-next/` nach demselben Muster wie
  `AttachmentController` ergänzt, hier bewusst nicht vorab spezifiziert.
- **Account-Wiederherstellung (Recovery Kit)** — grundsätzlich vorgesehen (ein zusätzlicher,
  einmalig angezeigter `Recovery Key`, der ASK alternativ zu AWK verpackt, siehe auch 12.4.3),
  aber Details (Format des Recovery-Codes, UX) werden erst bei der Implementierung
  ausgearbeitet, nicht hier vorab spezifiziert, um keine Annahmen zu treffen, die später zur
  API nicht passen.

## 14. Optionale Komfort-Funktion: "Passwörter immer bereitstellen"

### 14.1 Problem

Standardmäßig (Zero-Knowledge, Abschnitt 7) ist die URL eines Eintrags ausschließlich Teil des
verschlüsselten `blob`. Ein Client im gesperrten Zustand (kein VK im Speicher) kann deshalb nicht
erkennen, ob für die aktuell im Browser/auf dem Gerät geöffnete Seite überhaupt ein passender
Eintrag existiert — er kann nur pauschal "gesperrt" anzeigen, nicht "1 Eintrag gefunden, zum
Anzeigen entsperren".

### 14.2 Trade-off & Opt-in

Diese Funktion ist **standardmäßig deaktiviert** und muss pro Client (Vue-Einstellungen,
Android-Einstellungen, Browser-Extension-Optionsseite) explizit aktiviert werden. Ist sie aktiv,
spiegelt der Client bei jedem `create`/`update` eines Eintrags zusätzlich die **registrable
domain** (z. B. `example.com`, nicht der volle Pfad/Query-String) unverschlüsselt in das neue
Feld `plainUrl` (Server-Spalte `passvault_items.plain_url`, max. 255 Zeichen). Ist die Funktion
deaktiviert, wird `plainUrl` leer gesendet (Server speichert `NULL`) — Felder, die mit
aktivierter Funktion gesetzt wurden, bleiben beim Deaktivieren bestehen, bis der Eintrag erneut
gespeichert wird (kein automatisches Rückwärts-Scrubbing bestehender `plain_url`-Werte).

**Bewusst akzeptiertes Metadaten-Leck:** Der Server (bzw. jeder mit DB-Zugriff) erfährt dadurch,
für welche Domains ein Nutzer Einträge besitzt — niemals Titel, Benutzername, Passwort, Notizen
oder TOTP-Secret, die bleiben ausschließlich im verschlüsselten `blob`. Das Passwort selbst bleibt
auch bei aktivierter Funktion erst nach Entsperren (Master-Passwort/Biometrie) sichtbar — die
Funktion ändert nur, *ob ein Treffer existiert*, nie den Zugriff auf dessen Inhalt.

### 14.3 API

`GET /api/v1/items/lookup?plainUrl=<domain>` (`ItemController::lookup`) — nutzerweites Matching
über alle Tresore hinweg anhand von `plain_url`, liefert ausschließlich `{itemId, vaultId}`-Paare,
niemals den Blob. Gedacht für den gesperrten Zustand der Browser-Extension/Android: vor dem
Entsperren prüfen, ob für die aktuelle Domain überhaupt ein Treffer existiert, um die passende
UI-Meldung ("1 Eintrag gefunden" vs. "keine Einträge") zu zeigen.

### 14.4 Client-Verhalten

- **Browser-Extension**: Bei jedem Tab-Wechsel/Icon-Klick fragt der Background-Kontext (sofern
  mit dem Server authentifiziert, unabhängig vom Tresor-Sperrzustand) `items/lookup` für die
  aktuelle Domain ab. Gibt es Treffer, zeigt das Popup "1 Eintrag gefunden — zum Anzeigen
  entsperren" statt "Keine Einträge vorhanden"; der eigentliche Inhalt bleibt erst nach Entsperren
  abrufbar (normaler `item#index`/Blob-Fluss, unverändert).
- **Android (Autofill-Service)**: analog — Domain-Matching gegen `plain_url` kann bereits vor
  Biometrie-/Passwort-Entsperrung erfolgen, um dem System-Autofill mitzuteilen, dass ein Eintrag
  existiert; der tatsächliche Zugangsdaten-Wert wird weiterhin erst nach Entsperren entschlüsselt
  eingefügt.

## 15. Tresor-Namen

Tresore haben einen frei wählbaren, jederzeit änderbaren Anzeigenamen. Die `vault_id` ist davon
unabhängig und bleibt beim Umbenennen unverändert — sie ist Teil aller AADs (VK-Blob, Einträge,
Anhänge), eine Änderung würde jeden Blob des Tresors ungültig machen.

- **Verschlüsselung:** `nameBlob = Envelope(AES-256-GCM, Schlüssel = ASK, Klartext = UTF-8(name),
  AAD = "vault-name|v1|" + vault_id)` im Envelope-Format aus Abschnitt 7.
- **Schlüsselwahl ASK statt VK:** Der Name gehört zur Kontoebene (wie der VK-Blob selbst) und
  muss bei einer VK-Rotation (Abschnitt 8) nicht neu verschlüsselt werden. Beim
  Master-Passwort-Wechsel (Abschnitt 6) bleibt ASK unverändert, `nameBlob` daher ebenfalls gültig.
- **Länge:** maximal 200 Zeichen Klartext; der Server lehnt Envelopes über 1024 Byte ab.
- **Speicherung:** Spalte `passvault_vaults.name_blob` (TEXT, NULL = kein Name vergeben; Clients
  zeigen dann einen Ersatznamen wie „Mein Tresor" bzw. „Tresor <ID-Präfix>" an).
- **API:** `GET /vaults` und `POST /auth/login` liefern `nameBlob` je Tresor mit;
  `POST /vaults` akzeptiert optional `nameBlob`; `PUT /vaults/{vaultId}` mit
  `{"nameBlob": "<base64>"}` benennt um (leerer String entfernt den Namen).
- **Fehlerverhalten:** Schlägt die Entschlüsselung eines `nameBlob` fehl (manipulierter Blob,
  falscher Kontext), verwerfen Clients nur den Namen und zeigen den Ersatznamen — der Tresor selbst
  bleibt nutzbar.

## 16. Dauerhafte Entsperrung (Android, optional)

### 16.1 Zweck

Android beendet den App-Prozess jederzeit, um Speicher freizugeben. Mit der reinen RAM-Haltung aus
Abschnitt 11 wäre der Tresor danach gesperrt, und Autofill könnte bis zur nächsten Passwort-Eingabe
nur „PassVault Next entsperren" anbieten. Mit der Einstellung **„Tresor dauerhaft entsperrt halten"**
(Standard: an) bietet Autofill gespeicherte Zugangsdaten jederzeit an. Ein dauerhaft laufender
Vordergrunddienst ist dafür nicht nötig: Android bindet Autofill- und Credential-Provider-Dienst
bei Bedarf selbst, und der neu gestartete Prozess stellt die Sitzung ohne Nutzerinteraktion wieder her.

### 16.2 Was auf dem Gerät abgelegt wird

| Datei (`noBackupFilesDir`) | Inhalt | Schutz |
|---|---|---|
| `persistent_session.bin` | `userId`, `userSalt`, KDF-Parameter, `ASK`, alle `VK` | AES-256-GCM, Schlüssel `passvault_next_persistent_session` im Android Keystore |
| `vault_cache.bin` | Tresor-Liste (`vkBlob`, `nameBlob`) und Item-DTOs, wie vom Server geliefert | wie oben; Item-Blobs zusätzlich weiterhin VK-verschlüsselt (Abschnitt 7) |

`MK`, `AK`, `AWK` und das Master-Passwort werden **nicht** abgelegt. Der Keystore-Schlüssel ist
nicht exportierbar und verlangt bewusst **keine** Nutzer-Authentifizierung
(`setUserAuthenticationRequired(false)`), weil die Wiederherstellung ohne UI im Hintergrund laufen muss.

### 16.3 Sicherheitsabwägung

- **Schützt gegen:** Auslesen der App-Daten außerhalb des Geräts (Backups sind per
  `allowBackup="false"` ohnehin ausgeschlossen, `noBackupFilesDir` zusätzlich), andere Apps,
  physisch ausgelesenen Speicher ohne Zugriff auf den Keystore des Geräts.
- **Schützt nicht gegen:** Personen mit dem entsperrten Gerät in der Hand, Code im App-Prozess,
  Root-Zugriff mit Keystore-Nutzung. Das entspricht der Option „Tresor nie sperren" anderer
  Passwort-Manager.
- Der Server sieht durch diese Option nichts zusätzlich; das Zero-Knowledge-Modell gegenüber dem
  Server (Abschnitt 0) bleibt unverändert.

### 16.4 Ausgleichende Biometrie-Abfragen

Auch bei dauerhaft entsperrtem Tresor gilt:

- **Neue Einträge hochladen** (Autofill-Dialog „In PassVault speichern?", Credential Manager
  „Passwort speichern", neuer Eintrag in der App) erfordert jedes Mal eine Biometrie-Bestätigung
  (ab Android 11 alternativ Geräte-PIN). Die Zugangsdaten aus dem Autofill-Dialog liegen bis dahin
  nur im Prozessspeicher, nie in Intent-Extras.
- **Passkeys anlegen und verwenden** erfordert jedes Mal einen Biometrie-Scan: Das Master-Passwort
  ist nur über einen biometrie-gebundenen Keystore-Schlüssel (`setUserAuthenticationRequired(true)`)
  zugänglich, `MEK` wird pro Operation daraus abgeleitet und danach gelöscht (Abschnitt 12).
  Eingerichtet wird das unter Einstellungen → „Biometrie für Passkeys".
- **Passwörter im Klartext anzeigen** erfordert eine Bestätigung pro App-Sitzung; diese
  Anzeige-Freigabe wird nie gespeichert.

### 16.5 Aufheben

„Sperren" in der App sowie das Abschalten der Einstellung löschen beide Dateien und den
Keystore-Schlüssel sofort. Beim Trennen der Server-Verbindung passiert dasselbe.

## 17. Abgleich von Einträgen mit Webseiten und Apps

Gilt für alle Stellen, an denen Zugangsdaten zu einem Formular gesucht werden: Android-Autofill
(Vorschläge und „Entsperren"-Hinweis), Android Credential Manager (Passwort-Anfragen), Speichern-
Dialog der Browser-Erweiterung, Autofill der Browser-Erweiterung. Der Abgleich läuft
ausschließlich auf dem Gerät gegen bereits entschlüsselte Einträge (Abschnitt 0); Referenz-
Implementierungen: `android-passvault-next/.../matching/DomainMatcher.kt` und
`browser-extension-passvault-next/src/shared/domain.ts` — beide müssen identisch bleiben.

### 17.1 Ziel des Abgleichs

- **Webseite**: Host des Dokuments, in dem das Login-Feld liegt. Auf Android ist das die
  `webDomain` des nächstgelegenen Vorfahren des Passwort- bzw. Benutzernamen-Felds (bei
  eingebetteten iFrames also die Domain des iFrames). Im Credential Manager die Origin eines
  Browsers aus der Liste in Abschnitt 12.5.1; andere Browser bekommen keine Passwörter angeboten.
- **App**: Paketname der anfragenden Activity bzw. App (nicht der Fenstertitel).

### 17.2 Regeln für Webseiten

1. Verglichen wird die **Basis-Domain**, nie die vollständige URL. Ein Eintrag
   `https://www.dhl.de/de/privatkunden.html` passt auf `dhl.de`, `www.dhl.de`, `paket.dhl.de`,
   `sso.dhl.de` usw. Pfad, Query, Port und `www.` werden ignoriert. Eine andere Top-Level-Domain
   (`dhl.com`) ist eine andere Domain.
2. Basis-Domain = letzte zwei Labels; bei mehrteiligen öffentlichen Suffixen (`co.uk`, `com.au`,
   …) und Plattformen, unter denen fremde Personen eigene Subdomains erhalten (`github.io`,
   `netlify.app`, `myfritz.net`, `duckdns.org`, …) die letzten drei. Damit teilen sich
   `a.github.io` und `b.github.io` keine Zugangsdaten. Die Liste ist bewusst kurz und fest
   eingebaut (keine vollständige Public-Suffix-Liste, die regelmäßig aktualisiert werden müsste);
   im Zweifel wird sie erweitert.
3. IP-Adressen und `localhost` müssen exakt übereinstimmen (ohne Port).
4. Hat ein Eintrag keine URL, wird der Titel verwendet, sofern er wie eine Domain aussieht
   (Brave/Chrome-Exporte schreiben den Host in die Spalte `name`).
5. Ein App-Eintrag (`androidapp://de.dhl.paket`) passt auf Webseiten mit der aus dem Paketnamen
   abgeleiteten Basis-Domain (`dhl.de`). Die Domain der Webseite hat der Browser verifiziert.

### 17.3 Regeln für Apps

1. `androidapp://<paket>` passt immer auf genau dieses Paket; ältere Einträge mit dem Paketnamen
   direkt als URL ebenso, ebenso Googles Exportformat `android://<hash>@<paket>/` (bereits
   importierte Einträge werden so ohne Neuimport korrekt behandelt).
2. **Paketnamen-Abgleich**: Aus dem Paketnamen wird eine Domain abgeleitet (Labels umgedreht,
   dann Basis-Domain nach 17.2: `de.dhl.paket` → `dhl.de`, `com.paypal.android.p2pmobile` →
   `paypal.com`). Webseiten-Einträge mit dieser Basis-Domain werden angeboten.
3. Weil sich jeder seinen Paketnamen frei aussuchen kann, gilt 17.3.2 **nur** für System-Apps und
   für Apps aus einem App-Store mit eindeutiger Paketnamen-Vergabe (Google Play, F-Droid, Aurora
   Store, Galaxy Store, AppGallery, Amazon, Xiaomi, OPPO). Per APK nachinstallierte Apps bekommen
   nur exakte Treffer nach 17.3.1. Browser sind immer ausgenommen. Dafür benötigt die Android-App
   die Berechtigung `QUERY_ALL_PACKAGES`, um die Installationsquelle fremder Apps abzufragen.
4. Restrisiko: Eine App aus einem der genannten Stores mit irreführendem Paketnamen (z. B.
   `com.paypal.fake`) bekäme PayPal-Zugangsdaten **angeboten**. Ausgefüllt wird erst, wenn der
   Nutzer den Vorschlag auswählt; der Vorschlag zeigt Titel und Benutzername des Eintrags.

### 17.4 Reihenfolge bei mehreren Treffern

Passen mehrere Einträge, stehen die **nächstgelegenen** oben, bei gleicher Nähe der **neueste**
(`updatedAt`, Abschnitt 18.1), danach der Titel. Gilt für Android-Autofill, Credential Manager,
Browser-Erweiterung und für die Wahl des zu aktualisierenden Eintrags beim Speichern (18.3).
Referenz: `closenessRank` in `DomainMatcher.kt` und `domain.ts` (Host-Anteil identisch).

1. **Host** (Rang × 100):
   - exakt gleicher Host bzw. exakt gleiches Paket (ohne `www.`/Port): 1000;
   - gleiche Basis-Domain: 500 + 10 × gemeinsame Labels von rechts − Labels, die nur der Eintrag
     hat (max. 9). Für die Seite `sso.arbeitsagentur.de`: `arbeitsagentur.de` (520) vor
     `web.arbeitsagentur.de` (519) vor `a.b.arbeitsagentur.de` (518);
   - App-Eintrag für eine Webseite: 100 + derselbe Label-Vergleich mit dem umgedrehten Paketnamen
     — App-Einträge stehen also immer hinter Webseiten-Einträgen derselben Domain.
   - Bei App-Zielen werden Paketnamen umgedreht (`de.dhl.paket` → `paket.dhl.de`) und wie Hosts
     verglichen.
2. **Pfad** (nur Browser-Erweiterung, + 0–99): Anzahl gemeinsamer Pfad-Segmente von vorn zwischen
   Eintrags-URL und Seite (`/de/login` vs. `/de/login/schritt2` → 2). Android-Autofill und der
   Credential Manager erhalten nur Host bzw. Paket, nie den Pfad.


## 18. Zeitstempel, Sammel-Löschen und Dubletten

### 18.1 Anlege- und Änderungszeitpunkt

- Jeder Eintrag trägt im verschlüsselten Klartext-JSON (Abschnitt 7) `createdAt` und `updatedAt`
  als Unix-Zeit in **Millisekunden**. Sie liegen bewusst *im* Blob: Sie sind per GCM
  authentifiziert, überstehen eine VK-Rotation unverändert und lassen sich vom Server nicht
  umsortieren.
- **Setzen** (in allen drei Clients zentral im Repository/Store, nicht in der UI):
  - Neuer Eintrag (Editor, Speichern-Dialog, Credential Manager, CSV-Import): `createdAt` =
    `updatedAt` = jetzt. Bringt der Eintrag bereits ein gültiges `createdAt` mit, bleibt es.
  - Änderung: `createdAt` bleibt erhalten — fehlt es im Eintrag, wird der Server-Zeitstempel
    `created_at` übernommen und ab dann verschlüsselt mitgeführt; `updatedAt` = jetzt.
  - VK-Rotation (Abschnitt 8) ändert keinen Klartext und damit keinen Zeitstempel. Der Server
    lässt dabei auch die Spalten `updated_at` von Einträgen und Anhängen unverändert.
- **Lesen:** Gültig ist nur eine endliche Zahl > 0. Fehlt der Wert oder ist er ungültig (Android
  schreibt `0` für „unbekannt"), gelten die Server-Spalten `created_at`/`updated_at` (Sekunden,
  × 1000). Ein `updatedAt` vor `createdAt` wird auf `createdAt` angehoben.
- **Sortierung:** Eintragslisten sind nach `updatedAt` absteigend sortiert — neu → alt, bei
  Gleichstand nach Titel. Vorschläge (Android-Autofill, Credential Manager, Browser-Erweiterung)
  stehen zuerst nach Nähe zur Seite bzw. App (Abschnitt 17.4), bei gleicher Nähe neu → alt.
  Beim Speichern über „In PassVault speichern?" wird bei mehreren Treffern der nächstgelegene,
  bei gleicher Nähe der neueste aktualisiert.
- **Erhalt beim Schreiben:** wie bei `category` (7.1) — kein Client verwirft die Felder.

### 18.2 Sammel-Löschen

`POST /api/v1/items/batch-delete` mit `{"itemIds": ["…", …]}` löscht bis zu 1000 Einträge samt
Anhängen in einer Transaktion. Gelöscht werden nur Einträge aus Tresoren des angemeldeten
Nutzers; fremde oder unbekannte IDs werden nicht verraten, sondern in `notFound` zurückgegeben
(Antwort: `{"deleted": [...], "notFound": [...]}`). Clients teilen größere Mengen auf mehrere
Aufrufe auf. Der Server erfährt dadurch nichts über Inhalte — er kennt ohnehin alle `item_id`s.

Im Nextcloud-Frontend schaltet „Auswählen" die Eintragsliste in einen Auswahl-Modus (Checkbox je
Eintrag, „Alle angezeigten auswählen" für die aktuelle Suche/Kategorie). Gelöscht wird erst nach
einer Bestätigung mit Anzahl; auch das Löschen eines einzelnen Eintrags fragt jetzt nach.

### 18.3 Dubletten-Erkennung

Rein clientseitig über die entschlüsselten Einträge **aller** Tresore — im Nextcloud-Frontend unter
„Doppelte Einträge", in Android im ⋮-Menü der Eintragsliste (`items/DuplicateFinder.kt`, 1:1-Port
derselben Logik). Unabhängig davon, woher ein Eintrag stammt (CSV-Import, Android-App,
Browser-Erweiterung, Web-Oberfläche). Zwei Einträge sind doppelt, wenn ihr Schlüssel gleich ist:

| Kategorie | Schlüssel |
|---|---|
| Apps und Webseiten | Seite + Benutzername (ohne Leerzeichen am Rand, ohne Groß-/Kleinschreibung) |
| Passkey-Notizen | wie oben, aber nur untereinander |
| Pins und Notizen | Titel + identischer Inhalt (PIN/Passwort, Text, TOTP, Zusatzfelder) |

„Seite" ist die Basis-Domain nach Abschnitt 17.2; bei App-Einträgen die aus dem Paketnamen
abgeleitete Domain (17.3.2), sonst `app:<paket>`; ohne URL der Titel, wenn er wie eine Domain
aussieht. So landen z. B. ein in der Android-App über „In PassVault speichern?" angelegter Login
(`androidapp://de.dhl.paket`) und der importierte Webseiten-Login (`https://www.dhl.de/…`) mit
gleichem Benutzernamen in derselben Gruppe. Die Store-Einschränkung aus 17.3.3 gilt hier nicht:
Die Erkennung schlägt nur vor, gelöscht wird ausschließlich nach Auswahl und Bestätigung. Lässt
sich keine Seite bestimmen, zählen Titel und Benutzername.

Jede Gruppe zeigt den neuesten Eintrag zuerst (18.1) und je Eintrag Tresor, Anlege- und
Änderungszeitpunkt sowie, ob das Passwort mit dem des neuesten übereinstimmt (das Passwort selbst
wird nicht angezeigt). „Ältere Dubletten auswählen" markiert alle Einträge außer dem jeweils
neuesten; der Bestätigungsdialog warnt, falls bei einer Gruppe alle Einträge ausgewählt sind.

**Vermeiden neuer Dubletten:** Der Speichern-Dialog in Android (Autofill) und in der
Browser-Erweiterung legt keinen zweiten Eintrag an, wenn es für die Seite/App (Abschnitt 17)
schon einen Login mit demselben Benutzernamen gibt: Bei gleichem Passwort passiert nichts, sonst
wird das Passwort des neuesten passenden Eintrags aktualisiert.

### 18.4 Manueller Sync (Android)

Android ist server-first: ein in der App angelegter oder geänderter Eintrag/Tresor/Passkey wird
immer sofort beim Speichern an den Server geschickt, es gibt keinen dauerhaften „nur lokal,
noch nicht hochgeladen"-Bestand — mit einer Ausnahme, der lokalen CSV-Import-Warteschlange
(Abschnitt 18.1 nahestehend, `data/local/PendingImportItemEntity.kt`), die einen
Verbindungsabbruch während des Imports überlebt.

Der „Synchronisieren"-Bildschirm im ⋮-Menü der Eintragsliste bietet deshalb zwei Knöpfe:

- **„Vom Server laden"**: ruft `VaultRepository.refreshAllVaults()` und `PasskeyRepository.sync()`
  erneut auf. Beide ersetzen den lokalen Stand ausschließlich über die vom Server gelieferte
  `itemId`/`credentialId` als Schlüssel — es entstehen nie Dubletten, weil der Server die einzige
  Quelle der Wahrheit ist.
- **„Zum Server hochladen"**: führt `ImportQueueDrainer.drain(...)` aus — dieselbe Logik wie der
  netzabhängige Hintergrundlauf (`ImportSyncWorker`), nur synchron mit sichtbarem Ergebnis. Über
  `createItemForVault` (idempotent, Abschnitt 8) legt ein erneuter Lauf nichts doppelt an. Ist
  gerade nichts in der Warteschlange, ist der Knopf deaktiviert.

## 19. Zwei-Faktor-Codes (TOTP)

### 19.1 Speicherung

Der TOTP-Schlüssel eines Logins steht im Feld `totpSecret` des verschlüsselten Eintrags-Klartexts
(Abschnitt 7) — wie das Passwort nur mit `VK` verschlüsselt, der Server sieht ihn nie. Gespeichert
wird ausschließlich der Schlüssel, nie ein erzeugter Code (der ist nach 30 Sekunden wertlos).
Zulässige Inhalte:

- **leer** — kein TOTP für diesen Eintrag;
- **Base32-Schlüssel** nach RFC 4648 (Alphabet `A–Z2–7`), wie Webseiten ihn unter „Schlüssel
  manuell eingeben" anzeigen. Clients speichern ihn normalisiert: Großbuchstaben, ohne
  Leerzeichen, Bindestriche und `=`-Auffüllung. Es gelten die Standardwerte SHA1, 6 Stellen, 30 s;
- **Key-URI** `otpauth://totp/<Anbieter>:<Konto>?secret=…&issuer=…&algorithm=…&digits=…&period=…`
  (Inhalt des QR-Codes), unverändert bis auf entfernte Leerzeichen am Rand, damit abweichende
  Parameter erhalten bleiben. Unterstützt: `algorithm` SHA1/SHA256/SHA512, `digits` 6–8, `period`
  5–300 Sekunden. `otpauth://hotp/…` (zählerbasiert) wird abgelehnt.

Clients lesen beide Formen tolerant (Groß-/Kleinschreibung, Leerzeichen) und schreiben das Feld
beim Aktualisieren unverändert mit (wie `category`, Abschnitt 7.1). Ungültige Eingaben werden
beim Speichern mit einer Meldung abgelehnt, nicht stillschweigend verworfen.

### 19.2 Erzeugung

RFC 6238: `T = floor(Unix-Zeit in s / period)`, `HMAC(<algorithm>, Schlüssel, T als 8 Byte
Big-Endian)`, dynamische Kürzung nach RFC 4226 Abschnitt 5.3, `Code = Wert mod 10^digits`, mit
führenden Nullen. Rein lokal, ohne Server-Kontakt; das dekodierte Schlüsselmaterial wird nach
jeder Berechnung überschrieben (Abschnitt 11).

### 19.3 Android

- **Editor** (Apps/Webseiten): Feld für Schlüssel oder Link (verdeckt wie das Passwort, Freigabe
  über das Augen-Symbol), „QR-Code aus Bild lesen" (z. B. Screenshot der Einrichtungsseite;
  lokal per ZXing, das Bild verlässt das Gerät nicht und es wird keine Kamera-Berechtigung
  benötigt) und der laufende Code mit Restlaufzeit und „Kopieren". Aus dem Link werden leere
  Felder Titel (`issuer`) und Benutzername (Konto) vorbelegt.
- **Plus-Menü → „TOTP erstellen":** eigener Screen. Schlüssel eintippen/einfügen oder QR-Code
  aus einem Bild lesen (Vorschau des laufenden Codes), danach Ziel wählen: einen vorhandenen
  Login (App/Webseite, über alle Tresore, durchsuchbar; Anbieter aus dem Link füllt die Suche
  vor) oder einen neuen Login der Kategorie App bzw. Webseite (Titel/Benutzername aus dem Link
  vorbelegt, Passwort leer, Biometrie-Bestätigung wie bei jeder Neuanlage, Abschnitt 16). Hat der
  gewählte Login schon einen anderen Schlüssel, wird vor dem Ersetzen nachgefragt. Gespeichert
  wird dieselbe Speicherform wie im Editor.
- **Liste:** Einträge mit Schlüssel zeigen den aktuellen Code; Tippen kopiert ihn.
- **Übersicht → „Authenticator-Codes":** eigene, von allen übrigen Eintragsfeldern befreite
  Liste aller Einträge mit TOTP-Schlüssel (tresorübergreifend wie die Passkey-Liste). Je Zeile
  steht der laufende Code groß, darunter kleiner Titel/URL und Tresorname, rechts ein Kreis, der
  mit dem Ablauf des aktuellen Codes leerer wird (`TotpCountdownRing`, letzte 5 Sekunden rot).
  Tippen auf eine Zeile kopiert den Code.
- **Zwischenablage:** Codes werden mit `android.content.extra.IS_SENSITIVE` kopiert.
- **Autofill:** Code-Felder werden erkannt über Android-Hints (`smsOTPCode*`, `2faAppOTPCode*`),
  `autocomplete="one-time-code"`, Chromiums Feldtyp `ONE_TIME_CODE` sowie Schlüsselwörter in
  Name/ID/Label/Platzhalter („otp", „totp", „2FA", „Authenticator", „Bestätigungscode" …;
  bewusst nicht „Sicherheitscode", das bezeichnet in Bezahlformularen die Kartenprüfnummer). Ein
  Vorschlag füllt den zum Anfragezeitpunkt gültigen Code ein — zusammen mit Benutzername und
  Passwort, wenn diese Felder auf derselben Seite sind. Abgleich wie bei Passwörtern
  (Abschnitt 17); bei einem reinen Code-Feld werden nur Einträge mit Schlüssel angeboten.

Nextcloud-Frontend und Browser-Erweiterung speichern und erhalten das Feld bereits, erzeugen
aber noch keine Codes.

### 19.4 Automatisches Öffnen per QR-Code-Scan

`MainActivity` ist für die Android-Intent-Action `VIEW` mit Schema `otpauth` registriert
(`AndroidManifest.xml`, Host bewusst nicht eingeschränkt, deckt sowohl `otpauth://totp/…` als
auch `otpauth://hotp/…` ab). Erkennt eine andere App (QR-Scanner, Kamera-App, „Öffnen mit …")
beim Scannen eines TOTP-QR-Codes den `otpauth://`-Link und startet ihn per `ACTION_VIEW`, öffnet
sich PassVault Next direkt:

- Ist der Tresor noch gesperrt oder die App noch nicht offen, läuft zuerst der normale
  Entsperr-Ablauf (ggf. Biometrie, Abschnitt 16); der Link wird so lange vorgehalten
  (`MainActivity.pendingTotpLink`).
- Sobald der Tresor entsperrt ist, navigiert `PassVaultNavHost` automatisch zum Screen
  „TOTP erstellen" (Abschnitt 19.3) mit bereits eingetragenem Schlüssel/Link — der Nutzer muss
  nur noch den Ziel-Login auswählen oder neu anlegen und bestätigen. Es wird nichts automatisch
  gespeichert, ohne dass der Nutzer den Zielanlass auswählt.
- Läuft die App bereits (`launchMode="singleTask"`), kommt ein erneuter Scan über `onNewIntent`
  an, nicht über einen Neustart der Activity.

## 20. Automatische Update-Prüfung (Browser-Erweiterung)

Die Browser-Erweiterung wird nicht über einen Store vertrieben, sondern manuell aus einer
GitHub-Release-ZIP installiert — Chromes eingebauter `update_url`-Mechanismus (nur für aus dem
Store oder mit signiertem `update_url`-Paket installierte Erweiterungen) greift hier nicht. Ein
echtes stilles Nachinstallieren ist für eine so geladene Erweiterung grundsätzlich nicht möglich.

- **Prüfung** (`src/shared/updateCheck.ts`): Der Hintergrund-Service-Worker liest per `fetch`
  periodisch (alle 6 Stunden, zusätzlich sofort bei jedem Start des Service Workers) die
  `version` aus der `manifest.json` des `main`-Branches über
  `raw.githubusercontent.com/thestealth131205/passvault-next/main/browser-extension-passvault-next/manifest.json`
  (kein API-Token nötig, bereits durch `host_permissions: ["https://*/*"]` abgedeckt) und
  vergleicht sie gegen `chrome.runtime.getManifest().version`.
- **Benachrichtigung:** Ist die Remote-Version neuer, setzt der Service Worker ein rotes Badge
  auf das Erweiterungssymbol (`chrome.action.setBadgeText`, sichtbar auch ohne geöffnetes
  Popup) und broadcastet `UPDATE_STATUS_CHANGED`. Popup und Optionsseite zeigen zusätzlich einen
  Banner/Abschnitt mit einem Link zur GitHub-Release-Seite.
- **Manuelle Prüfung:** Die Optionsseite bietet einen „Jetzt nach Updates suchen"-Knopf
  (`CHECK_FOR_UPDATE`-Nachricht), der die Prüfung sofort erneut auslöst, statt auf den nächsten
  Alarm zu warten.
- **Grenzen:** Das Ergebnis ist ausschließlich eine Benachrichtigung mit Download-Link — der
  Nutzer muss die neue ZIP weiterhin manuell herunterladen, die alte Erweiterung entfernen und
  die neue als entpackte Erweiterung laden (bzw. künftig über die GitHub-Action-Release-ZIP).

## 21. Biometrische Entsperrung (Browser-Erweiterung)

Pendant zu `BiometricUnlockManager.kt` (Android, Abschnitt 16), angepasst an die Web-Plattform:
Es gibt kein zur Android-Keystore-Hardware äquivalentes Browser-API, das beliebige
Erweiterungsdaten direkt an eine Biometrie-Prüfung bindet. Der korrekte Web-Ersatz ist die
WebAuthn-`prf`-Extension (CTAP2 `hmac-secret`), die von Plattform-Authenticators mit Biometrie
(Windows Hello, Touch ID, Android-Fingerabdruck über einen gepaarten Browser) unterstützt wird.

- **Verfügbarkeitsprüfung:** `PublicKeyCredential.isUserVerifyingPlatformAuthenticatorAvailable()`
  entscheidet, ob die Option überhaupt angeboten wird (`src/crypto/biometricUnlock.ts`). Fehlt
  anschließend `prf.enabled` in den Extension-Ergebnissen eines angelegten Credentials (ältere
  Authenticator-Firmware ohne `hmac-secret`), schlägt die Einrichtung mit einer klaren
  Fehlermeldung fehl, statt eine kaputte, immer scheiternde Entsperrung anzulegen.
- **Einrichtung** (`enrollBiometricUnlock`): Legt via `navigator.credentials.create()` ein
  Plattform-Credential an (`authenticatorAttachment: "platform"`, `residentKey: "required"`,
  `userVerification: "required"`), mit `extensions.prf.eval.first` = einem festen, nicht
  geheimen Anwendungs-Salt (`"passvault-next-ext-biometric-unlock:v1"`, reine Domain-Trennung).
  Der zurückgegebene PRF-Output (32 Byte, nur nach erfolgreicher Biometrie-Prüfung identisch
  reproduzierbar) wird per HKDF-SHA256 (`info="passvault-ext-biometric-unlock:v1"`, zufälliges
  Salt pro Installation) zu einem AES-256-GCM-Schlüssel abgeleitet, mit dem das **Master-Passwort**
  (nicht MK) verschlüsselt wird — AAD `"passvault-ext-biometric-unlock:v1|" + userId`. Envelope,
  Credential-ID und HKDF-Salt landen in `chrome.storage.local` (`ExtensionSettings.
  biometricUnlock`), niemals das Passwort im Klartext.
- **Entsperren** (`unlockWithBiometrics`): `navigator.credentials.get()` mit derselben
  `prf.eval.first` fordert erneut Biometrie an; bei Erfolg liefert der Authenticator denselben
  PRF-Output zurück, der Envelope wird entschlüsselt, und das Popup ruft mit dem so gewonnenen
  Passwort denselben `UNLOCK`-Nachrichtenpfad wie bei manueller Eingabe auf — kein separater
  Krypto-Pfad im Hintergrund-Service-Worker nötig.
- **Kontext-Einschränkung:** `navigator.credentials` existiert nicht in einem MV3-Service-Worker
  (kein DOM). Einrichtung und Entsperrung laufen deshalb ausschließlich im Popup (echte
  Nutzer-Geste durch den Klick erforderlich, wie von WebAuthn verlangt).
- **Entfernen der Server-Verbindung** (`clearCredentials()`) löscht die biometrische Entsperrung
  mit, da ihre AAD an die `userId` gebunden ist und der Envelope ohne passende Verbindung ohnehin
  nutzlos wäre.

## 22. Dauerhafte Entsperrung (Browser-Erweiterung)

Pendant zu Abschnitt 16 (Android): Ohne diesen Abschnitt verliert die Erweiterung ihren
entsperrten Zustand jedes Mal, wenn Chrome den MV3-Hintergrund-Service-Worker nach kurzer
Inaktivität beendet (üblich bereits nach ca. 30 Sekunden ohne offene Nachricht) — der Nutzer müsste
dann bei praktisch jedem erneuten Öffnen des Popups das Master-Passwort neu eingeben, obwohl er
den Tresor nie bewusst gesperrt hat.

- **Kein automatisches Sperren mehr nach Inaktivität.** Es gibt keinen Auto-Lock-Timer und keine
  entsprechende Einstellung mehr. Einmal entsperrt, bleibt der Tresor entsperrt, bis der Nutzer im
  Popup auf **„Sperren"** tippt oder der Browser vollständig beendet wird.
- **Speicherort:** `chrome.storage.session` (`src/background/sessionPersistence.ts`) — ein von
  Chrome selbst verwaltetes, ausschließlich im Arbeitsspeicher gehaltenes Speicherareal, das nie
  auf die Festplatte geschrieben wird und beim vollständigen Schließen des Browsers automatisch
  geleert wird. Anders als `chrome.storage.local` übersteht es aber einen Neustart des
  Service Workers — genau die Eigenschaft, die hier gebraucht wird.
- **Was gespiegelt wird:** `ASK`, die entschlüsselten `VK`s aller Tresore des Kontos, die
  `activeVaultId` sowie — falls initialisiert — der Passkey-`MEK` samt Vault-Header (Abschnitt
  12.2–12.3). **Nicht** gespiegelt werden das Master-Passwort selbst oder `MK`/`AK`/`AWK` — diese
  werden wie bisher nach Abschluss der Schlüsselableitung sofort verworfen (Abschnitt 11).
- **Wiederherstellung:** Startet der Service Worker neu, liest `initializeFromSettings()` zuerst
  den Speicher-Spiegel; passt der gespeicherte Benutzername zu den aktuell konfigurierten
  Zugangsdaten, stellt `Session.restoreFromPersisted()` ASK/VK/MEK direkt wieder her — ohne erneute
  Argon2id-Ableitung und ohne dass der Nutzer das Master-Passwort erneut eingibt. Schlägt das fehl
  (z. B. Server nicht erreichbar), fällt die Erweiterung auf den normalen gesperrten Start zurück.
- **Aktualisiert wird nach jeder erfolgreich verarbeiteten Hintergrund-Nachricht** (`
  syncPersistedSession()` in `background/index.ts`), nicht nur beim Entsperren selbst — das deckt
  auch Schlüsseländerungen während einer laufenden Session ab (z. B. VK-Rotation bei einer
  Passwort-Änderung) und sorgt beim expliziten Sperren (`LOCK`) sowie beim Entfernen der
  Server-Verbindung dafür, dass der Spiegel sofort wieder gelöscht wird.
- **Einstellungsänderungen sperren nicht mehr versehentlich mit:** Vorher löste jede Änderung an
  `ExtensionSettings` (z. B. „Passwörter immer bereitstellen" umschalten) ein erneutes
  `Session.configure()` aus, was den entsperrten Zustand ungewollt zurücksetzte. Jetzt wird nur bei
  tatsächlich geänderten Server-Zugangsdaten neu konfiguriert.
- **Sicherheitsabwägung** (wie bei Android Abschnitt 16.3): Wer physischen Zugriff auf ein Gerät
  mit entsperrtem, laufendem Browser-Profil hat, kommt an die Tresor-Einträge, ohne das
  Master-Passwort zu kennen. Der Server sieht dadurch nichts zusätzlich — das Schlüsselmaterial
  verlässt zu keinem Zeitpunkt den Rechner des Nutzers. Die biometrische Entsperrung (Abschnitt 21)
  bleibt davon unberührt: Sie schützt weiterhin die *erste* Entsperrung nach einem manuellen Sperren
  oder Browser-Neustart, nicht den danach dauerhaft entsperrten Zustand.

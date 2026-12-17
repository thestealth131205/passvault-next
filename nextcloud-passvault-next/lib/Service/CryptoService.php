<?php

declare(strict_types=1);

namespace OCA\PassvaultNext\Service;

/**
 * Serverseitige kryptografische Operationen nach docs/crypto-spec.md, Abschnitt 5.
 *
 * Diese Klasse implementiert ausschließlich die serverseitige Hälfte des Login-Verfahrens:
 * den zweiten Argon2id-Hash über den vom Client gesendeten Auth Key (AK),
 * `server_auth_hash = Argon2id(AK, server_salt, m=65536, t=3, p=1, L=32)`.
 *
 * Die Parameter m/t/p hier sind bewusst fest verdrahtet (nicht die je Konto gespeicherten
 * `kdfParams`): Letztere beschreiben die *clientseitige* Ableitung von MK aus dem Master-Passwort
 * (p=4, siehe Abschnitt 2), eine komplett andere Argon2id-Operation als diese. Die beiden dürfen
 * nicht verwechselt oder vermischt werden.
 *
 * libsodiums High-Level-API `sodium_crypto_pwhash()` erzwingt intern Parallelität 1 — passend zu
 * p=1 aus der Spezifikation, ohne Umweg nötig.
 */
final class CryptoService {
    private const SERVER_AUTH_HASH_LENGTH = 32; // Byte
    private const SERVER_AUTH_OPSLIMIT = 3; // t
    private const SERVER_AUTH_MEMLIMIT = 65536 * 1024; // m=65536 KiB in Byte

    public const SERVER_SALT_LENGTH = SODIUM_CRYPTO_PWHASH_SALTBYTES; // 16 Byte
    public const AUTH_KEY_LENGTH = 32; // Byte, Länge von AK/ASK/VK laut Abschnitt 2
    public const USER_SALT_LENGTH = 16; // Byte, laut Abschnitt 2/4
    public const ENVELOPE_VERSION = 0x01;
    public const ENVELOPE_NONCE_LENGTH = 12;
    public const ENVELOPE_TAG_LENGTH = 16;
    private const ENVELOPE_OVERHEAD = 1 + self::ENVELOPE_NONCE_LENGTH + self::ENVELOPE_TAG_LENGTH;

    /**
     * Harte Obergrenze an Verschlüsselungsvorgängen je VK laut Abschnitt 8 — konservativ weit
     * unter der kryptografischen NIST-SP-800-38D-Grenze von ca. 2^32. Bei Erreichen erzwingt die
     * App eine VK-Rotation (siehe VaultController::rotateKey()).
     */
    public const VK_ENCRYPTION_LIMIT = 1_048_576; // 2^20

    /**
     * Serverseitige Obergrenze für die Envelope-Größe eines Dateianhangs (Abschnitt 7) — rein
     * eine Betriebsgrenze (DB-/PHP-Request-Größe, kein Krypto-Limit): 25 MiB verschlüsselter
     * Klartext zzgl. 29 Byte Envelope-Overhead.
     */
    public const ATTACHMENT_MAX_ENVELOPE_LENGTH = 25 * 1024 * 1024;

    /**
     * Obergrenze für den verschlüsselten Tresor-Namen (Abschnitt 15): Klartext max. 200 Zeichen
     * UTF-8 (≤ 800 Byte) plus Envelope-Overhead — großzügig auf 1 KiB gerundet.
     */
    public const VAULT_NAME_MAX_ENVELOPE_LENGTH = 1024;

    public function randomBytes(int $length): string {
        return random_bytes($length);
    }

    /**
     * Berechnet server_auth_hash = Argon2id(AK, server_salt, m=65536, t=3, p=1, L=32).
     */
    public function hashAuthKey(string $authKeyRaw, string $serverSalt): string {
        return sodium_crypto_pwhash(
            self::SERVER_AUTH_HASH_LENGTH,
            $authKeyRaw,
            $serverSalt,
            self::SERVER_AUTH_OPSLIMIT,
            self::SERVER_AUTH_MEMLIMIT,
            SODIUM_CRYPTO_PWHASH_ALG_ARGON2ID13
        );
    }

    /**
     * Konstant-zeitiger Vergleich gegen den gespeicherten server_auth_hash.
     */
    public function verifyAuthKey(string $authKeyRaw, string $serverSalt, string $expectedHash): bool {
        $computed = $this->hashAuthKey($authKeyRaw, $serverSalt);
        return hash_equals($expectedHash, $computed);
    }

    /**
     * Erwartete Byte-Länge eines Envelopes (Abschnitt 7) für einen Klartext fester Länge
     * $plaintextLength (z. B. 32 für ASK- und VK-Blobs): 1 Byte Version + 12 Byte Nonce +
     * Ciphertext (gleiche Länge wie Klartext, AES-GCM ist längenerhaltend) + 16 Byte Tag.
     */
    public function expectedEnvelopeLength(int $plaintextLength): int {
        return self::ENVELOPE_OVERHEAD + $plaintextLength;
    }

    /**
     * Dekodiert ein Base64-Feld fester Byte-Länge (z. B. `ak`, `userSalt`) — ohne Envelope,
     * reines Schlüssel-/Salt-Material.
     *
     * @throws ValidationException
     */
    public function decodeFixedLength(string $base64, int $expectedLength, string $fieldName): string {
        $raw = base64_decode($base64, true);
        if ($raw === false || \strlen($raw) !== $expectedLength) {
            throw new ValidationException(sprintf('%s muss Base64-kodiert %d Byte lang sein', $fieldName, $expectedLength));
        }

        return $raw;
    }

    /**
     * Dekodiert und prüft einen Envelope nach Abschnitt 7 für einen Klartext fester Länge
     * (ASK- und VK-Blobs sind jeweils genau 32 Byte) inklusive Envelope-Versionsbyte.
     *
     * @throws ValidationException
     */
    public function decodeFixedEnvelope(string $base64, int $plaintextLength, string $fieldName): string {
        $raw = base64_decode($base64, true);
        $expectedLength = $this->expectedEnvelopeLength($plaintextLength);
        if ($raw === false || \strlen($raw) !== $expectedLength) {
            throw new ValidationException(sprintf('%s hat nicht die erwartete Envelope-Länge von %d Byte', $fieldName, $expectedLength));
        }
        if (\ord($raw[0]) !== self::ENVELOPE_VERSION) {
            throw new ValidationException(sprintf('%s hat eine nicht unterstützte Envelope-Version', $fieldName));
        }

        return $raw;
    }

    /**
     * Dekodiert und prüft einen Envelope nach Abschnitt 7 für einen Klartext **variabler** Länge
     * (Tresor-Einträge, Dateianhänge — das Klartext-JSON hat keine feste Größe). Prüft nur die
     * Mindestlänge (Version + Nonce + Tag, auch bei leerem Ciphertext) und das Versionsbyte, nicht
     * die exakte Klartextlänge.
     *
     * @throws ValidationException
     */
    public function decodeVariableEnvelope(string $base64, string $fieldName): string {
        $raw = base64_decode($base64, true);
        if ($raw === false || \strlen($raw) < self::ENVELOPE_OVERHEAD) {
            throw new ValidationException(sprintf('%s hat nicht die erwartete Mindest-Envelope-Länge von %d Byte', $fieldName, self::ENVELOPE_OVERHEAD));
        }
        if (\ord($raw[0]) !== self::ENVELOPE_VERSION) {
            throw new ValidationException(sprintf('%s hat eine nicht unterstützte Envelope-Version', $fieldName));
        }

        return $raw;
    }
}

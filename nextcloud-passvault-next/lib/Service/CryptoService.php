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
        return 1 + self::ENVELOPE_NONCE_LENGTH + $plaintextLength + self::ENVELOPE_TAG_LENGTH;
    }
}

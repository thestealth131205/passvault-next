<?php

declare(strict_types=1);

namespace OCA\PassvaultNext\Controller;

use OCA\PassvaultNext\AppInfo\Application;
use OCA\PassvaultNext\Db\Passkey;
use OCA\PassvaultNext\Db\PasskeyHeader;
use OCA\PassvaultNext\Db\PasskeyHeaderMapper;
use OCA\PassvaultNext\Db\PasskeyMapper;
use OCP\AppFramework\Controller;
use OCP\AppFramework\Db\DoesNotExistException;
use OCP\AppFramework\Http;
use OCP\AppFramework\Http\Attribute\NoAdminRequired;
use OCP\AppFramework\Http\Attribute\NoCSRFRequired;
use OCP\AppFramework\Http\JSONResponse;
use OCP\AppFramework\Utility\ITimeFactory;
use OCP\IRequest;
use OCP\IUserSession;
use Psr\Log\LoggerInterface;

/**
 * Sync-Endpunkte für die Passkey-Krypto-Domäne (Abschnitt 12 der Krypto-Spezifikation).
 *
 * Der Server sieht ausschließlich: den Vault-Header (KDF-Parameter + `key_verifier`-Chiffretext,
 * Abschnitt 12.3.1) und je Credential das in Abschnitt 12.3.2 definierte JSON-Objekt, dessen
 * sicherheitsrelevanter Anteil (`wrapped_dek`, `encrypted_secret`) bereits beim Client
 * XChaCha20-Poly1305-verschlüsselt wurde. Der Server parst `blob` nicht inhaltlich und prüft
 * keine AAD-Bindung (das kann er ohne MEK/DEK nicht) — er speichert und synchronisiert nur.
 *
 * Diese Krypto-Domäne ist unabhängig von Vault/Item/Attachment (MK/AK/AWK/ASK/VK-Hierarchie,
 * Abschnitt 1-11): ein Konto hat genau einen Passkey-Header, Credentials sind nicht an einen
 * bestimmten Tresor gebunden.
 */
#[NoAdminRequired]
#[NoCSRFRequired]
class PasskeyController extends Controller {
    private const MAX_BLOB_LENGTH = 16 * 1024;

    public function __construct(
        IRequest $request,
        private IUserSession $userSession,
        private PasskeyHeaderMapper $headerMapper,
        private PasskeyMapper $passkeyMapper,
        private ITimeFactory $timeFactory,
        private LoggerInterface $logger,
    ) {
        parent::__construct(Application::APP_ID, $request);
    }

    /**
     * Liefert den Vault-Header (Abschnitt 12.3.1) des Kontos, falls bereits initialisiert.
     */
    public function getHeader(): JSONResponse {
        $userId = $this->requireUserId();

        try {
            $header = $this->headerMapper->findByUserId($userId);
        } catch (DoesNotExistException) {
            return new JSONResponse(['error' => 'not_found'], Http::STATUS_NOT_FOUND);
        }

        return new JSONResponse($this->serializeHeader($header));
    }

    /**
     * Legt den Vault-Header an oder rotiert ihn (Abschnitt 12.4.3: neuer `salt` + `key_verifier`
     * bei Passwortwechsel, ohne dass `encrypted_secret`-Payloads neu erzeugt werden müssen —
     * das Neu-Wrappen der `DEK`s passiert clientseitig über nachfolgende `PUT`-Aufrufe auf die
     * einzelnen Credentials).
     *
     * Erwarteter Body: {"kdfMemoryKib", "kdfIterations", "kdfParallelism", "kdfSaltB64",
     * "verifierNonceB64", "verifierCiphertextB64"}
     */
    public function putHeader(
        int $kdfMemoryKib = 0,
        int $kdfIterations = 0,
        int $kdfParallelism = 0,
        string $kdfSaltB64 = '',
        string $verifierNonceB64 = '',
        string $verifierCiphertextB64 = '',
    ): JSONResponse {
        $userId = $this->requireUserId();

        if ($kdfMemoryKib < 8192 || $kdfIterations < 1 || $kdfParallelism < 1 || $kdfSaltB64 === '' || $verifierNonceB64 === '' || $verifierCiphertextB64 === '') {
            return new JSONResponse(['error' => 'invalid_request'], Http::STATUS_BAD_REQUEST);
        }

        $now = $this->timeFactory->getTime();

        try {
            $header = $this->headerMapper->findByUserId($userId);
        } catch (DoesNotExistException) {
            $header = new PasskeyHeader();
            $header->setUserId($userId);
            $header->setCreatedAt($now);
        }

        $header->setKdfMemoryKib($kdfMemoryKib);
        $header->setKdfIterations($kdfIterations);
        $header->setKdfParallelism($kdfParallelism);
        $header->setKdfSalt($kdfSaltB64);
        $header->setVerifierNonce($verifierNonceB64);
        $header->setVerifierCiphertext($verifierCiphertextB64);
        $header->setUpdatedAt($now);

        if ($header->getId() === null) {
            $this->headerMapper->insert($header);
        } else {
            $this->headerMapper->update($header);
        }

        return new JSONResponse($this->serializeHeader($header));
    }

    /**
     * Delta-Sync (Abschnitt 12.4.1): alle Credentials (inkl. Tombstones mit `deleted: true`),
     * die seit `since` (Unix-Timestamp, 0 beim ersten vollständigen Pull) geändert wurden.
     */
    public function index(int $since = 0): JSONResponse {
        $userId = $this->requireUserId();

        $passkeys = $this->passkeyMapper->findChangedSince($userId, $since);

        $cursor = $since;
        $items = array_map(function (Passkey $p) use (&$cursor): array {
            $cursor = max($cursor, $p->getUpdatedAt());
            return $this->serializePasskey($p);
        }, $passkeys);

        return new JSONResponse(['passkeys' => $items, 'cursor' => $cursor]);
    }

    /**
     * Legt ein neues Credential an. `blob` ist das vollständige JSON-Objekt aus Abschnitt
     * 12.3.2 (als String), vom Client bereits vollständig verschlüsselt.
     */
    public function create(
        string $credentialId = '',
        string $rpId = '',
        string $blob = '',
        int $revision = 1,
        string $deviceId = '',
    ): JSONResponse {
        $userId = $this->requireUserId();

        if ($credentialId === '' || $rpId === '' || $blob === '' || $deviceId === '') {
            return new JSONResponse(['error' => 'invalid_request'], Http::STATUS_BAD_REQUEST);
        }

        if (\strlen($blob) > self::MAX_BLOB_LENGTH) {
            return new JSONResponse(['error' => 'blob_too_large'], Http::STATUS_REQUEST_ENTITY_TOO_LARGE);
        }

        try {
            $this->passkeyMapper->findByCredentialId($credentialId);
            return new JSONResponse(['error' => 'credential_already_exists'], Http::STATUS_CONFLICT);
        } catch (DoesNotExistException) {
            // gewünschter Fall
        }

        $now = $this->timeFactory->getTime();
        $passkey = new Passkey();
        $passkey->setCredentialId($credentialId);
        $passkey->setUserId($userId);
        $passkey->setRpId($rpId);
        $passkey->setBlob($blob);
        $passkey->setRevision($revision);
        $passkey->setDeviceId($deviceId);
        $passkey->setDeleted(false);
        $passkey->setCreatedAt($now);
        $passkey->setUpdatedAt($now);

        try {
            $this->passkeyMapper->insert($passkey);
        } catch (\Throwable $e) {
            $this->logger->error('PassVault-Passkey-Erstellung fehlgeschlagen', ['exception' => $e, 'app' => Application::APP_ID]);
            return new JSONResponse(['error' => 'create_failed'], Http::STATUS_INTERNAL_SERVER_ERROR);
        }

        return new JSONResponse($this->serializePasskey($passkey), Http::STATUS_CREATED);
    }

    /**
     * Aktualisiert ein bestehendes Credential (Re-Wrap nach Passwortwechsel, `sign_count`-Bump
     * nach Signatur, Metadaten-Änderung). `revision` muss monoton steigend vom Client gesetzt
     * werden (Last-Write-Wins nach Abschnitt 12.4.2 anhand `revision`/`updated_at`).
     */
    public function update(
        string $credentialId,
        string $blob = '',
        int $revision = 0,
        string $deviceId = '',
    ): JSONResponse {
        $userId = $this->requireUserId();

        $passkey = $this->findOwned($credentialId, $userId);
        if ($passkey === null) {
            return new JSONResponse(['error' => 'not_found'], Http::STATUS_NOT_FOUND);
        }

        if ($blob === '' || $deviceId === '') {
            return new JSONResponse(['error' => 'invalid_request'], Http::STATUS_BAD_REQUEST);
        }

        if (\strlen($blob) > self::MAX_BLOB_LENGTH) {
            return new JSONResponse(['error' => 'blob_too_large'], Http::STATUS_REQUEST_ENTITY_TOO_LARGE);
        }

        if ($revision < $passkey->getRevision()) {
            return new JSONResponse(['error' => 'stale_revision', 'currentRevision' => $passkey->getRevision()], Http::STATUS_CONFLICT);
        }

        $passkey->setBlob($blob);
        $passkey->setRevision($revision);
        $passkey->setDeviceId($deviceId);
        $passkey->setDeleted(false);
        $passkey->setUpdatedAt($this->timeFactory->getTime());

        $this->passkeyMapper->update($passkey);

        return new JSONResponse($this->serializePasskey($passkey));
    }

    /**
     * Tombstone-Löschung (Abschnitt 12.4.2): Zeile bleibt erhalten, `deleted` wird gesetzt,
     * damit andere Geräte beim Delta-Sync erfahren, dass das Credential entfernt wurde, statt
     * dass es als "Zombie-Eintrag" wiederkehrt.
     */
    public function destroy(string $credentialId): JSONResponse {
        $userId = $this->requireUserId();

        $passkey = $this->findOwned($credentialId, $userId);
        if ($passkey === null) {
            return new JSONResponse(['error' => 'not_found'], Http::STATUS_NOT_FOUND);
        }

        $passkey->setDeleted(true);
        $passkey->setRevision($passkey->getRevision() + 1);
        $passkey->setUpdatedAt($this->timeFactory->getTime());
        $this->passkeyMapper->update($passkey);

        return new JSONResponse(['deleted' => true]);
    }

    private function findOwned(string $credentialId, string $userId): ?Passkey {
        try {
            $passkey = $this->passkeyMapper->findByCredentialId($credentialId);
        } catch (DoesNotExistException) {
            return null;
        }

        if ($passkey->getUserId() !== $userId) {
            return null;
        }

        return $passkey;
    }

    private function serializeHeader(PasskeyHeader $header): array {
        return [
            'kdfMemoryKib' => $header->getKdfMemoryKib(),
            'kdfIterations' => $header->getKdfIterations(),
            'kdfParallelism' => $header->getKdfParallelism(),
            'kdfSaltB64' => $header->getKdfSalt(),
            'verifierNonceB64' => $header->getVerifierNonce(),
            'verifierCiphertextB64' => $header->getVerifierCiphertext(),
            'updatedAt' => $header->getUpdatedAt(),
        ];
    }

    private function serializePasskey(Passkey $p): array {
        return [
            'credentialId' => $p->getCredentialId(),
            'rpId' => $p->getRpId(),
            'blob' => $p->getBlob(),
            'revision' => $p->getRevision(),
            'deviceId' => $p->getDeviceId(),
            'deleted' => $p->getDeleted(),
            'createdAt' => $p->getCreatedAt(),
            'updatedAt' => $p->getUpdatedAt(),
        ];
    }

    private function requireUserId(): string {
        $user = $this->userSession->getUser();
        if ($user === null) {
            throw new \RuntimeException('Kein authentifizierter Nextcloud-Benutzer in der Session.');
        }

        return $user->getUID();
    }
}

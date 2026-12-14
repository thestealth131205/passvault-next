<?php

declare(strict_types=1);

namespace OCA\PassvaultNext\Db;

use OCP\AppFramework\Db\Entity;

/**
 * Eine Sync-Einheit für ein WebAuthn-Credential (Abschnitt 12.3.2 der Krypto-Spezifikation).
 * `blob` enthält das vollständige, vom Client erzeugte JSON-Objekt (Metadaten +
 * `wrapped_dek` + `encrypted_secret`) — der Server kann den privaten Schlüssel darin nicht
 * entschlüsseln, parst `blob` aber auch nicht; `credentialId`/`rpId`/`revision`/`deleted` sind
 * zusätzlich als eigene Spalten dupliziert, da sie für Delta-Sync/Tombstone-Abfragen ohne
 * JSON-Parsing im SQL-Layer gebraucht werden.
 *
 * @method string getCredentialId()
 * @method void setCredentialId(string $credentialId)
 * @method string getUserId()
 * @method void setUserId(string $userId)
 * @method string getRpId()
 * @method void setRpId(string $rpId)
 * @method string getBlob()
 * @method void setBlob(string $blob)
 * @method int getRevision()
 * @method void setRevision(int $revision)
 * @method string getDeviceId()
 * @method void setDeviceId(string $deviceId)
 * @method bool getDeleted()
 * @method void setDeleted(bool $deleted)
 * @method int getCreatedAt()
 * @method void setCreatedAt(int $createdAt)
 * @method int getUpdatedAt()
 * @method void setUpdatedAt(int $updatedAt)
 */
class Passkey extends Entity {
    protected $credentialId;
    protected $userId;
    protected $rpId;
    protected $blob;
    protected $revision;
    protected $deviceId;
    protected $deleted;
    protected $createdAt;
    protected $updatedAt;

    public function __construct() {
        $this->addType('revision', 'integer');
        $this->addType('deleted', 'boolean');
        $this->addType('createdAt', 'integer');
        $this->addType('updatedAt', 'integer');
    }
}

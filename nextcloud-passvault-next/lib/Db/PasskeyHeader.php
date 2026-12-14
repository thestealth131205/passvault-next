<?php

declare(strict_types=1);

namespace OCA\PassvaultNext\Db;

use OCP\AppFramework\Db\Entity;

/**
 * Vault-Header der Passkey-Krypto-Domäne (Abschnitt 12.3.1 der Krypto-Spezifikation) — ein
 * Header pro Nextcloud-Konto. Enthält nur KDF-Parameter und den `key_verifier`-Chiffretext,
 * niemals `MEK` oder Master-Secret selbst.
 *
 * @method string getUserId()
 * @method void setUserId(string $userId)
 * @method int getKdfMemoryKib()
 * @method void setKdfMemoryKib(int $kdfMemoryKib)
 * @method int getKdfIterations()
 * @method void setKdfIterations(int $kdfIterations)
 * @method int getKdfParallelism()
 * @method void setKdfParallelism(int $kdfParallelism)
 * @method string getKdfSalt()
 * @method void setKdfSalt(string $kdfSalt)
 * @method string getVerifierNonce()
 * @method void setVerifierNonce(string $verifierNonce)
 * @method string getVerifierCiphertext()
 * @method void setVerifierCiphertext(string $verifierCiphertext)
 * @method int getCreatedAt()
 * @method void setCreatedAt(int $createdAt)
 * @method int getUpdatedAt()
 * @method void setUpdatedAt(int $updatedAt)
 */
class PasskeyHeader extends Entity {
    protected $userId;
    protected $kdfMemoryKib;
    protected $kdfIterations;
    protected $kdfParallelism;
    protected $kdfSalt;
    protected $verifierNonce;
    protected $verifierCiphertext;
    protected $createdAt;
    protected $updatedAt;

    public function __construct() {
        $this->addType('kdfMemoryKib', 'integer');
        $this->addType('kdfIterations', 'integer');
        $this->addType('kdfParallelism', 'integer');
        $this->addType('createdAt', 'integer');
        $this->addType('updatedAt', 'integer');
    }
}

<?php

declare(strict_types=1);

namespace OCA\PassvaultNext\Db;

use OCP\AppFramework\Db\Entity;

/**
 * Ein Tresor (Vault). Speichert ausschließlich den verschlüsselten VK-Blob und
 * nicht-sensitive Metadaten (vault_id, Besitzer, Zeitstempel, Verschlüsselungszähler für die
 * Nonce-Disziplin aus Abschnitt 8 der Krypto-Spezifikation). Kein Tresor-Name im Klartext — das
 * wäre bereits ein Informationsleck gegenüber dem Server. Der Anzeigename liegt ausschließlich
 * als ASK-verschlüsselter Envelope in `nameBlob` vor (Abschnitt 15 der Krypto-Spezifikation).
 *
 * @method string getVaultId()
 * @method void setVaultId(string $vaultId)
 * @method string getUserId()
 * @method void setUserId(string $userId)
 * @method string getVkBlob()
 * @method void setVkBlob(string $vkBlob)
 * @method string|null getNameBlob()
 * @method void setNameBlob(?string $nameBlob)
 * @method int getEncCount()
 * @method void setEncCount(int $encCount)
 * @method int getCreatedAt()
 * @method void setCreatedAt(int $createdAt)
 * @method int getUpdatedAt()
 * @method void setUpdatedAt(int $updatedAt)
 */
class Vault extends Entity {
    protected $vaultId;
    protected $userId;
    protected $vkBlob;
    protected $nameBlob;
    protected $encCount;
    protected $createdAt;
    protected $updatedAt;

    public function __construct() {
        $this->addType('encCount', 'integer');
        $this->addType('createdAt', 'integer');
        $this->addType('updatedAt', 'integer');
    }
}

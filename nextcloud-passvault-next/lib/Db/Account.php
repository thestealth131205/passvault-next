<?php

declare(strict_types=1);

namespace OCA\PassvaultNext\Db;

use OCP\AppFramework\Db\Entity;

/**
 * Serverseitiger Zustand eines PassVault-Kontos (1:1 zu einem Nextcloud-Benutzerkonto).
 *
 * Enthält ausschließlich das, was Abschnitt 10 der Krypto-Spezifikation (docs/crypto-spec.md)
 * als "Server speichert" auflistet: Salt-Werte, KDF-Parameter, die Auth-Prüfsumme und den
 * verschlüsselten ASK-Blob. Niemals Klartext-Schlüsselmaterial.
 *
 * @method string getUserId()
 * @method void setUserId(string $userId)
 * @method string getUserSalt()
 * @method void setUserSalt(string $userSalt)
 * @method int getKdfVersion()
 * @method void setKdfVersion(int $kdfVersion)
 * @method int getKdfM()
 * @method void setKdfM(int $kdfM)
 * @method int getKdfT()
 * @method void setKdfT(int $kdfT)
 * @method int getKdfP()
 * @method void setKdfP(int $kdfP)
 * @method string getServerSalt()
 * @method void setServerSalt(string $serverSalt)
 * @method string getServerAuthHash()
 * @method void setServerAuthHash(string $serverAuthHash)
 * @method string getAskBlob()
 * @method void setAskBlob(string $askBlob)
 * @method int getCreatedAt()
 * @method void setCreatedAt(int $createdAt)
 * @method int getUpdatedAt()
 * @method void setUpdatedAt(int $updatedAt)
 */
class Account extends Entity {
    protected $userId;
    protected $userSalt;
    protected $kdfVersion;
    protected $kdfM;
    protected $kdfT;
    protected $kdfP;
    protected $serverSalt;
    protected $serverAuthHash;
    protected $askBlob;
    protected $createdAt;
    protected $updatedAt;

    public function __construct() {
        $this->addType('kdfVersion', 'integer');
        $this->addType('kdfM', 'integer');
        $this->addType('kdfT', 'integer');
        $this->addType('kdfP', 'integer');
        $this->addType('createdAt', 'integer');
        $this->addType('updatedAt', 'integer');
    }
}

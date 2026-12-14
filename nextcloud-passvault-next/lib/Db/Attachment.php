<?php

declare(strict_types=1);

namespace OCA\PassvaultNext\Db;

use OCP\AppFramework\Db\Entity;

/**
 * Ein verschlüsselter Dateianhang eines Tresor-Eintrags (Abschnitt 7 der Krypto-Spezifikation).
 *
 * `blob` ist der vollständige Envelope (Version + Nonce + Ciphertext + Tag) mit VK verschlüsselt,
 * AAD `"attachment|v1|<vaultId>|<itemId>|<attachmentId>"` — der Server sieht niemals Dateiname,
 * MIME-Typ oder Inhalt im Klartext (all das steckt, falls benötigt, innerhalb des verschlüsselten
 * Klartexts, den nur der Client kennt). Im Unterschied zu `Item::$blob` (Base64-Text in einer
 * TEXT-Spalte) wird `blob` hier als Rohbinärdaten in einer BLOB-Spalte gespeichert, um die
 * Base64-Overhead von ca. 33% bei potenziell großen Dateianhängen zu vermeiden.
 *
 * @method string getAttachmentId()
 * @method void setAttachmentId(string $attachmentId)
 * @method string getItemId()
 * @method void setItemId(string $itemId)
 * @method string getVaultId()
 * @method void setVaultId(string $vaultId)
 * @method int getEnvelopeVersion()
 * @method void setEnvelopeVersion(int $envelopeVersion)
 * @method string getBlob()
 * @method void setBlob(string $blob)
 * @method int getCreatedAt()
 * @method void setCreatedAt(int $createdAt)
 * @method int getUpdatedAt()
 * @method void setUpdatedAt(int $updatedAt)
 */
class Attachment extends Entity {
    protected $attachmentId;
    protected $itemId;
    protected $vaultId;
    protected $envelopeVersion;
    protected $blob;
    protected $createdAt;
    protected $updatedAt;

    public function __construct() {
        $this->addType('envelopeVersion', 'integer');
        $this->addType('createdAt', 'integer');
        $this->addType('updatedAt', 'integer');
    }
}

<?php

declare(strict_types=1);

namespace OCA\PassvaultNext\Db;

use OCP\AppFramework\Db\Entity;

/**
 * Ein verschlüsselter Tresor-Eintrag (Abschnitt 7 der Krypto-Spezifikation).
 *
 * `blob` ist der vollständige Base64-Envelope (Version + Nonce + Ciphertext + Tag) für das
 * JSON-Klartext-Objekt aus Abschnitt 7; `envelopeVersion` ist redundant dasselbe Byte wie
 * `blob[0]`, aber als eigene Spalte gespeichert, damit künftige Krypto-Agilität (Abschnitt 9)
 * ohne Dekodieren jedes Blobs nach Version filtern kann. Serverseitig niemals im Klartext:
 * Titel, Benutzername, Passwort, Notizen, TOTP-Secret — all das steckt ausschließlich innerhalb
 * des verschlüsselten `blob`. `plainUrl` ist die einzige bewusste Ausnahme: bleibt NULL, solange
 * der Nutzer die optionale Komfort-Funktion "Passwörter immer bereitstellen" (Abschnitt 14 der
 * Krypto-Spezifikation) nicht aktiviert — dann spiegelt der Client dort nur die Domain
 * (registrable domain), nicht den vollen Pfad/Query-String, unverschlüsselt.
 *
 * @method string getItemId()
 * @method void setItemId(string $itemId)
 * @method string getVaultId()
 * @method void setVaultId(string $vaultId)
 * @method int getEnvelopeVersion()
 * @method void setEnvelopeVersion(int $envelopeVersion)
 * @method string getBlob()
 * @method void setBlob(string $blob)
 * @method string|null getPlainUrl()
 * @method void setPlainUrl(?string $plainUrl)
 * @method int getCreatedAt()
 * @method void setCreatedAt(int $createdAt)
 * @method int getUpdatedAt()
 * @method void setUpdatedAt(int $updatedAt)
 */
class Item extends Entity {
    protected $itemId;
    protected $vaultId;
    protected $envelopeVersion;
    protected $blob;
    protected $plainUrl;
    protected $createdAt;
    protected $updatedAt;

    public function __construct() {
        $this->addType('envelopeVersion', 'integer');
        $this->addType('createdAt', 'integer');
        $this->addType('updatedAt', 'integer');
    }
}

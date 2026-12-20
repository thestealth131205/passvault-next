<?php

declare(strict_types=1);

namespace OCA\PassvaultNext\Controller;

use OCA\PassvaultNext\AppInfo\Application;
use OCA\PassvaultNext\Db\Attachment;
use OCA\PassvaultNext\Db\AttachmentMapper;
use OCA\PassvaultNext\Db\Item;
use OCA\PassvaultNext\Db\ItemMapper;
use OCA\PassvaultNext\Db\Vault;
use OCA\PassvaultNext\Db\VaultMapper;
use OCA\PassvaultNext\Service\CryptoService;
use OCA\PassvaultNext\Service\ValidationException;
use OCP\AppFramework\Controller;
use OCP\AppFramework\Db\DoesNotExistException;
use OCP\AppFramework\Http;
use OCP\AppFramework\Http\Attribute\NoAdminRequired;
use OCP\AppFramework\Http\Attribute\NoCSRFRequired;
use OCP\AppFramework\Http\JSONResponse;
use OCP\AppFramework\Utility\ITimeFactory;
use OCP\IDBConnection;
use OCP\IRequest;
use OCP\IUserSession;
use Psr\Log\LoggerInterface;

/**
 * Tresor-Verwaltung (Erstellen, Auflisten, Löschen, VK-Rotation) nach docs/crypto-spec.md
 * Abschnitt 3, 7 und 8. Der initiale Default-Tresor wird bereits bei der Registrierung angelegt
 * (siehe AuthController::register()) — dieser Controller ist für alle *weiteren* Tresore sowie
 * für die VK-Rotation zuständig.
 *
 * Alle Endpunkte prüfen Tresor-Besitz über `vault.user_id === angemeldeter Nextcloud-Benutzer`,
 * damit kein Benutzer auf Tresore eines anderen Kontos zugreifen kann — unabhängig davon, dass
 * die Inhalte ohnehin Zero-Knowledge-verschlüsselt sind (Defense in Depth).
 */
#[NoAdminRequired]
#[NoCSRFRequired]
class VaultController extends Controller {
    public function __construct(
        IRequest $request,
        private IUserSession $userSession,
        private IDBConnection $db,
        private VaultMapper $vaultMapper,
        private ItemMapper $itemMapper,
        private AttachmentMapper $attachmentMapper,
        private CryptoService $crypto,
        private ITimeFactory $timeFactory,
        private LoggerInterface $logger,
    ) {
        parent::__construct(Application::APP_ID, $request);
    }

    /**
     * Listet alle Tresore des angemeldeten Benutzers (vkBlob + Metadaten, kein Klartext).
     */
    public function index(): JSONResponse {
        $userId = $this->requireUserId();

        $vaults = array_map(
            static fn (Vault $v): array => [
                'vaultId' => $v->getVaultId(),
                'vkBlob' => $v->getVkBlob(),
                'nameBlob' => $v->getNameBlob(),
                'encCount' => $v->getEncCount(),
                'createdAt' => $v->getCreatedAt(),
                'updatedAt' => $v->getUpdatedAt(),
            ],
            $this->vaultMapper->findByUserId($userId)
        );

        return new JSONResponse(['vaults' => $vaults]);
    }

    /**
     * Legt einen zusätzlichen Tresor an. `vkBlob` ist der mit ASK verpackte VK
     * (AAD `"vault-key|v1|<vaultId>"`, siehe Abschnitt 3/7) — der Server sieht den VK nie im
     * Klartext.
     *
     * Erwarteter Request-Body:
     * {"vaultId": "<string>", "vkBlob": "<base64 Envelope, 32 Byte>", "nameBlob": "<optional, base64 Envelope>"}
     *
     * `nameBlob` ist der mit ASK verschlüsselte Anzeigename (Abschnitt 15, AAD
     * `"vault-name|v1|<vaultId>"`).
     */
    public function create(string $vaultId = '', string $vkBlob = '', ?string $nameBlob = null): JSONResponse {
        $userId = $this->requireUserId();

        if ($vaultId === '') {
            return new JSONResponse(['error' => 'invalid_request', 'message' => 'vaultId fehlt'], Http::STATUS_BAD_REQUEST);
        }

        try {
            $this->vaultMapper->findByVaultId($vaultId);
            return new JSONResponse(['error' => 'vault_already_exists'], Http::STATUS_CONFLICT);
        } catch (DoesNotExistException) {
            // gewünschter Fall — vaultId ist noch frei
        }

        try {
            $vkBlobRaw = $this->crypto->decodeFixedEnvelope($vkBlob, CryptoService::AUTH_KEY_LENGTH, 'vkBlob');
            $nameBlobRaw = ($nameBlob === null || $nameBlob === '') ? null : $this->decodeNameBlob($nameBlob);
        } catch (ValidationException $e) {
            return new JSONResponse(['error' => 'invalid_request', 'message' => $e->getMessage()], Http::STATUS_BAD_REQUEST);
        }

        $now = $this->timeFactory->getTime();
        $vault = new Vault();
        $vault->setVaultId($vaultId);
        $vault->setUserId($userId);
        $vault->setVkBlob(base64_encode($vkBlobRaw));
        $vault->setNameBlob($nameBlobRaw === null ? null : base64_encode($nameBlobRaw));
        $vault->setEncCount(0);
        $vault->setCreatedAt($now);
        $vault->setUpdatedAt($now);

        $this->vaultMapper->insert($vault);

        return new JSONResponse(['vaultId' => $vaultId, 'createdAt' => $now], Http::STATUS_CREATED);
    }

    /**
     * Benennt einen Tresor um (Abschnitt 15). Ersetzt ausschließlich `name_blob` — `vault_id`,
     * `vk_blob`, alle Einträge und Anhänge bleiben unverändert. Der neue Name wird clientseitig mit
     * dem ASK verschlüsselt (AAD `"vault-name|v1|<vaultId>"`), der Server sieht ihn nie im
     * Klartext. Ein leerer `nameBlob` entfernt den Namen wieder (Clients zeigen dann einen
     * Ersatznamen an).
     *
     * Erwarteter Request-Body: {"nameBlob": "<base64 Envelope>" | ""}
     */
    public function update(string $vaultId, string $nameBlob = ''): JSONResponse {
        $userId = $this->requireUserId();

        $vault = $this->findOwnedVault($vaultId, $userId);
        if ($vault === null) {
            return new JSONResponse(['error' => 'not_found'], Http::STATUS_NOT_FOUND);
        }

        try {
            $nameBlobRaw = $nameBlob === '' ? null : $this->decodeNameBlob($nameBlob);
        } catch (ValidationException $e) {
            return new JSONResponse(['error' => 'invalid_request', 'message' => $e->getMessage()], Http::STATUS_BAD_REQUEST);
        }

        $now = $this->timeFactory->getTime();
        $vault->setNameBlob($nameBlobRaw === null ? null : base64_encode($nameBlobRaw));
        $vault->setUpdatedAt($now);
        $this->vaultMapper->update($vault);

        return new JSONResponse([
            'vaultId' => $vaultId,
            'nameBlob' => $vault->getNameBlob(),
            'updatedAt' => $now,
        ]);
    }

    /**
     * Löscht einen Tresor samt aller enthaltenen Einträge. Unwiderruflich — es gibt serverseitig
     * keine Papierkorb-Funktion für verschlüsselte Blobs, da der Server deren Inhalt ohnehin nicht
     * kennt und daher auch keine sinnvolle Wiederherstellungs-UI anbieten könnte.
     */
    public function destroy(string $vaultId): JSONResponse {
        $userId = $this->requireUserId();

        $vault = $this->findOwnedVault($vaultId, $userId);
        if ($vault === null) {
            return new JSONResponse(['error' => 'not_found'], Http::STATUS_NOT_FOUND);
        }

        $this->db->beginTransaction();
        try {
            $this->attachmentMapper->deleteByVaultId($vaultId);
            $this->itemMapper->deleteByVaultId($vaultId);
            $this->vaultMapper->delete($vault);
            $this->db->commit();
        } catch (\Throwable $e) {
            $this->db->rollBack();
            $this->logger->error('PassVault-Tresor-Löschung fehlgeschlagen', ['exception' => $e, 'app' => Application::APP_ID]);
            return new JSONResponse(['error' => 'delete_failed'], Http::STATUS_INTERNAL_SERVER_ERROR);
        }

        return new JSONResponse(['deleted' => true]);
    }

    /**
     * VK-Rotation (Abschnitt 8): wird vom Client ausgelöst, bevor das harte Limit von
     * `CryptoService::VK_ENCRYPTION_LIMIT` Verschlüsselungsvorgängen unter dem aktuellen VK
     * erreicht wird (der Client sieht `encCount` über index()/login() und entscheidet selbst,
     * wann er rotiert — der Server lehnt neue Schreibvorgänge erst *bei* Erreichen des Limits ab,
     * siehe ItemController).
     *
     * Der Client entschlüsselt lokal alle Einträge und Anhänge mit dem alten VK, erzeugt einen
     * neuen VK, verschlüsselt ASK-seitig den neuen VK-Blob sowie **alle** Einträge und Anhänge des
     * Tresors neu und sendet hier den kompletten neuen Zustand. Der Server ersetzt vkBlob, alle
     * Item-Blobs und alle Anhang-Blobs in einer einzigen Transaktion und setzt den Zähler zurück —
     * damit entsteht nie ein Zwischenzustand, in dem ein Teil der Daten noch mit dem alten, ein
     * anderer Teil schon mit dem neuen VK verschlüsselt ist.
     *
     * Erwarteter Request-Body:
     * {
     *   "newVkBlob": "<base64 Envelope, 32 Byte>",
     *   "items": [ {"itemId": "<string>", "blob": "<base64 Envelope>"}, ... ],
     *   "attachments": [ {"attachmentId": "<string>", "blob": "<base64 Envelope>"}, ... ]
     * }
     *
     * `items`/`attachments` müssen jeweils exakt die Menge der aktuell im Tresor vorhandenen
     * `itemId`s/`attachmentId`s enthalten (keine fehlenden, keine zusätzlichen) — sonst wird die
     * Rotation abgelehnt, um stillschweigenden Datenverlust oder das Einschleusen fremder
     * Einträge/Anhänge zu verhindern.
     */
    public function rotateKey(string $vaultId, string $newVkBlob = '', array $items = [], array $attachments = []): JSONResponse {
        $userId = $this->requireUserId();

        $vault = $this->findOwnedVault($vaultId, $userId);
        if ($vault === null) {
            return new JSONResponse(['error' => 'not_found'], Http::STATUS_NOT_FOUND);
        }

        try {
            $newVkBlobRaw = $this->crypto->decodeFixedEnvelope($newVkBlob, CryptoService::AUTH_KEY_LENGTH, 'newVkBlob');

            $newBlobsByItemId = [];
            foreach ($items as $entry) {
                $itemId = (string)($entry['itemId'] ?? '');
                $blob = (string)($entry['blob'] ?? '');
                if ($itemId === '') {
                    throw new ValidationException('items[].itemId fehlt');
                }
                $newBlobsByItemId[$itemId] = $this->crypto->decodeVariableEnvelope($blob, "items[{$itemId}].blob");
            }

            $newBlobsByAttachmentId = [];
            foreach ($attachments as $entry) {
                $attachmentId = (string)($entry['attachmentId'] ?? '');
                $blob = (string)($entry['blob'] ?? '');
                if ($attachmentId === '') {
                    throw new ValidationException('attachments[].attachmentId fehlt');
                }
                $newBlobsByAttachmentId[$attachmentId] = $this->crypto->decodeVariableEnvelope($blob, "attachments[{$attachmentId}].blob");
            }
        } catch (ValidationException $e) {
            return new JSONResponse(['error' => 'invalid_request', 'message' => $e->getMessage()], Http::STATUS_BAD_REQUEST);
        }

        $existingItems = $this->itemMapper->findByVaultId($vaultId);
        $existingItemIds = array_map(static fn (Item $i): string => $i->getItemId(), $existingItems);

        if (array_diff($existingItemIds, array_keys($newBlobsByItemId)) !== []
            || array_diff(array_keys($newBlobsByItemId), $existingItemIds) !== []) {
            return new JSONResponse(
                ['error' => 'item_set_mismatch', 'message' => 'items muss exakt die vorhandenen Einträge des Tresors enthalten'],
                Http::STATUS_CONFLICT
            );
        }

        $existingAttachments = $this->attachmentMapper->findByVaultId($vaultId);
        $existingAttachmentIds = array_map(static fn (Attachment $a): string => $a->getAttachmentId(), $existingAttachments);

        if (array_diff($existingAttachmentIds, array_keys($newBlobsByAttachmentId)) !== []
            || array_diff(array_keys($newBlobsByAttachmentId), $existingAttachmentIds) !== []) {
            return new JSONResponse(
                ['error' => 'attachment_set_mismatch', 'message' => 'attachments muss exakt die vorhandenen Anhänge des Tresors enthalten'],
                Http::STATUS_CONFLICT
            );
        }

        $now = $this->timeFactory->getTime();

        $this->db->beginTransaction();
        try {
            $vault->setVkBlob(base64_encode($newVkBlobRaw));
            $vault->setEncCount(0);
            $vault->setUpdatedAt($now);
            $this->vaultMapper->update($vault);

            foreach ($existingItems as $item) {
                $item->setBlob(base64_encode($newBlobsByItemId[$item->getItemId()]));
                $item->setEnvelopeVersion(CryptoService::ENVELOPE_VERSION);
                // `updated_at` bleibt bewusst unverändert: Die Rotation ändert keinen Inhalt, und
                // Clients sortieren Vorschläge nach dem Änderungszeitpunkt (Abschnitt 18.1).
                $this->itemMapper->update($item);
            }

            foreach ($existingAttachments as $attachment) {
                $attachment->setBlob($newBlobsByAttachmentId[$attachment->getAttachmentId()]);
                $attachment->setEnvelopeVersion(CryptoService::ENVELOPE_VERSION);
                $this->attachmentMapper->update($attachment);
            }

            $this->db->commit();
        } catch (\Throwable $e) {
            $this->db->rollBack();
            $this->logger->error('PassVault-VK-Rotation fehlgeschlagen', ['exception' => $e, 'app' => Application::APP_ID]);
            return new JSONResponse(['error' => 'rotation_failed'], Http::STATUS_INTERNAL_SERVER_ERROR);
        }

        return new JSONResponse(['rotated' => true, 'vaultId' => $vaultId, 'encCount' => 0]);
    }

    /**
     * @throws ValidationException
     */
    private function decodeNameBlob(string $nameBlob): string {
        $raw = $this->crypto->decodeVariableEnvelope($nameBlob, 'nameBlob');
        if (\strlen($raw) > CryptoService::VAULT_NAME_MAX_ENVELOPE_LENGTH) {
            throw new ValidationException(sprintf('nameBlob überschreitet die Maximallänge von %d Byte', CryptoService::VAULT_NAME_MAX_ENVELOPE_LENGTH));
        }

        return $raw;
    }

    private function findOwnedVault(string $vaultId, string $userId): ?Vault {
        try {
            $vault = $this->vaultMapper->findByVaultId($vaultId);
        } catch (DoesNotExistException) {
            return null;
        }

        if ($vault->getUserId() !== $userId) {
            return null;
        }

        return $vault;
    }

    private function requireUserId(): string {
        $user = $this->userSession->getUser();
        if ($user === null) {
            throw new \RuntimeException('Kein authentifizierter Nextcloud-Benutzer in der Session.');
        }

        return $user->getUID();
    }
}

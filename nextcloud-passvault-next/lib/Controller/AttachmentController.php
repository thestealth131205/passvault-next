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
 * CRUD für Dateianhänge eines Tresor-Eintrags (Abschnitt 7 der Krypto-Spezifikation).
 *
 * Der Server sieht hier ausschließlich den fertigen Envelope (Version + Nonce + Ciphertext +
 * Tag) — niemals Dateiname, MIME-Typ oder Inhalt im Klartext. Anhänge werden wie Tresor-Einträge
 * mit VK verschlüsselt (AAD `"attachment|v1|<vaultId>|<itemId>|<attachmentId>"`), zählen daher
 * ebenfalls gegen `CryptoService::VK_ENCRYPTION_LIMIT` (Abschnitt 8) und werden bei einer
 * VK-Rotation (`VaultController::rotateKey()`) zusammen mit allen Item-Blobs atomar neu
 * verschlüsselt.
 *
 * `index()` liefert bewusst nur Metadaten ohne `blob` (Anhänge können groß sein) — der Inhalt
 * wird erst über `show()` einzeln abgerufen.
 */
#[NoAdminRequired]
#[NoCSRFRequired]
class AttachmentController extends Controller {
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
     * Listet die Metadaten aller Anhänge eines Eintrags (ohne `blob`).
     */
    public function index(string $itemId): JSONResponse {
        $userId = $this->requireUserId();

        if ($this->findOwnedItem($itemId, $userId) === null) {
            return new JSONResponse(['error' => 'not_found'], Http::STATUS_NOT_FOUND);
        }

        $attachments = array_map(
            static fn (Attachment $a): array => [
                'attachmentId' => $a->getAttachmentId(),
                'itemId' => $a->getItemId(),
                'vaultId' => $a->getVaultId(),
                'envelopeVersion' => $a->getEnvelopeVersion(),
                'size' => \strlen($a->getBlob()),
                'createdAt' => $a->getCreatedAt(),
                'updatedAt' => $a->getUpdatedAt(),
            ],
            $this->attachmentMapper->findByItemId($itemId)
        );

        return new JSONResponse(['attachments' => $attachments]);
    }

    /**
     * Liefert den vollständigen Envelope eines einzelnen Anhangs (Base64-kodiert).
     */
    public function show(string $attachmentId): JSONResponse {
        $userId = $this->requireUserId();

        try {
            $attachment = $this->attachmentMapper->findByAttachmentId($attachmentId);
        } catch (DoesNotExistException) {
            return new JSONResponse(['error' => 'not_found'], Http::STATUS_NOT_FOUND);
        }

        if ($this->findOwnedVault($attachment->getVaultId(), $userId) === null) {
            return new JSONResponse(['error' => 'not_found'], Http::STATUS_NOT_FOUND);
        }

        return new JSONResponse([
            'attachmentId' => $attachment->getAttachmentId(),
            'itemId' => $attachment->getItemId(),
            'vaultId' => $attachment->getVaultId(),
            'envelopeVersion' => $attachment->getEnvelopeVersion(),
            'blob' => base64_encode($attachment->getBlob()),
            'createdAt' => $attachment->getCreatedAt(),
            'updatedAt' => $attachment->getUpdatedAt(),
        ]);
    }

    /**
     * Legt einen neuen Dateianhang an. `blob` ist mit VK verschlüsselt,
     * AAD `"attachment|v1|<vaultId>|<itemId>|<attachmentId>"` — vom Client vor dem Aufruf
     * gebildet, der Server prüft die AAD-Bindung nicht selbst (das kann er nicht, ohne VK).
     *
     * Erwarteter Request-Body: {"attachmentId": "<string>", "blob": "<base64 Envelope>"}
     */
    public function create(string $itemId, string $attachmentId = '', string $blob = ''): JSONResponse {
        $userId = $this->requireUserId();

        $item = $this->findOwnedItem($itemId, $userId);
        if ($item === null) {
            return new JSONResponse(['error' => 'not_found'], Http::STATUS_NOT_FOUND);
        }

        if ($attachmentId === '') {
            return new JSONResponse(['error' => 'invalid_request', 'message' => 'attachmentId fehlt'], Http::STATUS_BAD_REQUEST);
        }

        try {
            $this->attachmentMapper->findByAttachmentId($attachmentId);
            return new JSONResponse(['error' => 'attachment_already_exists'], Http::STATUS_CONFLICT);
        } catch (DoesNotExistException) {
            // gewünschter Fall
        }

        if (\strlen($blob) > CryptoService::ATTACHMENT_MAX_ENVELOPE_LENGTH) {
            return new JSONResponse(['error' => 'attachment_too_large'], Http::STATUS_REQUEST_ENTITY_TOO_LARGE);
        }

        try {
            $blobRaw = $this->crypto->decodeVariableEnvelope($blob, 'blob');
        } catch (ValidationException $e) {
            return new JSONResponse(['error' => 'invalid_request', 'message' => $e->getMessage()], Http::STATUS_BAD_REQUEST);
        }

        $vault = $this->findOwnedVault($item->getVaultId(), $userId);
        if ($vault === null) {
            return new JSONResponse(['error' => 'not_found'], Http::STATUS_NOT_FOUND);
        }

        if ($vault->getEncCount() >= CryptoService::VK_ENCRYPTION_LIMIT) {
            return new JSONResponse(['error' => 'vk_rotation_required'], Http::STATUS_CONFLICT);
        }

        $now = $this->timeFactory->getTime();
        $attachment = new Attachment();
        $attachment->setAttachmentId($attachmentId);
        $attachment->setItemId($itemId);
        $attachment->setVaultId($item->getVaultId());
        $attachment->setEnvelopeVersion(\ord($blobRaw[0]));
        $attachment->setBlob($blobRaw);
        $attachment->setCreatedAt($now);
        $attachment->setUpdatedAt($now);

        $this->db->beginTransaction();
        try {
            $this->attachmentMapper->insert($attachment);
            $vault->setEncCount($vault->getEncCount() + 1);
            $vault->setUpdatedAt($now);
            $this->vaultMapper->update($vault);
            $this->db->commit();
        } catch (\Throwable $e) {
            $this->db->rollBack();
            $this->logger->error('PassVault-Anhang-Erstellung fehlgeschlagen', ['exception' => $e, 'app' => Application::APP_ID]);
            return new JSONResponse(['error' => 'create_failed'], Http::STATUS_INTERNAL_SERVER_ERROR);
        }

        return new JSONResponse(['attachmentId' => $attachmentId, 'createdAt' => $now], Http::STATUS_CREATED);
    }

    public function destroy(string $attachmentId): JSONResponse {
        $userId = $this->requireUserId();

        try {
            $attachment = $this->attachmentMapper->findByAttachmentId($attachmentId);
        } catch (DoesNotExistException) {
            return new JSONResponse(['error' => 'not_found'], Http::STATUS_NOT_FOUND);
        }

        if ($this->findOwnedVault($attachment->getVaultId(), $userId) === null) {
            return new JSONResponse(['error' => 'not_found'], Http::STATUS_NOT_FOUND);
        }

        $this->attachmentMapper->delete($attachment);

        return new JSONResponse(['deleted' => true]);
    }

    private function findOwnedItem(string $itemId, string $userId): ?Item {
        try {
            $item = $this->itemMapper->findByItemId($itemId);
        } catch (DoesNotExistException) {
            return null;
        }

        if ($this->findOwnedVault($item->getVaultId(), $userId) === null) {
            return null;
        }

        return $item;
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

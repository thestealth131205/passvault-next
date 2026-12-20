<?php

declare(strict_types=1);

namespace OCA\PassvaultNext\Controller;

use OCA\PassvaultNext\AppInfo\Application;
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
 * CRUD für Tresor-Einträge (Abschnitt 7 der Krypto-Spezifikation).
 *
 * Der Server sieht hier ausschließlich den fertigen Envelope (Version + Nonce + Ciphertext +
 * Tag) — niemals Titel, Benutzername, Passwort, URL, Notizen oder TOTP-Secret im Klartext. Jeder
 * Schreibvorgang gehört zu genau einem Tresor; Zugriff ist nur möglich, wenn der Tresor dem
 * aktuell angemeldeten Nextcloud-Benutzer gehört (Besitzprüfung analog zu VaultController).
 *
 * Jede erfolgreiche Erstellung/Änderung erhöht `encCount` des zugehörigen Tresors (Nonce-Disziplin,
 * Abschnitt 8) — ab `CryptoService::VK_ENCRYPTION_LIMIT` lehnt der Server weitere Schreibvorgänge
 * ab, bis der Client per `VaultController::rotateKey()` eine VK-Rotation durchgeführt hat.
 */
#[NoAdminRequired]
#[NoCSRFRequired]
class ItemController extends Controller {
    /** Obergrenze für `batchDestroy()` pro Aufruf; Clients teilen größere Mengen auf. */
    public const BATCH_DELETE_MAX_ITEMS = 1000;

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
     * Listet alle Einträge eines Tresors (verschlüsselte Blobs, keine Entschlüsselung
     * serverseitig möglich oder vorgesehen).
     */
    public function index(string $vaultId): JSONResponse {
        $userId = $this->requireUserId();

        if ($this->findOwnedVault($vaultId, $userId) === null) {
            return new JSONResponse(['error' => 'not_found'], Http::STATUS_NOT_FOUND);
        }

        $items = array_map(
            static fn (Item $i): array => [
                'itemId' => $i->getItemId(),
                'vaultId' => $i->getVaultId(),
                'blob' => $i->getBlob(),
                'plainUrl' => $i->getPlainUrl(),
                'createdAt' => $i->getCreatedAt(),
                'updatedAt' => $i->getUpdatedAt(),
            ],
            $this->itemMapper->findByVaultId($vaultId)
        );

        return new JSONResponse(['items' => $items]);
    }

    /**
     * Prüft, ob für eine Domain ein Eintrag existiert — ausschließlich anhand von `plainUrl`
     * (Abschnitt 14), ohne den Blob zu laden. Dient der Browser-Erweiterung/Android dazu, auch im
     * gesperrten Zustand ein echtes "Eintrag vorhanden" statt "keine Einträge" anzuzeigen, wenn
     * der Nutzer "Passwörter immer bereitstellen" aktiviert hat. Liefert ausschließlich
     * `itemId`/`vaultId`, niemals Titel/Benutzername/Passwort.
     */
    public function lookup(string $plainUrl = ''): JSONResponse {
        $userId = $this->requireUserId();

        if ($plainUrl === '') {
            return new JSONResponse(['error' => 'invalid_request', 'message' => 'plainUrl fehlt'], Http::STATUS_BAD_REQUEST);
        }

        $matches = array_map(
            static fn (Item $i): array => [
                'itemId' => $i->getItemId(),
                'vaultId' => $i->getVaultId(),
            ],
            $this->itemMapper->findByPlainUrlForUser($userId, $plainUrl)
        );

        return new JSONResponse(['matches' => $matches]);
    }

    /**
     * Legt einen neuen Tresor-Eintrag an. `blob` ist mit VK verschlüsselt,
     * AAD `"item|v1|<vaultId>|<itemId>"` (Abschnitt 7) — vom Client vor dem Aufruf gebildet, der
     * Server prüft die AAD-Bindung nicht selbst (das kann er nicht, ohne VK), sie ist allein für
     * die clientseitige Entschlüsselung relevant.
     *
     * Erwarteter Request-Body: {"itemId": "<string>", "blob": "<base64 Envelope>",
     * "plainUrl": "<optional, nur bei aktivierter 'Passwörter immer bereitstellen'-Option>"}
     */
    public function create(string $vaultId, string $itemId = '', string $blob = '', string $plainUrl = ''): JSONResponse {
        $userId = $this->requireUserId();

        $vault = $this->findOwnedVault($vaultId, $userId);
        if ($vault === null) {
            return new JSONResponse(['error' => 'not_found'], Http::STATUS_NOT_FOUND);
        }

        if ($itemId === '') {
            return new JSONResponse(['error' => 'invalid_request', 'message' => 'itemId fehlt'], Http::STATUS_BAD_REQUEST);
        }

        if ($plainUrl !== null && \strlen($plainUrl) > 255) {
            return new JSONResponse(['error' => 'invalid_request', 'message' => 'plainUrl zu lang'], Http::STATUS_BAD_REQUEST);
        }

        try {
            $this->itemMapper->findByItemId($itemId);
            return new JSONResponse(['error' => 'item_already_exists'], Http::STATUS_CONFLICT);
        } catch (DoesNotExistException) {
            // gewünschter Fall
        }

        try {
            $blobRaw = $this->crypto->decodeVariableEnvelope($blob, 'blob');
        } catch (ValidationException $e) {
            return new JSONResponse(['error' => 'invalid_request', 'message' => $e->getMessage()], Http::STATUS_BAD_REQUEST);
        }

        if ($vault->getEncCount() >= CryptoService::VK_ENCRYPTION_LIMIT) {
            return new JSONResponse(['error' => 'vk_rotation_required'], Http::STATUS_CONFLICT);
        }

        $now = $this->timeFactory->getTime();
        $item = new Item();
        $item->setItemId($itemId);
        $item->setVaultId($vaultId);
        $item->setEnvelopeVersion(\ord($blobRaw[0]));
        $item->setBlob(base64_encode($blobRaw));
        $item->setPlainUrl($plainUrl !== '' ? $plainUrl : null);
        $item->setCreatedAt($now);
        $item->setUpdatedAt($now);

        $this->db->beginTransaction();
        try {
            $this->itemMapper->insert($item);
            $vault->setEncCount($vault->getEncCount() + 1);
            $vault->setUpdatedAt($now);
            $this->vaultMapper->update($vault);
            $this->db->commit();
        } catch (\Throwable $e) {
            $this->db->rollBack();
            $this->logger->error('PassVault-Item-Erstellung fehlgeschlagen', ['exception' => $e, 'app' => Application::APP_ID]);
            return new JSONResponse(['error' => 'create_failed'], Http::STATUS_INTERNAL_SERVER_ERROR);
        }

        return new JSONResponse(['itemId' => $itemId, 'createdAt' => $now], Http::STATUS_CREATED);
    }

    /**
     * Aktualisiert den Blob eines bestehenden Eintrags (z. B. nach Passwort-Änderung im Eintrag
     * selbst). Erzeugt clientseitig immer eine neue Nonce — niemals dieselbe Nonce zweimal unter
     * demselben VK verwenden (Abschnitt 8).
     *
     * Erwarteter Request-Body: {"blob": "<base64 Envelope>"}
     */
    public function update(string $itemId, string $blob = '', string $plainUrl = ''): JSONResponse {
        $userId = $this->requireUserId();

        try {
            $item = $this->itemMapper->findByItemId($itemId);
        } catch (DoesNotExistException) {
            return new JSONResponse(['error' => 'not_found'], Http::STATUS_NOT_FOUND);
        }

        $vault = $this->findOwnedVault($item->getVaultId(), $userId);
        if ($vault === null) {
            return new JSONResponse(['error' => 'not_found'], Http::STATUS_NOT_FOUND);
        }

        if (\strlen($plainUrl) > 255) {
            return new JSONResponse(['error' => 'invalid_request', 'message' => 'plainUrl zu lang'], Http::STATUS_BAD_REQUEST);
        }

        try {
            $blobRaw = $this->crypto->decodeVariableEnvelope($blob, 'blob');
        } catch (ValidationException $e) {
            return new JSONResponse(['error' => 'invalid_request', 'message' => $e->getMessage()], Http::STATUS_BAD_REQUEST);
        }

        if ($vault->getEncCount() >= CryptoService::VK_ENCRYPTION_LIMIT) {
            return new JSONResponse(['error' => 'vk_rotation_required'], Http::STATUS_CONFLICT);
        }

        $now = $this->timeFactory->getTime();
        $item->setEnvelopeVersion(\ord($blobRaw[0]));
        $item->setBlob(base64_encode($blobRaw));
        $item->setPlainUrl($plainUrl !== '' ? $plainUrl : null);
        $item->setUpdatedAt($now);

        $this->db->beginTransaction();
        try {
            $this->itemMapper->update($item);
            $vault->setEncCount($vault->getEncCount() + 1);
            $vault->setUpdatedAt($now);
            $this->vaultMapper->update($vault);
            $this->db->commit();
        } catch (\Throwable $e) {
            $this->db->rollBack();
            $this->logger->error('PassVault-Item-Aktualisierung fehlgeschlagen', ['exception' => $e, 'app' => Application::APP_ID]);
            return new JSONResponse(['error' => 'update_failed'], Http::STATUS_INTERNAL_SERVER_ERROR);
        }

        return new JSONResponse(['itemId' => $itemId, 'updatedAt' => $now]);
    }

    public function destroy(string $itemId): JSONResponse {
        $userId = $this->requireUserId();

        try {
            $item = $this->itemMapper->findByItemId($itemId);
        } catch (DoesNotExistException) {
            return new JSONResponse(['error' => 'not_found'], Http::STATUS_NOT_FOUND);
        }

        if ($this->findOwnedVault($item->getVaultId(), $userId) === null) {
            return new JSONResponse(['error' => 'not_found'], Http::STATUS_NOT_FOUND);
        }

        $this->attachmentMapper->deleteByItemId($itemId);
        $this->itemMapper->delete($item);

        return new JSONResponse(['deleted' => true]);
    }

    /**
     * Sammel-Löschen (Abschnitt 18.2): löscht mehrere Einträge samt Anhängen in einer
     * Transaktion. Gelöscht werden nur Einträge aus Tresoren des angemeldeten Nutzers; fremde
     * oder unbekannte IDs werden nicht verraten, sondern landen in `notFound`.
     *
     * Erwarteter Request-Body: {"itemIds": ["<itemId>", …]} mit höchstens
     * `BATCH_DELETE_MAX_ITEMS` Einträgen. Antwort: {"deleted": [...], "notFound": [...]}.
     */
    public function batchDestroy(array $itemIds = []): JSONResponse {
        $userId = $this->requireUserId();

        if ($itemIds === []) {
            return new JSONResponse(['error' => 'invalid_request', 'message' => 'itemIds fehlt oder ist leer'], Http::STATUS_BAD_REQUEST);
        }
        if (\count($itemIds) > self::BATCH_DELETE_MAX_ITEMS) {
            return new JSONResponse(
                ['error' => 'invalid_request', 'message' => 'Höchstens ' . self::BATCH_DELETE_MAX_ITEMS . ' Einträge pro Aufruf'],
                Http::STATUS_BAD_REQUEST
            );
        }

        $requested = [];
        foreach ($itemIds as $itemId) {
            if (!\is_string($itemId) || $itemId === '' || \strlen($itemId) > 64) {
                return new JSONResponse(['error' => 'invalid_request', 'message' => 'Ungültige itemId'], Http::STATUS_BAD_REQUEST);
            }
            $requested[$itemId] = true;
        }
        $requested = array_keys($requested);

        $owned = [];
        foreach (array_chunk($requested, ItemMapper::IN_CHUNK_SIZE) as $chunk) {
            foreach ($this->itemMapper->findByItemIdsForUser($userId, $chunk) as $item) {
                $owned[] = $item->getItemId();
            }
        }

        $this->db->beginTransaction();
        try {
            foreach (array_chunk($owned, ItemMapper::IN_CHUNK_SIZE) as $chunk) {
                $this->attachmentMapper->deleteByItemIds($chunk);
                $this->itemMapper->deleteByItemIds($chunk);
            }
            $this->db->commit();
        } catch (\Throwable $e) {
            $this->db->rollBack();
            $this->logger->error('PassVault-Sammel-Löschen fehlgeschlagen', ['exception' => $e, 'app' => Application::APP_ID]);
            return new JSONResponse(['error' => 'delete_failed'], Http::STATUS_INTERNAL_SERVER_ERROR);
        }

        return new JSONResponse([
            'deleted' => $owned,
            'notFound' => array_values(array_diff($requested, $owned)),
        ]);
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

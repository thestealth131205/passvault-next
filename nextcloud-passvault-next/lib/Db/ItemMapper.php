<?php

declare(strict_types=1);

namespace OCA\PassvaultNext\Db;

use OCP\AppFramework\Db\DoesNotExistException;
use OCP\AppFramework\Db\MultipleObjectsReturnedException;
use OCP\AppFramework\Db\QBMapper;
use OCP\IDBConnection;

/**
 * @template-extends QBMapper<Item>
 */
class ItemMapper extends QBMapper {
    public function __construct(IDBConnection $db) {
        parent::__construct($db, 'passvault_items', Item::class);
    }

    /**
     * @return Item[]
     */
    public function findByVaultId(string $vaultId): array {
        $qb = $this->db->getQueryBuilder();
        $qb->select('*')
            ->from($this->getTableName())
            ->where($qb->expr()->eq('vault_id', $qb->createNamedParameter($vaultId)))
            ->orderBy('created_at', 'ASC');

        return $this->findEntities($qb);
    }

    /**
     * @throws DoesNotExistException
     * @throws MultipleObjectsReturnedException
     */
    public function findByItemId(string $itemId): Item {
        $qb = $this->db->getQueryBuilder();
        $qb->select('*')
            ->from($this->getTableName())
            ->where($qb->expr()->eq('item_id', $qb->createNamedParameter($itemId)));

        return $this->findEntity($qb);
    }

    public function deleteByVaultId(string $vaultId): void {
        $qb = $this->db->getQueryBuilder();
        $qb->delete($this->getTableName())
            ->where($qb->expr()->eq('vault_id', $qb->createNamedParameter($vaultId)));
        $qb->executeStatement();
    }

    /**
     * Sucht Einträge mit passender Domain über alle Tresore eines Nutzers hinweg, ausschließlich
     * anhand des unverschlüsselten `plain_url`-Felds (Abschnitt 14) — für das Matching im
     * gesperrten Zustand der Browser-Erweiterung/Android. Liefert nur Metadaten (itemId,
     * vaultId), niemals den Blob.
     *
     * @return Item[]
     */
    public function findByPlainUrlForUser(string $userId, string $plainUrl): array {
        $qb = $this->db->getQueryBuilder();
        $qb->select('i.*')
            ->from($this->getTableName(), 'i')
            ->innerJoin('i', 'passvault_vaults', 'v', $qb->expr()->eq('i.vault_id', 'v.vault_id'))
            ->where($qb->expr()->eq('v.user_id', $qb->createNamedParameter($userId)))
            ->andWhere($qb->expr()->eq('i.plain_url', $qb->createNamedParameter($plainUrl)));

        return $this->findEntities($qb);
    }
}

<?php

declare(strict_types=1);

namespace OCA\PassvaultNext\Db;

use OCP\AppFramework\Db\DoesNotExistException;
use OCP\AppFramework\Db\MultipleObjectsReturnedException;
use OCP\AppFramework\Db\QBMapper;
use OCP\DB\QueryBuilder\IQueryBuilder;
use OCP\IDBConnection;

/**
 * @template-extends QBMapper<Item>
 */
class ItemMapper extends QBMapper {
    /**
     * Höchstzahl an IDs in einer `IN (...)`-Bedingung. Oracle erlaubt maximal 1000 Elemente,
     * andere Datenbanken haben Grenzen bei der Parameterzahl — 500 bleibt überall darunter.
     */
    public const IN_CHUNK_SIZE = 500;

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

    /**
     * Liefert von den übergebenen Einträgen genau die, deren Tresor dem Nutzer gehört
     * (Besitzprüfung für das Sammel-Löschen, Abschnitt 18.2). Fremde oder unbekannte IDs fehlen
     * im Ergebnis. Höchstens [IN_CHUNK_SIZE] IDs pro Aufruf.
     *
     * @param string[] $itemIds
     * @return Item[]
     */
    public function findByItemIdsForUser(string $userId, array $itemIds): array {
        if ($itemIds === []) {
            return [];
        }
        $qb = $this->db->getQueryBuilder();
        $qb->select('i.*')
            ->from($this->getTableName(), 'i')
            ->innerJoin('i', 'passvault_vaults', 'v', $qb->expr()->eq('i.vault_id', 'v.vault_id'))
            ->where($qb->expr()->eq('v.user_id', $qb->createNamedParameter($userId)))
            ->andWhere($qb->expr()->in('i.item_id', $qb->createNamedParameter($itemIds, IQueryBuilder::PARAM_STR_ARRAY)));

        return $this->findEntities($qb);
    }

    /**
     * Löscht mehrere Einträge auf einmal. Der Aufrufer hat die Besitzprüfung bereits über
     * [findByItemIdsForUser] erledigt und übergibt höchstens [IN_CHUNK_SIZE] IDs.
     *
     * @param string[] $itemIds
     */
    public function deleteByItemIds(array $itemIds): void {
        if ($itemIds === []) {
            return;
        }
        $qb = $this->db->getQueryBuilder();
        $qb->delete($this->getTableName())
            ->where($qb->expr()->in('item_id', $qb->createNamedParameter($itemIds, IQueryBuilder::PARAM_STR_ARRAY)));
        $qb->executeStatement();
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

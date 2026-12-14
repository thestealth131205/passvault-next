<?php

declare(strict_types=1);

namespace OCA\PassvaultNext\Db;

use OCP\AppFramework\Db\DoesNotExistException;
use OCP\AppFramework\Db\MultipleObjectsReturnedException;
use OCP\AppFramework\Db\QBMapper;
use OCP\IDBConnection;

/**
 * @template-extends QBMapper<Attachment>
 */
class AttachmentMapper extends QBMapper {
    public function __construct(IDBConnection $db) {
        parent::__construct($db, 'passvault_attachments', Attachment::class);
    }

    /**
     * @return Attachment[]
     */
    public function findByItemId(string $itemId): array {
        $qb = $this->db->getQueryBuilder();
        $qb->select('*')
            ->from($this->getTableName())
            ->where($qb->expr()->eq('item_id', $qb->createNamedParameter($itemId)))
            ->orderBy('created_at', 'ASC');

        return $this->findEntities($qb);
    }

    /**
     * @return Attachment[]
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
    public function findByAttachmentId(string $attachmentId): Attachment {
        $qb = $this->db->getQueryBuilder();
        $qb->select('*')
            ->from($this->getTableName())
            ->where($qb->expr()->eq('attachment_id', $qb->createNamedParameter($attachmentId)));

        return $this->findEntity($qb);
    }

    public function deleteByItemId(string $itemId): void {
        $qb = $this->db->getQueryBuilder();
        $qb->delete($this->getTableName())
            ->where($qb->expr()->eq('item_id', $qb->createNamedParameter($itemId)));
        $qb->executeStatement();
    }

    public function deleteByVaultId(string $vaultId): void {
        $qb = $this->db->getQueryBuilder();
        $qb->delete($this->getTableName())
            ->where($qb->expr()->eq('vault_id', $qb->createNamedParameter($vaultId)));
        $qb->executeStatement();
    }
}

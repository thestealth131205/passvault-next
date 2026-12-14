<?php

declare(strict_types=1);

namespace OCA\PassvaultNext\Db;

use OCP\AppFramework\Db\DoesNotExistException;
use OCP\AppFramework\Db\MultipleObjectsReturnedException;
use OCP\AppFramework\Db\QBMapper;
use OCP\IDBConnection;

/**
 * @template-extends QBMapper<Passkey>
 */
class PasskeyMapper extends QBMapper {
    public function __construct(IDBConnection $db) {
        parent::__construct($db, 'passvault_passkeys', Passkey::class);
    }

    /**
     * @throws DoesNotExistException
     * @throws MultipleObjectsReturnedException
     */
    public function findByCredentialId(string $credentialId): Passkey {
        $qb = $this->db->getQueryBuilder();
        $qb->select('*')
            ->from($this->getTableName())
            ->where($qb->expr()->eq('credential_id', $qb->createNamedParameter($credentialId)));

        return $this->findEntity($qb);
    }

    /**
     * Delta-Sync nach Abschnitt 12.4.1: alle Credentials (inkl. Tombstones) eines Kontos,
     * die seit `sinceUpdatedAt` geändert wurden, sortiert nach `updated_at` aufsteigend
     * (der zurückgegebene `updated_at`-Wert des letzten Eintrags dient dem Client als nächster
     * `last_sync_cursor`).
     *
     * @return Passkey[]
     */
    public function findChangedSince(string $userId, int $sinceUpdatedAt): array {
        $qb = $this->db->getQueryBuilder();
        $qb->select('*')
            ->from($this->getTableName())
            ->where($qb->expr()->eq('user_id', $qb->createNamedParameter($userId)))
            ->andWhere($qb->expr()->gt('updated_at', $qb->createNamedParameter($sinceUpdatedAt, \PDO::PARAM_INT)))
            ->orderBy('updated_at', 'ASC');

        return $this->findEntities($qb);
    }
}

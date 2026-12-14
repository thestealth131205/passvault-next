<?php

declare(strict_types=1);

namespace OCA\PassvaultNext\Migration;

use Closure;
use OCP\DB\ISchemaWrapper;
use OCP\DB\Types;
use OCP\Migration\IOutput;
use OCP\Migration\SimpleMigrationStep;

/**
 * Schema-Erweiterung für Passkey-Sync (Abschnitt 12 der Krypto-Spezifikation).
 *
 * `passvault_passkey_headers` entspricht dem Vault-Header aus Abschnitt 12.3.1 (KDF-Parameter
 * + `key_verifier`), ein Header pro Nextcloud-Konto — unabhängig von der MK/AK/AWK/ASK/VK-
 * Hierarchie der Abschnitte 1-11, da Passkeys eine eigene Krypto-Domäne mit eigenem `MEK`
 * bilden (siehe Abschnitt 12.1 "Domain Separation").
 *
 * `passvault_passkeys` speichert je Credential den vollständigen, laut Abschnitt 12.3.2
 * größtenteils unkritischen Metadaten-Anteil plus die beiden Chiffretexte (`wrapped_dek`,
 * `encrypted_secret`) als ein JSON-Blob in `blob` — der Server sieht hier nie den privaten
 * Schlüssel im Klartext. `credential_id`, `revision`, `deleted` und `updated_at` sind separat
 * indiziert, da sie für Delta-Sync (Abschnitt 12.4.1) und Tombstone-Abgleich ohne Blob-Parsing
 * abgefragt werden.
 */
class Version000001Date20261214200000 extends SimpleMigrationStep {
    public function changeSchema(IOutput $output, Closure $schemaClosure, array $options): ?ISchemaWrapper {
        /** @var ISchemaWrapper $schema */
        $schema = $schemaClosure();

        if (!$schema->hasTable('passvault_passkey_headers')) {
            $table = $schema->createTable('passvault_passkey_headers');
            $table->addColumn('id', Types::BIGINT, [
                'autoincrement' => true,
                'notnull' => true,
            ]);
            $table->addColumn('user_id', Types::STRING, [
                'notnull' => true,
                'length' => 64,
            ]);
            $table->addColumn('kdf_memory_kib', Types::BIGINT, [
                'notnull' => true,
            ]);
            $table->addColumn('kdf_iterations', Types::INTEGER, [
                'notnull' => true,
            ]);
            $table->addColumn('kdf_parallelism', Types::INTEGER, [
                'notnull' => true,
            ]);
            $table->addColumn('kdf_salt', Types::STRING, [
                'notnull' => true,
                'length' => 255,
            ]);
            $table->addColumn('verifier_nonce', Types::STRING, [
                'notnull' => true,
                'length' => 255,
            ]);
            $table->addColumn('verifier_ciphertext', Types::STRING, [
                'notnull' => true,
                'length' => 255,
            ]);
            $table->addColumn('created_at', Types::BIGINT, [
                'notnull' => true,
            ]);
            $table->addColumn('updated_at', Types::BIGINT, [
                'notnull' => true,
            ]);
            $table->setPrimaryKey(['id']);
            $table->addUniqueIndex(['user_id'], 'pv_pk_headers_user_idx');
        }

        if (!$schema->hasTable('passvault_passkeys')) {
            $table = $schema->createTable('passvault_passkeys');
            $table->addColumn('id', Types::BIGINT, [
                'autoincrement' => true,
                'notnull' => true,
            ]);
            $table->addColumn('credential_id', Types::STRING, [
                'notnull' => true,
                'length' => 255,
            ]);
            $table->addColumn('user_id', Types::STRING, [
                'notnull' => true,
                'length' => 64,
            ]);
            $table->addColumn('rp_id', Types::STRING, [
                'notnull' => true,
                'length' => 255,
            ]);
            $table->addColumn('blob', Types::TEXT, [
                'notnull' => true,
            ]);
            $table->addColumn('revision', Types::BIGINT, [
                'notnull' => true,
                'default' => 1,
            ]);
            $table->addColumn('device_id', Types::STRING, [
                'notnull' => true,
                'length' => 255,
            ]);
            $table->addColumn('deleted', Types::BOOLEAN, [
                'notnull' => true,
                'default' => false,
            ]);
            $table->addColumn('created_at', Types::BIGINT, [
                'notnull' => true,
            ]);
            $table->addColumn('updated_at', Types::BIGINT, [
                'notnull' => true,
            ]);
            $table->setPrimaryKey(['id']);
            $table->addUniqueIndex(['credential_id'], 'pv_passkeys_cred_idx');
            $table->addIndex(['user_id', 'updated_at'], 'pv_passkeys_user_sync_idx');
            $table->addIndex(['rp_id'], 'pv_passkeys_rp_idx');
        }

        return $schema;
    }
}

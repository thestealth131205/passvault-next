<?php

declare(strict_types=1);

namespace OCA\PassvaultNext\Migration;

use Closure;
use OCP\DB\ISchemaWrapper;
use OCP\DB\Types;
use OCP\Migration\IOutput;
use OCP\Migration\SimpleMigrationStep;

/**
 * Initiales Datenbankschema für PassVault Next.
 *
 * Bildet exakt die Server-Datenhaltung aus docs/crypto-spec.md Abschnitt 10 ab: pro Tabelle nur
 * Salt-Werte, KDF-Parameter, die serverseitige Auth-Prüfsumme, verschlüsselte Blobs und
 * nicht-sensitive Metadaten (IDs, Zeitstempel, Envelope-Version, Zähler). Niemals Klartext von
 * Master-Passwort, MK/AK/AWK/ASK/VK oder Tresor-Inhalten.
 *
 * passvault_items und passvault_attachments werden hier bereits angelegt, auch wenn die
 * zugehörigen API-Endpunkte erst mit den nachfolgenden Baustufen (Vault-/Item-CRUD,
 * Import-Flow) folgen — das Schema folgt vollständig Abschnitt 10, nicht nur dem aktuell
 * implementierten Endpunkt-Umfang.
 */
class Version000000Date20261214000000 extends SimpleMigrationStep {
    public function changeSchema(IOutput $output, Closure $schemaClosure, array $options): ?ISchemaWrapper {
        /** @var ISchemaWrapper $schema */
        $schema = $schemaClosure();

        if (!$schema->hasTable('passvault_accounts')) {
            $table = $schema->createTable('passvault_accounts');
            $table->addColumn('id', Types::BIGINT, [
                'autoincrement' => true,
                'notnull' => true,
            ]);
            $table->addColumn('user_id', Types::STRING, [
                'notnull' => true,
                'length' => 64,
            ]);
            $table->addColumn('user_salt', Types::STRING, [
                'notnull' => true,
                'length' => 255,
            ]);
            $table->addColumn('kdf_version', Types::SMALLINT, [
                'notnull' => true,
            ]);
            $table->addColumn('kdf_m', Types::BIGINT, [
                'notnull' => true,
            ]);
            $table->addColumn('kdf_t', Types::INTEGER, [
                'notnull' => true,
            ]);
            $table->addColumn('kdf_p', Types::INTEGER, [
                'notnull' => true,
            ]);
            $table->addColumn('server_salt', Types::STRING, [
                'notnull' => true,
                'length' => 255,
            ]);
            $table->addColumn('server_auth_hash', Types::STRING, [
                'notnull' => true,
                'length' => 255,
            ]);
            $table->addColumn('ask_blob', Types::TEXT, [
                'notnull' => true,
            ]);
            $table->addColumn('created_at', Types::BIGINT, [
                'notnull' => true,
            ]);
            $table->addColumn('updated_at', Types::BIGINT, [
                'notnull' => true,
            ]);
            $table->setPrimaryKey(['id']);
            $table->addUniqueIndex(['user_id'], 'pv_accounts_user_idx');
        }

        if (!$schema->hasTable('passvault_vaults')) {
            $table = $schema->createTable('passvault_vaults');
            $table->addColumn('id', Types::BIGINT, [
                'autoincrement' => true,
                'notnull' => true,
            ]);
            $table->addColumn('vault_id', Types::STRING, [
                'notnull' => true,
                'length' => 64,
            ]);
            $table->addColumn('user_id', Types::STRING, [
                'notnull' => true,
                'length' => 64,
            ]);
            $table->addColumn('vk_blob', Types::TEXT, [
                'notnull' => true,
            ]);
            $table->addColumn('enc_count', Types::BIGINT, [
                'notnull' => true,
                'default' => 0,
            ]);
            $table->addColumn('created_at', Types::BIGINT, [
                'notnull' => true,
            ]);
            $table->addColumn('updated_at', Types::BIGINT, [
                'notnull' => true,
            ]);
            $table->setPrimaryKey(['id']);
            $table->addUniqueIndex(['vault_id'], 'pv_vaults_vault_idx');
            $table->addIndex(['user_id'], 'pv_vaults_user_idx');
        }

        if (!$schema->hasTable('passvault_items')) {
            $table = $schema->createTable('passvault_items');
            $table->addColumn('id', Types::BIGINT, [
                'autoincrement' => true,
                'notnull' => true,
            ]);
            $table->addColumn('item_id', Types::STRING, [
                'notnull' => true,
                'length' => 64,
            ]);
            $table->addColumn('vault_id', Types::STRING, [
                'notnull' => true,
                'length' => 64,
            ]);
            $table->addColumn('envelope_version', Types::SMALLINT, [
                'notnull' => true,
            ]);
            $table->addColumn('blob', Types::TEXT, [
                'notnull' => true,
            ]);
            $table->addColumn('created_at', Types::BIGINT, [
                'notnull' => true,
            ]);
            $table->addColumn('updated_at', Types::BIGINT, [
                'notnull' => true,
            ]);
            $table->setPrimaryKey(['id']);
            $table->addUniqueIndex(['item_id'], 'pv_items_item_idx');
            $table->addIndex(['vault_id'], 'pv_items_vault_idx');
        }

        if (!$schema->hasTable('passvault_attachments')) {
            $table = $schema->createTable('passvault_attachments');
            $table->addColumn('id', Types::BIGINT, [
                'autoincrement' => true,
                'notnull' => true,
            ]);
            $table->addColumn('attachment_id', Types::STRING, [
                'notnull' => true,
                'length' => 64,
            ]);
            $table->addColumn('item_id', Types::STRING, [
                'notnull' => true,
                'length' => 64,
            ]);
            $table->addColumn('vault_id', Types::STRING, [
                'notnull' => true,
                'length' => 64,
            ]);
            $table->addColumn('envelope_version', Types::SMALLINT, [
                'notnull' => true,
            ]);
            $table->addColumn('blob', Types::BLOB, [
                'notnull' => true,
            ]);
            $table->addColumn('created_at', Types::BIGINT, [
                'notnull' => true,
            ]);
            $table->addColumn('updated_at', Types::BIGINT, [
                'notnull' => true,
            ]);
            $table->setPrimaryKey(['id']);
            $table->addUniqueIndex(['attachment_id'], 'pv_attach_attach_idx');
            $table->addIndex(['item_id'], 'pv_attach_item_idx');
            $table->addIndex(['vault_id'], 'pv_attach_vault_idx');
        }

        return $schema;
    }
}

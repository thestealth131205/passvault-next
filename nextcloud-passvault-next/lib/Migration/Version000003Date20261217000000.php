<?php

declare(strict_types=1);

namespace OCA\PassvaultNext\Migration;

use Closure;
use OCP\DB\ISchemaWrapper;
use OCP\DB\Types;
use OCP\Migration\IOutput;
use OCP\Migration\SimpleMigrationStep;

/**
 * Verschlüsselter Tresor-Name (docs/crypto-spec.md Abschnitt 15).
 *
 * Der Anzeigename eines Tresors wird clientseitig mit dem ASK verschlüsselt
 * (AAD `"vault-name|v1|" + vault_id`) und als Envelope in `name_blob` abgelegt. Der Server sieht
 * den Namen nie im Klartext. `vault_id` bleibt beim Umbenennen unverändert — nur `name_blob` wird
 * ersetzt. NULL bedeutet "noch kein Name vergeben", Clients zeigen dann einen Ersatznamen an.
 */
class Version000003Date20261217000000 extends SimpleMigrationStep {
    public function changeSchema(IOutput $output, Closure $schemaClosure, array $options): ?ISchemaWrapper {
        /** @var ISchemaWrapper $schema */
        $schema = $schemaClosure();

        $table = $schema->getTable('passvault_vaults');
        if (!$table->hasColumn('name_blob')) {
            $table->addColumn('name_blob', Types::TEXT, [
                'notnull' => false,
            ]);
        }

        return $schema;
    }
}

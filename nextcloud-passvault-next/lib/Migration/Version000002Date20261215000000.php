<?php

declare(strict_types=1);

namespace OCA\PassvaultNext\Migration;

use Closure;
use OCP\DB\ISchemaWrapper;
use OCP\DB\Types;
use OCP\Migration\IOutput;
use OCP\Migration\SimpleMigrationStep;

/**
 * Optionales Klartext-URL-Feld für Einträge ("Passwörter immer bereitstellen").
 *
 * Standardmäßig bleibt die URL eines Eintrags ausschließlich Teil des verschlüsselten `blob`
 * (Zero-Knowledge, Abschnitt 7). Aktiviert ein Nutzer in einem Client explizit die Option
 * "Passwörter immer bereitstellen" (siehe docs/crypto-spec.md Abschnitt 14), spiegelt der
 * jeweilige Client die Domain/URL zusätzlich unverschlüsselt in `plain_url`, damit Clients auch
 * im gesperrten Zustand (ohne VK) erkennen können, ob für die aktuell aufgerufene Seite ein
 * passender Eintrag existiert. Das ist ein bewusster, nutzergesteuerter Trade-off zugunsten von
 * Komfort — der Server lernt dadurch, für welche Domains ein Nutzer Zugangsdaten hat, niemals
 * aber die Zugangsdaten selbst. Bleibt die Option deaktiviert, bleibt `plain_url` NULL.
 */
class Version000002Date20261215000000 extends SimpleMigrationStep {
    public function changeSchema(IOutput $output, Closure $schemaClosure, array $options): ?ISchemaWrapper {
        /** @var ISchemaWrapper $schema */
        $schema = $schemaClosure();

        $table = $schema->getTable('passvault_items');
        if (!$table->hasColumn('plain_url')) {
            // Länge bewusst auf 255 begrenzt (wie andere String-Spalten in diesem Schema),
            // damit der Index auch unter MySQL/MariaDB ohne innodb_large_prefix-Annahmen
            // sicher innerhalb der Schlüssellängen-Grenze bleibt.
            $table->addColumn('plain_url', Types::STRING, [
                'notnull' => false,
                'length' => 255,
            ]);
        }
        if (!$table->hasIndex('pv_items_plain_url_idx')) {
            $table->addIndex(['plain_url'], 'pv_items_plain_url_idx');
        }

        return $schema;
    }
}

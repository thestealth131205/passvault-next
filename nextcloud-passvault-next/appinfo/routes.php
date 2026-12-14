<?php

declare(strict_types=1);

/**
 * PassVault Next — Routen-Definition.
 *
 * Alle Routen liegen unter /index.php/apps/passvault_next/api/v1/... (bzw. ohne index.php bei
 * aktiviertem Pretty-URLs-Rewrite). Sämtliche Endpunkte verlangen eine gültige
 * Nextcloud-Session/App-Password-Authentifizierung (Standardverhalten der AppFramework-Controller,
 * siehe AuthController) — die PassVault-eigene Master-Passwort-Prüfung (Abschnitt 4-6 der
 * Krypto-Spezifikation) ist eine zusätzliche, von der Nextcloud-Anmeldung unabhängige
 * Sicherheitsschicht oberhalb davon, kein Ersatz dafür.
 */
return [
    'routes' => [
        ['name' => 'auth#params', 'url' => '/api/v1/auth/params', 'verb' => 'GET'],
        ['name' => 'auth#register', 'url' => '/api/v1/auth/register', 'verb' => 'POST'],
        ['name' => 'auth#login', 'url' => '/api/v1/auth/login', 'verb' => 'POST'],
        ['name' => 'auth#changePassword', 'url' => '/api/v1/auth/change-password', 'verb' => 'POST'],
    ],
];

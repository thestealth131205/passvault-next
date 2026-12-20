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
        ['name' => 'page#index', 'url' => '/', 'verb' => 'GET'],

        ['name' => 'auth#params', 'url' => '/api/v1/auth/params', 'verb' => 'GET'],
        ['name' => 'auth#register', 'url' => '/api/v1/auth/register', 'verb' => 'POST'],
        ['name' => 'auth#login', 'url' => '/api/v1/auth/login', 'verb' => 'POST'],
        ['name' => 'auth#changePassword', 'url' => '/api/v1/auth/change-password', 'verb' => 'POST'],

        ['name' => 'vault#index', 'url' => '/api/v1/vaults', 'verb' => 'GET'],
        ['name' => 'vault#create', 'url' => '/api/v1/vaults', 'verb' => 'POST'],
        ['name' => 'vault#update', 'url' => '/api/v1/vaults/{vaultId}', 'verb' => 'PUT'],
        ['name' => 'vault#destroy', 'url' => '/api/v1/vaults/{vaultId}', 'verb' => 'DELETE'],
        ['name' => 'vault#rotateKey', 'url' => '/api/v1/vaults/{vaultId}/rotate-key', 'verb' => 'POST'],

        ['name' => 'item#index', 'url' => '/api/v1/vaults/{vaultId}/items', 'verb' => 'GET'],
        ['name' => 'item#create', 'url' => '/api/v1/vaults/{vaultId}/items', 'verb' => 'POST'],
        ['name' => 'item#update', 'url' => '/api/v1/items/{itemId}', 'verb' => 'PUT'],
        ['name' => 'item#destroy', 'url' => '/api/v1/items/{itemId}', 'verb' => 'DELETE'],
        ['name' => 'item#lookup', 'url' => '/api/v1/items/lookup', 'verb' => 'GET'],
        ['name' => 'item#batchDestroy', 'url' => '/api/v1/items/batch-delete', 'verb' => 'POST'],

        ['name' => 'attachment#index', 'url' => '/api/v1/items/{itemId}/attachments', 'verb' => 'GET'],
        ['name' => 'attachment#create', 'url' => '/api/v1/items/{itemId}/attachments', 'verb' => 'POST'],
        ['name' => 'attachment#show', 'url' => '/api/v1/attachments/{attachmentId}', 'verb' => 'GET'],
        ['name' => 'attachment#destroy', 'url' => '/api/v1/attachments/{attachmentId}', 'verb' => 'DELETE'],

        ['name' => 'passkey#getHeader', 'url' => '/api/v1/passkeys/header', 'verb' => 'GET'],
        ['name' => 'passkey#putHeader', 'url' => '/api/v1/passkeys/header', 'verb' => 'PUT'],
        ['name' => 'passkey#index', 'url' => '/api/v1/passkeys', 'verb' => 'GET'],
        ['name' => 'passkey#create', 'url' => '/api/v1/passkeys', 'verb' => 'POST'],
        ['name' => 'passkey#update', 'url' => '/api/v1/passkeys/{credentialId}', 'verb' => 'PUT'],
        ['name' => 'passkey#destroy', 'url' => '/api/v1/passkeys/{credentialId}', 'verb' => 'DELETE'],
    ],
];

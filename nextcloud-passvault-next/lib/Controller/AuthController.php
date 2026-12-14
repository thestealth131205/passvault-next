<?php

declare(strict_types=1);

namespace OCA\PassvaultNext\Controller;

use OCA\PassvaultNext\AppInfo\Application;
use OCA\PassvaultNext\Db\Account;
use OCA\PassvaultNext\Db\AccountMapper;
use OCA\PassvaultNext\Db\Vault;
use OCA\PassvaultNext\Db\VaultMapper;
use OCA\PassvaultNext\Service\CryptoService;
use OCA\PassvaultNext\Service\ValidationException;
use OCP\AppFramework\Controller;
use OCP\AppFramework\Db\DoesNotExistException;
use OCP\AppFramework\Http;
use OCP\AppFramework\Http\Attribute\NoAdminRequired;
use OCP\AppFramework\Http\Attribute\NoCSRFRequired;
use OCP\AppFramework\Http\JSONResponse;
use OCP\AppFramework\Utility\ITimeFactory;
use OCP\IDBConnection;
use OCP\IRequest;
use OCP\IUserSession;
use Psr\Log\LoggerInterface;

/**
 * Registrierung, Login und Master-Passwort-Wechsel für PassVault Next.
 *
 * Implementiert die serverseitigen Teile der Abläufe aus docs/crypto-spec.md Abschnitt 4-6.
 * Voraussetzung für jeden Aufruf ist eine gültige Nextcloud-Authentifizierung (Session oder
 * App-Password) — das ist eine von der PassVault-eigenen Master-Passwort-Prüfung unabhängige,
 * zusätzliche Sicherheitsschicht; alle Methoden hier arbeiten ausschließlich auf dem Konto des
 * jeweils bereits bei Nextcloud authentifizierten Benutzers.
 *
 * Wichtig für Logging/Fehlerbehandlung (Abschnitt 11): AK, MK, AWK, ASK, VK und alle davon
 * abgeleiteten Rohbytes werden an keiner Stelle geloggt, auch nicht bei Validierungsfehlern.
 */
#[NoAdminRequired]
#[NoCSRFRequired]
class AuthController extends Controller {
    /** Mindestwerte aus docs/crypto-spec.md Abschnitt 2 (kdfVersion = 1). Konten dürfen diese
     *  Kosten erhöhen (Abschnitt 9), aber niemals unterschreiten. */
    private const MIN_KDF_VERSION = 1;
    private const MIN_KDF_M = 65536;
    private const MIN_KDF_T = 3;
    private const MIN_KDF_P = 4;

    public function __construct(
        IRequest $request,
        private IUserSession $userSession,
        private IDBConnection $db,
        private AccountMapper $accountMapper,
        private VaultMapper $vaultMapper,
        private CryptoService $crypto,
        private ITimeFactory $timeFactory,
        private LoggerInterface $logger,
    ) {
        parent::__construct(Application::APP_ID, $request);
    }

    /**
     * Liefert user_salt, kdfVersion und kdfParams des aktuell angemeldeten Nextcloud-Benutzers,
     * sofern für ihn bereits ein PassVault-Konto existiert (Abschnitt 5, Schritt 1). Enthält
     * nichts Geheimes — diese Werte sind laut Abschnitt 10 ausdrücklich serverseitig gespeichert
     * und für die Ableitung von MK/AK auf dem Client notwendig, bevor überhaupt eingeloggt
     * werden kann.
     */
    public function params(): JSONResponse {
        $userId = $this->requireUserId();

        try {
            $account = $this->accountMapper->findByUserId($userId);
        } catch (DoesNotExistException) {
            return new JSONResponse(['registered' => false]);
        }

        return new JSONResponse([
            'registered' => true,
            'userSalt' => $account->getUserSalt(),
            'kdfVersion' => $account->getKdfVersion(),
            'kdfParams' => [
                'm' => $account->getKdfM(),
                't' => $account->getKdfT(),
                'p' => $account->getKdfP(),
            ],
        ]);
    }

    /**
     * Registrierung (Abschnitt 4): legt das PassVault-Konto inkl. initialem Default-Tresor für
     * den aktuell angemeldeten Nextcloud-Benutzer an. Schlägt fehl, wenn für diesen Benutzer
     * bereits ein Konto existiert — dafür ist changePassword() zuständig, nicht erneutes
     * Registrieren.
     *
     * Erwarteter Request-Body:
     * {
     *   "userSalt": "<base64, 16 Byte>",
     *   "kdfVersion": 1,
     *   "kdfParams": {"m": 65536, "t": 3, "p": 4},
     *   "ak": "<base64, 32 Byte>",
     *   "askBlob": "<base64 Envelope, 32 Byte Klartext>",
     *   "vault": {"vaultId": "<string>", "vkBlob": "<base64 Envelope, 32 Byte Klartext>"}
     * }
     */
    public function register(
        string $userSalt = '',
        int $kdfVersion = 0,
        array $kdfParams = [],
        string $ak = '',
        string $askBlob = '',
        array $vault = [],
    ): JSONResponse {
        $userId = $this->requireUserId();

        if ($this->accountMapper->existsForUser($userId)) {
            return new JSONResponse(
                ['error' => 'account_already_exists'],
                Http::STATUS_CONFLICT
            );
        }

        try {
            $userSaltRaw = $this->decodeFixedLength($userSalt, CryptoService::USER_SALT_LENGTH, 'userSalt');
            [$m, $t, $p] = $this->validateKdfParams($kdfVersion, $kdfParams);
            $akRaw = $this->decodeFixedLength($ak, CryptoService::AUTH_KEY_LENGTH, 'ak');
            $askBlobRaw = $this->decodeEnvelope($askBlob, CryptoService::AUTH_KEY_LENGTH, 'askBlob');

            $vaultId = (string)($vault['vaultId'] ?? '');
            $vkBlob = (string)($vault['vkBlob'] ?? '');
            if ($vaultId === '') {
                throw new ValidationException('vault.vaultId fehlt');
            }
            $vkBlobRaw = $this->decodeEnvelope($vkBlob, CryptoService::AUTH_KEY_LENGTH, 'vault.vkBlob');
        } catch (ValidationException $e) {
            return new JSONResponse(['error' => 'invalid_request', 'message' => $e->getMessage()], Http::STATUS_BAD_REQUEST);
        }

        $serverSalt = $this->crypto->randomBytes(CryptoService::SERVER_SALT_LENGTH);
        $serverAuthHash = $this->crypto->hashAuthKey($akRaw, $serverSalt);
        $now = $this->timeFactory->getTime();

        $account = new Account();
        $account->setUserId($userId);
        $account->setUserSalt(base64_encode($userSaltRaw));
        $account->setKdfVersion($kdfVersion);
        $account->setKdfM($m);
        $account->setKdfT($t);
        $account->setKdfP($p);
        $account->setServerSalt(base64_encode($serverSalt));
        $account->setServerAuthHash(base64_encode($serverAuthHash));
        $account->setAskBlob(base64_encode($askBlobRaw));
        $account->setCreatedAt($now);
        $account->setUpdatedAt($now);

        $vaultEntity = new Vault();
        $vaultEntity->setVaultId($vaultId);
        $vaultEntity->setUserId($userId);
        $vaultEntity->setVkBlob(base64_encode($vkBlobRaw));
        $vaultEntity->setEncCount(0);
        $vaultEntity->setCreatedAt($now);
        $vaultEntity->setUpdatedAt($now);

        $this->db->beginTransaction();
        try {
            $this->accountMapper->insert($account);
            $this->vaultMapper->insert($vaultEntity);
            $this->db->commit();
        } catch (\Throwable $e) {
            $this->db->rollBack();
            $this->logger->error('PassVault-Registrierung fehlgeschlagen', ['exception' => $e, 'app' => Application::APP_ID]);
            return new JSONResponse(['error' => 'registration_failed'], Http::STATUS_INTERNAL_SERVER_ERROR);
        }

        return new JSONResponse(['registered' => true, 'createdAt' => $now], Http::STATUS_CREATED);
    }

    /**
     * Login (Abschnitt 5): prüft den vom Client gesendeten AK gegen den gespeicherten
     * server_auth_hash und liefert bei Erfolg die verschlüsselten Blobs zurück, die der Client
     * lokal entschlüsselt (ASK-Blob, VK-Blobs aller Tresore).
     *
     * Erwarteter Request-Body: {"ak": "<base64, 32 Byte>"}
     */
    public function login(string $ak = ''): JSONResponse {
        $userId = $this->requireUserId();

        try {
            $akRaw = $this->decodeFixedLength($ak, CryptoService::AUTH_KEY_LENGTH, 'ak');
        } catch (ValidationException $e) {
            return new JSONResponse(['error' => 'invalid_request', 'message' => $e->getMessage()], Http::STATUS_BAD_REQUEST);
        }

        try {
            $account = $this->accountMapper->findByUserId($userId);
        } catch (DoesNotExistException) {
            // Konstant-zeitige Platzhalter-Operation: verhindert, dass die Antwortzeit verrät,
            // ob für diesen (bereits Nextcloud-authentifizierten) Benutzer schon ein
            // PassVault-Konto existiert.
            $this->crypto->hashAuthKey($akRaw, str_repeat("\0", CryptoService::SERVER_SALT_LENGTH));
            return new JSONResponse(['error' => 'not_registered'], Http::STATUS_NOT_FOUND);
        }

        $serverSalt = base64_decode($account->getServerSalt(), true);
        $expectedHash = base64_decode($account->getServerAuthHash(), true);
        if ($serverSalt === false || $expectedHash === false
            || !$this->crypto->verifyAuthKey($akRaw, $serverSalt, $expectedHash)) {
            return new JSONResponse(['error' => 'invalid_credentials'], Http::STATUS_UNAUTHORIZED);
        }

        $vaults = array_map(
            static fn (Vault $v): array => [
                'vaultId' => $v->getVaultId(),
                'vkBlob' => $v->getVkBlob(),
            ],
            $this->vaultMapper->findByUserId($userId)
        );

        return new JSONResponse([
            'askBlob' => $account->getAskBlob(),
            'vaults' => $vaults,
        ]);
    }

    /**
     * Master-Passwort-Wechsel (Abschnitt 6): verifiziert zunächst den AK des *alten* Passworts
     * (Reauthentifizierung, damit eine gekaperte Nextcloud-Session allein nicht reicht, um das
     * PassVault-Master-Passwort zu ändern), ersetzt dann atomar user_salt, kdfVersion/-Params,
     * server_salt, server_auth_hash und den ASK-Blob durch die neuen, vom Client gelieferten
     * Werte. VK-Blobs und Tresor-Einträge bleiben unangetastet — das ist der Zweck der
     * Schlüssel-Hierarchie aus Abschnitt 3.
     *
     * Erwarteter Request-Body:
     * {
     *   "oldAk": "<base64, 32 Byte>",
     *   "newUserSalt": "<base64, 16 Byte>",
     *   "newKdfVersion": 1,
     *   "newKdfParams": {"m": 65536, "t": 3, "p": 4},
     *   "newAk": "<base64, 32 Byte>",
     *   "newAskBlob": "<base64 Envelope, 32 Byte Klartext>"
     * }
     */
    public function changePassword(
        string $oldAk = '',
        string $newUserSalt = '',
        int $newKdfVersion = 0,
        array $newKdfParams = [],
        string $newAk = '',
        string $newAskBlob = '',
    ): JSONResponse {
        $userId = $this->requireUserId();

        try {
            $account = $this->accountMapper->findByUserId($userId);
        } catch (DoesNotExistException) {
            return new JSONResponse(['error' => 'not_registered'], Http::STATUS_NOT_FOUND);
        }

        try {
            $oldAkRaw = $this->decodeFixedLength($oldAk, CryptoService::AUTH_KEY_LENGTH, 'oldAk');
            $newUserSaltRaw = $this->decodeFixedLength($newUserSalt, CryptoService::USER_SALT_LENGTH, 'newUserSalt');
            [$m, $t, $p] = $this->validateKdfParams($newKdfVersion, $newKdfParams);
            $newAkRaw = $this->decodeFixedLength($newAk, CryptoService::AUTH_KEY_LENGTH, 'newAk');
            $newAskBlobRaw = $this->decodeEnvelope($newAskBlob, CryptoService::AUTH_KEY_LENGTH, 'newAskBlob');
        } catch (ValidationException $e) {
            return new JSONResponse(['error' => 'invalid_request', 'message' => $e->getMessage()], Http::STATUS_BAD_REQUEST);
        }

        $oldServerSalt = base64_decode($account->getServerSalt(), true);
        $oldExpectedHash = base64_decode($account->getServerAuthHash(), true);
        if ($oldServerSalt === false || $oldExpectedHash === false
            || !$this->crypto->verifyAuthKey($oldAkRaw, $oldServerSalt, $oldExpectedHash)) {
            return new JSONResponse(['error' => 'invalid_credentials'], Http::STATUS_UNAUTHORIZED);
        }

        $newServerSalt = $this->crypto->randomBytes(CryptoService::SERVER_SALT_LENGTH);
        $newServerAuthHash = $this->crypto->hashAuthKey($newAkRaw, $newServerSalt);

        // Einzelnes UPDATE über alle betroffenen Spalten einer Zeile — damit ist der Ersatz von
        // ASK-Blob und server_auth_hash bereits durch die Atomarität der einzelnen SQL-Anweisung
        // "zusammen", wie von Abschnitt 6 gefordert.
        $account->setUserSalt(base64_encode($newUserSaltRaw));
        $account->setKdfVersion($newKdfVersion);
        $account->setKdfM($m);
        $account->setKdfT($t);
        $account->setKdfP($p);
        $account->setServerSalt(base64_encode($newServerSalt));
        $account->setServerAuthHash(base64_encode($newServerAuthHash));
        $account->setAskBlob(base64_encode($newAskBlobRaw));
        $account->setUpdatedAt($this->timeFactory->getTime());

        try {
            $this->accountMapper->update($account);
        } catch (\Throwable $e) {
            $this->logger->error('PassVault-Passwort-Wechsel fehlgeschlagen', ['exception' => $e, 'app' => Application::APP_ID]);
            return new JSONResponse(['error' => 'change_password_failed'], Http::STATUS_INTERNAL_SERVER_ERROR);
        }

        return new JSONResponse(['changed' => true]);
    }

    private function requireUserId(): string {
        $user = $this->userSession->getUser();
        if ($user === null) {
            // Sollte durch #[NoAdminRequired] + Nextcloud-Login-Pflicht nie erreicht werden;
            // als explizite Absicherung statt stillschweigender Annahme festgehalten.
            throw new \RuntimeException('Kein authentifizierter Nextcloud-Benutzer in der Session.');
        }

        return $user->getUID();
    }

    /**
     * @return array{0: int, 1: int, 2: int} [m, t, p]
     *
     * @throws ValidationException
     */
    private function validateKdfParams(int $kdfVersion, array $kdfParams): array {
        if ($kdfVersion < self::MIN_KDF_VERSION) {
            throw new ValidationException('kdfVersion unterhalb der minimal unterstützten Version');
        }

        $m = (int)($kdfParams['m'] ?? 0);
        $t = (int)($kdfParams['t'] ?? 0);
        $p = (int)($kdfParams['p'] ?? 0);

        if ($m < self::MIN_KDF_M || $t < self::MIN_KDF_T || $p < self::MIN_KDF_P) {
            throw new ValidationException(
                sprintf(
                    'kdfParams unterhalb der in der Krypto-Spezifikation festgelegten Mindestwerte (m>=%d, t>=%d, p>=%d)',
                    self::MIN_KDF_M,
                    self::MIN_KDF_T,
                    self::MIN_KDF_P
                )
            );
        }

        return [$m, $t, $p];
    }

    /**
     * @throws ValidationException
     */
    private function decodeFixedLength(string $base64, int $expectedLength, string $fieldName): string {
        $raw = base64_decode($base64, true);
        if ($raw === false || \strlen($raw) !== $expectedLength) {
            throw new ValidationException(sprintf('%s muss Base64-kodiert %d Byte lang sein', $fieldName, $expectedLength));
        }

        return $raw;
    }

    /**
     * Dekodiert und prüft einen Envelope nach Abschnitt 7 für einen Klartext fester Länge
     * (ASK/VK sind jeweils genau 32 Byte) und validiert zusätzlich das Envelope-Versionsbyte.
     *
     * @throws ValidationException
     */
    private function decodeEnvelope(string $base64, int $plaintextLength, string $fieldName): string {
        $raw = base64_decode($base64, true);
        $expectedLength = $this->crypto->expectedEnvelopeLength($plaintextLength);
        if ($raw === false || \strlen($raw) !== $expectedLength) {
            throw new ValidationException(sprintf('%s hat nicht die erwartete Envelope-Länge von %d Byte', $fieldName, $expectedLength));
        }
        if (\ord($raw[0]) !== CryptoService::ENVELOPE_VERSION) {
            throw new ValidationException(sprintf('%s hat eine nicht unterstützte Envelope-Version', $fieldName));
        }

        return $raw;
    }
}

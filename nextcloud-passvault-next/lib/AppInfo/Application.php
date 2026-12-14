<?php

declare(strict_types=1);

namespace OCA\PassvaultNext\AppInfo;

use OCP\AppFramework\App;
use OCP\AppFramework\Bootstrap\IBootContext;
use OCP\AppFramework\Bootstrap\IBootstrap;
use OCP\AppFramework\Bootstrap\IRegistrationContext;
use OCP\IURLGenerator;
use OCP\INavigationManager;

class Application extends App implements IBootstrap {
    public const APP_ID = 'passvault_next';

    public function __construct(array $urlParams = []) {
        parent::__construct(self::APP_ID, $urlParams);
    }

    public function register(IRegistrationContext $context): void {
        // Keine zusätzlichen Services zu registrieren — AuthController, Mapper und
        // CryptoService werden über Constructor-Injection via PSR-11-Container aufgelöst,
        // den Nextcloud für alle Klassen im lib/-Verzeichnis automatisch bereitstellt.
    }

    public function boot(IBootContext $context): void {
        $context->injectFn(function (INavigationManager $navigationManager) {
            $navigationManager->add(function () {
                $urlGenerator = \OCP\Server::get(IURLGenerator::class);
                return [
                    'id' => self::APP_ID,
                    'order' => 10,
                    'href' => $urlGenerator->linkToRoute(self::APP_ID . '.page.index'),
                    'icon' => $urlGenerator->imagePath(self::APP_ID, 'app.svg'),
                    'name' => 'PassVault Next',
                ];
            });
        });
    }
}

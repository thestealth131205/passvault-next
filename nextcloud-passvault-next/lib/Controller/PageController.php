<?php

declare(strict_types=1);

namespace OCA\PassvaultNext\Controller;

use OCA\PassvaultNext\AppInfo\Application;
use OCP\AppFramework\Controller;
use OCP\AppFramework\Http\Attribute\NoAdminRequired;
use OCP\AppFramework\Http\Attribute\NoCSRFRequired;
use OCP\AppFramework\Http\TemplateResponse;
use OCP\IRequest;
use OCP\Util;

/**
 * Liefert die einzige HTML-Seite der App aus (`templates/main.php`) — der komplette UI-Zustand
 * (Registrierung/Login/Tresor-Ansicht, siehe src/App.vue) lebt danach ausschließlich im Vue-Teil
 * unter `#passvault-next`. Dieser Controller enthält bewusst keine Geschäftslogik: Tresor-/Item-
 * CRUD läuft komplett über die JSON-API in VaultController/ItemController, die das Vue-Frontend
 * per Fetch anspricht.
 */
class PageController extends Controller {
    public function __construct(IRequest $request) {
        parent::__construct(Application::APP_ID, $request);
    }

    #[NoAdminRequired]
    #[NoCSRFRequired]
    public function index(): TemplateResponse {
        Util::addScript(Application::APP_ID, Application::APP_ID . '-main');
        Util::addStyle(Application::APP_ID, Application::APP_ID . '-main');

        return new TemplateResponse(Application::APP_ID, 'main');
    }
}

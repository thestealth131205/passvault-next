<?php
/**
 * Einziges PHP-Template der App. Bewusst leer: Nextclouds Layout (core/templates/layout.user.php)
 * stellt bereits den Container `<div id="content" class="app-passvault_next">` bereit, in den
 * src/main.ts das Vue-3-Frontend direkt einhängt. Ein eigener, verschachtelter `#content`-Wrapper
 * würde die Core-Styles (Margins, fixe Positionierung, Hintergrund des Body-Containers) doppelt
 * anwenden und das Standard-Erscheinungsbild (inkl. Dark Theme) der übrigen Nextcloud-Apps brechen.
 *
 * Keine serverseitig gerenderten Inhalte hier (Zero-Knowledge: der Server hat ohnehin keine
 * Tresor-Inhalte im Klartext, die er einbetten könnte).
 *
 * @var array $_ unbenutzt, Nextcloud-Template-Konvention
 */

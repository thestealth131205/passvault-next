<?php

declare(strict_types=1);

namespace OCA\PassvaultNext\Service;

/**
 * Wird geworfen, wenn vom Client gesendete Felder (Salt-Längen, Envelope-Längen, KDF-Parameter
 * unterhalb der in docs/crypto-spec.md Abschnitt 2 festgelegten Mindestwerte, ...) nicht den
 * Formatvorgaben der Krypto-Spezifikation entsprechen. Der Controller übersetzt dies in eine
 * HTTP-400-Antwort.
 */
final class ValidationException extends \RuntimeException {
}

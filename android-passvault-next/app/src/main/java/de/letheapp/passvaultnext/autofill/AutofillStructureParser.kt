package de.letheapp.passvaultnext.autofill

import android.app.assist.AssistStructure
import android.view.View
import android.view.autofill.AutofillId

/** Ergebnis der Strukturanalyse: gefundene Felder sowie der Kontext, gegen den geprüft wird. */
data class AutofillFormFields(
    val usernameFieldId: AutofillId?,
    val passwordFieldId: AutofillId?,
    val domainOrPackage: String,
    val filledUsername: String?,
    val filledPassword: String?,
    /** `true`, wenn [domainOrPackage] eine Web-Domain ist (Browser/WebView), sonst ein Paketname. */
    val isWeb: Boolean = false,
    /** Eingabefeld für einen Zwei-Faktor-Code (TOTP, docs/crypto-spec.md Abschnitt 19). */
    val otpFieldId: AutofillId? = null,
)

/**
 * Durchläuft die vom System übergebene [AssistStructure] (Baum aller sichtbaren Views der
 * Ziel-App/Webseite) und sucht Benutzername-/Passwort-Felder anhand von `autofillHints` sowie,
 * als Fallback, Heuristiken über `inputType`/HTML-Attribute. Domain-Matching gegen die
 * entschlüsselten Tresor-Einträge geschieht laut docs/crypto-spec.md Abschnitt 7 ausschließlich
 * hier, clientseitig, nachdem die Felder erkannt wurden — der Server bekommt diese Struktur nie
 * zu Gesicht.
 */
object AutofillStructureParser {
    fun parse(structure: AssistStructure): AutofillFormFields {
        var usernameFieldId: AutofillId? = null
        var passwordFieldId: AutofillId? = null
        var otpFieldId: AutofillId? = null
        var filledUsername: String? = null
        var filledPassword: String? = null
        // Domain des Dokuments, in dem das Login-Feld liegt (nächstgelegener Vorfahr mit
        // `webDomain`). Bei eingebetteten iFrames ist das die Domain des iFrames, nicht die
        // irgendeines anderen Knotens auf der Seite (docs/crypto-spec.md Abschnitt 17.1).
        var passwordWebDomain: String? = null
        var usernameWebDomain: String? = null
        var otpWebDomain: String? = null
        var firstWebDomain: String? = null

        for (i in 0 until structure.windowNodeCount) {
            val root = structure.getWindowNodeAt(i).rootViewNode ?: continue
            visit(root, null) { node, inheritedWebDomain ->
                val webDomain = node.webDomain?.takeIf { it.isNotBlank() } ?: inheritedWebDomain
                if (firstWebDomain == null && webDomain != null) firstWebDomain = webDomain

                // Reihenfolge: ausdrücklich als Einmalcode markierte Felder (`one-time-code`)
                // vor Passwortfeldern, Schlüsselwort-Heuristik nur für Nicht-Passwortfelder und
                // vor der Benutzername-Heuristik (Feld-IDs wie `login-otp` sonst als Benutzername).
                val isExplicitOtpField = isExplicitOtpField(node)
                val isPasswordField = !isExplicitOtpField && isPasswordField(node)
                val isOtpField = isExplicitOtpField || (!isPasswordField && isLikelyOtpField(node))
                val isUsernameField = !isPasswordField && !isOtpField && isUsernameField(node)

                if (isOtpField) {
                    if (otpFieldId == null) {
                        otpFieldId = node.autofillId
                        otpWebDomain = webDomain
                    }
                } else if (isPasswordField && passwordFieldId == null) {
                    passwordFieldId = node.autofillId
                    passwordWebDomain = webDomain
                    filledPassword = node.autofillValue?.let { if (it.isText) it.textValue.toString() else null }
                } else if (isUsernameField && usernameFieldId == null) {
                    usernameFieldId = node.autofillId
                    usernameWebDomain = webDomain
                    filledUsername = node.autofillValue?.let { if (it.isText) it.textValue.toString() else null }
                }
                webDomain
            }
        }

        val webDomain = passwordWebDomain ?: usernameWebDomain ?: otpWebDomain ?: firstWebDomain
        if (webDomain != null) {
            return AutofillFormFields(
                usernameFieldId, passwordFieldId, webDomain, filledUsername, filledPassword,
                isWeb = true, otpFieldId = otpFieldId,
            )
        }

        // Native App: Paketname der Activity. Der Fenstertitel ist dafür ungeeignet (oft ein
        // lesbarer Name wie „DHL") und dient nur als letzter Ausweg.
        val packageName = structure.activityComponent?.packageName
            ?: (0 until structure.windowNodeCount)
                .firstNotNullOfOrNull { index ->
                    structure.getWindowNodeAt(index).title?.toString()?.substringBefore('/')?.takeIf { it.isNotBlank() }
                }
            ?: ""
        return AutofillFormFields(
            usernameFieldId, passwordFieldId, packageName, filledUsername, filledPassword,
            isWeb = false, otpFieldId = otpFieldId,
        )
    }

    /**
     * Ausdrücklich als Einmalcode gekennzeichnete Felder: Android-Hints (`smsOTPCode`,
     * `2faAppOTPCode`, jeweils auch mit Ziffer für Einzelziffer-Felder), HTML
     * `autocomplete="one-time-code"` bzw. Chromiums Feldtyp `ONE_TIME_CODE`.
     */
    private fun isExplicitOtpField(node: AssistStructure.ViewNode): Boolean {
        if (isNonFillableHtmlInput(node)) return false
        val hints = node.autofillHints.orEmpty().map { it.lowercase() }
        if (hints.any { hint -> OTP_HINT_PREFIXES.any { hint.startsWith(it) } }) return true
        val autocomplete = htmlAttribute(node, "autocomplete")?.lowercase().orEmpty()
        if (autocomplete.split(' ').any { it == "one-time-code" }) return true
        val computed = listOfNotNull(
            htmlAttribute(node, "ua-autofill-hints"),
            htmlAttribute(node, "computed-autofill-hints"),
            htmlAttribute(node, "crowdsourcing-autofill-hints"),
        ).joinToString(",").uppercase()
        return computed.split(',', ' ').any { it.trim() == "ONE_TIME_CODE" }
    }

    /**
     * Heuristik für Code-Felder ohne Kennzeichnung: Text-/Zahlenfeld, dessen Hint, Ressourcen-ID,
     * Label oder HTML-`name`/`id`/`placeholder` auf einen Einmalcode hinweist (z. B. „TOTP",
     * „otp", „2FA", „Bestätigungscode", „Authenticator").
     */
    private fun isLikelyOtpField(node: AssistStructure.ViewNode): Boolean {
        if (isNonFillableHtmlInput(node)) return false
        val htmlType = htmlAttribute(node, "type")?.lowercase()
        val isEligible = if (node.htmlInfo != null && node.inputType == 0) {
            node.htmlInfo?.tag?.lowercase() == "input" && (htmlType == null || htmlType in OTP_HTML_TYPES)
        } else {
            val inputClass = node.inputType and android.text.InputType.TYPE_MASK_CLASS
            inputClass == android.text.InputType.TYPE_CLASS_TEXT || inputClass == android.text.InputType.TYPE_CLASS_NUMBER
        }
        if (!isEligible) return false

        val candidates = listOfNotNull(
            node.hint?.toString(),
            node.idEntry,
            htmlAttribute(node, "name"),
            htmlAttribute(node, "id"),
            htmlAttribute(node, "label"),
            htmlAttribute(node, "placeholder"),
            htmlAttribute(node, "aria-label"),
        ).joinToString(" ").lowercase()
        if (OTP_KEYWORDS.any { candidates.contains(it) }) return true
        // „otp"/„totp" nur als eigenes Wort bzw. Wortanfang (`otp`, `otpCode`, `totp_input`).
        return candidates.split(Regex("[^a-z0-9]+")).any { token ->
            token.startsWith("otp") || token.startsWith("totp") || token.endsWith("otp")
        }
    }

    /**
     * Passwortfeld-Erkennung. Chromium-Browser (Brave, Chrome, Edge, WebView) liefern Webformulare
     * als virtuelle Struktur: `autofillHints` enthalten dort die rohen Tokens des HTML-
     * `autocomplete`-Attributs (z. B. `current-password`/`new-password`, nicht Androids
     * `password`), `inputType` bleibt meist 0 und der Feldtyp steht nur in `htmlInfo` (`type=password`).
     * Ohne diese Fälle wurde in Browsern nur das Benutzername-Feld gefüllt und mangels
     * Passwortfeld nie ein „Speichern?"-Dialog angeboten.
     */
    private fun isPasswordField(node: AssistStructure.ViewNode): Boolean {
        if (isNonFillableHtmlInput(node)) return false
        val hints = node.autofillHints.orEmpty().map { it.lowercase() }
        if (hints.any { it in PASSWORD_HINTS }) return true
        if (isPasswordInputType(node.inputType)) return true
        if (htmlAttribute(node, "type")?.lowercase() == "password") return true
        val autocomplete = htmlAttribute(node, "autocomplete")?.lowercase().orEmpty()
        if (autocomplete.split(' ').any { it in PASSWORD_HINTS }) return true
        val computed = listOfNotNull(
            htmlAttribute(node, "ua-autofill-hints"),
            htmlAttribute(node, "computed-autofill-hints"),
            htmlAttribute(node, "crowdsourcing-autofill-hints"),
        ).joinToString(",").uppercase()
        return computed.split(',', ' ').any { it.trim() in CHROMIUM_PASSWORD_TYPES }
    }

    /**
     * Benutzername-/E-Mail-Erkennung: explizite Hints (Android-Konstanten und `autocomplete`-
     * Tokens), danach Heuristik über `inputType`/HTML-Typ plus Schlüsselwörter in Hint-Text,
     * Ressourcen-ID, Label oder HTML-`name`/`id`/`autocomplete`.
     */
    private fun isUsernameField(node: AssistStructure.ViewNode): Boolean {
        if (isNonFillableHtmlInput(node)) return false
        val hints = node.autofillHints.orEmpty().map { it.lowercase() }
        if (hints.any { it in USERNAME_HINTS }) return true
        val autocomplete = htmlAttribute(node, "autocomplete")?.lowercase().orEmpty()
        if (autocomplete.split(' ').any { it in USERNAME_HINTS }) return true
        val computed = listOfNotNull(
            htmlAttribute(node, "ua-autofill-hints"),
            htmlAttribute(node, "computed-autofill-hints"),
            htmlAttribute(node, "crowdsourcing-autofill-hints"),
        ).joinToString(",").uppercase()
        if (computed.split(',', ' ').any { it.trim() in CHROMIUM_USERNAME_TYPES }) return true
        return isLikelyUsernameField(node)
    }

    private fun isLikelyUsernameField(node: AssistStructure.ViewNode): Boolean {
        val htmlType = htmlAttribute(node, "type")?.lowercase()
        val isEligible = if (node.htmlInfo != null && node.inputType == 0) {
            // Web-Feld ohne inputType (Chromium): nur Text-/E-Mail-artige Eingabefelder.
            node.htmlInfo?.tag?.lowercase() == "input" && (htmlType == null || htmlType in USERNAME_HTML_TYPES)
        } else {
            val inputClass = node.inputType and android.text.InputType.TYPE_MASK_CLASS
            val variation = node.inputType and android.text.InputType.TYPE_MASK_VARIATION
            inputClass == android.text.InputType.TYPE_CLASS_TEXT &&
                variation != android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD &&
                variation != android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD &&
                variation != android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }
        if (!isEligible) return false

        if (htmlType == "email") return true
        val variation = node.inputType and android.text.InputType.TYPE_MASK_VARIATION
        if ((node.inputType and android.text.InputType.TYPE_MASK_CLASS) == android.text.InputType.TYPE_CLASS_TEXT &&
            (variation == android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == android.text.InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS)
        ) {
            return true
        }

        val candidates = listOfNotNull(
            node.hint?.toString(),
            node.idEntry,
            htmlAttribute(node, "name"),
            htmlAttribute(node, "id"),
            htmlAttribute(node, "label"),
            htmlAttribute(node, "placeholder"),
            htmlAttribute(node, "autocomplete"),
        ).joinToString(" ").lowercase()

        return USERNAME_KEYWORDS.any { candidates.contains(it) }
    }

    /** Versteckte Felder, Buttons, Checkboxen und Suchfelder werden nie befüllt. */
    private fun isNonFillableHtmlInput(node: AssistStructure.ViewNode): Boolean {
        val type = htmlAttribute(node, "type")?.lowercase() ?: return false
        return type in NON_FILLABLE_HTML_TYPES
    }

    private fun htmlAttribute(node: AssistStructure.ViewNode, name: String): String? =
        node.htmlInfo?.attributes?.firstOrNull { it.first.toString().equals(name, ignoreCase = true) }
            ?.second?.toString()?.takeIf { it.isNotBlank() }

    private val PASSWORD_HINTS = setOf(
        View.AUTOFILL_HINT_PASSWORD.lowercase(), "current-password", "new-password",
    )

    private val USERNAME_HINTS = setOf(
        View.AUTOFILL_HINT_USERNAME.lowercase(), View.AUTOFILL_HINT_EMAIL_ADDRESS.lowercase(),
        "email",
    )

    /** Feldtyp-Namen aus Chromiums Formular-Heuristik (`ua-`/`computed-autofill-hints`). */
    private val CHROMIUM_PASSWORD_TYPES = setOf(
        "PASSWORD", "ACCOUNT_CREATION_PASSWORD", "NEW_PASSWORD", "CONFIRMATION_PASSWORD",
    )

    private val CHROMIUM_USERNAME_TYPES = setOf("USERNAME", "EMAIL_ADDRESS", "SINGLE_USERNAME")

    private val USERNAME_HTML_TYPES = setOf("text", "email", "tel")

    private val OTP_HINT_PREFIXES = listOf("smsotpcode", "2faappotpcode", "one-time-code")

    private val OTP_HTML_TYPES = setOf("text", "number", "tel")

    private val OTP_KEYWORDS = listOf(
        "one-time", "one_time", "onetime", "2fa", "mfa", "two-factor", "two_factor", "zwei-faktor",
        "authenticator", "einmalcode", "einmal-code", "einmalpasswort", "bestätigungscode",
        "verification code", "verification_code", "verificationcode",
        "auth code", "authcode", "auth_code", "6-stellig",
    )
    // Bewusst nicht: „Sicherheitscode"/„security code" — bezeichnet in Bezahlformularen die
    // Kartenprüfnummer (CVC), dort darf nie ein TOTP-Code landen.

    private val NON_FILLABLE_HTML_TYPES = setOf(
        "hidden", "submit", "button", "checkbox", "radio", "search", "image", "reset", "file",
    )

    private val USERNAME_KEYWORDS = listOf(
        "username", "user_name", "user-name", "userid", "user_id", "login", "anmelde",
        "benutzer", "email", "e-mail", "mail", "account", "kennung",
    )

    private fun isPasswordInputType(inputType: Int): Boolean {
        val variation = inputType and android.text.InputType.TYPE_MASK_VARIATION
        val isTextPassword = (inputType and android.text.InputType.TYPE_MASK_CLASS) == android.text.InputType.TYPE_CLASS_TEXT &&
            (variation == android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                variation == android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
        val isNumberPassword = (inputType and android.text.InputType.TYPE_MASK_CLASS) == android.text.InputType.TYPE_CLASS_NUMBER &&
            variation == android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
        return isTextPassword || isNumberPassword
    }

    /**
     * Tiefensuche über den View-Baum. [action] bekommt die vom Vorfahren geerbte Web-Domain und
     * liefert die Domain zurück, die an die Kinder weitergegeben wird.
     */
    private fun visit(
        node: AssistStructure.ViewNode,
        inheritedWebDomain: String?,
        action: (AssistStructure.ViewNode, String?) -> String?,
    ) {
        val domainForChildren = action(node, inheritedWebDomain)
        for (i in 0 until node.childCount) {
            visit(node.getChildAt(i), domainForChildren, action)
        }
    }
}

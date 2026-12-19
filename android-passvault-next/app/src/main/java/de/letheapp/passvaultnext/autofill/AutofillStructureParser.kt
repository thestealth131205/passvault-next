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
        var filledUsername: String? = null
        var filledPassword: String? = null
        // Domain des Dokuments, in dem das Login-Feld liegt (nächstgelegener Vorfahr mit
        // `webDomain`). Bei eingebetteten iFrames ist das die Domain des iFrames, nicht die
        // irgendeines anderen Knotens auf der Seite (docs/crypto-spec.md Abschnitt 17.1).
        var passwordWebDomain: String? = null
        var usernameWebDomain: String? = null
        var firstWebDomain: String? = null

        for (i in 0 until structure.windowNodeCount) {
            val root = structure.getWindowNodeAt(i).rootViewNode ?: continue
            visit(root, null) { node, inheritedWebDomain ->
                val webDomain = node.webDomain?.takeIf { it.isNotBlank() } ?: inheritedWebDomain
                if (firstWebDomain == null && webDomain != null) firstWebDomain = webDomain

                val hints = node.autofillHints
                val isPasswordField = hints?.any { it == View.AUTOFILL_HINT_PASSWORD } == true ||
                    isPasswordInputType(node.inputType)
                val isUsernameField = hints?.any {
                    it == View.AUTOFILL_HINT_USERNAME || it == View.AUTOFILL_HINT_EMAIL_ADDRESS
                } == true || (!isPasswordField && isLikelyUsernameField(node))

                if (isPasswordField && passwordFieldId == null) {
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

        val webDomain = passwordWebDomain ?: usernameWebDomain ?: firstWebDomain
        if (webDomain != null) {
            return AutofillFormFields(usernameFieldId, passwordFieldId, webDomain, filledUsername, filledPassword, isWeb = true)
        }

        // Native App: Paketname der Activity. Der Fenstertitel ist dafür ungeeignet (oft ein
        // lesbarer Name wie „DHL") und dient nur als letzter Ausweg.
        val packageName = structure.activityComponent?.packageName
            ?: (0 until structure.windowNodeCount)
                .firstNotNullOfOrNull { index ->
                    structure.getWindowNodeAt(index).title?.toString()?.substringBefore('/')?.takeIf { it.isNotBlank() }
                }
            ?: ""
        return AutofillFormFields(usernameFieldId, passwordFieldId, packageName, filledUsername, filledPassword, isWeb = false)
    }

    /**
     * Viele Login-Formulare (nativ wie Web) setzen keine expliziten `autofillHints` auf dem
     * Benutzername-/E-Mail-Feld. Ohne diesen Fallback würde der Service dort nur das Passwortfeld
     * erkennen und mangels zweitem Treffer gar kein Dataset anbieten. Die Heuristik prüft
     * `inputType` (Text/E-Mail-Variante, keine Zahlen-/Passwort-Variante) kombiniert mit
     * Schlüsselwörtern in Hint-Text, Ressourcen-ID oder HTML-`name`/`id`/`type`-Attributen.
     */
    private fun isLikelyUsernameField(node: AssistStructure.ViewNode): Boolean {
        val inputClass = node.inputType and android.text.InputType.TYPE_MASK_CLASS
        val variation = node.inputType and android.text.InputType.TYPE_MASK_VARIATION
        val isEligibleClass = inputClass == android.text.InputType.TYPE_CLASS_TEXT &&
            variation != android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD &&
            variation != android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD &&
            variation != android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        if (!isEligibleClass) return false

        if (variation == android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
            variation == android.text.InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
        ) {
            return true
        }

        val candidates = listOfNotNull(
            node.hint?.toString(),
            node.idEntry,
            node.htmlInfo?.attributes?.firstOrNull { it.first == "name" }?.second,
            node.htmlInfo?.attributes?.firstOrNull { it.first == "id" }?.second,
            node.htmlInfo?.attributes?.firstOrNull { it.first == "type" }?.second,
            node.htmlInfo?.attributes?.firstOrNull { it.first == "autocomplete" }?.second,
        ).joinToString(" ") { it.toString() }.lowercase()

        return USERNAME_KEYWORDS.any { candidates.contains(it) }
    }

    private val USERNAME_KEYWORDS = listOf(
        "username", "user_name", "user-name", "userid", "user_id", "login", "anmelde",
        "benutzer", "email", "e-mail", "mail", "account",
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

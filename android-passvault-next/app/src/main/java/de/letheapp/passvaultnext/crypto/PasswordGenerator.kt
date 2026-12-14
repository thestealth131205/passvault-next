package de.letheapp.passvaultnext.crypto

/**
 * Generator für Passwortvorschläge in der UI. Nutzt denselben CSPRNG wie die Schlüsselableitung
 * (`SecureRandom`), nicht einen unsicheren PRNG — auch wenn hier "nur" ein Tresor-Eintrag
 * generiert wird, nicht Schlüsselmaterial. Entspricht
 * nextcloud-passvault-next/src/crypto/passwordGenerator.ts.
 */
object PasswordGenerator {
    private const val LOWER = "abcdefghijkmnopqrstuvwxyz"
    private const val UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ"
    private const val DIGITS = "23456789"
    private const val SYMBOLS = "!@#$%^&*()-_=+[]{}"

    data class Options(
        val length: Int,
        val useUpper: Boolean = true,
        val useDigits: Boolean = true,
        val useSymbols: Boolean = true,
    )

    fun generate(options: Options): String {
        var alphabet = LOWER
        if (options.useUpper) alphabet += UPPER
        if (options.useDigits) alphabet += DIGITS
        if (options.useSymbols) alphabet += SYMBOLS

        val bytes = SecureBytes.randomBytes(options.length)
        val result = StringBuilder(options.length)
        for (i in 0 until options.length) {
            val byte = bytes[i].toInt() and 0xFF
            result.append(alphabet[byte % alphabet.length])
        }
        SecureBytes.wipe(bytes)
        return result.toString()
    }
}

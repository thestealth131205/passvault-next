package de.letheapp.passvaultnext.crypto

/**
 * Schlüsselableitung für den Passkey-Zweig nach docs/crypto-spec.md Abschnitt 12.2. Anders als
 * bei der Haupttresor-Hierarchie ([KeyHierarchy]) gibt es hier keine MK→AK/AWK-Aufspaltung per
 * HKDF: Der `MEK` ist bereits das direkte Argon2id-Ergebnis (Abschnitt 12.2.1) und wird erst
 * danach, pro Credential, über eine zweite HKDF-Stufe zu einem `KEK` verfeinert (Abschnitt
 * 12.2.2). `MEK` wird — wie `ASK`/`VK` im Haupttresor — ausschließlich transient im
 * Prozessspeicher gehalten und muss vom Aufrufer über [SecureBytes.wipe] gelöscht werden, sobald
 * die jeweilige Sign-/Create-Operation abgeschlossen ist.
 */
object PasskeyKdf {
    /** `MEK = Argon2id(password, salt, memoryKib, iterations, parallelism, L=32)` (Abschnitt 12.2.1). */
    fun deriveMek(password: CharArray, salt: ByteArray, memoryKib: Int, iterations: Int, parallelism: Int): ByteArray =
        Argon2.deriveMasterKey(password, salt, memoryKib, iterations, parallelism)

    /**
     * `KEK = HKDF-SHA256(IKM=MEK, salt=wrapSalt, info="passkey-vault:v1:dek-wrap", L=32)`
     * (Abschnitt 12.2.2). `wrapSalt` ist pro Credential frisch zufällig und wird zusammen mit dem
     * gewrappten `DEK` im `wrapped_dek`-Objekt gespeichert/synchronisiert — jedes Gerät mit
     * korrektem `MEK` kann daraus denselben `KEK` reproduzieren.
     */
    fun deriveKek(mek: ByteArray, wrapSalt: ByteArray): ByteArray =
        Hkdf.extractAndExpand(mek, wrapSalt, Constants.HKDF_INFO_PASSKEY_DEK_WRAP_V1, Constants.KEY_LENGTH)
}

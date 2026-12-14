package de.letheapp.passvaultnext.crypto

import kotlinx.serialization.Serializable

/** Klartext-Struktur eines Tresor-Eintrags nach docs/crypto-spec.md Abschnitt 7. */
@Serializable
data class ItemCustomField(
    val label: String,
    val value: String,
    val sensitive: Boolean,
)

@Serializable
data class ItemPlaintext(
    val schemaVersion: Int = Constants.ITEM_SCHEMA_VERSION,
    val title: String,
    val username: String,
    val password: String,
    val url: String,
    val notes: String,
    val totpSecret: String,
    val customFields: List<ItemCustomField> = emptyList(),
)

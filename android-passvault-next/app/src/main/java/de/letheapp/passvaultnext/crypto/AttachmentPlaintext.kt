package de.letheapp.passvaultnext.crypto

import kotlinx.serialization.Serializable

/**
 * Klartext-Struktur eines Dateianhangs nach docs/crypto-spec.md Abschnitt 7: Dateiname und
 * MIME-Typ sind clientseitige Metadaten und werden daher zusammen mit dem Dateiinhalt
 * verschlüsselt — der Server sieht nach Abschnitt 7 ausschließlich den fertigen Envelope, niemals
 * Dateiname/Typ im Klartext. `data` ist der rohe Dateiinhalt, Base64-kodiert innerhalb des
 * JSON-Klartexts (gleiches Muster wie [ItemPlaintext]). Entspricht
 * nextcloud-passvault-next/src/crypto/constants.ts::AttachmentPlaintext.
 */
@Serializable
data class AttachmentPlaintext(
    val schemaVersion: Int = Constants.ATTACHMENT_SCHEMA_VERSION,
    val fileName: String,
    val mimeType: String,
    val data: String,
)

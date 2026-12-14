package de.letheapp.passvaultnext.data

import de.letheapp.passvaultnext.api.ApiException
import de.letheapp.passvaultnext.api.AttachmentMetaDto
import de.letheapp.passvaultnext.api.CreateAttachmentRequest
import de.letheapp.passvaultnext.api.CreateItemRequest
import de.letheapp.passvaultnext.api.CreateVaultRequest
import de.letheapp.passvaultnext.api.ItemDto
import de.letheapp.passvaultnext.api.PassVaultApi
import de.letheapp.passvaultnext.api.RotateKeyAttachmentDto
import de.letheapp.passvaultnext.api.RotateKeyItemDto
import de.letheapp.passvaultnext.api.RotateKeyRequest
import de.letheapp.passvaultnext.api.UpdateItemRequest
import de.letheapp.passvaultnext.api.VaultDto
import de.letheapp.passvaultnext.crypto.AttachmentPlaintext
import de.letheapp.passvaultnext.crypto.Base64Codec
import de.letheapp.passvaultnext.crypto.Constants
import de.letheapp.passvaultnext.crypto.ItemPlaintext
import de.letheapp.passvaultnext.crypto.KeyHierarchy
import de.letheapp.passvaultnext.crypto.RotationAttachmentInput
import de.letheapp.passvaultnext.importer.CsvExporter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/** Entschlüsseltes Ergebnis eines Anhang-Downloads (Abschnitt 7) — Rohbytes plus Metadaten. */
data class DecryptedAttachment(val fileName: String, val mimeType: String, val bytes: ByteArray)

data class VaultState(
    val vaults: List<VaultDto> = emptyList(),
    val activeVaultId: String? = null,
    val itemsByVault: Map<String, List<ItemDto>> = emptyMap(),
    val decryptedItems: Map<String, ItemPlaintext> = emptyMap(),
    val attachmentsByItem: Map<String, List<AttachmentMetaDto>> = emptyMap(),
    val loading: Boolean = false,
) {
    val activeItems: List<Pair<String, ItemPlaintext>>
        get() {
            val vaultId = activeVaultId ?: return emptyList()
            val items = itemsByVault[vaultId] ?: emptyList()
            return items.mapNotNull { item -> decryptedItems[item.itemId]?.let { item.itemId to it } }
        }
}

/**
 * Lädt Tresore und Einträge über die API und entschlüsselt sie sofort clientseitig mit den in
 * [SessionManager] gehaltenen Schlüsseln (Abschnitt 5/7). Enthält niemals Logik, die
 * Klartext-Felder an den Server sendet — jeder Schreibpfad geht über
 * [KeyHierarchy.encryptItem], bevor er die API erreicht. Entspricht
 * nextcloud-passvault-next/src/stores/vault.ts.
 */
class VaultRepository(private val api: PassVaultApi, private val session: SessionManager) {
    private val _state = MutableStateFlow(VaultState())
    val state: StateFlow<VaultState> = _state.asStateFlow()

    suspend fun loadVaults() {
        _state.value = _state.value.copy(loading = true)
        try {
            val response = api.listVaults()
            _state.value = _state.value.copy(vaults = response.vaults)
            val activeVaultId = _state.value.activeVaultId
            if (activeVaultId == null && response.vaults.isNotEmpty()) {
                selectVault(response.vaults.first().vaultId)
            }
        } finally {
            _state.value = _state.value.copy(loading = false)
        }
    }

    suspend fun selectVault(vaultId: String) {
        val vk = session.vaultKeyOrThrow(vaultId)
        _state.value = _state.value.copy(activeVaultId = vaultId, loading = true)
        try {
            val response = api.listItems(vaultId)
            val decrypted = response.items.associate { item ->
                item.itemId to KeyHierarchy.decryptItem(vk, vaultId, item.itemId, Base64Codec.decode(item.blob))
            }
            _state.value = _state.value.copy(
                itemsByVault = _state.value.itemsByVault + (vaultId to response.items),
                decryptedItems = _state.value.decryptedItems + decrypted,
            )
        } finally {
            _state.value = _state.value.copy(loading = false)
        }
    }

    suspend fun createVault(): String {
        val ask = session.askOrThrow()
        val vaultId = UUID.randomUUID().toString()
        val (vkBlob, vk) = KeyHierarchy.buildNewVault(ask, vaultId)
        api.createVault(CreateVaultRequest(vaultId, Base64Codec.encode(vkBlob)))
        session.registerVaultKey(vaultId, vk)
        loadVaultsOnly()
        selectVault(vaultId)
        return vaultId
    }

    private suspend fun loadVaultsOnly() {
        _state.value = _state.value.copy(vaults = api.listVaults().vaults)
    }

    suspend fun deleteVault(vaultId: String) {
        api.deleteVault(vaultId)
        val newItemsByVault = _state.value.itemsByVault - vaultId
        val newActiveVaultId = if (_state.value.activeVaultId == vaultId) null else _state.value.activeVaultId
        _state.value = _state.value.copy(
            vaults = _state.value.vaults.filter { it.vaultId != vaultId },
            itemsByVault = newItemsByVault,
            activeVaultId = newActiveVaultId,
        )
    }

    suspend fun createItem(item: ItemPlaintext) {
        val vaultId = requireActiveVaultId()
        val itemId = UUID.randomUUID().toString()

        writeWithRotationRetry(vaultId) { currentVk ->
            val blob = KeyHierarchy.encryptItem(currentVk, vaultId, itemId, item)
            api.createItem(vaultId, CreateItemRequest(itemId, Base64Codec.encode(blob)))
        }

        _state.value = _state.value.copy(decryptedItems = _state.value.decryptedItems + (itemId to item))
        refreshActiveVaultMetadata()
    }

    suspend fun updateItem(itemId: String, item: ItemPlaintext) {
        val vaultId = requireActiveVaultId()

        writeWithRotationRetry(vaultId) { currentVk ->
            val blob = KeyHierarchy.encryptItem(currentVk, vaultId, itemId, item)
            api.updateItem(itemId, UpdateItemRequest(Base64Codec.encode(blob)))
        }

        _state.value = _state.value.copy(decryptedItems = _state.value.decryptedItems + (itemId to item))
        refreshActiveVaultMetadata()
    }

    suspend fun deleteItem(itemId: String) {
        val vaultId = requireActiveVaultId()
        api.deleteItem(itemId)
        _state.value = _state.value.copy(
            decryptedItems = _state.value.decryptedItems - itemId,
            attachmentsByItem = _state.value.attachmentsByItem - itemId,
            itemsByVault = _state.value.itemsByVault + (vaultId to (_state.value.itemsByVault[vaultId] ?: emptyList()).filter { it.itemId != itemId }),
        )
    }

    /** Lädt die Metadaten (ohne Inhalt) aller Anhänge eines Eintrags (Abschnitt 7). */
    suspend fun listAttachments(itemId: String) {
        val response = api.listAttachments(itemId)
        _state.value = _state.value.copy(attachmentsByItem = _state.value.attachmentsByItem + (itemId to response.attachments))
    }

    /**
     * Verschlüsselt eine lokale Datei mit dem aktiven VK und lädt sie als neuen Anhang hoch
     * (Abschnitt 7). Nutzt denselben `vk_rotation_required`-Retry wie Item-Schreibvorgänge, da
     * Anhänge ebenfalls gegen [Constants.VK_ENCRYPTION_LIMIT] zählen.
     */
    suspend fun uploadAttachment(itemId: String, fileName: String, mimeType: String, bytes: ByteArray) {
        val vaultId = requireActiveVaultId()
        val attachmentId = UUID.randomUUID().toString()

        val plaintext = AttachmentPlaintext(
            fileName = fileName,
            mimeType = mimeType,
            data = Base64Codec.encode(bytes),
        )

        writeWithRotationRetry(vaultId) { currentVk ->
            val blob = KeyHierarchy.encryptAttachment(currentVk, vaultId, itemId, attachmentId, plaintext)
            api.createAttachment(itemId, CreateAttachmentRequest(attachmentId, Base64Codec.encode(blob)))
        }

        listAttachments(itemId)
    }

    /** Lädt einen Anhang herunter und entschlüsselt ihn zu Rohbytes samt Metadaten. */
    suspend fun downloadAttachment(attachmentId: String, itemId: String): DecryptedAttachment {
        val vaultId = requireActiveVaultId()
        val vk = session.vaultKeyOrThrow(vaultId)

        val dto = api.getAttachment(attachmentId)
        val plaintext = KeyHierarchy.decryptAttachment(vk, vaultId, itemId, attachmentId, Base64Codec.decode(dto.blob))

        return DecryptedAttachment(
            fileName = plaintext.fileName,
            mimeType = plaintext.mimeType,
            bytes = Base64Codec.decode(plaintext.data),
        )
    }

    suspend fun deleteAttachment(attachmentId: String, itemId: String) {
        api.deleteAttachment(attachmentId)
        _state.value = _state.value.copy(
            attachmentsByItem = _state.value.attachmentsByItem +
                (itemId to (_state.value.attachmentsByItem[itemId] ?: emptyList()).filter { it.attachmentId != attachmentId }),
        )
    }

    /**
     * Führt einen Schreibvorgang aus; schlägt der Server mit `vk_rotation_required` fehl
     * (Abschnitt 8, `CryptoService::VK_ENCRYPTION_LIMIT` erreicht), wird zuerst
     * [performVaultKeyRotation] für den gesamten Tresor durchgeführt und der Schreibvorgang danach
     * einmalig wiederholt.
     */
    private suspend fun writeWithRotationRetry(vaultId: String, write: suspend (ByteArray) -> Unit) {
        val vk = session.vaultKeyOrThrow(vaultId)
        try {
            write(vk)
        } catch (e: ApiException) {
            if (e.code == "vk_rotation_required") {
                performVaultKeyRotation(vaultId)
                val rotatedVk = session.vaultKeyOrThrow(vaultId)
                write(rotatedVk)
                return
            }
            throw e
        }
    }

    /**
     * Sammelt vor der Rotation alle Anhänge aller Items des Tresors ein (GET Metadaten je Item,
     * dann GET je Anhang für den vollen Blob) — analog zu
     * nextcloud-passvault-next/src/stores/vault.ts::performVaultKeyRotation(). Der Server
     * verlangt, dass die rotierte Anhangs-Menge exakt den vorhandenen Anhängen des Tresors
     * entspricht (sonst `attachment_set_mismatch`).
     */
    private suspend fun performVaultKeyRotation(vaultId: String) {
        session.askOrThrow()
        val oldVk = session.vaultKeyOrThrow(vaultId)
        val existingItems = _state.value.itemsByVault[vaultId] ?: emptyList()

        val existingAttachments = mutableListOf<RotationAttachmentInput>()
        for (item in existingItems) {
            val metas = api.listAttachments(item.itemId).attachments
            for (meta in metas) {
                val dto = api.getAttachment(meta.attachmentId)
                existingAttachments += RotationAttachmentInput(
                    attachmentId = meta.attachmentId,
                    itemId = item.itemId,
                    blob = Base64Codec.decode(dto.blob),
                )
            }
        }

        val rotation = KeyHierarchy.rotateVaultKey(
            session.askOrThrow(),
            vaultId,
            oldVk,
            existingItems.map { it.itemId to Base64Codec.decode(it.blob) },
            existingAttachments,
        )

        api.rotateVaultKey(
            vaultId,
            RotateKeyRequest(
                newVkBlob = Base64Codec.encode(rotation.newVkBlob),
                items = rotation.items.map { (itemId, blob) -> RotateKeyItemDto(itemId, Base64Codec.encode(blob)) },
                attachments = rotation.attachments.map { (attachmentId, blob) ->
                    RotateKeyAttachmentDto(attachmentId, Base64Codec.encode(blob))
                },
            ),
        )
        session.registerVaultKey(vaultId, rotation.newVk)
        selectVault(vaultId)
    }

    /**
     * Baut eine CSV mit allen entschlüsselten Einträgen über alle Tresore hinweg (Export-Flow,
     * Gegenstück zum CSV-Import). [selectVault] lädt Items nur lazy pro Tresor und setzt dabei
     * global `activeVaultId` — hier wird daher jeder Tresor nacheinander selektiert, um ihn zu
     * laden, und am Ende der zuvor aktive Tresor wiederhergestellt, damit der Export keine
     * sichtbare Seitenwirkung auf die restliche UI hat.
     */
    suspend fun exportAllItemsAsCsv(): String {
        val originalActiveVaultId = _state.value.activeVaultId
        val allItems = mutableListOf<ItemPlaintext>()

        for (vault in _state.value.vaults) {
            selectVault(vault.vaultId)
            val items = _state.value.itemsByVault[vault.vaultId] ?: emptyList()
            for (item in items) {
                _state.value.decryptedItems[item.itemId]?.let { allItems.add(it) }
            }
        }

        if (originalActiveVaultId != null && originalActiveVaultId != _state.value.activeVaultId) {
            selectVault(originalActiveVaultId)
        }

        return CsvExporter.buildCsv(allItems)
    }

    private suspend fun refreshActiveVaultMetadata() {
        val vaultId = _state.value.activeVaultId ?: return
        val response = api.listItems(vaultId)
        _state.value = _state.value.copy(itemsByVault = _state.value.itemsByVault + (vaultId to response.items))
    }

    private fun requireActiveVaultId(): String =
        _state.value.activeVaultId ?: throw IllegalStateException("Kein Tresor ausgewählt.")
}

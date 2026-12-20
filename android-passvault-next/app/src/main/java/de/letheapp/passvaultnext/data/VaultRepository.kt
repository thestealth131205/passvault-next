package de.letheapp.passvaultnext.data

import de.letheapp.passvaultnext.api.ApiException
import de.letheapp.passvaultnext.api.AttachmentMetaDto
import de.letheapp.passvaultnext.api.CreateAttachmentRequest
import de.letheapp.passvaultnext.api.CreateItemRequest
import de.letheapp.passvaultnext.api.CreateVaultRequest
import de.letheapp.passvaultnext.api.ItemDto
import de.letheapp.passvaultnext.api.PassVaultApi
import de.letheapp.passvaultnext.api.RenameVaultRequest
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

/** Anlege- und Änderungszeitpunkt eines Eintrags in Millisekunden (Abschnitt 18.1), 0 = unbekannt. */
data class ItemTimestamps(val createdAt: Long, val updatedAt: Long)

/** Entschlüsseltes Ergebnis eines Anhang-Downloads (Abschnitt 7) — Rohbytes plus Metadaten. */
data class DecryptedAttachment(val fileName: String, val mimeType: String, val bytes: ByteArray)

data class VaultState(
    val vaults: List<VaultDto> = emptyList(),
    val activeVaultId: String? = null,
    /** Entschlüsselte Tresor-Namen (Abschnitt 15), nur im RAM. */
    val vaultNames: Map<String, String> = emptyMap(),
    val itemsByVault: Map<String, List<ItemDto>> = emptyMap(),
    val decryptedItems: Map<String, ItemPlaintext> = emptyMap(),
    val attachmentsByItem: Map<String, List<AttachmentMetaDto>> = emptyMap(),
    val loading: Boolean = false,
) {
    /** Server-Metadaten je `itemId` über alle Tresore — einmal pro Zustand berechnet. */
    private val dtoById: Map<String, ItemDto> by lazy {
        itemsByVault.values.flatten().associateBy { it.itemId }
    }

    /** Einträge des aktiven Tresors, neuester zuerst (Abschnitt 18.1). */
    val activeItems: List<Pair<String, ItemPlaintext>> by lazy<List<Pair<String, ItemPlaintext>>> {
        val vaultId = activeVaultId ?: return@lazy emptyList()
        val items = itemsByVault[vaultId] ?: emptyList()
        items.mapNotNull { item -> decryptedItems[item.itemId]?.let { item.itemId to it } }
            .sortedWith(newestFirst)
    }

    /** Alle entschlüsselten Einträge über alle Tresore, neuester zuerst — Reihenfolge der Autofill-Vorschläge. */
    val allItemsNewestFirst: List<Pair<String, ItemPlaintext>> by lazy {
        decryptedItems.entries.map { it.key to it.value }.sortedWith(newestFirst)
    }

    private val newestFirst: Comparator<Pair<String, ItemPlaintext>>
        get() = compareByDescending<Pair<String, ItemPlaintext>> { timestampsOf(it.first).updatedAt }
            .thenBy { it.second.title.lowercase() }
            .thenBy { it.second.username.lowercase() }

    /**
     * Anlege-/Änderungszeitpunkt (Abschnitt 18.1): die verschlüsselten Werte im Eintrag haben
     * Vorrang, sonst gelten die Server-Zeitstempel (Sekunden), sonst 0.
     */
    fun timestampsOf(itemId: String): ItemTimestamps {
        val item = decryptedItems[itemId]
        val dto = dtoById[itemId]
        val serverCreated = dto?.createdAt?.takeIf { it > 0 }?.times(1000) ?: 0L
        val serverUpdated = dto?.updatedAt?.takeIf { it > 0 }?.times(1000) ?: 0L
        val createdAt = item?.createdAt?.takeIf { it > 0 } ?: serverCreated
        val updatedAt = item?.updatedAt?.takeIf { it > 0 } ?: serverUpdated.takeIf { it > 0 } ?: createdAt
        return ItemTimestamps(createdAt, maxOf(createdAt, updatedAt))
    }

    /** Tresor, zu dem ein Eintrag gehört, oder `null`. */
    fun vaultIdOf(itemId: String): String? = dtoById[itemId]?.vaultId

    /** Anzeigename eines Tresors; ohne vergebenen Namen ein Ersatzname (wie im Vue-Frontend). */
    fun displayName(vaultId: String): String {
        vaultNames[vaultId]?.let { return it }
        val index = vaults.indexOfFirst { it.vaultId == vaultId }
        return if (index == 0) "Mein Tresor" else "Tresor ${vaultId.take(8)}"
    }
}

/**
 * Lädt Tresore und Einträge über die API und entschlüsselt sie sofort clientseitig mit den in
 * [SessionManager] gehaltenen Schlüsseln (Abschnitt 5/7). Enthält niemals Logik, die
 * Klartext-Felder an den Server sendet — jeder Schreibpfad geht über
 * [KeyHierarchy.encryptItem], bevor er die API erreicht. Entspricht
 * nextcloud-passvault-next/src/stores/vault.ts.
 */
class VaultRepository(
    private val api: PassVaultApi,
    private val session: SessionManager,
    private val persistence: SessionPersistence,
) {
    private val _state = MutableStateFlow(VaultState())
    val state: StateFlow<VaultState> = _state.asStateFlow()

    suspend fun loadVaults() {
        _state.value = _state.value.copy(loading = true)
        try {
            val response = api.listVaults()
            ensureVaultKeys(response.vaults)
            _state.value = _state.value.copy(vaults = response.vaults, vaultNames = decryptVaultNames(response.vaults))
            val activeVaultId = _state.value.activeVaultId
            if ((activeVaultId == null || response.vaults.none { it.vaultId == activeVaultId }) && response.vaults.isNotEmpty()) {
                selectVault(response.vaults.first().vaultId)
            } else {
                persistCache()
            }
        } finally {
            _state.value = _state.value.copy(loading = false)
        }
    }

    suspend fun selectVault(vaultId: String) {
        session.vaultKeyOrThrow(vaultId)
        _state.value = _state.value.copy(activeVaultId = vaultId, loading = true)
        try {
            val response = api.listItems(vaultId)
            applyVaultItems(vaultId, response.items)
            persistCache()
        } finally {
            _state.value = _state.value.copy(loading = false)
        }
    }

    /**
     * Lädt Tresore UND die Einträge aller Tresore (nicht nur des aktiven) — Grundlage dafür, dass
     * Autofill/Credential Manager Zugangsdaten aus jedem Tresor anbieten können. Entpackt dabei
     * auch VKs von Tresoren, die auf einem anderen Gerät angelegt oder rotiert wurden.
     */
    suspend fun refreshAllVaults() {
        val vaults = api.listVaults().vaults
        ensureVaultKeys(vaults)
        val vaultIds = vaults.map { it.vaultId }.toSet()

        val removedItemIds = _state.value.itemsByVault
            .filterKeys { it !in vaultIds }
            .values.flatten().map { it.itemId }.toSet()
        val currentActive = _state.value.activeVaultId
        _state.value = _state.value.copy(
            vaults = vaults,
            vaultNames = decryptVaultNames(vaults),
            itemsByVault = _state.value.itemsByVault.filterKeys { it in vaultIds },
            decryptedItems = _state.value.decryptedItems - removedItemIds,
            activeVaultId = if (currentActive != null && currentActive in vaultIds) currentActive else vaults.firstOrNull()?.vaultId,
        )

        for (vault in vaults) {
            if (!session.hasVaultKey(vault.vaultId)) continue
            val response = api.listItems(vault.vaultId)
            applyVaultItems(vault.vaultId, response.items)
        }
        persistCache()
    }

    /**
     * Stellt den zuletzt bekannten Tresor-Stand aus dem Keystore-geschützten Cache wieder her
     * (dauerhafte Entsperrung, Abschnitt 16) — sofort und ohne Netzwerk, damit Autofill nach
     * einem Prozess-Neustart direkt antworten kann. Der Server-Abgleich folgt über [refreshAllVaults].
     */
    fun restoreFromCache() {
        val cache = persistence.loadVaultCache() ?: return
        _state.value = VaultState(
            vaults = cache.vaults,
            activeVaultId = cache.activeVaultId,
            vaultNames = runCatching { decryptVaultNames(cache.vaults) }.getOrDefault(emptyMap()),
        )
        for ((vaultId, items) in cache.itemsByVault) {
            if (session.hasVaultKey(vaultId)) {
                applyVaultItems(vaultId, items)
            }
        }
    }

    /** Entpackt fehlende oder geänderte VKs (anderswo angelegter/rotierter Tresor) mit dem ASK. */
    private fun ensureVaultKeys(vaults: List<VaultDto>) {
        val ask = session.state.value.ask ?: return
        for (vault in vaults) {
            try {
                val vk = KeyHierarchy.unwrapVaultKey(ask, vault.vaultId, Base64Codec.decode(vault.vkBlob))
                val known = session.state.value.vaultKeys[vault.vaultId]
                if (known == null || !known.contentEquals(vk)) {
                    session.registerVaultKey(vault.vaultId, vk)
                }
            } catch (e: Exception) {
                // Nicht entpackbarer VK — Tresor bleibt ohne Schlüssel, seine Einträge werden übersprungen.
            }
        }
    }

    /**
     * Ersetzt die entschlüsselten Einträge eines Tresors durch [items]. Ein einzelner nicht
     * entschlüsselbarer Eintrag wird übersprungen, statt den ganzen Tresor unlesbar zu machen.
     */
    private fun applyVaultItems(vaultId: String, items: List<ItemDto>) {
        val vk = session.vaultKeyOrThrow(vaultId)
        val previousIds = (_state.value.itemsByVault[vaultId] ?: emptyList()).map { it.itemId }.toSet()
        val decrypted = mutableMapOf<String, ItemPlaintext>()
        for (item in items) {
            try {
                decrypted[item.itemId] = KeyHierarchy.decryptItem(vk, vaultId, item.itemId, Base64Codec.decode(item.blob))
            } catch (e: Exception) {
                // übersprungen
            }
        }
        _state.value = _state.value.copy(
            itemsByVault = _state.value.itemsByVault + (vaultId to items),
            decryptedItems = (_state.value.decryptedItems - previousIds) + decrypted,
        )
    }

    /** Schreibt den aktuellen (VK-verschlüsselten) Tresor-Stand in den Cache, sofern dauerhafte Entsperrung aktiv ist. */
    private fun persistCache() {
        if (!persistence.isEnabled || !session.state.value.isUnlocked) return
        val current = _state.value
        runCatching {
            persistence.saveVaultCache(
                VaultCacheSnapshot(
                    vaults = current.vaults,
                    activeVaultId = current.activeVaultId,
                    itemsByVault = current.itemsByVault,
                ),
            )
        }
    }

    /** Leert den RAM-Zustand (beim Sperren). */
    fun clear() {
        _state.value = VaultState()
    }

    /**
     * Entschlüsselt alle vorhandenen `nameBlob`s (Abschnitt 15). Ein nicht entschlüsselbarer
     * Name wird verworfen (Ersatzname über [VaultState.displayName]), statt das Laden abzubrechen.
     */
    private fun decryptVaultNames(vaults: List<VaultDto>): Map<String, String> {
        val ask = session.askOrThrow()
        val names = mutableMapOf<String, String>()
        for (vault in vaults) {
            val blob = vault.nameBlob ?: continue
            try {
                names[vault.vaultId] = KeyHierarchy.decryptVaultName(ask, vault.vaultId, Base64Codec.decode(blob))
            } catch (e: Exception) {
                // Ersatzname
            }
        }
        return names
    }

    private fun normalizeVaultName(name: String): String {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "Der Tresor-Name darf nicht leer sein." }
        require(trimmed.length <= Constants.VAULT_NAME_MAX_LENGTH) {
            "Der Tresor-Name darf höchstens ${Constants.VAULT_NAME_MAX_LENGTH} Zeichen lang sein."
        }
        return trimmed
    }

    /**
     * Benennt einen Tresor um (Abschnitt 15): nur der ASK-verschlüsselte Name wird ersetzt,
     * `vaultId`, VK, Einträge und Anhänge bleiben unverändert.
     */
    suspend fun renameVault(vaultId: String, name: String) {
        val normalized = normalizeVaultName(name)
        val nameBlob = KeyHierarchy.encryptVaultName(session.askOrThrow(), vaultId, normalized)
        val response = api.renameVault(vaultId, RenameVaultRequest(Base64Codec.encode(nameBlob)))
        _state.value = _state.value.copy(
            vaults = _state.value.vaults.map {
                if (it.vaultId == vaultId) it.copy(nameBlob = response.nameBlob, updatedAt = response.updatedAt) else it
            },
            vaultNames = _state.value.vaultNames + (vaultId to normalized),
        )
        persistCache()
    }

    suspend fun createVault(name: String): String {
        val ask = session.askOrThrow()
        val normalized = normalizeVaultName(name)
        val vaultId = UUID.randomUUID().toString()
        val (vkBlob, vk) = KeyHierarchy.buildNewVault(ask, vaultId)
        val nameBlob = KeyHierarchy.encryptVaultName(ask, vaultId, normalized)
        api.createVault(CreateVaultRequest(vaultId, Base64Codec.encode(vkBlob), Base64Codec.encode(nameBlob)))
        session.registerVaultKey(vaultId, vk)
        loadVaultsOnly()
        selectVault(vaultId)
        return vaultId
    }

    private suspend fun loadVaultsOnly() {
        val vaults = api.listVaults().vaults
        ensureVaultKeys(vaults)
        _state.value = _state.value.copy(vaults = vaults, vaultNames = decryptVaultNames(vaults))
    }

    suspend fun deleteVault(vaultId: String) {
        api.deleteVault(vaultId)
        val removedItemIds = (_state.value.itemsByVault[vaultId] ?: emptyList()).map { it.itemId }.toSet()
        val newItemsByVault = _state.value.itemsByVault - vaultId
        val newActiveVaultId = if (_state.value.activeVaultId == vaultId) null else _state.value.activeVaultId
        _state.value = _state.value.copy(
            vaults = _state.value.vaults.filter { it.vaultId != vaultId },
            vaultNames = _state.value.vaultNames - vaultId,
            itemsByVault = newItemsByVault,
            decryptedItems = _state.value.decryptedItems - removedItemIds,
            activeVaultId = newActiveVaultId,
        )
        persistCache()
    }

    /** Legt einen Eintrag im aktiven Tresor an; Anlege-/Änderungszeitpunkt werden gesetzt (Abschnitt 18.1). */
    suspend fun createItem(item: ItemPlaintext) {
        val vaultId = requireActiveVaultId()
        val itemId = UUID.randomUUID().toString()
        val stamped = stampForCreate(item)

        writeWithRotationRetry(vaultId) { currentVk ->
            val blob = KeyHierarchy.encryptItem(currentVk, vaultId, itemId, stamped)
            api.createItem(vaultId, CreateItemRequest(itemId, Base64Codec.encode(blob)))
        }

        _state.value = _state.value.copy(decryptedItems = _state.value.decryptedItems + (itemId to stamped))
        refreshActiveVaultMetadata()
    }

    private fun stampForCreate(item: ItemPlaintext): ItemPlaintext {
        val now = System.currentTimeMillis()
        return item.copy(createdAt = item.createdAt.takeIf { it > 0 } ?: now, updatedAt = now)
    }

    /**
     * Wie [createItem], aber mit vorgegebener `vaultId`/`itemId` statt der aktiven Auswahl — für
     * den Hintergrundabgleich der CSV-Import-Warteschlange
     * ([de.letheapp.passvaultnext.importer.ImportSyncWorker]), der Einträge unabhängig davon
     * synchronisiert, welcher Tresor gerade in der UI aktiv ist. Ein erneuter Aufruf mit derselben
     * `itemId` (Retry nach Verbindungsabbruch) ist idempotent: Antwortet der Server mit
     * `item_already_exists`, gilt der Eintrag bereits als übertragen, kein Fehler.
     */
    suspend fun createItemForVault(vaultId: String, itemId: String, item: ItemPlaintext) {
        val stamped = stampForCreate(item)
        try {
            writeWithRotationRetry(vaultId) { currentVk ->
                val blob = KeyHierarchy.encryptItem(currentVk, vaultId, itemId, stamped)
                api.createItem(vaultId, CreateItemRequest(itemId, Base64Codec.encode(blob)))
            }
        } catch (e: ApiException) {
            if (e.code != "item_already_exists") throw e
        }

        _state.value = _state.value.copy(decryptedItems = _state.value.decryptedItems + (itemId to stamped))
        if (_state.value.activeVaultId == vaultId) {
            refreshActiveVaultMetadata()
        } else {
            refreshVaultMetadata(vaultId)
        }
    }

    /**
     * Aktualisiert einen Eintrag in seinem Tresor (nicht zwingend dem aktiven — Autofill und
     * Speichern-Dialog arbeiten über alle Tresore). Der Anlegezeitpunkt bleibt erhalten: aus
     * [item], sonst aus dem bisherigen Eintrag, sonst vom Server übernommen; `updatedAt` wird neu
     * gesetzt (Abschnitt 18.1).
     */
    suspend fun updateItem(itemId: String, item: ItemPlaintext) {
        val current = _state.value
        val vaultId = current.vaultIdOf(itemId) ?: requireActiveVaultId()
        val now = System.currentTimeMillis()
        val createdAt = item.createdAt.takeIf { it > 0 }
            ?: current.timestampsOf(itemId).createdAt.takeIf { it > 0 }
            ?: now
        val stamped = item.copy(createdAt = createdAt, updatedAt = now)

        writeWithRotationRetry(vaultId) { currentVk ->
            val blob = KeyHierarchy.encryptItem(currentVk, vaultId, itemId, stamped)
            api.updateItem(itemId, UpdateItemRequest(Base64Codec.encode(blob)))
        }

        _state.value = _state.value.copy(decryptedItems = _state.value.decryptedItems + (itemId to stamped))
        refreshVaultMetadata(vaultId)
    }

    suspend fun deleteItem(itemId: String) {
        val vaultId = _state.value.vaultIdOf(itemId) ?: requireActiveVaultId()
        api.deleteItem(itemId)
        _state.value = _state.value.copy(
            decryptedItems = _state.value.decryptedItems - itemId,
            attachmentsByItem = _state.value.attachmentsByItem - itemId,
            itemsByVault = _state.value.itemsByVault + (vaultId to (_state.value.itemsByVault[vaultId] ?: emptyList()).filter { it.itemId != itemId }),
        )
        persistCache()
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
        refreshVaultMetadata(vaultId)
    }

    private suspend fun refreshVaultMetadata(vaultId: String) {
        val response = api.listItems(vaultId)
        _state.value = _state.value.copy(itemsByVault = _state.value.itemsByVault + (vaultId to response.items))
        persistCache()
    }

    private fun requireActiveVaultId(): String =
        _state.value.activeVaultId ?: throw IllegalStateException("Kein Tresor ausgewählt.")
}

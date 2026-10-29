package com.nfcmanager.data

import androidx.room.withTransaction
import com.nfcmanager.nfc.CardData

/** Single access point for folders, cards, tags, trash and write history. */
class Repository(val db: AppDatabase) {
    private val cardDao = db.cards()
    private val folderDao = db.folders()
    private val tagDao = db.tags()
    private val logDao = db.writeLog()
    private val scanDao = db.scanLog()
    private val formDao = db.formTemplates()

    val cardRows = cardDao.observeActive()
    val scanLog = scanDao.observe()
    val formTemplates = formDao.observe()
    val trashRows = cardDao.observeTrash()
    val folders = folderDao.observeAll()
    val tags = tagDao.observeTags()
    val refs = tagDao.observeRefs()
    val writeLog = logDao.observe()

    fun observeCard(id: Long) = cardDao.observe(id)
    suspend fun getCard(id: Long) = cardDao.get(id)
    suspend fun getCards(ids: List<Long>) = if (ids.isEmpty()) emptyList() else cardDao.getMany(ids)
    suspend fun findByUid(uid: String) = cardDao.byUid(uid)
    suspend fun allFolders() = folderDao.all()
    suspend fun tagIdsFor(cardId: Long) = tagDao.tagIdsFor(cardId)

    // ---- cards ----
    suspend fun saveCard(card: CardData, name: String, icon: String, color: Int, folderId: Long?, overwriteId: Long? = null): Long {
        val search = card.ndef.joinToString(" ") { it.decoded }.lowercase()
        val old = overwriteId?.let { cardDao.get(it) }
        val e = CardEntity(
            id = old?.id ?: 0, name = name.ifBlank { "Card ${card.uid.takeLast(4)}" }, uid = card.uid,
            folderId = old?.folderId ?: folderId, icon = icon, color = color, notes = old?.notes ?: "",
            favorite = old?.favorite ?: false, cardType = card.cardType, techs = card.techList.joinToString(","),
            searchText = search, rawJson = card.toJson().toString(), emulatable = card.emulatable,
            sizeBytes = card.sizeBytes, scannedAt = card.scannedAt,
            lastEmulatedAt = old?.lastEmulatedAt ?: 0, lastUsedAt = old?.lastUsedAt ?: 0
        )
        return if (old != null) { cardDao.update(e); old.id } else cardDao.insert(e)
    }

    suspend fun setMeta(id: Long, name: String, icon: String, color: Int) = cardDao.setMeta(id, name, icon, color)
    suspend fun setNotes(id: Long, notes: String) = cardDao.setNotes(id, notes)
    suspend fun setFavorite(ids: List<Long>, fav: Boolean) { if (ids.isNotEmpty()) cardDao.setFavorite(ids, fav) }
    suspend fun moveCards(ids: List<Long>, folderId: Long?) { if (ids.isNotEmpty()) cardDao.move(ids, folderId) }
    suspend fun touchUsed(id: Long) = cardDao.touchUsed(id, System.currentTimeMillis())
    suspend fun touchEmulated(id: Long) = cardDao.touchEmulated(id, System.currentTimeMillis())

    // ---- trash ----
    suspend fun trash(ids: List<Long>) { if (ids.isNotEmpty()) cardDao.setDeleted(ids, System.currentTimeMillis()) }
    suspend fun restore(ids: List<Long>) {
        if (ids.isEmpty()) return
        val existing = folderDao.all().map { it.id }.toSet()
        db.withTransaction {
            cardDao.getMany(ids).forEach { c ->
                if (c.folderId != null && c.folderId !in existing) cardDao.move(listOf(c.id), null)
            }
            cardDao.setDeleted(ids, null)
        }
    }
    suspend fun deleteForever(ids: List<Long>) {
        if (ids.isEmpty()) return
        db.withTransaction { tagDao.clearForCards(ids); cardDao.deleteForever(ids) }
    }
    suspend fun purgeExpiredTrash() = deleteForever(cardDao.expiredIds(System.currentTimeMillis() - 30L * 86_400_000L))
    suspend fun emptyTrash(ids: List<Long>) = deleteForever(ids)

    // ---- folders ----
    suspend fun createFolder(name: String, parentId: Long?, color: Int = Defaults.COLOR, icon: String = "folder") =
        folderDao.insert(FolderEntity(name = name.ifBlank { "New folder" }, parentId = parentId, color = color, icon = icon))

    suspend fun updateFolder(f: FolderEntity) = folderDao.update(f)

    /** Returns false if the move would put a folder inside itself. */
    suspend fun moveFolder(id: Long, newParent: Long?): Boolean {
        if (newParent != null && newParent in descendants(folderDao.all(), id)) return false
        folderDao.move(id, newParent); return true
    }

    /** Deleting a folder sends its cards (and those of its subfolders) to the trash. */
    suspend fun deleteFolder(id: Long) = db.withTransaction {
        val ids = descendants(folderDao.all(), id).toList()
        val cards = cardDao.inFolders(ids).map { it.id }
        if (cards.isNotEmpty()) cardDao.setDeleted(cards, System.currentTimeMillis())
        cardDao.detach(ids)
        folderDao.deleteMany(ids)
    }

    /** Creates (or reuses) nested folders for a relative path under [root]; returns the leaf id. */
    suspend fun ensureFolderPath(root: Long?, path: List<String>): Long? {
        var parent = root
        for (seg in path) {
            val all = folderDao.all()
            val hit = all.firstOrNull { it.parentId == parent && it.name.equals(seg, true) }
            parent = hit?.id ?: folderDao.insert(FolderEntity(name = seg, parentId = parent))
        }
        return parent
    }

    // ---- tags ----
    suspend fun createTag(name: String, color: Int) = tagDao.insert(TagEntity(name = name.trim(), color = color))
    suspend fun deleteTag(id: Long) = db.withTransaction { tagDao.clearForTag(id); tagDao.deleteTag(id) }
    suspend fun addTag(cardIds: List<Long>, tagId: Long) = tagDao.addRefs(cardIds.map { CardTagRef(it, tagId) })
    suspend fun removeTag(cardIds: List<Long>, tagId: Long) { if (cardIds.isNotEmpty()) tagDao.removeRefs(cardIds, tagId) }

    // ---- write history ----
    suspend fun logWrite(cardName: String, uid: String, success: Boolean, detail: String) =
        logDao.insert(WriteLogEntity(cardName = cardName, targetUid = uid, time = System.currentTimeMillis(), success = success, detail = detail))
    suspend fun clearWriteLog() = logDao.clear()

    // ---- scan log ----
    suspend fun logScan(card: CardData) {
        val summary = card.ndef.joinToString(" | ") { it.decoded }.take(160)
        scanDao.insert(ScanLogEntity(uid = card.uid, cardType = card.cardType, summary = summary, time = System.currentTimeMillis(), rawJson = card.toJson().toString()))
        scanDao.trim(SCAN_LOG_KEEP)
    }
    suspend fun getScan(id: Long) = scanDao.get(id)
    suspend fun deleteScan(id: Long) = scanDao.delete(id)
    suspend fun clearScanLog() = scanDao.clear()

    // ---- saved Custom data forms ----
    suspend fun saveFormTemplate(name: String, json: String) = formDao.insert(FormTemplateEntity(name = name.trim(), json = json, createdAt = System.currentTimeMillis()))
    suspend fun deleteFormTemplate(id: Long) = formDao.delete(id)

    // ---- backup support ----
    suspend fun snapshot() = Snapshot(folderDao.all(), cardDao.all(), tagDao.allTags(), tagDao.allRefs())
    suspend fun restoreSnapshot(s: Snapshot) = db.withTransaction {
        tagDao.clearRefs(); tagDao.clearTags(); cardDao.clear(); folderDao.clear()
        folderDao.insertAll(s.folders); tagDao.insertAllTags(s.tags); cardDao.insertAll(s.cards); tagDao.insertAllRefs(s.refs)
    }

    /** Cards of a folder subtree with their relative folder path (for export). */
    suspend fun collectFolder(folderId: Long): List<Pair<List<String>, CardEntity>> {
        val all = folderDao.all()
        val byId = all.associateBy { it.id }
        val ids = descendants(all, folderId).toList()
        return cardDao.inFolders(ids).map { c ->
            val path = ArrayList<String>()
            var cur = c.folderId
            while (cur != null) { val f = byId[cur] ?: break; path.add(0, f.name); if (cur == folderId) break; cur = f.parentId }
            path to c
        }
    }
}

/** Oldest scan log entries beyond this are dropped. */
const val SCAN_LOG_KEEP = 500

data class Snapshot(val folders: List<FolderEntity>, val cards: List<CardEntity>, val tags: List<TagEntity>, val refs: List<CardTagRef>)

/** All folder ids in the subtree rooted at [root] (including root). */
fun descendants(folders: List<FolderEntity>, root: Long): Set<Long> {
    val kids = folders.groupBy { it.parentId }
    val out = mutableSetOf(root)
    val q = ArrayDeque(listOf(root))
    while (q.isNotEmpty()) kids[q.removeFirst()]?.forEach { if (out.add(it.id)) q.addLast(it.id) }
    return out
}

package com.nfcmanager.ui.cards

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nfcmanager.NfcApp
import com.nfcmanager.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

enum class SortKey(val label: String) {
    NAME("Name"), DATE("Date scanned"), EMULATED("Last emulated"), TYPE("Type"), UID("UID")
}

data class Filters(
    val folderId: Long? = null,
    val query: String = "",
    val allFolders: Boolean = false,        // search scope: false = this folder, true = all folders
    val sort: SortKey = SortKey.NAME,
    val ascending: Boolean = true,
    val type: String? = null,
    val tagId: Long? = null,
    val favOnly: Boolean = false
) {
    val hasFilter: Boolean get() = type != null || tagId != null || favOnly
}

data class FolderItem(val folder: FolderEntity, val cards: Int, val bytes: Long)

data class CardsUi(
    val breadcrumb: List<FolderEntity> = emptyList(),
    val folders: List<FolderItem> = emptyList(),
    val cards: List<CardRow> = emptyList(),
    val recent: List<CardRow> = emptyList(),
    val tagsByCard: Map<Long, List<TagEntity>> = emptyMap(),
    val types: List<String> = emptyList()
)

class CardsViewModel(app: Application) : AndroidViewModel(app) {
    private val nfc = app as NfcApp
    val repo = nfc.repo
    val prefs = nfc.prefs

    val filters = MutableStateFlow(Filters())
    val selected = MutableStateFlow<Set<Long>>(emptySet())

    val tags: StateFlow<List<TagEntity>> = repo.tags.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val allFolders: StateFlow<List<FolderEntity>> = repo.folders.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val ui: StateFlow<CardsUi> = combine(repo.cardRows, repo.folders, repo.refs, tags, filters) { rows, folders, refs, tagList, f ->
        compute(rows, folders, refs, tagList, f)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, CardsUi())

    private fun compute(rows: List<CardRow>, folders: List<FolderEntity>, refs: List<CardTagRef>, tagList: List<TagEntity>, f: Filters): CardsUi {
        val byId = folders.associateBy { it.id }
        val kids = folders.groupBy { it.parentId }
        val tagById = tagList.associateBy { it.id }
        val tagMap = refs.groupBy { it.cardId }.mapValues { (_, v) -> v.mapNotNull { tagById[it.tagId] } }
        val q = f.query.trim().lowercase()

        val crumbs = ArrayList<FolderEntity>()
        var cur = f.folderId
        while (cur != null) { val fo = byId[cur] ?: break; crumbs.add(0, fo); cur = fo.parentId }

        val flat = (q.isNotEmpty() && f.allFolders) || f.hasFilter
        val nameMatch = { fo: FolderEntity -> fo.name.lowercase().contains(q) }
        val folderList = when {
            flat && q.isEmpty() -> emptyList()
            flat -> folders.filter(nameMatch)
            q.isNotEmpty() -> (kids[f.folderId] ?: emptyList()).filter(nameMatch)
            else -> kids[f.folderId] ?: emptyList()
        }.map { fo ->
            val ids = descendants(folders, fo.id)
            val inside = rows.filter { it.folderId in ids }
            FolderItem(fo, inside.size, inside.sumOf { it.sizeBytes.toLong() })
        }

        var cards = if (flat) rows else rows.filter { it.folderId == f.folderId }
        if (q.isNotEmpty()) cards = cards.filter { c ->
            c.name.lowercase().contains(q) || c.uid.lowercase().contains(q) || c.notes.lowercase().contains(q) ||
                c.searchText.contains(q) || (tagMap[c.id] ?: emptyList()).any { it.name.lowercase().contains(q) }
        }
        f.type?.let { t -> cards = cards.filter { it.cardType == t } }
        f.tagId?.let { t -> cards = cards.filter { c -> (tagMap[c.id] ?: emptyList()).any { it.id == t } } }
        if (f.favOnly) cards = cards.filter { it.favorite }

        val cmp: Comparator<CardRow> = when (f.sort) {
            SortKey.NAME -> compareBy { it.name.lowercase() }
            SortKey.DATE -> compareBy { it.scannedAt }
            SortKey.EMULATED -> compareBy { it.lastEmulatedAt }
            SortKey.TYPE -> compareBy<CardRow> { it.cardType }.thenBy { it.name.lowercase() }
            SortKey.UID -> compareBy { it.uid }
        }
        val sorted = cards.sortedWith(compareByDescending<CardRow> { it.favorite }.then(if (f.ascending) cmp else cmp.reversed()))

        val recent = if (f.folderId == null && q.isEmpty() && !flat)
            rows.filter { it.lastUsedAt > 0 }.sortedByDescending { it.lastUsedAt }.take(4) else emptyList()

        return CardsUi(crumbs, folderList.sortedBy { it.folder.name.lowercase() }, sorted, recent, tagMap, rows.map { it.cardType }.distinct().sorted())
    }

    // ---- navigation / filters ----
    fun openFolder(id: Long?) { filters.update { it.copy(folderId = id, query = "") }; selected.value = emptySet() }
    fun setQuery(q: String) = filters.update { it.copy(query = q) }
    fun setScopeAll(b: Boolean) = filters.update { it.copy(allFolders = b) }
    fun setSort(k: SortKey) = filters.update {
        if (it.sort == k) it.copy(ascending = !it.ascending)
        else it.copy(sort = k, ascending = k == SortKey.NAME || k == SortKey.TYPE || k == SortKey.UID)
    }
    fun setType(t: String?) = filters.update { it.copy(type = t) }
    fun setTag(t: Long?) = filters.update { it.copy(tagId = t) }
    fun setFavOnly(b: Boolean) = filters.update { it.copy(favOnly = b) }
    fun clearFilters() = filters.update { it.copy(type = null, tagId = null, favOnly = false) }
    fun setGrid(b: Boolean) = prefs.setGridView(b)

    // ---- selection ----
    fun toggle(id: Long) = selected.update { if (id in it) it - id else it + id }
    fun clearSelection() { selected.value = emptySet() }
    fun selectAllVisible() { selected.value = ui.value.cards.map { it.id }.toSet() }

    // ---- actions ----
    private fun run(block: suspend () -> Unit) = viewModelScope.launch(Dispatchers.IO) { block() }
    fun trashSelected() { val ids = selected.value.toList(); run { repo.trash(ids) }; clearSelection() }
    fun moveSelected(folderId: Long?) { val ids = selected.value.toList(); run { repo.moveCards(ids, folderId) }; clearSelection() }
    fun favoriteSelected(fav: Boolean) { val ids = selected.value.toList(); run { repo.setFavorite(ids, fav) }; clearSelection() }
    fun toggleFavorite(c: CardRow) { run { repo.setFavorite(listOf(c.id), !c.favorite) } }
    fun tagSelected(tagId: Long, add: Boolean) { val ids = selected.value.toList(); run { if (add) repo.addTag(ids, tagId) else repo.removeTag(ids, tagId) } }
    fun createTag(name: String, color: Int, applyToSelected: Boolean) {
        val ids = selected.value.toList()
        run { val id = repo.createTag(name, color); if (applyToSelected) repo.addTag(ids, id) }
    }
    fun createFolder(name: String, color: Int, icon: String) { val p = filters.value.folderId; run { repo.createFolder(name, p, color, icon) } }
    fun updateFolder(f: FolderEntity) { run { repo.updateFolder(f) } }
    fun deleteFolder(id: Long) { run { repo.deleteFolder(id) }; if (filters.value.folderId == id) openFolder(null) }
    fun moveFolder(id: Long, parent: Long?, onResult: (Boolean) -> Unit) { viewModelScope.launch { onResult(withKt { repo.moveFolder(id, parent) }) } }
    private suspend fun <T> withKt(b: suspend () -> T): T = kotlinx.coroutines.withContext(Dispatchers.IO) { b() }
}

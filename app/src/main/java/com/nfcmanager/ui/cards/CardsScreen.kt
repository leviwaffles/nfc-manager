@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.nfcmanager.ui.cards

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nfcmanager.data.CardRow
import com.nfcmanager.data.FolderEntity
import com.nfcmanager.data.descendants
import com.nfcmanager.ui.*
import com.nfcmanager.ui.importexport.ExportDialog
import com.nfcmanager.util.formatBytes

private sealed interface Dlg {
    object NewFolder : Dlg
    data class EditFolder(val f: FolderEntity) : Dlg
    object MoveCards : Dlg
    data class MoveFolder(val f: FolderEntity) : Dlg
    object Tags : Dlg
    object TrashConfirm : Dlg
    data class DeleteFolder(val f: FolderEntity) : Dlg
    data class Export(val cardIds: List<Long>, val folderId: Long?) : Dlg
}

@Composable
fun CardsScreen(onOpenCard: (Long) -> Unit, onWrite: (Long) -> Unit, onImport: () -> Unit, onTrash: () -> Unit) {
    val vm: CardsViewModel = viewModel(viewModelStoreOwner = activityOwner())
    val ui by vm.ui.collectAsStateWithLifecycle()
    val f by vm.filters.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val grid by vm.prefs.gridView.collectAsStateWithLifecycle()
    val tags by vm.tags.collectAsStateWithLifecycle()
    val folders by vm.allFolders.collectAsStateWithLifecycle()
    var dlg by remember { mutableStateOf<Dlg?>(null) }
    var menu by remember { mutableStateOf(false) }
    var selMenu by remember { mutableStateOf(false) }
    val selecting = selected.isNotEmpty()

    BackHandler(enabled = selecting || f.folderId != null) {
        if (selecting) vm.clearSelection() else vm.openFolder(ui.breadcrumb.dropLast(1).lastOrNull()?.id)
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        // ---- header ----
        if (selecting) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = vm::clearSelection) { Icon(Icons.Outlined.Close, "Clear selection") }
                Text("${selected.size} selected", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { dlg = Dlg.MoveCards }) { Icon(Icons.Outlined.DriveFileMove, "Move") }
                IconButton(onClick = { dlg = Dlg.Tags }) { Icon(Icons.Outlined.Label, "Tag") }
                IconButton(onClick = { dlg = Dlg.TrashConfirm }) { Icon(Icons.Outlined.Delete, "Delete") }
                Box {
                    IconButton(onClick = { selMenu = true }) { Icon(Icons.Outlined.MoreVert, "More actions") }
                    DropdownMenu(expanded = selMenu, onDismissRequest = { selMenu = false }) {
                        if (selected.size == 1) DropdownMenuItem(text = { Text("Write to blank card") }, onClick = { selMenu = false; onWrite(selected.first()); vm.clearSelection() })
                        DropdownMenuItem(text = { Text("Select all") }, onClick = { selMenu = false; vm.selectAllVisible() })
                        DropdownMenuItem(text = { Text("Add to favorites") }, onClick = { selMenu = false; vm.favoriteSelected(true) })
                        DropdownMenuItem(text = { Text("Export") }, onClick = { selMenu = false; dlg = Dlg.Export(selected.toList(), null) })
                    }
                }
            }
        } else {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Cards", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { vm.setGrid(!grid) }) { Icon(if (grid) Icons.Outlined.ViewList else Icons.Outlined.GridView, "Toggle view") }
                IconButton(onClick = { dlg = Dlg.NewFolder }) { Icon(Icons.Outlined.CreateNewFolder, "New folder") }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.FilterList, "Filter and sort") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        Text("Sort by", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                        SortKey.values().forEach { k ->
                            DropdownMenuItem(
                                text = { Text(k.label + if (f.sort == k) (if (f.ascending) "  (asc)" else "  (desc)") else "") },
                                onClick = { vm.setSort(k) })
                        }
                        HorizontalDivider()
                        DropdownMenuItem(text = { Text(if (f.favOnly) "Favorites only: on" else "Favorites only") }, onClick = { vm.setFavOnly(!f.favOnly) })
                        ui.types.forEach { t ->
                            DropdownMenuItem(text = { Text("Type: $t" + if (f.type == t) "  (on)" else "") }, onClick = { vm.setType(if (f.type == t) null else t) })
                        }
                        tags.forEach { t ->
                            DropdownMenuItem(text = { Text("Tag: ${t.name}" + if (f.tagId == t.id) "  (on)" else "") }, onClick = { vm.setTag(if (f.tagId == t.id) null else t.id) })
                        }
                        if (f.hasFilter) DropdownMenuItem(text = { Text("Clear filters") }, onClick = { vm.clearFilters(); menu = false })
                        HorizontalDivider()
                        DropdownMenuItem(text = { Text("Import cards") }, onClick = { menu = false; onImport() })
                        DropdownMenuItem(text = { Text("Trash") }, onClick = { menu = false; onTrash() })
                    }
                }
            }
        }

        // ---- search ----
        OutlinedTextField(
            value = f.query, onValueChange = vm::setQuery, singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            placeholder = { Text("Search name, UID, notes, tags, NDEF") },
            leadingIcon = { Icon(Icons.Outlined.Search, null) },
            trailingIcon = { if (f.query.isNotEmpty()) FilterChip(selected = f.allFolders, onClick = { vm.setScopeAll(!f.allFolders) }, label = { Text(if (f.allFolders) "All folders" else "This folder") }, modifier = Modifier.padding(end = 4.dp)) },
            shape = RoundedCornerShape(14.dp)
        )

        // ---- breadcrumb ----
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { vm.openFolder(null) }, contentPadding = PaddingValues(horizontal = 4.dp)) { Text("Cards") }
            ui.breadcrumb.forEach { b ->
                Text("  >  ", style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { vm.openFolder(b.id) }, contentPadding = PaddingValues(horizontal = 4.dp)) { Text(b.name) }
            }
        }
        if (f.hasFilter) {
            Text("Filtered view across all folders", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp))
        }

        // ---- content ----
        val empty = ui.folders.isEmpty() && ui.cards.isEmpty()
        if (empty) {
            EmptyState(
                Icons.Outlined.FolderOpen,
                if (f.query.isNotEmpty() || f.hasFilter) "Nothing matches" else "This folder is empty",
                if (f.query.isNotEmpty() || f.hasFilter) "Try a different search or clear the filters." else "Scan a card, import files, or create a folder to get started."
            )
        } else {
            LazyVerticalGrid(
                columns = if (grid) GridCells.Adaptive(160.dp) else GridCells.Fixed(1),
                contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                if (ui.recent.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) { Text("Recently used", style = MaterialTheme.typography.titleMedium) }
                    items(ui.recent, key = { "r${it.id}" }) { c -> CardTile(c, ui.tagsByCard[c.id].orEmpty().map { it.name }, grid, false, { onOpenCard(c.id) }, { vm.toggle(c.id) }, { vm.toggleFavorite(c) }) }
                    item(span = { GridItemSpan(maxLineSpan) }) { Text("All cards", style = MaterialTheme.typography.titleMedium) }
                }
                items(ui.folders, key = { "f${it.folder.id}" }) { fi ->
                    FolderTile(fi.folder.name, fi.folder.icon, fi.folder.color, fi.cards, fi.bytes, grid,
                        onClick = { vm.openFolder(fi.folder.id) },
                        onEdit = { dlg = Dlg.EditFolder(fi.folder) }, onMove = { dlg = Dlg.MoveFolder(fi.folder) },
                        onExport = { dlg = Dlg.Export(emptyList(), fi.folder.id) }, onDelete = { dlg = Dlg.DeleteFolder(fi.folder) })
                }
                items(ui.cards, key = { "c${it.id}" }) { c ->
                    CardTile(c, ui.tagsByCard[c.id].orEmpty().map { it.name }, grid, c.id in selected,
                        onClick = { if (selecting) vm.toggle(c.id) else onOpenCard(c.id) }, onLong = { vm.toggle(c.id) }, onStar = { vm.toggleFavorite(c) })
                }
            }
        }
    }

    // ---- dialogs ----
    when (val d = dlg) {
        null -> {}
        Dlg.NewFolder -> FolderDialog("New folder", null, { n, c, i -> vm.createFolder(n, c, i) }) { dlg = null }
        is Dlg.EditFolder -> FolderDialog("Edit folder", d.f, { n, c, i -> vm.updateFolder(d.f.copy(name = n, color = c, icon = i)) }) { dlg = null }
        Dlg.MoveCards -> FolderPickerDialog("Move ${selected.size} card(s) to", folders, emptySet(), { vm.moveSelected(it) }) { dlg = null }
        is Dlg.MoveFolder -> FolderPickerDialog("Move \"${d.f.name}\" to", folders, descendants(folders, d.f.id), { vm.moveFolder(d.f.id, it) {} }) { dlg = null }
        Dlg.Tags -> TagDialog(vm, selected) { dlg = null }
        Dlg.TrashConfirm -> ConfirmDialog("Move to trash?", "${selected.size} card(s) will be kept in the trash for 30 days.", "Move to trash", true, { vm.trashSelected() }) { dlg = null }
        is Dlg.DeleteFolder -> ConfirmDialog("Delete folder?", "\"${d.f.name}\", its subfolders and all cards inside them will be removed. Cards go to the trash for 30 days.", "Delete", true, { vm.deleteFolder(d.f.id) }) { dlg = null }
        is Dlg.Export -> ExportDialog(d.cardIds, d.folderId) { dlg = null; vm.clearSelection() }
    }
}

@Composable
private fun CardTile(c: CardRow, tags: List<String>, grid: Boolean, selected: Boolean, onClick: () -> Unit, onLong: () -> Unit, onStar: () -> Unit) {
    val bg = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    Card(
        modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLong),
        colors = CardDefaults.cardColors(containerColor = bg), elevation = CardDefaults.cardElevation(1.dp), shape = RoundedCornerShape(16.dp)
    ) {
        val body: @Composable () -> Unit = {
            Column {
                Text(c.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(c.cardType, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (c.emulatable) "Emulatable" else "Read/view only", style = MaterialTheme.typography.labelSmall, color = if (c.emulatable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                if (tags.isNotEmpty()) Text(tags.joinToString(" | "), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        val star: @Composable () -> Unit = {
            IconButton(onClick = onStar, modifier = Modifier.size(36.dp)) {
                Icon(if (c.favorite) Icons.Filled.Star else Icons.Outlined.StarBorder, "Favorite", tint = if (c.favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (grid) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) { IconCircle(c.icon, c.color, 40); star() }
                body()
            }
        } else {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconCircle(c.icon, c.color); Box(Modifier.weight(1f)) { body() }; star()
            }
        }
    }
}

@Composable
private fun FolderTile(
    name: String, icon: String, color: Int, count: Int, bytes: Long, grid: Boolean,
    onClick: () -> Unit, onEdit: () -> Unit, onMove: () -> Unit, onExport: () -> Unit, onDelete: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    Card(
        onClick = onClick, modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant), elevation = CardDefaults.cardElevation(1.dp), shape = RoundedCornerShape(16.dp)
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconCircle(icon, color)
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (count == 0) "Empty" else "$count card${if (count == 1) "" else "s"} - ${formatBytes(bytes)}", style = MaterialTheme.typography.bodySmall)
            }
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.size(36.dp)) { Icon(Icons.Outlined.MoreVert, "Folder actions") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("Rename / style") }, onClick = { menu = false; onEdit() })
                    DropdownMenuItem(text = { Text("Move") }, onClick = { menu = false; onMove() })
                    DropdownMenuItem(text = { Text("Export") }, onClick = { menu = false; onExport() })
                    DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}

@Composable
private fun FolderDialog(title: String, existing: FolderEntity?, onOk: (String, Int, String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var color by remember { mutableStateOf(existing?.color ?: CardColors.first()) }
    var icon by remember { mutableStateOf(existing?.icon ?: "folder") }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Folder name") }, singleLine = true)
                Text("Icon", style = MaterialTheme.typography.labelSmall)
                IconRow(icon, { icon = it }, listOf("folder") + IconKeys)
                Text("Colour", style = MaterialTheme.typography.labelSmall)
                ColorRow(color) { color = it }
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onOk(name.trim(), color, icon); onDismiss() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** Choose a destination folder (or root). Folders in [disabled] cannot be picked (a folder's own subtree). */
@Composable
fun FolderPickerDialog(title: String, folders: List<FolderEntity>, disabled: Set<Long>, onPick: (Long?) -> Unit, onDismiss: () -> Unit) {
    val kids = folders.groupBy { it.parentId }
    val flat = ArrayList<Pair<FolderEntity, Int>>()
    fun walk(parent: Long?, depth: Int) { kids[parent]?.sortedBy { it.name.lowercase() }?.forEach { flat += it to depth; walk(it.id, depth + 1) } }
    walk(null, 0)
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                TextButton(onClick = { onPick(null); onDismiss() }) { Text("Cards (root)") }
                flat.forEach { (fo, depth) ->
                    TextButton(enabled = fo.id !in disabled, onClick = { onPick(fo.id); onDismiss() }, modifier = Modifier.padding(start = (12 * depth).dp)) { Text(fo.name) }
                }
            }
        },
        confirmButton = {}, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun TagDialog(vm: CardsViewModel, selected: Set<Long>, onDismiss: () -> Unit) {
    val tags by vm.tags.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()
    var newName by remember { mutableStateOf("") }
    var color by remember { mutableStateOf(CardColors.first()) }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("Tags for ${selected.size} card(s)") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (tags.isEmpty()) Text("No tags yet - create one below.", style = MaterialTheme.typography.bodyMedium)
                tags.forEach { t ->
                    val all = selected.isNotEmpty() && selected.all { id -> ui.tagsByCard[id].orEmpty().any { it.id == t.id } }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(all, { vm.tagSelected(t.id, it) })
                        Box(Modifier.size(12.dp).background(Color(t.color), androidx.compose.foundation.shape.CircleShape))
                        Spacer(Modifier.width(8.dp)); Text(t.name)
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                OutlinedTextField(newName, { newName = it }, label = { Text("New tag") }, singleLine = true)
                ColorRow(color) { color = it }
            }
        },
        confirmButton = {
            TextButton(enabled = newName.isNotBlank(), onClick = { vm.createTag(newName, color, true); newName = "" }) { Text("Create and apply") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
}

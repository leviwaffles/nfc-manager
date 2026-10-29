@file:OptIn(ExperimentalMaterial3Api::class)

package com.nfcmanager.ui.cards

import android.app.Application
import android.view.WindowManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nfcmanager.NfcApp
import com.nfcmanager.data.CardEntity
import com.nfcmanager.data.FolderEntity
import com.nfcmanager.data.TagEntity
import com.nfcmanager.nfc.CardData
import com.nfcmanager.ui.*
import com.nfcmanager.ui.importexport.ExportDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class DetailViewModel(app: Application) : AndroidViewModel(app) {
    private val nfc = app as NfcApp
    val repo = nfc.repo
    val blockScreens = nfc.prefs.blockScreens
    val folders: StateFlow<List<FolderEntity>> = repo.folders.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val tags: StateFlow<List<TagEntity>> = repo.tags.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val tagIds = MutableStateFlow<Set<Long>>(emptySet())

    fun card(id: Long) = repo.observeCard(id)
    fun opened(id: Long) { viewModelScope.launch(Dispatchers.IO) { repo.touchUsed(id) } }
    fun loadTags(id: Long) { viewModelScope.launch(Dispatchers.IO) { tagIds.value = repo.tagIdsFor(id).toSet() } }
    fun setNotes(id: Long, n: String) { viewModelScope.launch(Dispatchers.IO) { repo.setNotes(id, n) } }
    fun setMeta(id: Long, n: String, i: String, c: Int) { viewModelScope.launch(Dispatchers.IO) { repo.setMeta(id, n, i, c) } }
    fun favorite(c: CardEntity) { viewModelScope.launch(Dispatchers.IO) { repo.setFavorite(listOf(c.id), !c.favorite) } }
    fun move(id: Long, folder: Long?) { viewModelScope.launch(Dispatchers.IO) { repo.moveCards(listOf(id), folder) } }
    fun trash(id: Long) { viewModelScope.launch(Dispatchers.IO) { repo.trash(listOf(id)) } }
    fun toggleTag(cardId: Long, tagId: Long, on: Boolean) {
        viewModelScope.launch(Dispatchers.IO) { if (on) repo.addTag(listOf(cardId), tagId) else repo.removeTag(listOf(cardId), tagId); tagIds.value = repo.tagIdsFor(cardId).toSet() }
    }
}

@Composable
fun CardDetailScreen(id: Long, onBack: () -> Unit, onEmulate: (Long) -> Unit, onWrite: (Long) -> Unit, onCompare: (String, String) -> Unit) {
    val vm: DetailViewModel = viewModel()
    val entity by vm.card(id).collectAsStateWithLifecycle(initialValue = null)
    val folders by vm.folders.collectAsStateWithLifecycle()
    val tags by vm.tags.collectAsStateWithLifecycle()
    val cardTagIds by vm.tagIds.collectAsStateWithLifecycle()
    val block by vm.blockScreens.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf("") }

    LaunchedEffect(id) { vm.opened(id); vm.loadTags(id) }
    DisposableEffect(block) {
        val w = ctx.findActivity()?.window
        if (block) w?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { if (block) w?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }

    val e = entity
    val data = remember(e?.rawJson) { e?.let { runCatching { CardData.fromJsonString(it.rawJson) }.getOrNull() } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(e?.name ?: "Card") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    if (e != null) {
                        IconButton(onClick = { vm.favorite(e) }) { Icon(if (e.favorite) Icons.Filled.Star else Icons.Outlined.StarBorder, "Favorite") }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem(text = { Text("Rename / style") }, onClick = { menu = false; dialog = "edit" })
                                DropdownMenuItem(text = { Text("Move to folder") }, onClick = { menu = false; dialog = "move" })
                                DropdownMenuItem(text = { Text("Tags") }, onClick = { menu = false; dialog = "tags" })
                                DropdownMenuItem(text = { Text("Compare with...") }, onClick = { menu = false; dialog = "compare" })
                                DropdownMenuItem(text = { Text("Export") }, onClick = { menu = false; dialog = "export" })
                                DropdownMenuItem(text = { Text("Move to trash") }, onClick = { menu = false; dialog = "delete" })
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            if (e == null || data == null) {
                EmptyState(Icons.Outlined.Folder, "Card not found", "It may have been deleted or moved to the trash.")
            } else {
                var notes by remember(e.id) { mutableStateOf(e.notes) }
                CardViewerTabs(data) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        IconCircle(e.icon, e.color, 52)
                        Column {
                            Text(e.name, style = MaterialTheme.typography.titleMedium)
                            Text(folderPath(e.folderId, folders), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    SoftCard(Modifier.fillMaxWidth()) {
                        Text(if (data.emulatable) "Emulatable" else "Read/view only", style = MaterialTheme.typography.titleSmall,
                            color = if (data.emulatable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                        Spacer(Modifier.height(4.dp))
                        Text(data.emulationNote, style = MaterialTheme.typography.bodySmall)
                        if (data.emulatable) { Spacer(Modifier.height(8.dp)); PrimaryButton("Emulate") { onEmulate(e.id) } }
                    }
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton("Write to a blank card") { onWrite(e.id) }
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(notes, { notes = it; vm.setNotes(e.id, it) }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                    if (cardTagIds.isNotEmpty()) KeyValue("Tags", tags.filter { it.id in cardTagIds }.joinToString(", ") { it.name })
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }

    if (e != null) when (dialog) {
        "edit" -> {
            var name by remember { mutableStateOf(e.name) }; var icon by remember { mutableStateOf(e.icon) }; var color by remember { mutableStateOf(e.color) }
            AlertDialog(onDismissRequest = { dialog = "" }, title = { Text("Edit card") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                        IconRow(icon, { icon = it }); ColorRow(color) { color = it }
                    }
                },
                confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { vm.setMeta(e.id, name.trim(), icon, color); dialog = "" }) { Text("Save") } },
                dismissButton = { TextButton(onClick = { dialog = "" }) { Text("Cancel") } })
        }
        "move" -> FolderPickerDialog("Move to", folders, emptySet(), { vm.move(e.id, it) }) { dialog = "" }
        "tags" -> AlertDialog(onDismissRequest = { dialog = "" }, title = { Text("Tags") },
            text = {
                Column {
                    if (tags.isEmpty()) Text("No tags yet. Create tags from the Cards screen (select a card, then the tag button).")
                    tags.forEach { t -> Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Checkbox(t.id in cardTagIds, { vm.toggleTag(e.id, t.id, it) }); Text(t.name) } }
                }
            }, confirmButton = { TextButton(onClick = { dialog = "" }) { Text("Done") } })
        "compare" -> ComparePicker("Compare ${e.name} with", exclude = CompareRef.card(e.id), preferUid = e.uid,
            onPick = { dialog = ""; onCompare(CompareRef.card(e.id), it) }) { dialog = "" }
        "export" -> ExportDialog(listOf(e.id), null) { dialog = "" }
        "delete" -> ConfirmDialog("Move to trash?", "You can restore it from the trash within 30 days.", "Move to trash", true, { vm.trash(e.id); onBack() }) { dialog = "" }
    }
}

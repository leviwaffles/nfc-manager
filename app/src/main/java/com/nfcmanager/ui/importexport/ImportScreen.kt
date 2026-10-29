@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.nfcmanager.ui.importexport

import android.app.Application
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nfcmanager.NfcApp
import com.nfcmanager.data.FolderEntity
import com.nfcmanager.importers.ImportResult
import com.nfcmanager.importers.Importers
import com.nfcmanager.importers.RawType
import com.nfcmanager.nfc.CardData
import com.nfcmanager.ui.*
import com.nfcmanager.ui.scan.FullScreenViewer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class Status { OK, NEEDS_CONFIRM, FAILED }

class ImportEntry(
    val id: Int, val name: String, val relPath: List<String>, val bytes: ByteArray,
    val format: String, val status: Status, val cards: List<CardData>, val message: String,
    val selectedCards: Set<Int>, val included: Boolean
)

data class ImportSummary(val imported: Int, val skipped: Int, val failed: List<String>)

class ImportViewModel(app: Application) : AndroidViewModel(app) {
    private val nfc = app as NfcApp
    private val repo = nfc.repo
    private val resolver = app.contentResolver
    private var nextId = 0

    val entries = MutableStateFlow<List<ImportEntry>>(emptyList())
    val sourceFolderName = MutableStateFlow<String?>(null)
    val running = MutableStateFlow(false)
    val progress = MutableStateFlow(0f)
    val summary = MutableStateFlow<ImportSummary?>(null)
    val folders: StateFlow<List<FolderEntity>> = repo.folders.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private fun build(name: String, rel: List<String>, bytes: ByteArray, type: RawType?): ImportEntry {
        val (fmt, res) = Importers.parse(name, bytes, type)
        val id = nextId++
        return when (res) {
            is ImportResult.Ok -> ImportEntry(id, name, rel, bytes, fmt, Status.OK, res.cards, "", res.cards.indices.toSet(), true)
            is ImportResult.NeedsType -> ImportEntry(id, name, rel, bytes, fmt, Status.NEEDS_CONFIRM, emptyList(), res.reason, emptySet(), false)
            is ImportResult.Failed -> ImportEntry(id, name, rel, bytes, fmt, Status.FAILED, emptyList(), res.reason, emptySet(), false)
        }
    }

    private fun addParsed(list: List<ImportEntry>) { entries.update { it + list }; summary.value = null }

    fun addFiles(uris: List<Uri>) {
        viewModelScope.launch(Dispatchers.IO) {
            val out = uris.map { u ->
                val name = DocumentFile.fromSingleUri(getApplication<Application>(), u)?.name ?: "file"
                val bytes = runCatching { resolver.openInputStream(u)!!.use { it.readBytes() } }.getOrNull()
                if (bytes == null) ImportEntry(nextId++, name, emptyList(), ByteArray(0), "Unknown", Status.FAILED, emptyList(), "Could not read file", emptySet(), false)
                else build(name, emptyList(), bytes, null)
            }
            addParsed(out)
        }
    }

    fun addTree(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val root = DocumentFile.fromTreeUri(getApplication<Application>(), uri) ?: return@launch
            sourceFolderName.value = root.name
            val out = ArrayList<ImportEntry>()
            fun walk(dir: DocumentFile, rel: List<String>) {
                dir.listFiles().forEach { f ->
                    if (f.isDirectory) walk(f, rel + (f.name ?: "folder"))
                    else if (f.length() in 1L..2_000_000L) {
                        val bytes = runCatching { resolver.openInputStream(f.uri)!!.use { it.readBytes() } }.getOrNull()
                        if (bytes != null) out += build(f.name ?: "file", rel, bytes, null)
                    }
                }
            }
            walk(root, emptyList())
            addParsed(out)
        }
    }

    fun pasteHex(text: String, type: RawType) {
        val id = nextId++
        val e = when (val r = Importers.parseHex(text, type)) {
            is ImportResult.Ok -> ImportEntry(id, "Pasted hex", emptyList(), ByteArray(0), "Hex text", Status.OK, r.cards, "", r.cards.indices.toSet(), true)
            is ImportResult.Failed -> ImportEntry(id, "Pasted hex", emptyList(), ByteArray(0), "Hex text", Status.FAILED, emptyList(), r.reason, emptySet(), false)
            is ImportResult.NeedsType -> ImportEntry(id, "Pasted hex", emptyList(), ByteArray(0), "Hex text", Status.FAILED, emptyList(), r.reason, emptySet(), false)
        }
        addParsed(listOf(e))
    }

    fun confirmType(entryId: Int, type: RawType) {
        val old = entries.value.firstOrNull { it.id == entryId } ?: return
        val fresh = build(old.name, old.relPath, old.bytes, type)
        entries.update { l -> l.map { if (it.id == entryId) ImportEntry(entryId, fresh.name, fresh.relPath, fresh.bytes, fresh.format, fresh.status, fresh.cards, fresh.message, fresh.selectedCards, fresh.included) else it } }
    }

    private fun copyEntry(e: ImportEntry, sel: Set<Int> = e.selectedCards, inc: Boolean = e.included) =
        ImportEntry(e.id, e.name, e.relPath, e.bytes, e.format, e.status, e.cards, e.message, sel, inc)

    fun toggleEntry(id: Int) = entries.update { l -> l.map { if (it.id == id && it.status == Status.OK) copyEntry(it, inc = !it.included) else it } }
    fun toggleCard(id: Int, idx: Int) = entries.update { l -> l.map { if (it.id == id) copyEntry(it, sel = if (idx in it.selectedCards) it.selectedCards - idx else it.selectedCards + idx) else it } }
    fun remove(id: Int) = entries.update { l -> l.filter { it.id != id } }
    fun clear() { entries.value = emptyList(); sourceFolderName.value = null; summary.value = null }

    fun run(destFolder: Long?, createNamed: Boolean, recreate: Boolean, skipDups: Boolean) {
        if (running.value) return
        running.value = true; progress.value = 0f; summary.value = null
        val work = entries.value.filter { it.status == Status.OK && it.included }
        val srcName = sourceFolderName.value
        viewModelScope.launch(Dispatchers.IO) {
            var ok = 0; var skipped = 0; val failed = ArrayList<String>()
            entries.value.filter { it.status == Status.FAILED }.forEach { failed += "${it.name}: ${it.message}" }
            val base: Long? = if (createNamed && srcName != null) repo.ensureFolderPath(destFolder, listOf(srcName)) else destFolder
            val total = work.sumOf { it.selectedCards.size }.coerceAtLeast(1)
            var done = 0
            for (e in work) {
                val target = if (recreate && e.relPath.isNotEmpty()) repo.ensureFolderPath(base, e.relPath) else base
                for (i in e.cards.indices) {
                    if (i !in e.selectedCards) { skipped++; continue }
                    val c = e.cards[i]
                    try {
                        if (skipDups && c.uid.isNotEmpty() && repo.findByUid(c.uid).isNotEmpty()) skipped++
                        else {
                            val nm = e.name.substringBeforeLast('.').ifBlank { "Imported card" } + (if (e.cards.size > 1) " ${i + 1}" else "")
                            repo.saveCard(c, nm, "card", CardColors.first(), target); ok++
                        }
                    } catch (ex: Exception) { failed += "${e.name}: ${ex.message}" }
                    done++; progress.value = done / total.toFloat()
                }
            }
            summary.value = ImportSummary(ok, skipped, failed)
            entries.update { l -> l.filter { it.status != Status.OK || !it.included } }
            running.value = false
        }
    }
}

@Composable
fun ImportScreen(onBack: () -> Unit) {
    val vm: ImportViewModel = viewModel()
    val entries by vm.entries.collectAsStateWithLifecycle()
    val folders by vm.folders.collectAsStateWithLifecycle()
    val running by vm.running.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val summary by vm.summary.collectAsStateWithLifecycle()
    val srcName by vm.sourceFolderName.collectAsStateWithLifecycle()

    var dest by remember { mutableStateOf<Long?>(null) }
    var createNamed by remember { mutableStateOf(true) }
    var recreate by remember { mutableStateOf(true) }
    var skipDups by remember { mutableStateOf(true) }
    var pasteDlg by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<CardData?>(null) }

    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.addFiles(it) }
    val tree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { if (it != null) vm.addTree(it) }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Import") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = { if (entries.isNotEmpty()) TextButton(onClick = vm::clear) { Text("Clear") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background))
    }) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text("Supports Flipper .nfc, MIFARE Classic Tool .mct, NFC Tools / TagInfo JSON, Proxmark3 .eml / .json, raw .bin / .dump, and this app's own JSON. Formats are detected automatically.", style = MaterialTheme.typography.bodySmall)
            }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { files.launch(arrayOf("*/*")) }) { Text("Choose files") }
                    Button(onClick = { tree.launch(null) }) { Text("Choose folder") }
                    OutlinedButton(onClick = { pasteDlg = true }) { Text("Paste hex") }
                }
            }
            if (entries.isEmpty() && summary == null) item { EmptyState(Icons.Outlined.FolderOpen, "Nothing selected", "Pick files, a whole folder (subfolders included), or paste a hex dump.") }
            items(entries, key = { it.id }) { e ->
                SoftCard(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(e.included, { vm.toggleEntry(e.id) }, enabled = e.status == Status.OK)
                        Column(Modifier.weight(1f)) {
                            Text((e.relPath + e.name).joinToString("/"), style = MaterialTheme.typography.titleSmall)
                            Text("${e.format}  ->  " + when (e.status) {
                                Status.OK -> "${e.cards.first().cardType}, ${e.cards.size} card(s) - OK"
                                Status.NEEDS_CONFIRM -> "needs confirmation"
                                Status.FAILED -> "failed"
                            }, style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = { vm.remove(e.id) }) { Text("Remove") }
                    }
                    if (e.message.isNotEmpty()) Text(e.message, style = MaterialTheme.typography.bodySmall, color = if (e.status == Status.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                    if (e.status == Status.NEEDS_CONFIRM || (e.status == Status.FAILED && e.bytes.isNotEmpty())) {
                        Picker("Card type", "Pick type...", RawType.values().toList(), { it.label }, { vm.confirmType(e.id, it) })
                    }
                    if (e.status == Status.OK) {
                        if (e.cards.size > 1) e.cards.forEachIndexed { i, c ->
                            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(i in e.selectedCards, { vm.toggleCard(e.id, i) }); Text("${c.cardType}  ${c.uid}", style = MaterialTheme.typography.bodySmall) }
                        }
                        TextButton(onClick = { preview = e.cards.first() }) { Text("Preview data") }
                    }
                }
            }
            if (entries.any { it.status == Status.OK && it.included }) item {
                SoftCard(Modifier.fillMaxWidth()) {
                    Text("Destination", style = MaterialTheme.typography.titleSmall)
                    Picker("Import into", folderPath(dest, folders), listOf<Long?>(null) + folders.map { it.id }, { folderPath(it, folders) }, { dest = it })
                    if (srcName != null) CheckRow("Create a new folder named \"$srcName\"", createNamed) { createNamed = it }
                    if (entries.any { it.relPath.isNotEmpty() }) CheckRow("Recreate the source subfolder structure (off = flatten)", recreate) { recreate = it }
                    CheckRow("Skip cards already in the library (same UID)", skipDups) { skipDups = it }
                    Spacer(Modifier.height(8.dp))
                    if (running) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    PrimaryButton("Import selected", enabled = !running) { vm.run(dest, createNamed && srcName != null, recreate, skipDups) }
                }
            }
            summary?.let { s ->
                item {
                    SoftCard(Modifier.fillMaxWidth()) {
                        Text("Import finished", style = MaterialTheme.typography.titleSmall)
                        Text("${s.imported} imported, ${s.skipped} skipped, ${s.failed.size} failed", style = MaterialTheme.typography.bodyMedium)
                        s.failed.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
    }

    if (pasteDlg) {
        var text by remember { mutableStateOf("") }
        var type by remember { mutableStateOf(RawType.CLASSIC_1K) }
        AlertDialog(onDismissRequest = { pasteDlg = false }, title = { Text("Paste hex dump") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(text, { text = it }, label = { Text("Hex bytes") }, minLines = 5, modifier = Modifier.fillMaxWidth())
                    Picker("Tag type", type.label, RawType.values().toList(), { it.label }, { type = it })
                }
            },
            confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { vm.pasteHex(text, type); pasteDlg = false }) { Text("Parse") } },
            dismissButton = { TextButton(onClick = { pasteDlg = false }) { Text("Cancel") } })
    }
    preview?.let { FullScreenViewer("Import preview", it) { preview = null } }
}

@Composable
private fun CheckRow(text: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(value, onChange); Text(text, style = MaterialTheme.typography.bodySmall) }
}

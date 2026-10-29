@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.nfcmanager.ui.importexport

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nfcmanager.NfcApp
import com.nfcmanager.export.ExportFormat
import com.nfcmanager.export.ExportItem
import com.nfcmanager.export.Exporters
import com.nfcmanager.nfc.CardData
import com.nfcmanager.util.sanitizeFileName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Export selected cards and/or a whole folder (with subfolders) via the share sheet or into a device folder. */
@Composable
fun ExportDialog(cardIds: List<Long>, folderId: Long?, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val repo = (ctx.applicationContext as NfcApp).repo
    val scope = rememberCoroutineScope()
    var format by remember { mutableStateOf(ExportFormat.JSON) }
    var combined by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    suspend fun items(): List<ExportItem> = withContext(Dispatchers.IO) {
        val out = ArrayList<ExportItem>()
        repo.getCards(cardIds).forEach { out += ExportItem(emptyList(), it.name, CardData.fromJsonString(it.rawJson)) }
        if (folderId != null) repo.collectFolder(folderId).forEach { (path, c) -> out += ExportItem(path, c.name, CardData.fromJsonString(c.rawJson)) }
        out
    }

    val tree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val n = withContext(Dispatchers.IO) { runCatching { Exporters.writeToTree(ctx, uri, items(), format, combined) }.getOrDefault(0) }
            Toast.makeText(ctx, if (n > 0) "Exported $n file(s)" else "Export failed", Toast.LENGTH_LONG).show()
            busy = false; onDismiss()
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Export") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Format", style = MaterialTheme.typography.labelSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExportFormat.values().forEach { f -> FilterChip(format == f, { format = f }, label = { Text(f.label) }) }
                }
                Row { Checkbox(combined, { combined = it }); Text("Single combined JSON file", Modifier.padding(top = 12.dp)) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Row {
                TextButton(enabled = !busy, onClick = { tree.launch(null) }) { Text("Device folder") }
                TextButton(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        val list = items()
                        withContext(Dispatchers.IO) {
                            when {
                                list.isEmpty() -> {}
                                combined -> Exporters.share(ctx, Exporters.combinedJson(list), "nfc_cards_export.json", "application/json")
                                list.size == 1 -> Exporters.share(ctx, Exporters.render(list[0].name, list[0].card, format),
                                    sanitizeFileName(list[0].name) + format.ext, if (format == ExportFormat.JSON) "application/json" else "application/octet-stream")
                                else -> Exporters.share(ctx, Exporters.zip(list, format), "nfc_cards_export.zip", "application/zip")
                            }
                        }
                        busy = false; onDismiss()
                    }
                }) { Text("Share") }
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") } }
    )
}

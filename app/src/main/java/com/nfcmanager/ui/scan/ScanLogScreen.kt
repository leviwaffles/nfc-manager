@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.nfcmanager.ui.scan

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nfcmanager.NfcApp
import com.nfcmanager.data.SCAN_LOG_KEEP
import com.nfcmanager.data.ScanLogEntity
import com.nfcmanager.nfc.CardData
import com.nfcmanager.ui.*
import com.nfcmanager.ui.cards.CompareRef
import com.nfcmanager.ui.cards.ComparePicker
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** Every card read on the Scan screen, newest first, whether or not it was saved. */
@Composable
fun ScanLogScreen(onBack: () -> Unit, onCompare: (String, String) -> Unit) {
    val ctx = LocalContext.current
    val repo = (ctx.applicationContext as NfcApp).repo
    val log by repo.scanLog.collectAsStateWithLifecycle(initialValue = emptyList())
    val saved by repo.cardRows.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    var viewing by remember { mutableStateOf<ScanLogEntity?>(null) }
    var saving by remember { mutableStateOf<ScanLogEntity?>(null) }
    var comparing by remember { mutableStateOf<ScanLogEntity?>(null) }
    var confirmClear by remember { mutableStateOf(false) }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Scan log") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = { if (log.isNotEmpty()) TextButton(onClick = { confirmClear = true }) { Text("Clear") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background))
    }) { pad ->
        if (log.isEmpty()) EmptyState(Icons.Outlined.History, "No scans yet", "Every card you read on the Scan screen is listed here, saved or not. The newest $SCAN_LOG_KEEP are kept.", Modifier.padding(pad))
        else LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(log, key = { it.id }) { e ->
                val names = saved.filter { it.uid == e.uid }.map { it.name }
                SoftCard(Modifier.fillMaxWidth()) {
                    Text(e.cardType, style = MaterialTheme.typography.titleSmall)
                    Text("UID ${e.uid.chunked(2).joinToString(" ")}", style = MaterialTheme.typography.bodySmall)
                    Text(DateFormat.getDateTimeInstance().format(Date(e.time)), style = MaterialTheme.typography.bodySmall)
                    if (e.summary.isNotEmpty()) Text(e.summary, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                    Text(if (names.isEmpty()) "Not saved" else "Saved as: " + names.joinToString(", "), style = MaterialTheme.typography.bodySmall,
                        color = if (names.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { viewing = e }) { Text("View") }
                        TextButton(onClick = { saving = e }) { Text("Save") }
                        TextButton(onClick = { comparing = e }) { Text("Compare") }
                        TextButton(onClick = { scope.launch { repo.deleteScan(e.id) } }) { Text("Remove") }
                    }
                }
            }
        }
    }

    viewing?.let { e -> parse(e)?.let { FullScreenViewer("Scanned " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(e.time)), it) { viewing = null } } ?: run { viewing = null } }
    saving?.let { e ->
        val c = parse(e)
        if (c == null) saving = null
        else SaveCardHost(c, defaultName = c.cardType.substringBefore(" (") + " " + c.uid.takeLast(4),
            onSaved = { saving = null; android.widget.Toast.makeText(ctx, "Saved to Cards", android.widget.Toast.LENGTH_SHORT).show() },
            onDismiss = { saving = null })
    }
    comparing?.let { e ->
        ComparePicker("Compare this scan with", exclude = CompareRef.scan(e.id), preferUid = e.uid, onPick = { comparing = null; onCompare(CompareRef.scan(e.id), it) }) { comparing = null }
    }
    if (confirmClear) ConfirmDialog("Clear the scan log?", "This removes every entry. Saved cards are not affected.", "Clear", true,
        { scope.launch { repo.clearScanLog() } }) { confirmClear = false }
}

private fun parse(e: ScanLogEntity): CardData? = runCatching { CardData.fromJsonString(e.rawJson) }.getOrNull()

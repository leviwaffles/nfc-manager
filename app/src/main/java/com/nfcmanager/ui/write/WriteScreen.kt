@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.nfcmanager.ui.write

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Nfc
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nfcmanager.NfcApp
import com.nfcmanager.nfc.NfcListener
import com.nfcmanager.ui.*
import com.nfcmanager.util.hexOrNull
import com.nfcmanager.util.spacedHex
import com.nfcmanager.util.toHex
import com.nfcmanager.writer.*
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@Composable
fun WriteScreen(sourceCardId: Long, onHistory: () -> Unit, onSaved: (Long) -> Unit) {
    val vm: WriteViewModel = viewModel(viewModelStoreOwner = activityOwner())
    val ctx = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(sourceCardId) { if (sourceCardId > 0) vm.loadSaved(sourceCardId) }
    var showSave by remember { mutableStateOf(false) }

    NfcGate {
        NfcListener(enabled = vm.phase == Phase.WAITING) { vm.onTag(it) }
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Write", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = onHistory) { Icon(Icons.Outlined.History, "Write history") }
            }
            when (vm.phase) {
                Phase.EDIT -> EditPhase(vm)
                Phase.REVIEW -> ReviewPhase(vm)
                Phase.WAITING, Phase.WRITING -> WaitingPhase(vm)
                Phase.RESULT -> ResultPhase(vm) { showSave = true }
            }
        }
        val c = vm.writtenCard
        if (showSave && c != null) SaveCardHost(c, defaultName = vm.sourceLabel().take(30), onSaved = { showSave = false; vm.done(); android.widget.Toast.makeText(ctx, "Saved to Cards", android.widget.Toast.LENGTH_SHORT).show(); onSaved(it) }, onDismiss = { showSave = false })
    }
}

@Composable
private fun EditPhase(vm: WriteViewModel) {
    var savedPicker by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WriteMode.values().forEach { m -> FilterChip(vm.mode == m, { vm.mode = m }, label = { Text(m.label) }) }
        }
        when (vm.mode) {
            WriteMode.QUICK -> {
                Text("Turn a link into NFC data. A missing https:// is added for you. For numbered batches, put {n} where the number goes.", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(vm.quickUrl, { vm.quickUrl = it }, label = { Text("URL") }, placeholder = { Text("example.com") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Preview(vm)
            }
            WriteMode.CUSTOM -> {
                CustomDataSection(vm)
                Preview(vm)
            }
            WriteMode.SAVED -> {
                Text("Write a saved card's data onto a blank card.", style = MaterialTheme.typography.bodyMedium)
                SecondaryButton(if (vm.savedCard == null) "Pick a saved card" else "Source: ${vm.savedName}") { savedPicker = true }
                vm.savedCard?.let { c ->
                    Text("${c.cardType}  -  UID ${c.uid}", style = MaterialTheme.typography.bodySmall)
                    if ((c.isClassic || c.isUltralight) && c.ndefRaw.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { SavedAs.values().forEach { s -> FilterChip(vm.savedAs == s, { vm.savedAs = s }, label = { Text(s.label) }) } }
                    }
                }
                if (vm.savedCard != null && !vm.usesRawDump) Preview(vm)
            }
            WriteMode.TOOLS -> ToolsPanel(vm)
        }
        if (vm.mode != WriteMode.TOOLS) {
            PrimaryButton("Continue", enabled = vm.canContinue) { vm.review() }
            if (!vm.canContinue) vm.disabledReason()?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            SoftCard(Modifier.fillMaxWidth()) {
                Text("Write only cards you own or are authorized to program. Some systems (access control, payment, transit) use protections that make copies unusable anyway.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (savedPicker) SavedCardPicker(onDismiss = { savedPicker = false }, onPick = { vm.loadSaved(it); savedPicker = false })
}

@Composable
private fun Preview(vm: WriteViewModel) {
    val b = vm.payloadBytes
    SoftCard(Modifier.fillMaxWidth()) {
        Text("Live preview", style = MaterialTheme.typography.titleSmall)
        if (b == null) Text("Fill in the fields to see the record.", style = MaterialTheme.typography.bodySmall)
        else {
            Text("${b.size} bytes as an NDEF message", style = MaterialTheme.typography.bodySmall)
            // How it fits on common blanks, as it's typed.
            val fits = listOf(TargetType.NTAG213, TargetType.NTAG215, TargetType.NTAG216, TargetType.CLASSIC_1K)
            Text(fits.joinToString("    ") { t -> "${t.label.removePrefix("MIFARE ")} ${b.size}/${t.ndefCapacity} " + if (b.size <= t.ndefCapacity) "✓" else "✗" },
                style = MaterialTheme.typography.bodySmall, color = if (b.size > TargetType.NTAG216.ndefCapacity) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            if (vm.mirror != null) Text("The chip writes its values over the placeholder 0s at the end of the link each time it's read.", style = MaterialTheme.typography.bodySmall)
            CopyText(b.toHex().spacedHex(), style = MaterialTheme.typography.bodySmall, mono = true)
        }
    }
}

@Composable
internal fun SavedCardPicker(onDismiss: () -> Unit, onPick: (Long) -> Unit) {
    val repo = (androidx.compose.ui.platform.LocalContext.current.applicationContext as NfcApp).repo
    val rows by repo.cardRows.collectAsStateWithLifecycle(initialValue = emptyList())
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Pick a saved card") },
        text = {
            if (rows.isEmpty()) Text("No saved cards yet.")
            LazyColumn { items(rows.sortedBy { it.name.lowercase() }) { r ->
                TextButton(onClick = { onPick(r.id) }, modifier = Modifier.fillMaxWidth()) { Text("${r.name}  (${r.cardType})", modifier = Modifier.fillMaxWidth()) }
            } }
        }, confirmButton = {}, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
private fun ToolsPanel(vm: WriteViewModel) {
    var confirm by remember { mutableStateOf("") }
    var pwd by remember { mutableStateOf("") }
    var pack by remember { mutableStateOf("AA55") }
    var authPage by remember { mutableStateOf("4") }
    var protectReads by remember { mutableStateOf(false) }
    Text("Utilities for a card you hold to the phone.", style = MaterialTheme.typography.bodyMedium)
    SecondaryButton("Erase card") { confirm = "erase" }
    SecondaryButton("Format as NDEF (empty message)") { vm.formatTool() }
    SecondaryButton("Make NDEF read-only (permanent)") { confirm = "ro" }
    SectionHeader("NTAG password protection")
    OutlinedTextField(pwd, { pwd = it.filter { c -> c.isLetterOrDigit() }.take(8) }, label = { Text("Password (8 hex digits = 4 bytes)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(pack, { pack = it.filter { c -> c.isLetterOrDigit() }.take(4) }, label = { Text("PACK (4 hex)") }, singleLine = true, modifier = Modifier.weight(1f))
        OutlinedTextField(authPage, { authPage = it.filter { c -> c.isDigit() }.take(3) }, label = { Text("First protected page") }, singleLine = true, modifier = Modifier.weight(1f))
    }
    Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(protectReads, { protectReads = it }); Text("Also require the password to read") }
    val pw = pwd.hexOrNull(); val pk = pack.hexOrNull(); val ap = authPage.toIntOrNull()
    val valid = pw != null && pw.size == 4 && pk != null && pk.size == 2 && ap != null && ap in 0..255
    PrimaryButton("Set password", enabled = valid) { confirm = "pw" }
    SecondaryButton("Remove password (uses the password above)", enabled = pw != null && pw.size == 4) {
        vm.startTool("Remove NTAG password") { CardWriter.removeNtagPassword(it, pw!!) }
    }
    when (confirm) {
        "erase" -> ConfirmDialog("Erase this card?", "All data you can access on the card will be overwritten with blanks.", "Erase", true, { vm.eraseTool() }) { confirm = "" }
        "ro" -> ConfirmDialog("Make read-only?", "This is PERMANENT. The card can never be written again.", "Make read-only", true, { vm.readOnlyTool() }) { confirm = "" }
        "pw" -> ConfirmDialog("Set password?", "Keep the password safe: it cannot be read back from the card, and losing it can make the card unusable for writing.", "Set password", true, {
            vm.startTool("Set NTAG password") { CardWriter.setNtagPassword(it, pw!!, pk!!, ap!!, protectReads) }
        }) { confirm = "" }
    }
}

@Composable
private fun ReviewPhase(vm: WriteViewModel) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Pre-write check", style = MaterialTheme.typography.titleMedium)
        SoftCard(Modifier.fillMaxWidth()) {
            KeyValue("What will be written", vm.sourceLabel())
            if (vm.usesRawDump) {
                val c = vm.savedCard!!
                KeyValue("Data", if (c.isClassic) "${c.sectors.count { it.readable }} readable sectors of ${c.sectors.size}" else "${c.pages.size} pages")
            } else {
                val b = vm.payloadBytes
                KeyValue("Size", "${b?.size ?: 0} bytes" + (if (vm.target.ndefCapacity > 0) " of about ${vm.target.ndefCapacity} available" else ""))
            }
        }
        Picker("Blank card type", vm.target.label, TargetType.values().toList(), { it.label }, { vm.target = it })
        vm.risks().forEach { r ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Outlined.Warning, null, tint = if (r.blocking) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                Text(r.text, style = MaterialTheme.typography.bodySmall, color = if (r.blocking) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            }
        }
        if (vm.blocked) Text("Start is disabled because of the red items above. Choose the blank card type that matches to continue.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        HorizontalDivider()
        if (vm.usesRawDump) {
            val c = vm.savedCard!!
            if (c.isUltralight) OptionRow("Write config/lock bytes (permanent)", vm.writeConfig) { vm.writeConfig = it }
            if (c.isClassic) {
                OptionRow("Write sector trailers (can brick a sector)", vm.writeTrailers) { vm.writeTrailers = it }
                OptionRow("Write block 0 / UID (Gen2 magic cards only)", vm.writeBlock0) { vm.writeBlock0 = it }
            }
        } else {
            OptionRow("Make card read-only after writing (permanent)", vm.makeReadOnly) { vm.makeReadOnly = it }
        }
        OptionRow("Batch mode: write the same data to several blanks in a row", vm.batch) { vm.batch = it }
        val canNumber = vm.batch && (vm.mode == WriteMode.QUICK || vm.mode == WriteMode.CUSTOM)
        if (canNumber) {
            OptionRow("Number each card", vm.numbering) { vm.numbering = it }
            if (vm.numbering) NumberingOptions(vm)
        }
        val numberingBlocked = vm.numberingOn && (!vm.hasNumberSlot || vm.numStart.trim().toLongOrNull()?.let { it >= 0 } != true)
        PrimaryButton("Start writing", enabled = !vm.blocked && !numberingBlocked) { vm.startWrite() }
        SecondaryButton("Back") { vm.backToEdit() }
    }
}

@Composable
private fun NumberingOptions(vm: WriteViewModel) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
        val bad = vm.numStart.trim().toLongOrNull()?.let { it >= 0 } != true
        OutlinedTextField(vm.numStart, { vm.numStart = it.filter(Char::isDigit).take(9) }, label = { Text("Start at") }, singleLine = true, isError = bad,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
        Picker("Digits", "${vm.numDigits}", (1..6).toList(), { "$it" }, { vm.numDigits = it }, Modifier.weight(1f))
    }
    if (vm.hasNumberSlot) {
        val first = vm.numStart.trim().toLongOrNull() ?: 1L
        Text("Wherever {n} appears, the first card gets ${vm.numberLabel(first)}, the next ${vm.numberLabel(first + 1)}, and so on. A failed write keeps its number for the retry.",
            style = MaterialTheme.typography.bodySmall)
    } else {
        Text("Add {n} where the number goes, e.g. example.com/item/{n}. Go Back to edit the data.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun OptionRow(text: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) { Switch(value, onChange); Spacer(Modifier.width(12.dp)); Text(text, style = MaterialTheme.typography.bodyMedium) }
}

@Composable
private fun WaitingPhase(vm: WriteViewModel) {
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(Icons.Outlined.Nfc, null, Modifier.size(88.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(16.dp))
        Text(if (vm.phase == Phase.WRITING) "Writing... keep the card still" else "Hold blank card to phone", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(vm.actionLabel, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
        val seen by com.nfcmanager.nfc.NfcHub.lastSeen.collectAsStateWithLifecycle()
        if (seen.isNotEmpty()) Text("Last tag detected: $seen", style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        LinearProgressIndicator(Modifier.fillMaxWidth())
        if (vm.batch && vm.actionLabel.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Text("Batch: ${vm.batchCount} card(s) written", style = MaterialTheme.typography.titleSmall)
            if (vm.numberingOn) Text("Next card: #${vm.numberLabel()}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            vm.lastBatchReport?.let { Text("Last: ${it.summary} (UID ${it.targetUid})", style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center) }
        }
        Spacer(Modifier.height(24.dp))
        if (vm.phase == Phase.WAITING) SecondaryButton(if (vm.batch && vm.batchCount > 0) "Finish batch" else "Cancel") { if (vm.batchCount > 0) vm.done() else vm.cancel() }
    }
}

@Composable
private fun ResultPhase(vm: WriteViewModel, onSave: () -> Unit) {
    val r = vm.report ?: return
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (r.success) "Success" else "Failed", style = MaterialTheme.typography.headlineSmall, color = if (r.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
        Text(r.summary, style = MaterialTheme.typography.bodyMedium)
        if (r.targetUid.isNotEmpty()) KeyValue("Target UID", r.targetUid, mono = true)
        if (r.tagLost) Text("The card moved away mid-write. Retry with the card held firmly against the phone.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        val ok = r.items.count { it.ok }
        val bad = r.items.filter { !it.ok }
        if (r.items.isNotEmpty()) {
            SectionHeader("Per-item report")
            Text("$ok verified OK, ${bad.size} failed", style = MaterialTheme.typography.bodySmall)
            (bad + r.items.filter { it.ok }.take(40)).forEach { i ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (i.ok) "OK" else "FAIL", style = MaterialTheme.typography.labelMedium, color = if (i.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error, modifier = Modifier.width(40.dp))
                    Column { Text(i.label, style = MaterialTheme.typography.labelMedium); Text(i.message, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
        if (!r.success) PrimaryButton("Retry") { vm.retry() }
        if (r.success && vm.writtenCard != null) PrimaryButton("Save new card to library") { onSave() }
        SecondaryButton("Done") { vm.done() }
    }
}

@Composable
fun WriteHistoryScreen(onBack: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val repo = (ctx.applicationContext as NfcApp).repo
    val log by repo.writeLog.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    Scaffold(topBar = {
        TopAppBar(title = { Text("Write history") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = { TextButton(onClick = { scope.launch { repo.clearWriteLog() } }) { Text("Clear") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background))
    }) { pad ->
        if (log.isEmpty()) EmptyState(Icons.Outlined.History, "No writes yet", "Every write is logged here with the target UID, time and result.", Modifier.padding(pad))
        else LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(log) { e ->
                SoftCard(Modifier.fillMaxWidth()) {
                    Text(e.cardName, style = MaterialTheme.typography.titleSmall)
                    Text("UID ${e.targetUid.ifEmpty { "-" }}", style = MaterialTheme.typography.bodySmall)
                    Text(DateFormat.getDateTimeInstance().format(Date(e.time)), style = MaterialTheme.typography.bodySmall)
                    Text((if (e.success) "Success: " else "Failed: ") + e.detail, style = MaterialTheme.typography.bodySmall, color = if (e.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

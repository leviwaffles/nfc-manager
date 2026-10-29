@file:OptIn(ExperimentalMaterial3Api::class)

package com.nfcmanager.ui.scan

import android.app.Application
import android.nfc.Tag
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Nfc
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nfcmanager.NfcApp
import com.nfcmanager.nfc.CardData
import com.nfcmanager.nfc.NfcListener
import com.nfcmanager.nfc.TagReader
import com.nfcmanager.ui.*
import com.nfcmanager.ui.cards.CardViewerTabs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class ScanViewModel(app: Application) : AndroidViewModel(app) {
    private val nfc = app as NfcApp
    val reading = MutableStateFlow(false)
    val card = MutableStateFlow<CardData?>(null)
    val error = MutableStateFlow<String?>(null)

    fun onTag(tag: Tag) {
        if (reading.value || card.value != null) return
        reading.value = true; error.value = null
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val c = TagReader.read(tag, nfc.prefs.customKeys.value)
                card.value = c
                runCatching { nfc.repo.logScan(c) }
            }
            catch (e: Exception) { error.value = "Could not read the card: ${e.message ?: e.javaClass.simpleName}. Hold it steady and try again." }
            finally { reading.value = false }
        }
    }

    fun clear() { card.value = null; error.value = null }
}

@Composable
fun ScanScreen(onSaved: (Long) -> Unit, onLog: () -> Unit) {
    val vm: ScanViewModel = viewModel(viewModelStoreOwner = activityOwner())
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val card by vm.card.collectAsStateWithLifecycle()
    val reading by vm.reading.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val seen by com.nfcmanager.nfc.NfcHub.lastSeen.collectAsStateWithLifecycle()
    var showSave by remember { mutableStateOf(false) }
    var showViewer by remember { mutableStateOf(false) }

    NfcGate {
        NfcListener(enabled = card == null) { vm.onTag(it) }
        Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Scan", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = onLog) { Icon(Icons.Outlined.History, "Scan log") }
            }
            val c = card
            if (c == null) {
                Spacer(Modifier.height(48.dp))
                val t = rememberInfiniteTransition(label = "pulse")
                val a by t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(1100), RepeatMode.Reverse), label = "a")
                Icon(Icons.Outlined.Nfc, null, Modifier.size(96.dp).alpha(a), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(16.dp))
                Text(if (reading) "Reading card..." else "Hold a card against the back of your phone", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Text(
                    if (reading) "Keep it in place. MIFARE Classic cards are tested against known keys, which can take a few seconds."
                    else "Every readable block, page and NDEF record is captured so nothing is lost.",
                    style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (reading) { Spacer(Modifier.height(16.dp)); LinearProgressIndicator(Modifier.fillMaxWidth()) }
                if (seen.isNotEmpty()) { Spacer(Modifier.height(12.dp)); Text("Last tag detected: $seen", style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center) }
                error?.let { Spacer(Modifier.height(16.dp)); Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center) }
            } else {
                Spacer(Modifier.height(16.dp))
                SoftCard(Modifier.fillMaxWidth()) {
                    Text(c.cardType, style = MaterialTheme.typography.titleMedium)
                    KeyValue("UID", c.uid.chunked(2).joinToString(" "), mono = true)
                    KeyValue("Manufacturer (guess)", c.manufacturer)
                    KeyValue("Technologies", c.techList.joinToString(", "))
                    if (c.isClassic) KeyValue("Sectors read", "${c.sectors.count { it.readable }} of ${c.sectors.size}")
                    if (c.isUltralight) KeyValue("Pages read", "${c.pages.size}")
                    if (c.ndef.isNotEmpty()) KeyValue("NDEF", c.ndef.joinToString(" | ") { it.decoded }.take(160))
                    KeyValue("Emulation", if (c.emulatable) "Emulatable" else "Read/view only")
                }
                Spacer(Modifier.height(16.dp))
                PrimaryButton("Save") { showSave = true }
                Spacer(Modifier.height(8.dp))
                SecondaryButton("View full data") { showViewer = true }
                Spacer(Modifier.height(8.dp))
                SecondaryButton("Scan another") { vm.clear() }
            }
        }
        val c = card
        if (c != null && showSave) {
            SaveCardHost(c, defaultName = c.cardType.substringBefore(" (") + " " + c.uid.takeLast(4),
                onSaved = { id -> showSave = false; vm.clear(); android.widget.Toast.makeText(ctx, "Saved to Cards", android.widget.Toast.LENGTH_SHORT).show(); onSaved(id) }, onDismiss = { showSave = false })
        }
        if (c != null && showViewer) FullScreenViewer("Scanned card", c) { showViewer = false }
    }
}

/** Full-screen dialog wrapping the advanced viewer (used for scan and import previews). */
@Composable
fun FullScreenViewer(title: String, card: CardData, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                TopAppBar(
                    title = { Text(title) },
                    navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Close") } },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
                )
                CardViewerTabs(card, Modifier.weight(1f))
            }
        }
    }
}

@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.nfcmanager.ui.emulate

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Nfc
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nfcmanager.NfcApp
import com.nfcmanager.data.CardRow
import com.nfcmanager.emulation.EmulationState
import com.nfcmanager.nfc.CardData
import com.nfcmanager.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val TIMEOUTS = listOf("30 seconds" to 30_000L, "1 minute" to 60_000L, "5 minutes" to 300_000L, "No timeout" to 0L)

@Composable
fun EmulateScreen(cardId: Long) {
    val ctx = LocalContext.current
    val repo = (ctx.applicationContext as NfcApp).repo
    val scope = rememberCoroutineScope()
    val rows by repo.cardRows.collectAsStateWithLifecycle(initialValue = emptyList<CardRow>())
    val cfg by EmulationState.config.collectAsStateWithLifecycle()
    val event by EmulationState.lastEvent.collectAsStateWithLifecycle()

    var selectedId by remember { mutableLongStateOf(if (cardId > 0) cardId else -1L) }
    var card by remember { mutableStateOf<CardData?>(null) }
    var name by remember { mutableStateOf("") }
    var timeout by remember { mutableStateOf(TIMEOUTS[1]) }
    var picker by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(selectedId) {
        if (selectedId > 0) withContext(Dispatchers.IO) {
            repo.getCard(selectedId)?.let { e -> card = runCatching { CardData.fromJsonString(e.rawJson) }.getOrNull(); name = e.name }
        }
    }
    LaunchedEffect(cfg) { while (cfg != null) { now = System.currentTimeMillis(); EmulationState.isActive(); delay(500) } }

    val active = cfg != null
    val remaining = cfg?.let { if (it.expiresAt == 0L) -1L else maxOf(0L, (it.expiresAt - now) / 1000) } ?: 0L
    val conflict = remember(active) { EmulationState.ndefAidConflict(ctx) }

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Emulate", style = MaterialTheme.typography.headlineMedium)

        if (!EmulationState.hceSupported(ctx)) {
            EmptyState(Icons.Outlined.Nfc, "Card emulation unavailable", "This phone doesn't support Host Card Emulation, so it can't act as a card.")
            return@Column
        }

        NfcGate {
            SoftCard(Modifier.fillMaxWidth()) {
                Text("What Android can emulate", style = MaterialTheme.typography.titleSmall)
                Text("Android HCE can emulate ISO-DEP (ISO 14443-4) applications and NDEF tags through AID routing. It cannot emulate MIFARE Classic or a custom UID without root, so those cards are marked Read/view only.", style = MaterialTheme.typography.bodySmall)
            }

            if (active) {
                SoftCard(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Outlined.Nfc, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(40.dp))
                        Column {
                            Text("Emulating: ${cfg?.name}", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                            Text(if (remaining < 0) "No timeout" else "Stops in ${remaining}s", style = MaterialTheme.typography.bodySmall)
                            Text(event, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                PrimaryButton("Turn off") { EmulationState.stop() }
            } else {
                SecondaryButton(if (card == null) "Choose a card" else "Card: $name") { picker = true }
                val c = card
                if (c != null) {
                    SoftCard(Modifier.fillMaxWidth()) {
                        Text(if (c.emulatable) "Emulatable" else "Read/view only", style = MaterialTheme.typography.titleSmall,
                            color = if (c.emulatable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                        Text(c.emulationNote, style = MaterialTheme.typography.bodySmall)
                    }
                    if (c.emulatable) {
                        Picker("Turn off automatically after", timeout.first, TIMEOUTS, { it.first }, { timeout = it })
                        PrimaryButton("Turn on emulation") {
                            EmulationState.start(ctx, selectedId, name, c, timeout.second)
                            scope.launch(Dispatchers.IO) { repo.touchEmulated(selectedId) }
                        }
                    }
                }
            }

            SoftCard(Modifier.fillMaxWidth()) {
                Text("Payment app / AID conflicts", style = MaterialTheme.typography.titleSmall)
                Text(
                    if (conflict) "Another service currently owns the NDEF application ID, so readers may reach it instead of this app."
                    else "No conflict detected for the NDEF application ID.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(4.dp))
                Text("If a reader can't see the emulated card: open NFC payment settings and make sure your wallet or default payment app isn't grabbing the same AIDs (choose 'None' or a different default while testing). Keep the screen on and unlocked, and hold the back of the phone to the reader.", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                SecondaryButton("Open NFC payment settings") {
                    runCatching { ctx.startActivity(Intent(Settings.ACTION_NFC_PAYMENT_SETTINGS)) }
                        .onFailure { runCatching { ctx.startActivity(Intent(Settings.ACTION_NFC_SETTINGS)) } }
                }
            }
        }
    }

    if (picker) {
        val list = rows.filter { it.emulatable }.sortedBy { it.name.lowercase() }
        AlertDialog(onDismissRequest = { picker = false }, title = { Text("Emulatable cards") },
            text = {
                if (list.isEmpty()) Text("None of your saved cards can be emulated. Cards with NDEF data or ISO-DEP applications qualify.")
                LazyColumn { items(list) { r -> TextButton(onClick = { selectedId = r.id; picker = false }, modifier = Modifier.fillMaxWidth()) { Text(r.name, modifier = Modifier.fillMaxWidth()) } } }
            }, confirmButton = {}, dismissButton = { TextButton(onClick = { picker = false }) { Text("Cancel") } })
    }
}

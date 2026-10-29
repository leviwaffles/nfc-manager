@file:OptIn(ExperimentalMaterial3Api::class)

package com.nfcmanager.ui.settings

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nfcmanager.NfcApp
import com.nfcmanager.export.Exporters
import com.nfcmanager.security.Security
import com.nfcmanager.ui.*
import com.nfcmanager.util.hexOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@Composable
fun SettingsScreen(onHistory: () -> Unit, onTrash: () -> Unit, onImport: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NfcApp
    val prefs = app.prefs
    val scope = rememberCoroutineScope()
    val lock by prefs.appLock.collectAsStateWithLifecycle()
    val block by prefs.blockScreens.collectAsStateWithLifecycle()
    val themeMode by prefs.themeMode.collectAsStateWithLifecycle()
    val nfcOn by prefs.nfcEnabled.collectAsStateWithLifecycle()
    val keys by prefs.customKeys.collectAsStateWithLifecycle()
    var keyText by remember { mutableStateOf("") }
    var confirmRestore by remember { mutableStateOf<ByteArray?>(null) }

    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { it.write(Exporters.backup(app.repo.snapshot())) } }.isSuccess
            }
            Toast.makeText(ctx, if (ok) "Backup saved" else "Backup failed", Toast.LENGTH_LONG).show()
        }
    }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val bytes = withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }.getOrNull() }
            if (bytes == null) Toast.makeText(ctx, "Could not read file", Toast.LENGTH_LONG).show()
            else if (runCatching { Exporters.parseBackup(bytes) }.isFailure) Toast.makeText(ctx, "Not a valid backup file", Toast.LENGTH_LONG).show()
            else confirmRestore = bytes
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium)

        SectionHeader("NFC")
        SwitchRow("NFC in this app", "Turns scanning, writing and emulation on or off inside the app. Android doesn't let apps switch the phone's own NFC radio.", nfcOn) { com.nfcmanager.nfc.NfcSwitch.set(app, it) }
        SecondaryButton("Open the phone's NFC settings") { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_NFC_SETTINGS)) }

        SectionHeader("Appearance")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("system" to "System", "light" to "Light", "dark" to "Dark").forEach { (k, label) ->
                FilterChip(selected = themeMode == k, onClick = { prefs.setThemeMode(k) }, label = { Text(label) })
            }
        }

        SectionHeader("Security")
        SwitchRow("App lock (biometric or device PIN)", "Ask to unlock when the app is opened or returns after 30 seconds away.", lock) { on ->
            if (!on) prefs.setAppLock(false)
            else if (Security.canAuthenticate(ctx)) {
                val act = ctx.findActivity() as? FragmentActivity
                if (act != null) Security.prompt(act, { prefs.setAppLock(true) }, { Toast.makeText(ctx, it, Toast.LENGTH_SHORT).show() })
            } else Toast.makeText(ctx, "Set up a screen lock or biometrics in system settings first", Toast.LENGTH_LONG).show()
        }
        SwitchRow("Block screenshots in the data viewer", "Uses a secure window so card data can't be captured or shown in recents.", block) { prefs.setBlockScreens(it) }
        Text("The card database is encrypted with SQLCipher. Its key is generated on this device and protected by the Android Keystore.", style = MaterialTheme.typography.bodySmall)

        SectionHeader("Library")
        SecondaryButton("Import cards (files, folder, pasted hex)") { onImport() }
        SecondaryButton("Write history") { onHistory() }
        SecondaryButton("Trash") { onTrash() }

        SectionHeader("Backup and restore")
        SecondaryButton("Back up everything to a file") { backupLauncher.launch("nfc_card_manager_backup.json") }
        SecondaryButton("Restore from a backup file") { restoreLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }

        SectionHeader("MIFARE Classic keys")
        Text("Keys are tried when scanning and writing, in addition to a built-in list of common default keys. Keys found during a scan are stored with the card.", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(keyText, { keyText = it.filter { c -> c.isLetterOrDigit() }.take(12) }, label = { Text("6-byte key (12 hex digits)") }, singleLine = true, modifier = Modifier.weight(1f))
            Button(enabled = keyText.hexOrNull()?.size == 6, onClick = { prefs.addKey(keyText); keyText = "" }) { Text("Add") }
        }
        keys.forEach { k ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                CopyText(k, Modifier.weight(1f), mono = true)
                IconButton(onClick = { prefs.removeKey(k) }) { Icon(Icons.Outlined.Delete, "Remove key") }
            }
        }

        SectionHeader("About")
        Text("This app is for cards you own or are authorized to use. Copying access-control, payment or transit cards without permission may be illegal, and those systems often use protections that make copies unusable.", style = MaterialTheme.typography.bodySmall)
        Text("Font: IBM Plex Mono (SIL Open Font License).", style = MaterialTheme.typography.bodySmall)
    }

    confirmRestore?.let { bytes ->
        ConfirmDialog("Replace all data?", "Restoring replaces every folder, card, tag and trash item with the contents of the backup.", "Restore", true, {
            scope.launch {
                val ok = withContext(Dispatchers.IO) { runCatching { app.repo.restoreSnapshot(Exporters.parseBackup(bytes)) }.isSuccess }
                Toast.makeText(ctx, if (ok) "Restored" else "Restore failed", Toast.LENGTH_LONG).show()
            }
        }) { confirmRestore = null }
    }
}

@Composable
private fun SwitchRow(title: String, sub: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(sub, style = MaterialTheme.typography.bodySmall)
        }
        Switch(value, onChange)
    }
}

@Composable
fun TrashScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val repo = (ctx.applicationContext as NfcApp).repo
    val rows by repo.trashRows.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    var confirmEmpty by remember { mutableStateOf(false) }
    Scaffold(topBar = {
        TopAppBar(title = { Text("Trash") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = { if (rows.isNotEmpty()) TextButton(onClick = { confirmEmpty = true }) { Text("Empty") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background))
    }) { pad ->
        if (rows.isEmpty()) EmptyState(Icons.Outlined.Delete, "Trash is empty", "Deleted cards stay here for 30 days before being removed for good.", Modifier.padding(pad))
        else LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(rows, key = { it.id }) { r ->
                val daysLeft = 30 - ((System.currentTimeMillis() - (r.deletedAt ?: 0L)) / 86_400_000L).toInt()
                SoftCard(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        IconCircle(r.icon, r.color)
                        Column(Modifier.weight(1f)) {
                            Text(r.name, style = MaterialTheme.typography.titleSmall)
                            Text("${r.cardType} - deleted ${DateFormat.getDateInstance().format(Date(r.deletedAt ?: 0L))} - ${maxOf(daysLeft, 0)} days left", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                        TextButton(onClick = { scope.launch(Dispatchers.IO) { repo.restore(listOf(r.id)) } }) { Text("Restore") }
                        TextButton(onClick = { scope.launch(Dispatchers.IO) { repo.deleteForever(listOf(r.id)) } }) { Text("Delete forever", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
    }
    if (confirmEmpty) ConfirmDialog("Empty trash?", "${rows.size} card(s) will be deleted permanently.", "Empty trash", true, {
        scope.launch(Dispatchers.IO) { repo.emptyTrash(rows.map { it.id }) }
    }) { confirmEmpty = false }
}

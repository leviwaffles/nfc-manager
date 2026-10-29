@file:OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.nfcmanager.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.nfcmanager.data.FolderEntity
import com.nfcmanager.nfc.NfcState
import com.nfcmanager.nfc.nfcState
import com.nfcmanager.ui.theme.PlexMono

fun Context.findActivity(): Activity? {
    var c = this
    while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
    return null
}

val CardColors = listOf(0xFF3F6B54, 0xFF2F4858, 0xFF7A5C3E, 0xFF6B4E71, 0xFF8A3B3B, 0xFF4A4A4A, 0xFF9A7B1F, 0xFF3D6F8E).map { it.toInt() }

val IconKeys = listOf("card", "key", "home", "car", "work", "person", "lock", "cart", "label", "school")

fun iconFor(key: String): ImageVector = when (key) {
    "card" -> Icons.Outlined.CreditCard
    "key" -> Icons.Outlined.VpnKey
    "home" -> Icons.Outlined.Home
    "car" -> Icons.Outlined.DirectionsCar
    "work" -> Icons.Outlined.Work
    "person" -> Icons.Outlined.Person
    "lock" -> Icons.Outlined.Lock
    "cart" -> Icons.Outlined.ShoppingCart
    "label" -> Icons.Outlined.Label
    "school" -> Icons.Outlined.School
    else -> Icons.Outlined.Folder
}

fun folderPath(id: Long?, folders: List<FolderEntity>): String {
    if (id == null) return "Cards (root)"
    val byId = folders.associateBy { it.id }
    val parts = ArrayList<String>()
    var cur: Long? = id
    var guard = 0
    while (cur != null && guard++ < 50) { val f = byId[cur] ?: break; parts.add(0, f.name); cur = f.parentId }
    return parts.joinToString(" / ")
}

/** Text that copies itself to the clipboard on long-press. */
@Composable
fun CopyText(
    text: String, modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified, mono: Boolean = false
) {
    val clip = LocalClipboardManager.current
    val ctx = LocalContext.current
    Text(
        text, color = color,
        style = if (mono) style.copy(fontFamily = PlexMono) else style,
        modifier = modifier.combinedClickable(onClick = {}, onLongClick = {
            clip.setText(AnnotatedString(text)); Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show()
        })
    )
}

@Composable
fun KeyValue(label: String, value: String, mono: Boolean = false) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        CopyText(value.ifEmpty { "-" }, style = MaterialTheme.typography.bodyMedium, mono = mono)
    }
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = modifier.padding(top = 16.dp, bottom = 8.dp))
}

@Composable
fun SoftCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    val elev = CardDefaults.cardElevation(defaultElevation = 1.dp)
    if (onClick != null) Card(onClick = onClick, modifier = modifier, colors = colors, elevation = elev, shape = RoundedCornerShape(16.dp)) { Column(Modifier.padding(16.dp), content = content) }
    else Card(modifier = modifier, colors = colors, elevation = elev, shape = RoundedCornerShape(16.dp)) { Column(Modifier.padding(16.dp), content = content) }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, body: String, modifier: Modifier = Modifier, action: @Composable (() -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(icon, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(body, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        action?.invoke()
    }
}

@Composable
fun IconCircle(icon: String, color: Int, size: Int = 44) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(Color(color).copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
        Icon(iconFor(icon), null, tint = Color(color), modifier = Modifier.size((size * 0.55).dp))
    }
}

@Composable
fun ColorRow(selected: Int, onSelect: (Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CardColors.forEach { c ->
            Box(
                Modifier.size(32.dp).clip(CircleShape).background(Color(c))
                    .border(if (c == selected) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                    .clickable { onSelect(c) }
            )
        }
    }
}

@Composable
fun IconRow(selected: String, onSelect: (String) -> Unit, keys: List<String> = IconKeys) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        keys.forEach { k ->
            val sel = k == selected
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(10.dp))
                    .background(if (sel) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                    .clickable { onSelect(k) },
                contentAlignment = Alignment.Center
            ) { Icon(iconFor(k), null) }
        }
    }
}

@Composable
fun ConfirmDialog(
    title: String, text: String, confirm: String = "Confirm", danger: Boolean = false,
    onConfirm: () -> Unit, onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(text) },
        confirmButton = {
            TextButton(onClick = { onConfirm(); onDismiss() }) {
                Text(confirm, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, modifier = modifier.fillMaxWidth().heightIn(min = 48.dp), shape = RoundedCornerShape(14.dp)) { Text(text) }
}

@Composable
fun SecondaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled, modifier = modifier.fillMaxWidth().heightIn(min = 48.dp), shape = RoundedCornerShape(14.dp)) { Text(text) }
}

/** A dropdown built from a button + menu. */
@Composable
fun <T> Picker(label: String, value: String, options: List<T>, optionLabel: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box {
            OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                Text(value, modifier = Modifier.weight(1f), maxLines = 1)
                Icon(Icons.Outlined.ArrowDropDown, null)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEach { o -> DropdownMenuItem(text = { Text(optionLabel(o)) }, onClick = { open = false; onSelect(o) }) }
            }
        }
    }
}

/** Shows the child only when NFC exists and is on; otherwise explains and links to NFC settings. */
/** ViewModel owner that survives tab switches (Scan/Write/Cards keep their state). */
@Composable
fun activityOwner(): ViewModelStoreOwner = LocalContext.current.findActivity() as ComponentActivity

@Composable
fun NfcGate(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as com.nfcmanager.NfcApp
    val enabledInApp by app.prefs.nfcEnabled.collectAsStateWithLifecycle()
    if (!enabledInApp) {
        EmptyState(Icons.Outlined.Warning, "NFC is switched off in this app", "Turn it back on to scan, write or emulate cards. You can also change this in Settings.") {
            Button(onClick = { com.nfcmanager.nfc.NfcSwitch.set(app, true) }) { Text("Turn NFC on") }
        }
        return
    }
    var state by remember { mutableStateOf(nfcState(ctx)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { state = nfcState(ctx) }
    when (state) {
        NfcState.UNSUPPORTED -> EmptyState(Icons.Outlined.Warning, "NFC not supported", "This device has no NFC hardware, so scanning, writing and emulation are unavailable. You can still browse, import and export saved cards.")
        NfcState.OFF -> EmptyState(Icons.Outlined.Warning, "NFC is turned off", "Turn NFC on to scan, write or emulate cards.") {
            Button(onClick = { ctx.startActivity(Intent(Settings.ACTION_NFC_SETTINGS)) }) { Text("Open NFC settings") }
        }
        NfcState.ON -> content()
    }
}

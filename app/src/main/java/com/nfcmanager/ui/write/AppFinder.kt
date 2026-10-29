@file:OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)

package com.nfcmanager.ui.write

import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.nfcmanager.ui.theme.PlexMono
import com.nfcmanager.util.InstalledApp
import com.nfcmanager.util.InstalledApps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Lists installed apps with their Android package names. Tap = use it, long-press = copy it. */
@Composable
fun AppFinderDialog(onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    var apps by remember { mutableStateOf<List<InstalledApp>?>(null) }
    var q by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { apps = withContext(Dispatchers.IO) { runCatching { InstalledApps.launchable(ctx) }.getOrDefault(emptyList()) } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Find an app's package name") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(q, { q = it }, label = { Text("Search installed apps") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Tap an app to use its package name. Long-press to copy it. Only apps installed on this phone are listed; for others, the package name is the id= part of the app's Play Store link.", style = MaterialTheme.typography.bodySmall)
                val list = apps
                if (list == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else {
                    val shown = list.filter { it.label.contains(q, true) || it.pkg.contains(q, true) }
                    if (shown.isEmpty()) Text("No matching apps.", style = MaterialTheme.typography.bodyMedium)
                    LazyColumn(Modifier.heightIn(max = 340.dp)) {
                        items(shown, key = { it.pkg }) { a ->
                            Column(
                                Modifier.fillMaxWidth().combinedClickable(
                                    onClick = { onPick(a.pkg) },
                                    onLongClick = { clip.setText(AnnotatedString(a.pkg)); Toast.makeText(ctx, "Copied ${a.pkg}", Toast.LENGTH_SHORT).show() }
                                ).padding(vertical = 8.dp)
                            ) {
                                Text(a.label, style = MaterialTheme.typography.titleSmall)
                                Text(a.pkg, style = MaterialTheme.typography.bodySmall.copy(fontFamily = PlexMono))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

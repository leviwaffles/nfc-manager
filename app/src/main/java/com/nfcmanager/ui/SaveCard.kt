@file:OptIn(ExperimentalMaterial3Api::class)

package com.nfcmanager.ui

import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nfcmanager.NfcApp
import com.nfcmanager.data.CardEntity
import com.nfcmanager.data.FolderEntity
import com.nfcmanager.nfc.CardData
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SaveDraft(val name: String, val icon: String, val color: Int, val folderId: Long?)

class SaveViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = (app as NfcApp).repo
    val folders: StateFlow<List<FolderEntity>> = repo.folders.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    suspend fun duplicates(uid: String): List<CardEntity> = repo.findByUid(uid)
    fun save(card: CardData, d: SaveDraft, overwriteId: Long?, onDone: (Long) -> Unit) {
        viewModelScope.launch { onDone(repo.saveCard(card, d.name, d.icon, d.color, d.folderId, overwriteId)) }
    }
}

/** Name / icon / colour / folder dialog; checks for a duplicate UID and asks what to do. */
@Composable
fun SaveCardHost(
    card: CardData, defaultName: String, defaultFolderId: Long? = null,
    onSaved: (Long) -> Unit, onDismiss: () -> Unit
) {
    val vm: SaveViewModel = viewModel()
    val folders by vm.folders.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<SaveDraft?>(null) }
    var dups by remember { mutableStateOf<List<CardEntity>>(emptyList()) }

    var name by remember { mutableStateOf(defaultName) }
    var icon by remember { mutableStateOf("card") }
    var color by remember { mutableStateOf(CardColors.first()) }
    var folderId by remember { mutableStateOf(defaultFolderId) }

    if (pending == null) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Save card") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text("Icon", style = MaterialTheme.typography.labelSmall)
                    IconRow(icon, { icon = it })
                    Text("Colour", style = MaterialTheme.typography.labelSmall)
                    ColorRow(color) { color = it }
                    Picker("Folder", folderPath(folderId, folders), listOf<Long?>(null) + folders.map { it.id },
                        { folderPath(it, folders) }, { folderId = it })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val d = SaveDraft(name.trim(), icon, color, folderId)
                    scope.launch {
                        val found = vm.duplicates(card.uid)
                        if (found.isEmpty()) vm.save(card, d, null, onSaved) else { pending = d; dups = found }
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
        )
    } else {
        val d = pending!!
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Card already saved") },
            text = {
                Column {
                    Text("A card with UID ${card.uid} is already in your library as \"${dups.first().name}\". What would you like to do?")
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = { vm.save(card, d, dups.first().id, onSaved) }, modifier = Modifier.align(Alignment.End)) { Text("Overwrite existing") }
                    TextButton(onClick = { vm.save(card, d, null, onSaved) }, modifier = Modifier.align(Alignment.End)) { Text("Keep both") }
                    TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("Cancel") }
                }
            },
            confirmButton = {}
        )
    }
}

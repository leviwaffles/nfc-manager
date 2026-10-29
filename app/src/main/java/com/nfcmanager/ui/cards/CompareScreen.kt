@file:OptIn(ExperimentalMaterial3Api::class)

package com.nfcmanager.ui.cards

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nfcmanager.NfcApp
import com.nfcmanager.data.Repository
import com.nfcmanager.nfc.CardData
import com.nfcmanager.ui.*
import com.nfcmanager.ui.theme.PlexMono
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/** A compare side, as a route-safe string: "c<id>" for a saved card, "s<id>" for a scan log entry. */
object CompareRef {
    fun card(id: Long) = "c$id"
    fun scan(id: Long) = "s$id"

    suspend fun load(repo: Repository, ref: String): Pair<String, CardData>? = withContext(Dispatchers.IO) {
        val id = ref.drop(1).toLongOrNull() ?: return@withContext null
        when (ref.firstOrNull()) {
            'c' -> repo.getCard(id)?.let { e -> runCatching { e.name to CardData.fromJsonString(e.rawJson) }.getOrNull() }
            's' -> repo.getScan(id)?.let { e -> runCatching { ("Scan " + shortTime(e.time)) to CardData.fromJsonString(e.rawJson) }.getOrNull() }
            else -> null
        }
    }
}

private fun shortTime(t: Long) = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(t))

/** Pick the other side of a comparison: saved cards (same UID first) and recent scans. */
@Composable
fun ComparePicker(title: String, exclude: String, preferUid: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val repo = (LocalContext.current.applicationContext as NfcApp).repo
    val cards by repo.cardRows.collectAsStateWithLifecycle(initialValue = emptyList())
    val scans by repo.scanLog.collectAsStateWithLifecycle(initialValue = emptyList())
    val sortedCards = cards.filter { CompareRef.card(it.id) != exclude }
        .sortedWith(compareByDescending<com.nfcmanager.data.CardRow> { it.uid == preferUid }.thenBy { it.name.lowercase() })
    val recent = scans.filter { CompareRef.scan(it.id) != exclude }.take(30)
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) },
        text = {
            LazyColumn {
                if (sortedCards.isEmpty() && recent.isEmpty()) item { Text("Nothing to compare with yet. Save a card or scan one first.") }
                if (sortedCards.isNotEmpty()) item { Text("Saved cards", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(vertical = 4.dp)) }
                items(sortedCards, key = { "c" + it.id }) { r ->
                    TextButton(onClick = { onPick(CompareRef.card(r.id)) }, modifier = Modifier.fillMaxWidth()) {
                        Text(r.name + if (r.uid == preferUid) "  (same UID)" else "  (${r.cardType})", modifier = Modifier.fillMaxWidth())
                    }
                }
                if (recent.isNotEmpty()) item { Text("Recent scans", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(vertical = 4.dp)) }
                items(recent, key = { "s" + it.id }) { s ->
                    TextButton(onClick = { onPick(CompareRef.scan(s.id)) }, modifier = Modifier.fillMaxWidth()) {
                        Text(shortTime(s.time) + "  " + s.uid.takeLast(8) + if (s.uid == preferUid) "  (same UID)" else "", modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }, confirmButton = {}, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

// ---- diff model ----

/** One compared line. hex rows are compared byte by byte; text rows as a whole. "" = not captured. */
private data class DiffRow(val label: String, val a: String, val b: String, val hex: Boolean) {
    val same get() = a.equals(b, ignoreCase = hex)
    /** Differing bytes, counting bytes present on only one side. */
    val bytesDiffer: Int get() {
        if (!hex || same) return 0
        val x = a.chunked(2); val y = b.chunked(2)
        return (0 until maxOf(x.size, y.size)).count { !x.getOrElse(it) { "" }.equals(y.getOrElse(it) { "" }, true) }
    }
}

private data class DiffSection(val title: String, val rows: List<DiffRow>)

private fun diff(a: CardData, b: CardData): List<DiffSection> {
    val out = ArrayList<DiffSection>()
    out += DiffSection("Card", listOf(
        DiffRow("UID", a.uid, b.uid, true),
        DiffRow("Type", a.cardType, b.cardType, false),
        DiffRow("ATQA / SAK", "${a.atqa} / ${a.sak}", "${b.atqa} / ${b.sak}", false),
        DiffRow("ATS", a.ats, b.ats, true),
        DiffRow("Memory size", "${a.memorySize}", "${b.memorySize}", false),
        DiffRow("NDEF type / capacity", "${a.ndefType} / ${a.ndefMaxSize}", "${b.ndefType} / ${b.ndefMaxSize}", false)
    ))
    if (a.isClassic || b.isClassic) {
        val rows = ArrayList<DiffRow>()
        var abs = 0
        for (s in 0 until maxOf(a.sectors.size, b.sectors.size)) {
            val ab = a.sectors.getOrNull(s)?.blocks ?: emptyList()
            val bb = b.sectors.getOrNull(s)?.blocks ?: emptyList()
            for (k in 0 until maxOf(ab.size, bb.size)) { rows += DiffRow("Sector $s  block $k  (#$abs)", ab.getOrElse(k) { "" }, bb.getOrElse(k) { "" }, true); abs++ }
        }
        out += DiffSection("MIFARE Classic blocks", rows)
    }
    if (a.isUltralight || b.isUltralight) {
        out += DiffSection("Pages", (0 until maxOf(a.pages.size, b.pages.size)).map { DiffRow("Page $it", a.pages.getOrElse(it) { "" }, b.pages.getOrElse(it) { "" }, true) })
    }
    if (a.ndefRaw.isNotEmpty() || b.ndefRaw.isNotEmpty()) {
        val x = a.ndefRaw.chunked(32); val y = b.ndefRaw.chunked(32)
        out += DiffSection("NDEF bytes", (0 until maxOf(x.size, y.size)).map { DiffRow("Offset 0x%04X".format(it * 16), x.getOrElse(it) { "" }, y.getOrElse(it) { "" }, true) })
        out += DiffSection("NDEF records", (0 until maxOf(a.ndef.size, b.ndef.size)).map { DiffRow("Record ${it + 1}", a.ndef.getOrNull(it)?.decoded ?: "", b.ndef.getOrNull(it)?.decoded ?: "", false) })
    }
    if (a.isoDepAids.isNotEmpty() || b.isoDepAids.isNotEmpty()) {
        out += DiffSection("ISO-DEP applications", (a.isoDepAids.keys + b.isoDepAids.keys).distinct().map { DiffRow("AID $it", a.isoDepAids[it] ?: "", b.isoDepAids[it] ?: "", true) })
    }
    return out
}

// ---- screen ----

@Composable
fun CompareScreen(refA: String, refB: String, onBack: () -> Unit) {
    val repo = (LocalContext.current.applicationContext as NfcApp).repo
    var sides by remember { mutableStateOf<Pair<Pair<String, CardData>?, Pair<String, CardData>?>?>(null) }
    var onlyDiffs by remember { mutableStateOf(true) }
    LaunchedEffect(refA, refB) { sides = CompareRef.load(repo, refA) to CompareRef.load(repo, refB) }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Compare") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background))
    }) { pad ->
        val s = sides
        val a = s?.first; val b = s?.second
        if (s == null) Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        else if (a == null || b == null) EmptyState(Icons.Outlined.CompareArrows, "Can't compare", "One of the two cards was deleted or its data couldn't be read.", Modifier.padding(pad))
        else {
            val sections = remember(a, b) { diff(a.second, b.second) }
            val memory = sections.filter { it.title != "Card" && it.title != "NDEF records" }.flatMap { it.rows }
            val changedRows = memory.count { !it.same }
            val changedBytes = memory.sumOf { it.bytesDiffer }
            LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                item {
                    SoftCard(Modifier.fillMaxWidth()) {
                        Text("A  " + a.first, style = MaterialTheme.typography.titleSmall)
                        Text("B  " + b.first, style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            if (memory.isEmpty()) "No memory was captured to compare."
                            else if (changedRows == 0) "Memory is identical."
                            else "$changedBytes byte(s) differ in $changedRows of ${memory.size} rows.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (changedRows == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                        )
                        if (a.second.uid != b.second.uid) Text("Different UIDs: these are two different cards.", style = MaterialTheme.typography.bodySmall)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                        Switch(onlyDiffs, { onlyDiffs = it }); Spacer(Modifier.width(12.dp)); Text("Show only differences", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                sections.forEach { sec ->
                    val rows = if (onlyDiffs) sec.rows.filter { !it.same } else sec.rows
                    if (rows.isEmpty()) return@forEach
                    item(key = "h" + sec.title) { SectionHeader(sec.title) }
                    items(rows, key = { sec.title + it.label }) { r -> DiffRowView(r) }
                }
                if (onlyDiffs && sections.all { sec -> sec.rows.all { it.same } }) item { Text("No differences.", style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}

@Composable
private fun DiffRowView(r: DiffRow) {
    val hl = MaterialTheme.colorScheme.error.copy(alpha = 0.25f)
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(r.label, style = MaterialTheme.typography.labelMedium, color = if (r.same) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
        Column(Modifier.horizontalScroll(rememberScrollState())) {
            if (r.hex) {
                Text(highlight("A", r.a, r.b, hl), fontFamily = PlexMono, fontSize = 11.sp, softWrap = false)
                Text(highlight("B", r.b, r.a, hl), fontFamily = PlexMono, fontSize = 11.sp, softWrap = false)
            } else {
                Text("A  " + r.a.ifEmpty { "-" }, style = MaterialTheme.typography.bodySmall)
                Text("B  " + r.b.ifEmpty { "-" }, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** "A  04 A1 B2 ..." with the bytes that differ from [other] highlighted. */
private fun highlight(tag: String, hex: String, other: String, hl: Color): AnnotatedString = buildAnnotatedString {
    append("$tag  ")
    if (hex.isEmpty()) { append("not read"); return@buildAnnotatedString }
    val mine = hex.uppercase().chunked(2); val theirs = other.uppercase().chunked(2)
    mine.forEachIndexed { i, byte ->
        if (i > 0) append(' ')
        if (byte != theirs.getOrNull(i)) withStyle(SpanStyle(background = hl, fontWeight = FontWeight.Bold)) { append(byte) } else append(byte)
    }
}

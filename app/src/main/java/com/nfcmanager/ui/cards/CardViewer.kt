@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.nfcmanager.ui.cards

import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nfcmanager.nfc.AccessBits
import com.nfcmanager.nfc.CardData
import com.nfcmanager.nfc.NdefDecoder
import com.nfcmanager.nfc.UltralightInfo
import com.nfcmanager.ui.CopyText
import com.nfcmanager.ui.KeyValue
import com.nfcmanager.ui.SectionHeader
import com.nfcmanager.ui.SecondaryButton
import com.nfcmanager.ui.SoftCard
import com.nfcmanager.ui.theme.PlexMono
import com.nfcmanager.util.asciiView
import com.nfcmanager.util.formatBytes
import com.nfcmanager.util.hexOrNull
import com.nfcmanager.util.spacedHex
import java.text.DateFormat
import java.util.Date

private val TABS = listOf("Overview", "Memory", "NDEF", "Technology", "Raw")

/** The advanced data viewer, shared by saved cards, scan preview and import preview. */
@Composable
fun CardViewerTabs(card: CardData, modifier: Modifier = Modifier, overview: @Composable ColumnScope.() -> Unit = {}) {
    var tab by remember { mutableIntStateOf(0) }
    Column(modifier.fillMaxSize()) {
        ScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp, containerColor = MaterialTheme.colorScheme.background, divider = {}) {
            TABS.forEachIndexed { i, t -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) }) }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                0 -> OverviewTab(card, overview)
                1 -> MemoryTab(card)
                2 -> NdefTab(card)
                3 -> TechTab(card)
                else -> RawTab(card)
            }
        }
    }
}

private fun yn(b: Boolean?) = when (b) { true -> "Yes"; false -> "No"; null -> "Unknown" }

@Composable
private fun OverviewTab(c: CardData, extra: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
        extra()
        KeyValue("Card type", c.cardType)
        KeyValue("UID", c.uid.spacedHex(), mono = true)
        KeyValue("Manufacturer (guess)", c.manufacturer)
        KeyValue("ATQA", c.atqa, mono = true)
        KeyValue("SAK", c.sak, mono = true)
        KeyValue("ATS / higher-layer response", c.ats.ifEmpty { "not exposed by Android for this card" }, mono = true)
        KeyValue("Historical bytes", c.historicalBytes, mono = true)
        KeyValue("Technologies", c.techList.joinToString(", "))
        KeyValue("Scan date", DateFormat.getDateTimeInstance().format(Date(c.scannedAt)))
        KeyValue("Memory size", if (c.memorySize > 0) "${c.memorySize} bytes (${formatBytes(c.memorySize.toLong())})" else "")
        KeyValue("Writable", yn(c.writable))
        KeyValue("Can be locked (read-only)", yn(c.lockable))
        KeyValue("Source", c.source)
    }
}

@Composable
private fun MemoryTab(c: CardData) {
    val accent = MaterialTheme.colorScheme.primary
    val clip = LocalClipboardManager.current
    val ctx = LocalContext.current
    val text = remember(c) { buildDump(c, accent) }
    if (text == null) {
        Column(Modifier.padding(16.dp)) {
            Text("No memory dump was captured for this card type.", style = MaterialTheme.typography.bodyMedium)
            Text("Only MIFARE Classic and Ultralight/NTAG cards expose a sector or page dump.", style = MaterialTheme.typography.bodySmall)
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { clip.setText(AnnotatedString(text.text)); Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show() }) { Text("Copy all") }
            Text("Select text or long-press values to copy", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
            SelectionContainer {
                Text(text, fontFamily = PlexMono, fontSize = 11.sp, lineHeight = 16.sp, softWrap = false,
                    modifier = Modifier.horizontalScroll(rememberScrollState()))
            }
        }
    }
}

private fun buildDump(c: CardData, accent: androidx.compose.ui.graphics.Color): AnnotatedString? {
    if (c.isClassic) return buildAnnotatedString {
        val uidStyle = SpanStyle(background = accent.copy(alpha = 0.22f), fontWeight = FontWeight.Bold)
        val trailerStyle = SpanStyle(color = accent, fontWeight = FontWeight.Bold)
        var blockNo = 0
        for (s in c.sectors) {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                append("Sector ${s.index}   Key A: ${s.keyA ?: "not found"} ${if (s.keyA != null) "ok" else "--"}   Key B: ${s.keyB ?: "not found"} ${if (s.keyB != null) "ok" else "--"}\n")
            }
            s.blocks.forEachIndexed { b, hex ->
                val label = "B%03d | ".format(blockNo)
                val bytes = hex.hexOrNull()
                val hexPart = if (bytes != null && bytes.size == 16) hex.spacedHex() else List(16) { "??" }.joinToString(" ")
                val ascii = if (bytes != null && bytes.size == 16) bytes.asciiView() else "................"
                val line = "$label$hexPart | $ascii\n"
                when {
                    s.index == 0 && b == 0 -> withStyle(uidStyle) { append(line) }
                    b == s.blocks.size - 1 -> withStyle(trailerStyle) { append(line) }
                    else -> append(line)
                }
                if (b == s.blocks.size - 1 && hex.isNotEmpty()) {
                    val dec = AccessBits.decode(hex, s.blocks.size)
                    if (dec != null) dec.forEach { append("        access: $it\n") } else append("        access: invalid or unreadable\n")
                }
                blockNo++
            }
            append("\n")
        }
    }
    if (c.isUltralight) return buildAnnotatedString {
        val info = UltralightInfo.byPageCount(c.pages.size)
        val uidStyle = SpanStyle(background = accent.copy(alpha = 0.22f), fontWeight = FontWeight.Bold)
        val cfgStyle = SpanStyle(color = accent, fontWeight = FontWeight.Bold)
        c.pages.forEachIndexed { i, p ->
            val bytes = p.hexOrNull() ?: ByteArray(4)
            val note = when {
                i <= 1 -> "UID"
                i == 2 -> "UID / lock bytes"
                i == 3 -> "capability container (OTP)"
                info != null && info.cfgStart >= 0 && i == info.userEnd + 1 -> "dynamic lock"
                info != null && info.cfgStart >= 0 && i >= info.cfgStart -> "config"
                else -> ""
            }
            val line = "P%03d | %s | %s  %s\n".format(i, p.spacedHex(), bytes.asciiView(), note)
            when {
                i <= 2 -> withStyle(uidStyle) { append(line) }
                note.isNotEmpty() -> withStyle(cfgStyle) { append(line) }
                else -> append(line)
            }
        }
    }
    return null
}

@Composable
private fun NdefTab(c: CardData) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (c.ndef.isEmpty()) {
            Text("No NDEF records on this card.", style = MaterialTheme.typography.bodyMedium)
            return@Column
        }
        KeyValue("NDEF type / capacity", "${c.ndefType.ifEmpty { "?" }}, max ${c.ndefMaxSize} bytes")
        c.ndef.forEachIndexed { i, r ->
            SoftCard(Modifier.fillMaxWidth()) {
                Text("Record ${i + 1}", style = MaterialTheme.typography.titleSmall)
                KeyValue("TNF", NdefDecoder.tnfLabel(r.tnf))
                KeyValue("Type", r.type.ifEmpty { r.typeHex }, mono = true)
                KeyValue("Decoded", r.decoded)
                KeyValue("Payload (hex)", r.payloadHex.spacedHex(), mono = true)
                if (r.id.isNotEmpty()) KeyValue("ID", r.id, mono = true)
            }
        }
    }
}

@Composable
private fun TechTab(c: CardData) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
        KeyValue("Technologies", c.techList.joinToString(", "))
        KeyValue("Max transceive length", if (c.maxTransceive > 0) "${c.maxTransceive} bytes" else "")
        KeyValue("Timeout", if (c.timeoutMs > 0) "${c.timeoutMs} ms" else "")
        KeyValue("Historical bytes", c.historicalBytes, mono = true)
        KeyValue("ATQA / SAK", "${c.atqa} / ${c.sak}", mono = true)
        SectionHeader("ISO-DEP applications found")
        if (c.isoDepAids.isEmpty()) Text("None of the probed AIDs answered.", style = MaterialTheme.typography.bodyMedium)
        c.isoDepAids.forEach { (aid, resp) -> KeyValue("AID $aid", "response: $resp", mono = true) }
        SectionHeader("Technology details")
        if (c.techDetails.isEmpty()) Text("No extra details.", style = MaterialTheme.typography.bodyMedium)
        c.techDetails.forEach { (k, v) -> KeyValue(k, v) }
    }
}

@Composable
private fun RawTab(c: CardData) {
    val json = remember(c) { c.toJson().toString(2) }
    val clip = LocalClipboardManager.current
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        SecondaryButton("Copy JSON") { clip.setText(AnnotatedString(json)); Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show() }
        Spacer(Modifier.height(8.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            SelectionContainer { Text(json, fontFamily = PlexMono, fontSize = 11.sp, lineHeight = 15.sp) }
        }
    }
}

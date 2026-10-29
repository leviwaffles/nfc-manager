package com.nfcmanager.ui.write

import android.app.Application
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import com.nfcmanager.util.hexToBytes
import android.nfc.Tag
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nfcmanager.NfcApp
import com.nfcmanager.nfc.CardData
import com.nfcmanager.nfc.TagReader
import com.nfcmanager.writer.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class WriteMode(val label: String) { QUICK("Quick link"), CUSTOM("Custom data"), SAVED("Saved card"), TOOLS("Tools") }
enum class Phase { EDIT, REVIEW, WAITING, WRITING, RESULT }

/** Placeholder replaced by the card's number in a numbered batch. */
const val NUMBER_SLOT = "{n}"
enum class SavedAs(val label: String) { RAW("Clone raw memory"), NDEF("Write NDEF message only") }

/** Risk line shown on the pre-write check. blocking = write cannot proceed. */
data class Risk(val blocking: Boolean, val text: String)

class WriteViewModel(app: Application) : AndroidViewModel(app) {
    private val nfc = app as NfcApp
    val repo = nfc.repo

    // ---- source selection ----
    var mode by mutableStateOf(WriteMode.QUICK)
    var quickUrl by mutableStateOf("")
    /** Custom data: the records of the message, in order. Phones act on the first one. */
    var records by mutableStateOf(listOf(RecordDraft(TemplateType.TEXT)))
    /** Shown above the form after loading a card or template (what was left out, etc.). */
    var formNote by mutableStateOf<String?>(null)
    var savedName by mutableStateOf("")
    var savedCard by mutableStateOf<CardData?>(null)
    var savedAs by mutableStateOf(SavedAs.RAW)
    var target by mutableStateOf(TargetType.AUTO)

    // ---- options ----
    var writeConfig by mutableStateOf(false)
    var writeTrailers by mutableStateOf(false)
    var writeBlock0 by mutableStateOf(false)
    var makeReadOnly by mutableStateOf(false)
    var batch by mutableStateOf(false)
    var batchCount by mutableStateOf(0)
    /** Batch numbering: each card gets {n} replaced by start + cards written so far, zero-padded. */
    var numbering by mutableStateOf(false)
    var numStart by mutableStateOf("1")
    var numDigits by mutableStateOf(3)

    // ---- flow state ----
    var phase by mutableStateOf(Phase.EDIT)
    var report by mutableStateOf<WriteReport?>(null)
    var lastBatchReport by mutableStateOf<WriteReport?>(null)
    var actionLabel by mutableStateOf("")
    var writtenCard by mutableStateOf<CardData?>(null)

    private var action: ((Tag) -> WriteReport)? = null
    private var saveAfter = false

    fun loadSaved(id: Long) {
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val e = repo.getCard(id) ?: return@withContext null
                val c = runCatching { CardData.fromJsonString(e.rawJson) }.getOrNull() ?: return@withContext null
                e.name to c
            } ?: return@launch
            val (name, c) = loaded
            savedCard = c; savedName = name; mode = WriteMode.SAVED
            savedAs = if (c.isClassic || c.isUltralight) SavedAs.RAW else SavedAs.NDEF
            target = defaultTargetFor(c)
            if (phase != Phase.WAITING && phase != Phase.WRITING) phase = Phase.EDIT
        }
    }

    private fun defaultTargetFor(c: CardData): TargetType = when {
        c.isClassic && c.sectors.sumOf { it.blocks.size } > 64 -> TargetType.CLASSIC_4K
        c.isClassic -> TargetType.CLASSIC_1K
        c.pages.size == 45 -> TargetType.NTAG213
        c.pages.size == 135 -> TargetType.NTAG215
        c.pages.size == 231 -> TargetType.NTAG216
        c.isUltralight -> TargetType.ULTRALIGHT
        else -> TargetType.AUTO
    }

    /** Rebuilds an NDEF message from parsed records when the raw bytes are missing or unparsable. */
    private fun recordsMessage(c: CardData): NdefMessage? = runCatching {
        NdefMessage(c.ndef.map {
            NdefRecord(it.tnf.toShort(), it.typeHex.hexToBytes(), if (it.id.isEmpty()) ByteArray(0) else it.id.hexToBytes(), it.payloadHex.hexToBytes())
        }.toTypedArray())
    }.getOrNull()

    /** Plain-language reason the Continue button is disabled (null if it isn't). */
    fun disabledReason(): String? = when {
        mode == WriteMode.QUICK && ndefMessage() == null -> "Enter a link to continue."
        mode == WriteMode.CUSTOM && ndefMessage() == null -> customProblem()
        mode == WriteMode.SAVED && savedCard == null -> "Pick a saved card first."
        mode == WriteMode.SAVED && !usesRawDump && ndefMessage() == null ->
            if (savedCard?.isoDepAids?.isNotEmpty() == true)
                "This card only has ISO-DEP application data. Android can't write that to a blank card; only NDEF data or MIFARE Classic / Ultralight dumps can be written."
            else "This saved card has no NDEF data or memory dump that can be written."
        else -> null
    }

    // ---- custom data records ----
    fun setRecord(i: Int, d: RecordDraft) { records = records.toMutableList().also { it[i] = d } }
    fun setField(i: Int, key: String, value: String) = setRecord(i, records[i].copy(fields = records[i].fields + (key to value)))
    fun setFields(i: Int, values: Map<String, String>) = setRecord(i, records[i].copy(fields = records[i].fields + values))
    fun addRecord() { records = records + RecordDraft(TemplateType.LINK) }
    fun removeRecord(i: Int) { if (records.size > 1) records = records.toMutableList().also { it.removeAt(i) } }
    fun moveRecord(i: Int, by: Int) {
        val j = i + by
        if (j !in records.indices) return
        records = records.toMutableList().also { val t = it[i]; it[i] = it[j]; it[j] = t }
    }

    /** The tap-counter link of the Custom data message, if there is one. */
    val mirror: MirrorSpec? get() = if (mode == WriteMode.CUSTOM) NdefTemplates.mirrorSpec(records) else null

    private fun customProblem(): String {
        if (records.count { it.template == TemplateType.MIRROR } > 1) return "Only one tap-counter link fits on a tag."
        records.forEachIndexed { i, r ->
            val prefix = if (records.size > 1) "Record ${i + 1}: " else ""
            NdefTemplates.missing(r.template, r.fields)?.let { return prefix + it }
            if (NdefTemplates.errors(r.template, r.fields).isNotEmpty()) return prefix + "fix the highlighted fields."
        }
        return "These values can't be turned into an NDEF record."
    }

    /** Opens a saved card's NDEF records in Custom data so they can be edited and written again. */
    fun loadIntoForm(id: Long) {
        viewModelScope.launch {
            val c = withContext(Dispatchers.IO) { repo.getCard(id)?.let { runCatching { CardData.fromJsonString(it.rawJson) }.getOrNull() } }
            if (c == null) { formNote = "That card couldn't be read."; return@launch }
            val (drafts, notes) = NdefForms.fromCard(c)
            if (drafts.isEmpty()) { formNote = "That card has no NDEF records that match a template." + notes.joinToString(" ", " "); return@launch }
            records = drafts; mode = WriteMode.CUSTOM
            val mirrorHint = if (drafts.any { it.template == TemplateType.LINK && Regex("[0-9A-F]{14}x[0-9A-F]{6}|=[0-9A-F]{14}$").containsMatchIn(it.fields["url"] ?: "") })
                " A tap-counter link loads as a plain link showing the chip's values at scan time." else ""
            formNote = "Loaded ${drafts.size} record(s) from the card." + notes.joinToString(" ", " ").trimEnd() + mirrorHint
        }
    }

    // ---- saved form templates ----
    val formTemplates = repo.formTemplates
    fun saveFormTemplate(name: String) {
        val json = NdefForms.toJson(records)
        viewModelScope.launch(Dispatchers.IO) { repo.saveFormTemplate(name, json) }
        formNote = "Saved as template \"$name\"."
    }
    fun loadFormTemplate(json: String, name: String) {
        val d = NdefForms.fromJson(json)
        if (d.isEmpty()) { formNote = "That template couldn't be read."; return }
        records = d; formNote = "Loaded template \"$name\"."
    }
    fun deleteFormTemplate(id: Long) { viewModelScope.launch(Dispatchers.IO) { repo.deleteFormTemplate(id) } }

    // ---- numbering ----
    /** Numbering only applies to data typed in Quick link or Custom data, in batch mode. */
    val numberingOn: Boolean get() = batch && numbering && (mode == WriteMode.QUICK || mode == WriteMode.CUSTOM)
    val currentNumber: Long get() = (numStart.trim().toLongOrNull() ?: 1L) + batchCount
    fun numberLabel(n: Long = currentNumber): String = n.toString().padStart(numDigits, '0')
    /** True when {n} appears in what will be written, so numbering has somewhere to go. */
    val hasNumberSlot: Boolean get() = when (mode) {
        WriteMode.QUICK -> NUMBER_SLOT in quickUrl
        WriteMode.CUSTOM -> records.any { r -> r.fields.values.any { NUMBER_SLOT in it } }
        else -> false
    }
    private fun num(s: String) = if (numberingOn) s.replace(NUMBER_SLOT, numberLabel()) else s

    // ---- payload ----
    fun ndefMessage(): NdefMessage? = when (mode) {
        WriteMode.QUICK -> NdefTemplates.linkMessage(num(quickUrl))
        WriteMode.CUSTOM -> NdefTemplates.build(if (numberingOn) records.map { r -> r.copy(fields = r.fields.mapValues { num(it.value) }) } else records)
        WriteMode.SAVED -> savedCard?.takeIf { it.ndefRaw.isNotEmpty() || it.ndef.isNotEmpty() }?.let { c ->
            runCatching { NdefMessage(c.ndefBytes()) }.getOrNull() ?: recordsMessage(c)
        }
        WriteMode.TOOLS -> null
    }

    val usesRawDump: Boolean get() = mode == WriteMode.SAVED && savedAs == SavedAs.RAW && savedCard?.let { it.isClassic || it.isUltralight } == true
    val payloadBytes: ByteArray? get() = ndefMessage()?.toByteArray()
    val canContinue: Boolean get() = when (mode) { WriteMode.SAVED -> savedCard != null && (usesRawDump || ndefMessage() != null); WriteMode.TOOLS -> false; else -> ndefMessage() != null }

    fun sourceLabel(): String = when (mode) {
        WriteMode.QUICK -> "Link: ${NdefTemplates.normalizeUrl(quickUrl)}"
        WriteMode.CUSTOM -> records.joinToString(" + ") { it.template.label } + if (records.size == 1) " record" else " records"
        WriteMode.SAVED -> "Copy of $savedName"
        WriteMode.TOOLS -> actionLabel
    }

    /** Plain-language pre-write check (capacity, incompatibilities, risks). */
    fun risks(): List<Risk> {
        val out = ArrayList<Risk>()
        val c = savedCard
        if (usesRawDump && c != null) {
            if (c.isClassic) {
                if (!target.isClassic && target != TargetType.AUTO) out += Risk(true, "A MIFARE Classic dump can only be written to a Classic-compatible card.")
                if (target == TargetType.MAGIC_GEN1A) out += Risk(true, "Gen1a magic cards need an external writer; phones can't send the backdoor commands.")
                val bigSectors = c.sectors.size > 16
                if (bigSectors && target == TargetType.CLASSIC_1K) out += Risk(true, "This dump has ${c.sectors.size} sectors; a 1K card only has 16.")
                out += Risk(false, "Sectors are written with keys found during the scan or your stored keys. Sectors without a working key are skipped and reported.")
                out += Risk(false, "Many phones can't talk to MIFARE Classic at all (Broadcom NFC chips). If yours can't, the app will say so when you tap the card.")
                if (writeTrailers) out += Risk(false, "WARNING: writing sector trailers with wrong keys or access bits can permanently brick a sector. Invalid access bits are refused automatically.")
                if (writeBlock0) out += Risk(false, "Block 0 (UID) only works on Gen2/CUID magic cards. The app tests the card first and refuses if it isn't one.")
            } else {
                if (!target.isUltralight && target != TargetType.AUTO) out += Risk(true, "An Ultralight/NTAG dump can only be written to an Ultralight/NTAG card.")
                out += Risk(false, "User pages are written; UID pages and locked pages are skipped or reported.")
                if (writeConfig) out += Risk(false, "WARNING: lock and configuration bytes are one-time-programmable. Setting them wrongly is permanent and can make the card unusable.")
            }
        } else {
            val size = payloadBytes?.size ?: 0
            val cap = target.ndefCapacity
            if (cap > 0 && size > cap) out += Risk(true, "Out of capacity: $size bytes to write but a ${target.label} holds about $cap bytes of NDEF.")
            if (mode == WriteMode.CUSTOM) {
                val idle = records.indices.filter { stackWarning(records, it) != null }
                if (idle.isNotEmpty()) out += Risk(false, "Only Record 1 (${records[0].template.label}) runs when the tag is tapped. " +
                    idle.joinToString(", ") { "Record ${it + 1} (${records[it].template.label})" } + " will be stored but won't run.")
            }
            if (mirror != null) {
                if (target != TargetType.AUTO && target != TargetType.NTAG213 && target != TargetType.NTAG215 && target != TargetType.NTAG216)
                    out += Risk(true, "Tap-counter links need an NTAG213, NTAG215 or NTAG216.")
                out += Risk(false, "Tap counter: the chip's mirror settings (config pages) are changed so every read shows its UID and/or counter in the link. You can rewrite the tag later; the counter itself can never be reset.")
                if (batch && !numberingOn) out += Risk(false, "Each card in the batch shows its own UID and counter, so the links differ even though the data is the same.")
            }
            if (target == TargetType.MAGIC_GEN1A) out += Risk(true, "Gen1a magic cards need an external writer.")
            if (cap == 0) out += Risk(false, "Capacity will be checked against the real card when you hold it to the phone.")
            if (makeReadOnly) out += Risk(false, "WARNING: making the card read-only is permanent. It can never be rewritten.")
        }
        out += Risk(false, "Only write cards you own or are authorized to program. Access-control, payment and transit systems use protections that make copies unusable anyway.")
        return out
    }

    val blocked: Boolean get() = risks().any { it.blocking }

    fun review() {
        // Pick a compatible blank-card type automatically so the Start button is not blocked by a stale choice.
        val c = savedCard
        if (usesRawDump && c != null) {
            val mismatch = (c.isClassic && !target.isClassic) || (c.isUltralight && !target.isUltralight) ||
                (c.isClassic && c.sectors.size > 16 && target == TargetType.CLASSIC_1K) || target == TargetType.AUTO
            if (mismatch && target != TargetType.MAGIC_GEN1A) target = defaultTargetFor(c)
        } else {
            val size = payloadBytes?.size ?: 0
            if (target.ndefCapacity in 1 until size) target = TargetType.AUTO
        }
        phase = Phase.REVIEW
    }
    fun backToEdit() { phase = Phase.EDIT }

    // ---- running actions ----
    fun startWrite() {
        val keys = nfc.prefs.customKeys.value
        val opts = WriteOptions(writeConfig, writeTrailers, writeBlock0, makeReadOnly, keys)
        val label = sourceLabel()
        val fixed = ndefMessage()
        val numbered = numberingOn
        val mirrorSpec = mirror
        val card = savedCard
        val raw = usesRawDump
        val tgt = target
        begin(label, save = true) { tag ->
            // A numbered batch rebuilds the message for every card so {n} gets that card's number.
            val ndef = if (numbered) ndefMessage() else fixed
            if (raw && card != null) CardWriter.writeCard(tag, card, opts, tgt)
            else if (ndef != null) {
                if (tgt == TargetType.MAGIC_GEN1A) WriteReport(false, "Gen1a magic cards need an external writer.", emptyList(), tag.id.joinToString("") { "%02X".format(it) })
                else if (mirrorSpec != null) CardWriter.writeNdefMirrored(tag, ndef, mirrorSpec, opts.makeReadOnly)
                else CardWriter.writeNdef(tag, ndef, opts.makeReadOnly)
            } else WriteReport(false, "Nothing to write.", emptyList(), "")
        }
    }

    fun startTool(label: String, fn: (Tag) -> WriteReport) = begin(label, save = false, fn)

    fun eraseTool() { val k = nfc.prefs.customKeys.value; startTool("Erase card") { CardWriter.erase(it, k) } }
    fun formatTool() = startTool("Format as NDEF") { CardWriter.formatNdef(it) }
    fun readOnlyTool() = startTool("Make NDEF read-only") { CardWriter.makeReadOnly(it) }

    private fun begin(label: String, save: Boolean, fn: (Tag) -> WriteReport) {
        actionLabel = label; action = fn; saveAfter = save
        report = null; lastBatchReport = null; writtenCard = null; batchCount = 0
        phase = Phase.WAITING
    }

    fun onTag(tag: Tag) {
        val fn = action ?: return
        if (phase != Phase.WAITING) return
        phase = Phase.WRITING
        val logLabel = if (numberingOn && saveAfter) "$actionLabel #${numberLabel()}" else actionLabel
        viewModelScope.launch(Dispatchers.IO) {
            val r = try { fn(tag) } catch (e: Exception) { WriteReport(false, "Unexpected error: ${e.message}", emptyList(), tag.id.joinToString("") { "%02X".format(it) }) }
            runCatching { repo.logWrite(logLabel, r.targetUid, r.success, r.summary) }
            if (r.success && saveAfter) writtenCard = runCatching { TagReader.read(tag, nfc.prefs.customKeys.value) }.getOrNull()
            report = r
            if (r.success && batch && saveAfter) { batchCount++; lastBatchReport = r; phase = Phase.WAITING } else phase = Phase.RESULT
        }
    }

    fun retry() { report = null; phase = Phase.WAITING }
    fun cancel() { action = null; phase = if (mode == WriteMode.TOOLS) Phase.EDIT else Phase.REVIEW }
    fun done() { action = null; report = null; writtenCard = null; phase = Phase.EDIT }
}

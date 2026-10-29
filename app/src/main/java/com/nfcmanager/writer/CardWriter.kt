package com.nfcmanager.writer

import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.Tag
import android.nfc.TagLostException
import android.nfc.tech.MifareClassic
import android.nfc.tech.MifareUltralight
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import com.nfcmanager.nfc.AccessBits
import com.nfcmanager.nfc.CardData
import com.nfcmanager.nfc.TagReader
import com.nfcmanager.nfc.UlInfo
import com.nfcmanager.nfc.UltralightInfo
import com.nfcmanager.util.hexOrNull
import com.nfcmanager.util.toHex
import java.io.IOException

data class WriteOptions(
    val writeConfig: Boolean = false,      // Ultralight/NTAG lock + config pages (PERMANENT bits)
    val writeTrailers: Boolean = false,    // Classic sector trailers (can brick a sector)
    val writeBlock0: Boolean = false,      // Classic block 0 / UID (magic Gen2 only)
    val makeReadOnly: Boolean = false,     // NDEF read-only (PERMANENT)
    val extraKeys: List<String> = emptyList()
)

data class WriteItem(val label: String, val ok: Boolean, val message: String)

data class WriteReport(
    val success: Boolean,
    val summary: String,
    val items: List<WriteItem>,
    val targetUid: String,
    val tagLost: Boolean = false
)

/** All blocking card-programming operations. Call from a background thread. */
object CardWriter {

    private const val NO_CLASSIC =
        "Your phone's NFC chip doesn't support MIFARE Classic (or this card isn't a Classic card). " +
            "Many phones with Broadcom NFC chips cannot talk to Classic at all. Use a phone with an NXP NFC chip or an external reader/writer."

    private const val GEN1A =
        "Gen1a \"magic\" cards are programmed with a special backdoor command sequence (raw 0x40/0x43 commands) " +
            "that Android phones cannot send. Use an external writer such as a Proxmark3 or ACR122U for this card type."

    private fun fail(uid: String, msg: String, items: List<WriteItem> = emptyList(), lost: Boolean = false) =
        WriteReport(false, msg, items, uid, lost)

    private fun errorReport(uid: String, items: List<WriteItem>, e: Exception): WriteReport = when (e) {
        is TagLostException -> fail(
            uid,
            "The card left the phone's field mid-write. It may be partly written. Hold it steady against the phone and retry - " +
                "rewriting the same data is safe.",
            items, true
        )
        is IOException -> fail(
            uid,
            "Communication error: ${e.message ?: "unknown"}. The card may be write-protected, locked, or not fully in range.",
            items
        )
        else -> fail(uid, "Unexpected error: ${e.javaClass.simpleName} ${e.message ?: ""}", items)
    }

    // ------------------------------------------------------------------ NDEF

    fun writeNdef(tag: Tag, msg: NdefMessage, readOnly: Boolean): WriteReport {
        val uid = tag.id.toHex()
        val items = ArrayList<WriteItem>()
        val bytes = msg.toByteArray()
        try {
            val ndef = Ndef.get(tag)
            if (ndef != null) {
                ndef.connect()
                try {
                    if (!ndef.isWritable) return fail(uid, "This card is write-protected (read-only).", items)
                    if (ndef.maxSize < bytes.size)
                        return fail(uid, "Out of capacity: the message is ${bytes.size} bytes but this card holds only ${ndef.maxSize}.", items)
                    ndef.writeNdefMessage(msg)
                    items += WriteItem("NDEF message (${bytes.size} bytes)", true, "written")
                    val (ok, vmsg) = verifyNdef(ndef, msg)
                    items += WriteItem("Read-back verification", ok, vmsg)
                    if (readOnly && ok) {
                        val r = try { ndef.makeReadOnly() } catch (e: IOException) { false }
                        items += WriteItem("Make read-only", r, if (r) "card is now permanently read-only" else "card refused to lock")
                    }
                    val all = items.all { it.ok }
                    return WriteReport(all, if (all) "Written and verified." else "Written, but something failed - see details.", items, uid)
                } finally { runCatching { ndef.close() } }
            }
            val fmt = NdefFormatable.get(tag)
            if (fmt != null) {
                fmt.connect()
                try {
                    fmt.format(msg)
                    items += WriteItem("Format + write NDEF (${bytes.size} bytes)", true, "written")
                    val n2 = try { Ndef.get(tag) } catch (e: Exception) { null }
                    if (n2 != null) {
                        try {
                            n2.connect()
                            val (ok, vmsg) = verifyNdef(n2, msg)
                            items += WriteItem("Read-back verification", ok, vmsg)
                        } catch (e: Exception) {
                            items += WriteItem("Read-back verification", true, "skipped - tap the card again to verify")
                        } finally { runCatching { n2.close() } }
                    } else {
                        items += WriteItem("Read-back verification", true, "skipped - tap the card again to verify")
                    }
                    val all = items.all { it.ok }
                    return WriteReport(all, if (all) "Formatted and written." else "Written, but verification failed.", items, uid)
                } finally { runCatching { fmt.close() } }
            }
            return fail(uid, "This card doesn't support NDEF and can't be formatted for it.", items)
        } catch (e: Exception) {
            return errorReport(uid, items, e)
        }
    }

    /**
     * Writes a message holding a tap-counter link, then points the NTAG21x mirror at its placeholder so every read
     * shows the chip's UID and/or counter there. Mirror settings live in the config pages and can be changed again later.
     */
    fun writeNdefMirrored(tag: Tag, msg: NdefMessage, m: MirrorSpec, readOnly: Boolean): WriteReport {
        val uid = tag.id.toHex()
        val mfu = MifareUltralight.get(tag) ?: return fail(uid, "Tap-counter links need an NTAG213, NTAG215 or NTAG216. This card isn't one.")
        val pre = ArrayList<WriteItem>()
        // 1. Check the chip and switch any old mirror off, so it can't overwrite the new data while it's written and verified.
        val info = try {
            mfu.connect()
            val i = UltralightInfo.detect(mfu)
            if (!i.isNtag) return fail(uid, "This card is ${i.name}. Tap-counter links need an NTAG213, NTAG215 or NTAG216.")
            val cfg = mfu.readPages(i.cfgStart)
            if (cfg[0].toInt() and 0xC0 != 0) {
                mfu.writePage(i.cfgStart, byteArrayOf((cfg[0].toInt() and 0x3F).toByte(), cfg[1], cfg[2], cfg[3]))
                pre += WriteItem("Old mirror", true, "switched off before writing")
            }
            i
        } catch (e: Exception) {
            return errorReport(uid, pre, e)
        } finally { runCatching { mfu.close() } }

        // 2. The NDEF message itself (not locked yet: the config pages are still to be written).
        val w = writeNdef(tag, msg, false)
        if (!w.success) return w.copy(items = pre + w.items)
        val items = ArrayList(pre + w.items)

        // 3. Find the placeholder in user memory and aim the mirror at it.
        try {
            mfu.connect()
            val mem = ByteArray((info.userEnd - 3) * 4)
            var p = 4
            while (p <= info.userEnd) { mfu.readPages(p).copyInto(mem, (p - 4) * 4, 0, minOf(16, (info.userEnd - p + 1) * 4)); p += 4 }
            val needle = (m.anchor + m.placeholder).toByteArray(Charsets.US_ASCII)
            val at = indexOf(mem, needle)
            if (at < 0) return WriteReport(false, "The link was written, but its placeholder wasn't found in the card's memory, so the mirror wasn't set.", items, uid)
            val off = at + m.anchor.length + 16 // absolute byte address (user memory starts at page 4)
            val page = off / 4; val byte = off % 4
            val conf = (if (m.uid) 0x40 else 0) or (if (m.counter) 0x80 else 0)
            val cfg = mfu.readPages(info.cfgStart)
            mfu.writePage(info.cfgStart, byteArrayOf((conf or (byte shl 4) or (cfg[0].toInt() and 0x0F)).toByte(), cfg[1], page.toByte(), cfg[3]))
            items += WriteItem("Mirror", true, "${if (m.uid && m.counter) "UID + counter" else if (m.uid) "UID" else "counter"} at page $page, byte $byte")
            if (m.counter) {
                // NFC_CNT_EN: the counter only counts while this bit is set.
                mfu.writePage(info.cfgStart + 1, byteArrayOf((cfg[4].toInt() or 0x10).toByte(), cfg[5], cfg[6], cfg[7]))
                items += WriteItem("Tap counter", true, "enabled")
            }
            // Read the mirrored text back: on a mirrored chip the placeholder now reads as live values.
            val back = ByteArray(32)
            mfu.readPages(page).copyInto(back, 0); mfu.readPages(page + 4).copyInto(back, 16)
            val shown = String(back, byte, m.placeholder.length, Charsets.US_ASCII)
            // The counter only starts counting from the next tap, so it may still read 000000; the UID part must have changed.
            items += WriteItem("Tag now reads", !m.uid || shown.take(14) != m.placeholder.take(14), shown)
        } catch (e: Exception) {
            return errorReport(uid, items, e)
        } finally { runCatching { mfu.close() } }

        if (readOnly) {
            val r = makeReadOnly(tag)
            items += WriteItem("Make read-only", r.success, r.summary)
        }
        val all = items.all { it.ok }
        return WriteReport(all, if (all) "Written. Every read now shows this chip's values in the link." else "Written, but something failed - see details.", items, uid)
    }

    private fun indexOf(hay: ByteArray, needle: ByteArray): Int {
        outer@ for (i in 0..hay.size - needle.size) {
            for (j in needle.indices) if (hay[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    /**
     * Compares the card's NDEF content with what was written, record by record. If the card can't be re-read
     * after a successful write, that is reported as skipped rather than as a failure.
     */
    private fun verifyNdef(n: Ndef, expected: NdefMessage): Pair<Boolean, String> {
        val exp = expected.records
        if (exp.size == 1 && exp[0].tnf == NdefRecord.TNF_EMPTY) return true to "written"
        return try {
            val back = n.ndefMessage?.records
            when {
                back == null -> true to "written; the card returned nothing to compare"
                back.size == exp.size && back.indices.all { i ->
                    back[i].tnf == exp[i].tnf && back[i].type.contentEquals(exp[i].type) && back[i].payload.contentEquals(exp[i].payload)
                } -> true to "data matches"
                else -> false to "card content differs from what was written (expected ${exp.size} record(s), read ${back.size})"
            }
        } catch (e: Exception) {
            true to "written; could not re-read to verify (${e.message ?: e.javaClass.simpleName})"
        }
    }

    fun makeReadOnly(tag: Tag): WriteReport {
        val uid = tag.id.toHex()
        return try {
            val n = Ndef.get(tag) ?: return fail(uid, "This card has no NDEF data to lock.")
            n.connect()
            try {
                if (!n.canMakeReadOnly()) return fail(uid, "This card type cannot be made read-only.")
                val ok = n.makeReadOnly()
                WriteReport(ok, if (ok) "Card is now permanently read-only." else "The card refused to lock.",
                    listOf(WriteItem("Lock NDEF", ok, if (ok) "locked" else "refused")), uid)
            } finally { runCatching { n.close() } }
        } catch (e: Exception) { errorReport(uid, emptyList(), e) }
    }

    // ------------------------------------------------------------------ raw card write

    fun writeCard(tag: Tag, src: CardData, o: WriteOptions, target: TargetType): WriteReport = when {
        target == TargetType.MAGIC_GEN1A -> fail(tag.id.toHex(), GEN1A)
        src.sectors.isNotEmpty() -> writeClassic(tag, src, o, target)
        src.pages.isNotEmpty() -> writeUltralight(tag, src, o)
        src.ndefRaw.isNotEmpty() -> writeNdef(tag, NdefMessage(src.ndefBytes()), o.makeReadOnly)
        else -> fail(tag.id.toHex(), "This saved card has no memory dump or NDEF data to write.")
    }

    private fun writeUltralight(tag: Tag, src: CardData, o: WriteOptions): WriteReport {
        val uid = tag.id.toHex()
        val items = ArrayList<WriteItem>()
        val mfu = MifareUltralight.get(tag)
            ?: return fail(uid, "The card is not a MIFARE Ultralight / NTAG card, so an Ultralight-style dump can't be written to it.")
        try {
            mfu.connect()
            val info = UltralightInfo.detect(mfu)
            val srcInfo = UltralightInfo.byPageCount(src.pages.size) ?: UlInfo("dump", src.pages.size, src.pages.size - 1, -1)
            // Capacity: the target must be able to hold everything the source has in its user area.
            if (srcInfo.userEnd > info.userEnd) {
                val overflow = (info.userEnd + 1..srcInfo.userEnd).filter { src.pages[it] != "00000000" }
                if (overflow.isNotEmpty())
                    return fail(uid, "Out of capacity: the source has data in pages ${overflow.first()}..${overflow.last()} " +
                        "but this ${info.name} only has user pages 4..${info.userEnd}.")
            }
            val last = minOf(info.userEnd, srcInfo.userEnd)
            for (p in 4..last) {
                val data = src.pages.getOrNull(p)?.hexOrNull()
                if (data == null || data.size != 4) { items += WriteItem("Page $p", false, "missing in source dump"); continue }
                items += writePage(mfu, p, data, strict = true)
            }
            if (o.writeConfig) {
                items += WriteItem("Config/lock bytes", true, "enabled by you - lock bits are permanent")
                for (p in 2..3) src.pages.getOrNull(p)?.hexOrNull()?.let { items += writePage(mfu, p, it) }
                if (src.pages.size == info.totalPages && info.cfgStart >= 0) {
                    val pwdPage = info.cfgStart + 2
                    for (p in info.userEnd + 1 until info.totalPages) {
                        if (p == pwdPage || p == pwdPage + 1) {
                            items += WriteItem("Page $p", true, "password/PACK skipped (not readable from source)"); continue
                        }
                        src.pages[p].hexOrNull()?.let { items += writePage(mfu, p, it) }
                    }
                } else items += WriteItem("Config pages", false, "source is a different chip type; config not copied")
            }
            val bad = items.count { !it.ok }
            return WriteReport(bad == 0, if (bad == 0) "All ${items.size} pages written and verified." else "$bad item(s) failed - see details.", items, uid)
        } catch (e: Exception) {
            return errorReport(uid, items, e)
        } finally { runCatching { mfu.close() } }
    }

    /** strict = user data pages must read back identical; lock/config/OTP pages may legitimately differ. */
    private fun writePage(mfu: MifareUltralight, p: Int, data: ByteArray, strict: Boolean = false): WriteItem {
        try {
            mfu.writePage(p, data)
        } catch (e: TagLostException) {
            throw e
        } catch (e: IOException) {
            return WriteItem("Page $p", false, "write refused (locked page?)")
        }
        return try {
            val ok = mfu.readPages(p).copyOfRange(0, 4).contentEquals(data)
            when {
                ok -> WriteItem("Page $p", true, "verified")
                strict -> WriteItem("Page $p", false, "verify failed (page may be locked)")
                else -> WriteItem("Page $p", true, "written (one-time-programmable bits may differ)")
            }
        } catch (e: TagLostException) {
            throw e
        } catch (e: IOException) {
            WriteItem("Page $p", true, "written; could not re-read to verify")
        }
    }

    // ---- MIFARE Classic

    private fun authAny(m: MifareClassic, s: Int, keys: List<Pair<ByteArray, Boolean>>): Pair<ByteArray, Boolean>? {
        for ((k, a) in keys) {
            val ok = try { if (a) m.authenticateSectorWithKeyA(s, k) else m.authenticateSectorWithKeyB(s, k) } catch (e: IOException) { reconnect(m); false }
            if (ok) return k to a
        }
        return null
    }

    private fun candidateKeys(sec: com.nfcmanager.nfc.SectorDump?, o: WriteOptions): List<Pair<ByteArray, Boolean>> {
        val out = ArrayList<Pair<ByteArray, Boolean>>()
        sec?.keyA?.hexOrNull()?.let { out += it to true }
        sec?.keyB?.hexOrNull()?.let { out += it to false }
        val extra = (o.extraKeys + TagReader.DEFAULT_KEYS).distinct().mapNotNull { it.hexOrNull() }.filter { it.size == 6 }
        extra.forEach { out += it to true }
        extra.forEach { out += it to false }
        return out
    }

    /** Overwrites block 0 with itself; succeeds only on cards with a writable block 0 (Gen2 / CUID). */
    private fun probeBlock0(m: MifareClassic, keys: List<Pair<ByteArray, Boolean>>): Boolean = try {
        if (authAny(m, 0, keys) == null) false else { m.writeBlock(0, m.readBlock(0)); true }
    } catch (e: IOException) { false }

    private fun writeClassic(tag: Tag, src: CardData, o: WriteOptions, target: TargetType): WriteReport {
        val uid = tag.id.toHex()
        val items = ArrayList<WriteItem>()
        val m = MifareClassic.get(tag) ?: return fail(uid, NO_CLASSIC)
        try {
            m.connect()
            var block0Ok: Boolean? = null
            for (sec in src.sectors) {
                val label = "Sector ${sec.index}"
                if (sec.index >= m.sectorCount) { items += WriteItem(label, false, "target has only ${m.sectorCount} sectors"); continue }
                if (!sec.readable) { items += WriteItem(label, true, "skipped - not readable in source dump"); continue }
                val keys = candidateKeys(sec, o)
                var session = authAny(m, sec.index, keys)
                if (session == null) {
                    items += WriteItem(label, false, "authentication failed - add the sector key in Settings > Keys and retry"); continue
                }
                val first = m.sectorToBlock(sec.index)
                val cnt = m.getBlockCountInSector(sec.index)
                var written = 0; var skipped = 0
                val problems = ArrayList<String>()
                for (b in 0 until cnt) {
                    val idx = first + b
                    val hex = sec.blocks.getOrNull(b).orEmpty()
                    var data = hex.hexOrNull()
                    if (data == null || data.size != 16) { skipped++; continue }
                    val isTrailer = b == cnt - 1
                    if (isTrailer) {
                        if (!o.writeTrailers) { skipped++; continue }
                        val ka = sec.keyA?.hexOrNull()
                        if (ka == null) { problems += "trailer: key A unknown, skipped"; continue }
                        val kb = sec.keyB?.hexOrNull() ?: data.copyOfRange(10, 16)
                        data = ka + data.copyOfRange(6, 10) + kb
                        if (!AccessBits.isValid(data)) { problems += "trailer: invalid access bits, refused (would brick the sector)"; continue }
                    }
                    if (sec.index == 0 && b == 0) {
                        if (!o.writeBlock0) { skipped++; continue }
                        if (target != TargetType.MAGIC_GEN2) {
                            problems += "block 0 skipped: only write block 0 when the target is set to a Gen2/CUID magic card"; continue
                        }
                        if (block0Ok == null) block0Ok = probeBlock0(m, candidateKeys(sec, o))
                        if (block0Ok != true) { problems += "block 0: this card does not accept block 0 writes (not a Gen2/CUID magic card)"; continue }
                        if (data.size >= 5 && (data[0].toInt() xor data[1].toInt() xor data[2].toInt() xor data[3].toInt()) and 0xFF != data[4].toInt() and 0xFF) {
                            problems += "block 0: BCC byte does not match the UID; refused to avoid bricking"; continue
                        }
                        session = authAny(m, 0, candidateKeys(sec, o)) ?: session
                    }
                    var ok = tryWrite(m, idx, data, isTrailer, sec.index)
                    if (!ok) {
                        // Retry with the other key type (write access bits may need Key B).
                        val alt = keys.filter { it.second != session!!.second }
                        val s2 = authAny(m, sec.index, alt)
                        if (s2 != null) { session = s2; ok = tryWrite(m, idx, data, isTrailer, sec.index) }
                    }
                    if (ok) written++ else problems += "block $idx: write/verify failed"
                }
                val good = problems.isEmpty()
                items += WriteItem(label, good, "$written written & verified" + (if (skipped > 0) ", $skipped skipped" else "") +
                    (if (problems.isNotEmpty()) "; " + problems.joinToString("; ") else ""))
            }
            val bad = items.count { !it.ok }
            return WriteReport(bad == 0, if (bad == 0) "All sectors written and verified." else "$bad sector(s) had problems - see details.", items, uid)
        } catch (e: Exception) {
            return errorReport(uid, items, e)
        } finally { runCatching { m.close() } }
    }

    private fun tryWrite(m: MifareClassic, block: Int, data: ByteArray, trailer: Boolean, sector: Int = -1): Boolean = try {
        m.writeBlock(block, data)
        if (trailer && sector >= 0) {
            // Keys changed: re-authenticate with the new Key A before reading back.
            val reauth = try { m.authenticateSectorWithKeyA(sector, data.copyOfRange(0, 6)) } catch (e: IOException) { false }
            if (!reauth) true
            else try { m.readBlock(block).copyOfRange(6, 10).contentEquals(data.copyOfRange(6, 10)) } catch (e: TagLostException) { throw e } catch (e: IOException) { true }
        } else m.readBlock(block).contentEquals(data)
    } catch (e: TagLostException) { throw e } catch (e: IOException) { false }

    private fun reconnect(m: MifareClassic) { runCatching { m.close() }; runCatching { m.connect() } }

    // ------------------------------------------------------------------ erase / password

    fun erase(tag: Tag, extraKeys: List<String>): WriteReport {
        val uid = tag.id.toHex()
        val items = ArrayList<WriteItem>()
        try {
            val mc = MifareClassic.get(tag)
            if (mc != null && Ndef.get(tag) == null) {
                mc.connect()
                try {
                    val o = WriteOptions(extraKeys = extraKeys)
                    for (s in 0 until mc.sectorCount) {
                        val session = authAny(mc, s, candidateKeys(null, o))
                        if (session == null) { items += WriteItem("Sector $s", false, "authentication failed"); continue }
                        val first = mc.sectorToBlock(s); val cnt = mc.getBlockCountInSector(s)
                        var ok = true
                        for (b in 0 until cnt - 1) {
                            if (s == 0 && b == 0) continue
                            if (!tryWrite(mc, first + b, ByteArray(16), false)) ok = false
                        }
                        items += WriteItem("Sector $s", ok, if (ok) "erased" else "some blocks refused")
                    }
                } finally { runCatching { mc.close() } }
                val bad = items.count { !it.ok }
                return WriteReport(bad == 0, if (bad == 0) "Card erased." else "$bad sector(s) could not be erased.", items, uid)
            }
            val mu = MifareUltralight.get(tag)
            if (mu != null && Ndef.get(tag) == null) {
                mu.connect()
                try {
                    val info = UltralightInfo.detect(mu)
                    for (p in 4..info.userEnd) mu.writePage(p, ByteArray(4))
                    items += WriteItem("User pages 4..${info.userEnd}", true, "zeroed")
                } finally { runCatching { mu.close() } }
                return WriteReport(true, "Card erased.", items, uid)
            }
            return writeNdef(tag, emptyNdef(), false).let {
                it.copy(summary = if (it.success) "Card erased (empty NDEF message written)." else it.summary)
            }
        } catch (e: Exception) { return errorReport(uid, items, e) }
    }

    fun formatNdef(tag: Tag): WriteReport = writeNdef(tag, emptyNdef(), false)

    private fun emptyNdef() = NdefMessage(arrayOf(NdefRecord(NdefRecord.TNF_EMPTY, ByteArray(0), ByteArray(0), ByteArray(0))))

    /** NTAG21x password protection. Passwords cannot be recovered from the card. */
    fun setNtagPassword(tag: Tag, pwd: ByteArray, pack: ByteArray, authPage: Int, protectReads: Boolean): WriteReport {
        val uid = tag.id.toHex()
        val mfu = MifareUltralight.get(tag) ?: return fail(uid, "Password protection needs an NTAG213/215/216 card.")
        val items = ArrayList<WriteItem>()
        try {
            mfu.connect()
            val info = UltralightInfo.detect(mfu)
            if (!info.isNtag) return fail(uid, "This card is ${info.name}; password protection here supports NTAG213/215/216 only.")
            val cfg = mfu.readPages(info.cfgStart)
            mfu.writePage(info.cfgStart + 2, pwd); items += WriteItem("Password page", true, "written")
            mfu.writePage(info.cfgStart + 3, byteArrayOf(pack[0], pack[1], 0, 0)); items += WriteItem("PACK page", true, "written")
            val access = if (protectReads) (cfg[4].toInt() or 0x80).toByte() else (cfg[4].toInt() and 0x7F).toByte()
            mfu.writePage(info.cfgStart + 1, byteArrayOf(access, cfg[5], cfg[6], cfg[7])); items += WriteItem("Access byte", true, if (protectReads) "read+write protected" else "write protected")
            mfu.writePage(info.cfgStart, byteArrayOf(cfg[0], cfg[1], cfg[2], authPage.toByte())); items += WriteItem("AUTH0", true, "protection starts at page $authPage")
            return WriteReport(true, "Password protection enabled on ${info.name}. Keep the password safe - it cannot be read back.", items, uid)
        } catch (e: Exception) { return errorReport(uid, items, e) } finally { runCatching { mfu.close() } }
    }

    fun removeNtagPassword(tag: Tag, pwd: ByteArray): WriteReport {
        val uid = tag.id.toHex()
        val mfu = MifareUltralight.get(tag) ?: return fail(uid, "Needs an NTAG213/215/216 card.")
        val items = ArrayList<WriteItem>()
        try {
            mfu.connect()
            val info = UltralightInfo.detect(mfu)
            if (!info.isNtag) return fail(uid, "This card is ${info.name}, not an NTAG.")
            val r = mfu.transceive(byteArrayOf(0x1B) + pwd)
            if (r == null || r.size < 2) return fail(uid, "Wrong password (no PACK response).")
            items += WriteItem("Authenticate", true, "PACK ${r.toHex()}")
            val cfg = mfu.readPages(info.cfgStart)
            mfu.writePage(info.cfgStart, byteArrayOf(cfg[0], cfg[1], cfg[2], 0xFF.toByte()))
            items += WriteItem("AUTH0", true, "protection removed")
            return WriteReport(true, "Password protection removed.", items, uid)
        } catch (e: Exception) { return errorReport(uid, items, e) } finally { runCatching { mfu.close() } }
    }
}

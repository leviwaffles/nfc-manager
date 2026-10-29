package com.nfcmanager.nfc

import android.nfc.Tag
import android.nfc.tech.*
import com.nfcmanager.util.hexOrNull
import com.nfcmanager.util.toHex
import java.io.IOException

/** Reads every supported technology from a Tag into a CardData. Blocking: call from a background thread. */
object TagReader {
    val DEFAULT_KEYS = listOf(
        "FFFFFFFFFFFF", "A0A1A2A3A4A5", "D3F7D3F7D3F7", "000000000000", "B0B1B2B3B4B5",
        "4D3A99C351DD", "1A982C7E459A", "AABBCCDDEEFF", "714C5C886E97", "587EE5F9350F",
        "A0478CC39091", "533CB6C723F6", "8FD0A4F256E9", "B578F38A5C61", "89347350BD36"
    )

    /** Well-known applications probed on ISO-DEP cards. */
    val PROBE_AIDS = listOf(
        "325041592E5359532E4444463031", // PPSE
        "315041592E5359532E4444463031", // PSE
        "D2760000850101",               // NFC Forum Type 4 NDEF
        "A0000000031010", "A0000000041010", "A00000002501", "A0000000651010", "A0000001523010",
        "F0010203040506", "A000000308000010000100"
    )

    fun read(tag: Tag, extraKeys: List<String> = emptyList()): CardData {
        val uid = tag.id.toHex()
        val techs = tag.techList.map { it.substringAfterLast('.') }
        val details = LinkedHashMap<String, String>()
        val warnings = ArrayList<String>()
        var atqa = ""; var sak = ""; var hist = ""; var ats = ""
        var maxTx = 0; var timeout = 0
        var cardType = "Unknown"; var memory = 0
        var writable: Boolean? = null; var lockable: Boolean? = null
        var ndefRecords = emptyList<NdefRecordInfo>(); var ndefRaw = ""; var ndefMax = 0; var ndefType = ""
        var sectors = emptyList<SectorDump>(); var pages = emptyList<String>()
        var aids = emptyMap<String, String>()

        try {
            NfcA.get(tag)?.let { a ->
                atqa = a.atqa.toHex(); sak = "%02X".format(a.sak.toInt() and 0xFF)
                maxTx = a.maxTransceiveLength; timeout = a.timeout
                details["NfcA.atqa"] = atqa; details["NfcA.sak"] = sak
            }
            NfcB.get(tag)?.let { b ->
                details["NfcB.applicationData"] = b.applicationData.toHex()
                details["NfcB.protocolInfo"] = b.protocolInfo.toHex()
                details["NfcB.maxTransceiveLength"] = b.maxTransceiveLength.toString()
            }
            NfcF.get(tag)?.let { f ->
                details["NfcF.systemCode"] = f.systemCode.toHex()
                details["NfcF.manufacturer"] = f.manufacturer.toHex()
                details["NfcF.maxTransceiveLength"] = f.maxTransceiveLength.toString()
            }
            NfcV.get(tag)?.let { v ->
                details["NfcV.dsfId"] = "%02X".format(v.dsfId)
                details["NfcV.responseFlags"] = "%02X".format(v.responseFlags)
                details["NfcV.maxTransceiveLength"] = v.maxTransceiveLength.toString()
            }
        } catch (e: Exception) { warnings += "Basic technology info: ${e.message}" }

        // NDEF
        try {
            Ndef.get(tag)?.let { n ->
                n.connect()
                try {
                    val msg = n.ndefMessage ?: n.cachedNdefMessage
                    if (msg != null) { ndefRecords = NdefDecoder.parse(msg); ndefRaw = msg.toByteArray().toHex() }
                    ndefMax = n.maxSize; ndefType = n.type; writable = n.isWritable; lockable = n.canMakeReadOnly()
                    memory = maxOf(memory, n.maxSize)
                } finally { runCatching { n.close() } }
            }
        } catch (e: Exception) { warnings += "NDEF read: ${e.message}" }

        // MIFARE Classic
        try {
            MifareClassic.get(tag)?.let { m ->
                cardType = when (m.size) {
                    MifareClassic.SIZE_MINI -> "MIFARE Classic Mini"
                    MifareClassic.SIZE_1K -> "MIFARE Classic 1K"
                    MifareClassic.SIZE_2K -> "MIFARE Classic 2K"
                    MifareClassic.SIZE_4K -> "MIFARE Classic 4K"
                    else -> "MIFARE Classic"
                }
                memory = m.size
                details["MifareClassic.sectors"] = m.sectorCount.toString()
                details["MifareClassic.blocks"] = m.blockCount.toString()
                sectors = readClassic(m, extraKeys + DEFAULT_KEYS)
                val ok = sectors.count { it.readable }
                details["MifareClassic.readableSectors"] = "$ok / ${sectors.size}"
            }
        } catch (e: Exception) { warnings += "MIFARE Classic read: ${e.message}" }

        // Ultralight / NTAG
        try {
            MifareUltralight.get(tag)?.let { u ->
                u.connect()
                try {
                    val info = UltralightInfo.detect(u)
                    cardType = info.name; memory = info.totalPages * 4
                    val list = ArrayList<String>()
                    var p = 0
                    while (p < info.totalPages) {
                        val d = try { u.readPages(p) } catch (e: IOException) { break }
                        for (i in 0 until 4) if (p + i < info.totalPages) list += d.copyOfRange(i * 4, i * 4 + 4).toHex()
                        p += 4
                    }
                    pages = list
                    details["MifareUltralight.pagesRead"] = "${list.size} / ${info.totalPages}"
                    if (info.cfgStart >= 0) details["MifareUltralight.configStartPage"] = info.cfgStart.toString()
                    maxTx = maxOf(maxTx, u.maxTransceiveLength)
                } finally { runCatching { u.close() } }
            }
        } catch (e: Exception) { warnings += "Ultralight read: ${e.message}" }

        // ISO-DEP
        var isoHist = ""
        try {
            IsoDep.get(tag)?.let { d ->
                isoHist = (d.historicalBytes ?: ByteArray(0)).toHex()
                ats = (d.hiLayerResponse ?: ByteArray(0)).toHex()
                if (cardType == "Unknown") cardType = "ISO-DEP (ISO 14443-4) card"
                d.connect()
                try {
                    d.timeout = 3000
                    timeout = d.timeout
                    maxTx = maxOf(maxTx, d.maxTransceiveLength)
                    details["IsoDep.extendedLengthSupported"] = d.isExtendedLengthApduSupported.toString()
                    aids = probeAids(d)
                } finally { runCatching { d.close() } }
            }
        } catch (e: Exception) { warnings += "ISO-DEP read: ${e.message}" }
        hist = isoHist

        if (cardType == "Unknown") {
            cardType = when {
                NfcV.get(tag) != null -> "ISO 15693 (NfcV) tag"
                NfcF.get(tag) != null -> "FeliCa (NfcF) tag"
                NfcB.get(tag) != null -> "ISO 14443-B (NfcB) tag"
                NfcA.get(tag) != null -> "ISO 14443-A (NfcA) tag"
                else -> "Unknown"
            }
        }
        if (warnings.isNotEmpty()) details["warnings"] = warnings.joinToString("; ")

        return CardData(
            uid = uid, techList = techs, cardType = cardType, manufacturer = Manufacturer.guess(uid),
            atqa = atqa, sak = sak, ats = ats, historicalBytes = hist, memorySize = memory,
            writable = writable, lockable = lockable, sectors = sectors, pages = pages,
            ndef = ndefRecords, ndefRaw = ndefRaw, ndefMaxSize = ndefMax, ndefType = ndefType,
            isoDepAids = aids, maxTransceive = maxTx, timeoutMs = timeout, techDetails = details
        )
    }

    private fun probeAids(d: IsoDep): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (aid in PROBE_AIDS) {
            try {
                val b = aid.hexOrNull() ?: continue
                val cmd = byteArrayOf(0x00, 0xA4.toByte(), 0x04, 0x00, b.size.toByte()) + b + byteArrayOf(0x00)
                val r = d.transceive(cmd)
                if (r.size >= 2 && r[r.size - 2] == 0x90.toByte() && r[r.size - 1] == 0x00.toByte()) out[aid] = r.toHex()
            } catch (e: IOException) {
                if (!d.isConnected) break
            }
        }
        return out
    }

    private fun tryAuth(m: MifareClassic, s: Int, key: ByteArray, a: Boolean): Boolean = try {
        if (a) m.authenticateSectorWithKeyA(s, key) else m.authenticateSectorWithKeyB(s, key)
    } catch (e: IOException) { runCatching { m.close() }; runCatching { m.connect() }; false }

    private fun readClassic(m: MifareClassic, keyHexes: List<String>): List<SectorDump> {
        val keys = keyHexes.distinct().mapNotNull { it.hexOrNull() }.filter { it.size == 6 }
        val out = ArrayList<SectorDump>()
        m.connect()
        try {
            for (s in 0 until m.sectorCount) {
                var ka: ByteArray? = null; var kb: ByteArray? = null
                for (k in keys) if (tryAuth(m, s, k, true)) { ka = k; break }
                for (k in keys) if (tryAuth(m, s, k, false)) { kb = k; break }
                val authed = when {
                    ka != null -> tryAuth(m, s, ka, true)
                    kb != null -> tryAuth(m, s, kb, false)
                    else -> false
                }
                val first = m.sectorToBlock(s); val cnt = m.getBlockCountInSector(s)
                val blocks = ArrayList<String>()
                for (b in 0 until cnt) {
                    var hex = if (authed) try { m.readBlock(first + b).toHex() } catch (e: IOException) { "" } else ""
                    if (b == cnt - 1 && hex.length == 32) {
                        // Key A always reads back as zeros; restore known keys so the dump is complete.
                        if (ka != null) hex = ka.toHex() + hex.substring(12)
                        if (kb != null && hex.substring(20) == "000000000000") hex = hex.substring(0, 20) + kb.toHex()
                    }
                    blocks += hex
                }
                out += SectorDump(s, blocks, ka?.toHex(), kb?.toHex())
            }
        } finally { runCatching { m.close() } }
        return out
    }
}

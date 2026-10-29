package com.nfcmanager.importers

import com.nfcmanager.nfc.CardData
import com.nfcmanager.nfc.NdefDecoder
import com.nfcmanager.nfc.SectorDump
import com.nfcmanager.nfc.UltralightInfo
import com.nfcmanager.nfc.Manufacturer
import com.nfcmanager.util.hexOrNull
import com.nfcmanager.util.toHex

/** Card type the user picks when a raw dump can't be identified. */
enum class RawType(val label: String) {
    CLASSIC_MINI("MIFARE Classic Mini (320 B)"), CLASSIC_1K("MIFARE Classic 1K (1024 B)"),
    CLASSIC_2K("MIFARE Classic 2K (2048 B)"), CLASSIC_4K("MIFARE Classic 4K (4096 B)"),
    ULTRALIGHT("MIFARE Ultralight (64 B)"), NTAG213("NTAG213 (180 B)"), NTAG215("NTAG215 (540 B)"),
    NTAG216("NTAG216 (924 B)"), NDEF_MESSAGE("Raw NDEF message")
}

sealed interface ImportResult {
    data class Ok(val cards: List<CardData>) : ImportResult
    data class NeedsType(val reason: String, val guess: RawType?) : ImportResult
    data class Failed(val reason: String) : ImportResult
}

/** One parser per external format; all converge on CardData. */
interface CardImporter {
    val id: String
    val label: String
    fun matches(name: String, text: String?, bytes: ByteArray): Boolean
    fun parse(name: String, bytes: ByteArray, rawType: RawType?): ImportResult
}

object CardBuilder {
    private fun classicName(blocks: Int) = when (blocks) {
        20 -> "MIFARE Classic Mini"; 64 -> "MIFARE Classic 1K"; 128 -> "MIFARE Classic 2K"; 256 -> "MIFARE Classic 4K"
        else -> "MIFARE Classic"
    }

    /** blocks: hex per block ("" = unknown). Groups into sectors and pulls keys from trailers. */
    fun classic(uid: String, atqa: String, sak: String, blocks: List<String>, source: String): CardData {
        val sectors = ArrayList<SectorDump>()
        var i = 0; var s = 0
        while (i < blocks.size) {
            val cnt = if (s < 32) 4 else 16
            val slice = List(cnt) { blocks.getOrElse(i + it) { "" } }
            val tr = slice.last()
            val ka = if (tr.length == 32 && !tr.startsWith("?")) tr.substring(0, 12) else null
            val kb = if (tr.length == 32) tr.substring(20) else null
            sectors += SectorDump(s, slice, ka, kb)
            i += cnt; s++
        }
        val u = uid.ifEmpty { blocks.firstOrNull()?.takeIf { it.length == 32 }?.substring(0, 8) ?: "" }
        return CardData(
            uid = u, techList = listOf("NfcA", "MifareClassic"), cardType = classicName(blocks.size),
            manufacturer = Manufacturer.guess(u), atqa = atqa, sak = sak, memorySize = blocks.size * 16,
            sectors = sectors, source = source
        )
    }

    fun ultralight(uid: String, atqa: String, sak: String, pages: List<String>, typeName: String?, source: String): CardData {
        val info = UltralightInfo.byPageCount(pages.size)
        val u = uid.ifEmpty { if (pages.size >= 2 && pages[0].length == 8 && pages[1].length == 8) pages[0].substring(0, 6) + pages[1] else "" }
        return CardData(
            uid = u, techList = listOf("NfcA", "MifareUltralight", "Ndef"), cardType = typeName ?: info?.name ?: "MIFARE Ultralight / NTAG",
            manufacturer = Manufacturer.guess(u), atqa = atqa, sak = sak, memorySize = pages.size * 4,
            pages = pages, source = source
        )
    }

    fun ndef(uid: String, msg: ByteArray, source: String): CardData? = try {
        val m = android.nfc.NdefMessage(msg)
        CardData(uid = uid, techList = listOf("Ndef"), cardType = "NDEF message", ndef = NdefDecoder.parse(m),
            ndefRaw = msg.toByteArray().toHex(), source = source)
    } catch (e: Exception) { null }

    private fun ByteArray.toByteArray() = this
}

object Importers {
    private val all: List<CardImporter> = listOf(
        AppJsonImporter, FlipperImporter, MctImporter, ProxmarkJsonImporter, NfcToolsImporter, ProxmarkEmlImporter, RawImporter
    )

    fun detect(name: String, bytes: ByteArray): CardImporter? {
        val text = if (looksText(bytes)) String(bytes, Charsets.UTF_8) else null
        return all.firstOrNull { it.matches(name, text, bytes) }
    }

    fun parse(name: String, bytes: ByteArray, rawType: RawType? = null): Pair<String, ImportResult> {
        val imp = if (rawType != null) RawImporter else detect(name, bytes)
            ?: return "Unknown" to ImportResult.Failed("Unrecognised file format")
        return imp.label to try { imp.parse(name, bytes, rawType) } catch (e: Exception) {
            ImportResult.Failed("File is corrupt or malformed (${e.message ?: e.javaClass.simpleName})")
        }
    }

    /** Pasted hex text. */
    fun parseHex(text: String, type: RawType): ImportResult {
        val b = text.hexOrNull() ?: return ImportResult.Failed("That doesn't look like valid hex")
        return try {
            RawImporter.parse("pasted.hex", b, type)
        } catch (e: Exception) {
            ImportResult.Failed(e.message ?: "Could not parse hex")
        }
    }

    private fun looksText(b: ByteArray): Boolean {
        val n = minOf(b.size, 512)
        for (i in 0 until n) { val c = b[i].toInt() and 0xFF; if (c == 0 || (c < 9) || (c in 14..31)) return false }
        return true
    }
}

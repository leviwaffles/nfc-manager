package com.nfcmanager.importers

import com.nfcmanager.nfc.CardData

/** Flipper Zero .nfc: Mifare Classic (block dump) and Ultralight/NTAG (page dump). */
object FlipperImporter : CardImporter {
    override val id = "flipper"
    override val label = "Flipper Zero .nfc"

    override fun matches(name: String, text: String?, bytes: ByteArray) =
        text != null && text.trimStart().startsWith("Filetype: Flipper NFC")

    override fun parse(name: String, bytes: ByteArray, rawType: RawType?): ImportResult {
        val text = String(bytes, Charsets.UTF_8)
        val kv = LinkedHashMap<String, String>()
        val blocks = sortedMapOf<Int, String>()
        val pages = sortedMapOf<Int, String>()
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val i = line.indexOf(':'); if (i < 0) continue
            val k = line.substring(0, i).trim(); val v = line.substring(i + 1).trim()
            when {
                k.startsWith("Block ") -> k.removePrefix("Block ").toIntOrNull()?.let { blocks[it] = normalize(v) }
                k.startsWith("Page ") && !k.startsWith("Pages") -> k.removePrefix("Page ").toIntOrNull()?.let { pages[it] = normalize(v) }
                else -> kv[k] = v
            }
        }
        val device = kv["Device type"] ?: ""
        val uid = (kv["UID"] ?: "").replace(" ", "").uppercase()
        val atqa = (kv["ATQA"] ?: "").replace(" ", "").uppercase()
        val sak = (kv["SAK"] ?: "").replace(" ", "").uppercase()
        return when {
            blocks.isNotEmpty() -> {
                val max = blocks.lastKey()
                val list = List(max + 1) { blocks[it] ?: "" }
                ImportResult.Ok(listOf(CardBuilder.classic(uid, atqa, sak, list, "import:flipper")))
            }
            pages.isNotEmpty() -> {
                val list = List(pages.lastKey() + 1) { pages[it] ?: "" }
                ImportResult.Ok(listOf(CardBuilder.ultralight(uid, atqa, sak, list, device.takeIf { it.isNotBlank() && !it.contains("Classic") }, "import:flipper")))
            }
            uid.isNotEmpty() -> ImportResult.Ok(listOf(CardData(uid = uid, techList = listOf("NfcA"), cardType = device.ifBlank { "UID only" },
                atqa = atqa, sak = sak, source = "import:flipper")))
            else -> ImportResult.Failed("No blocks, pages or UID found in this .nfc file")
        }
    }

    /** "04 AB ?? CD" -> "04AB" (unknown bytes make the whole block unknown). */
    private fun normalize(v: String): String {
        val s = v.replace(" ", "").uppercase()
        return if (s.contains('?')) "" else s
    }
}

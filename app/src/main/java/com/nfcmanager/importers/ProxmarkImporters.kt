package com.nfcmanager.importers

import org.json.JSONObject

/** Proxmark3 JSON dumps ("Card" + "blocks" objects). */
object ProxmarkJsonImporter : CardImporter {
    override val id = "pm3json"
    override val label = "Proxmark3 .json"

    override fun matches(name: String, text: String?, bytes: ByteArray) =
        text != null && text.trimStart().startsWith("{") && text.contains("\"blocks\"") && text.contains("\"Card\"")

    override fun parse(name: String, bytes: ByteArray, rawType: RawType?): ImportResult {
        val o = JSONObject(String(bytes, Charsets.UTF_8))
        val card = o.optJSONObject("Card") ?: return ImportResult.Failed("Missing Card object")
        val b = o.optJSONObject("blocks") ?: return ImportResult.Failed("Missing blocks object")
        val idx = b.keys().asSequence().mapNotNull { it.toIntOrNull() }.sorted().toList()
        if (idx.isEmpty()) return ImportResult.Failed("No blocks in file")
        val list = List(idx.last() + 1) { b.optString(it.toString()).uppercase() }
        val uid = card.optString("UID").replace(" ", "").uppercase()
        val atqa = card.optString("ATQA").replace(" ", "").uppercase()
        val sak = card.optString("SAK").replace(" ", "").uppercase()
        val len = list.firstOrNull { it.isNotEmpty() }?.length ?: 0
        return when (len) {
            32 -> ImportResult.Ok(listOf(CardBuilder.classic(uid, atqa, sak, list.map { if (it.contains('?')) "" else it }, "import:pm3json")))
            8 -> ImportResult.Ok(listOf(CardBuilder.ultralight(uid, atqa, sak, list, null, "import:pm3json")))
            else -> ImportResult.Failed("Unrecognised block length $len")
        }
    }
}

/** Proxmark3 .eml: one hex line per block (32 chars, Classic) or per page (8 chars, Ultralight). */
object ProxmarkEmlImporter : CardImporter {
    override val id = "pm3eml"
    override val label = "Proxmark3 .eml"

    override fun matches(name: String, text: String?, bytes: ByteArray): Boolean {
        if (text == null) return false
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        return lines.isNotEmpty() && (name.endsWith(".eml", true) ||
            lines.all { it.matches(Regex("[0-9A-Fa-f]{32}")) } || lines.all { it.matches(Regex("[0-9A-Fa-f]{8}")) })
    }

    override fun parse(name: String, bytes: ByteArray, rawType: RawType?): ImportResult {
        val lines = String(bytes, Charsets.UTF_8).lines().map { it.trim().uppercase() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return ImportResult.Failed("Empty file")
        return when {
            lines.all { it.matches(Regex("[0-9A-F]{32}")) } -> {
                if (lines.size !in listOf(20, 64, 128, 256)) ImportResult.Failed("Block count ${lines.size} doesn't match a Classic card")
                else ImportResult.Ok(listOf(CardBuilder.classic("", "", "", lines, "import:pm3eml")))
            }
            lines.all { it.matches(Regex("[0-9A-F]{8}")) } -> ImportResult.Ok(listOf(CardBuilder.ultralight("", "", "", lines, null, "import:pm3eml")))
            else -> ImportResult.Failed("Lines are not uniform 32-digit (Classic) or 8-digit (Ultralight) hex")
        }
    }
}

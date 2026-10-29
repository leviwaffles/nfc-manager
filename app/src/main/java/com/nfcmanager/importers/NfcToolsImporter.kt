package com.nfcmanager.importers

import com.nfcmanager.nfc.CardData
import com.nfcmanager.nfc.Manufacturer
import com.nfcmanager.util.hexOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * Best-effort importer for NFC Tools (.nfa) and NFC TagInfo style JSON exports. These formats are not publicly
 * specified, so this looks for a UID, a tag type, and any memory/NDEF data by common key names.
 */
object NfcToolsImporter : CardImporter {
    override val id = "nfctools"
    override val label = "NFC Tools / TagInfo (.nfa / .json)"

    override fun matches(name: String, text: String?, bytes: ByteArray) =
        text != null && (name.endsWith(".nfa", true) || (name.endsWith(".json", true) && text.trimStart().startsWith("{") ||
            name.endsWith(".json", true) && text.trimStart().startsWith("[")))

    private fun find(o: Any?, keys: Set<String>): String? {
        when (o) {
            is JSONObject -> {
                for (k in o.keys()) {
                    if (k.lowercase() in keys && o.opt(k) is String) return o.getString(k)
                    find(o.opt(k), keys)?.let { return it }
                }
            }
            is JSONArray -> for (i in 0 until o.length()) find(o.opt(i), keys)?.let { return it }
        }
        return null
    }

    override fun parse(name: String, bytes: ByteArray, rawType: RawType?): ImportResult {
        val text = String(bytes, Charsets.UTF_8).trim()
        val root: Any = if (text.startsWith("[")) JSONArray(text) else JSONObject(text)
        val uid = find(root, setOf("uid", "id", "serial", "serialnumber"))?.replace(" ", "")?.replace(":", "")?.uppercase()
        if (uid.isNullOrEmpty() || uid.hexOrNull() == null) return ImportResult.NeedsType("No UID found in this JSON; pick the tag type to import raw data instead.", null)
        val type = find(root, setOf("type", "tagtype", "tag_type", "name", "chip")) ?: "Imported tag"
        val atqa = find(root, setOf("atqa"))?.replace(" ", "")?.uppercase() ?: ""
        val sak = find(root, setOf("sak"))?.replace(" ", "")?.uppercase() ?: ""
        // Any array of hex strings named pages/blocks/memory becomes the memory dump.
        var pages: List<String>? = null; var blocks: List<String>? = null
        fun scan(o: Any?) {
            when (o) {
                is JSONObject -> for (k in o.keys()) {
                    val v = o.opt(k)
                    if (v is JSONArray && v.length() > 0 && (0 until v.length()).all { v.opt(it) is String }) {
                        val l = (0 until v.length()).map { v.getString(it).replace(" ", "").uppercase() }
                        if (l.all { it.length == 8 }) pages = l else if (l.all { it.length == 32 }) blocks = l
                    } else scan(v)
                }
                is JSONArray -> for (i in 0 until o.length()) scan(o.opt(i))
            }
        }
        scan(root)
        val card: CardData = when {
            blocks != null -> CardBuilder.classic(uid, atqa, sak, blocks!!, "import:nfctools")
            pages != null -> CardBuilder.ultralight(uid, atqa, sak, pages!!, null, "import:nfctools")
            else -> CardData(uid = uid, techList = listOf("NfcA"), cardType = type, manufacturer = Manufacturer.guess(uid),
                atqa = atqa, sak = sak, source = "import:nfctools")
        }
        return ImportResult.Ok(listOf(card))
    }
}

package com.nfcmanager.nfc

import com.nfcmanager.util.hexOrNull
import org.json.JSONArray
import org.json.JSONObject

internal fun JSONObject.optNullable(k: String): String? = if (has(k) && !isNull(k)) getString(k) else null

/** One parsed NDEF record. */
data class NdefRecordInfo(
    val tnf: Int, val type: String, val typeHex: String,
    val payloadHex: String, val decoded: String, val id: String
) {
    fun toJson(): JSONObject = JSONObject().put("tnf", tnf).put("type", type).put("typeHex", typeHex)
        .put("payload", payloadHex).put("decoded", decoded).put("id", id)

    companion object {
        fun fromJson(o: JSONObject) = NdefRecordInfo(
            o.optInt("tnf"), o.optString("type"), o.optString("typeHex"),
            o.optString("payload"), o.optString("decoded"), o.optString("id")
        )
    }
}

/** One MIFARE Classic sector. blocks are hex strings ("" = could not be read). */
data class SectorDump(val index: Int, val blocks: List<String>, val keyA: String?, val keyB: String?) {
    val readable: Boolean get() = blocks.any { it.isNotEmpty() }

    fun toJson(): JSONObject = JSONObject().put("index", index).put("blocks", JSONArray(blocks))
        .put("keyA", keyA ?: JSONObject.NULL).put("keyB", keyB ?: JSONObject.NULL)

    companion object {
        fun fromJson(o: JSONObject): SectorDump {
            val a = o.optJSONArray("blocks") ?: JSONArray()
            return SectorDump(o.optInt("index"), List(a.length()) { a.getString(it) }, o.optNullable("keyA"), o.optNullable("keyB"))
        }
    }
}

/** Everything captured from a card. This is the single internal model used by scan, import, export, write. */
data class CardData(
    val uid: String,
    val techList: List<String> = emptyList(),
    val cardType: String = "Unknown",
    val manufacturer: String = "",
    val atqa: String = "",
    val sak: String = "",
    val ats: String = "",
    val historicalBytes: String = "",
    val memorySize: Int = 0,
    val writable: Boolean? = null,
    val lockable: Boolean? = null,
    val sectors: List<SectorDump> = emptyList(),
    val pages: List<String> = emptyList(),
    val ndef: List<NdefRecordInfo> = emptyList(),
    val ndefRaw: String = "",
    val ndefMaxSize: Int = 0,
    val ndefType: String = "",
    val isoDepAids: Map<String, String> = emptyMap(),   // AID hex -> recorded SELECT response hex
    val maxTransceive: Int = 0,
    val timeoutMs: Int = 0,
    val techDetails: Map<String, String> = emptyMap(),
    val scannedAt: Long = System.currentTimeMillis(),
    val source: String = "scan"
) {
    val isClassic: Boolean get() = sectors.isNotEmpty()
    val isUltralight: Boolean get() = pages.isNotEmpty()

    fun ndefBytes(): ByteArray = ndefRaw.hexOrNull() ?: ByteArray(0)

    val sizeBytes: Int
        get() = sectors.sumOf { s -> s.blocks.sumOf { it.length / 2 } } + pages.size * 4 + ndefRaw.length / 2

    /** HCE can only replay ISO-DEP application responses or present an NDEF Type 4 tag. */
    val emulatable: Boolean get() = isoDepAids.isNotEmpty() || ndefRaw.isNotEmpty()

    val emulationNote: String
        get() = when {
            isoDepAids.isNotEmpty() ->
                "Emulatable: the phone can answer SELECT for ${isoDepAids.size} recorded ISO-DEP application(s). " +
                    "This replays static responses only, so it will not work with payment, transit or access-control " +
                    "systems that use live cryptography."
            ndefRaw.isNotEmpty() ->
                "Emulatable as an NFC Forum Type 4 NDEF tag (read-only). Readers see this card's NDEF message, not its UID."
            isClassic ->
                "Read/view only. Android's Host Card Emulation cannot emulate MIFARE Classic or present a custom UID without root. " +
                    "You can still view, export, or write this dump to a compatible blank card."
            else ->
                "Read/view only. No NDEF data or ISO-DEP applications were captured, so there is nothing Android can emulate."
        }

    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("uid", uid).put("techList", JSONArray(techList)).put("cardType", cardType)
            .put("manufacturer", manufacturer).put("atqa", atqa).put("sak", sak).put("ats", ats)
            .put("historicalBytes", historicalBytes).put("memorySize", memorySize)
            .put("writable", writable ?: JSONObject.NULL).put("lockable", lockable ?: JSONObject.NULL)
            .put("sectors", JSONArray().also { a -> sectors.forEach { a.put(it.toJson()) } })
            .put("pages", JSONArray(pages))
            .put("ndef", JSONArray().also { a -> ndef.forEach { a.put(it.toJson()) } })
            .put("ndefRaw", ndefRaw).put("ndefMaxSize", ndefMaxSize).put("ndefType", ndefType)
            .put("isoDepAids", JSONObject().also { j -> isoDepAids.forEach { (k, v) -> j.put(k, v) } })
            .put("maxTransceive", maxTransceive).put("timeoutMs", timeoutMs)
            .put("techDetails", JSONObject().also { j -> techDetails.forEach { (k, v) -> j.put(k, v) } })
            .put("scannedAt", scannedAt).put("source", source)
        return o
    }

    companion object {
        private fun strList(a: JSONArray?): List<String> = if (a == null) emptyList() else List(a.length()) { a.getString(it) }
        private fun strMap(o: JSONObject?): Map<String, String> {
            if (o == null) return emptyMap()
            val m = LinkedHashMap<String, String>()
            o.keys().forEach { m[it] = o.optString(it) }
            return m
        }

        fun fromJson(o: JSONObject): CardData {
            val sec = o.optJSONArray("sectors")
            val nd = o.optJSONArray("ndef")
            return CardData(
                uid = o.optString("uid"),
                techList = strList(o.optJSONArray("techList")),
                cardType = o.optString("cardType", "Unknown"),
                manufacturer = o.optString("manufacturer"),
                atqa = o.optString("atqa"), sak = o.optString("sak"), ats = o.optString("ats"),
                historicalBytes = o.optString("historicalBytes"),
                memorySize = o.optInt("memorySize"),
                writable = if (o.isNull("writable")) null else o.optBoolean("writable"),
                lockable = if (o.isNull("lockable")) null else o.optBoolean("lockable"),
                sectors = if (sec == null) emptyList() else List(sec.length()) { SectorDump.fromJson(sec.getJSONObject(it)) },
                pages = strList(o.optJSONArray("pages")),
                ndef = if (nd == null) emptyList() else List(nd.length()) { NdefRecordInfo.fromJson(nd.getJSONObject(it)) },
                ndefRaw = o.optString("ndefRaw"), ndefMaxSize = o.optInt("ndefMaxSize"), ndefType = o.optString("ndefType"),
                isoDepAids = strMap(o.optJSONObject("isoDepAids")),
                maxTransceive = o.optInt("maxTransceive"), timeoutMs = o.optInt("timeoutMs"),
                techDetails = strMap(o.optJSONObject("techDetails")),
                scannedAt = o.optLong("scannedAt", System.currentTimeMillis()),
                source = o.optString("source", "scan")
            )
        }

        fun fromJsonString(s: String): CardData = fromJson(JSONObject(s))
    }
}

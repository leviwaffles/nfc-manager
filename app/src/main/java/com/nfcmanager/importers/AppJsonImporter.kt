package com.nfcmanager.importers

import com.nfcmanager.nfc.CardData
import org.json.JSONObject

/** This app's own JSON exports: a single {"name","card"} object or a combined {"cards":[...]} file. */
object AppJsonImporter : CardImporter {
    override val id = "appjson"
    override val label = "NFC Card Manager JSON"

    override fun matches(name: String, text: String?, bytes: ByteArray) =
        text != null && text.trimStart().startsWith("{") && (text.contains("\"NfcCardManager\"") || (text.contains("\"card\"") && text.contains("\"uid\"")))

    override fun parse(name: String, bytes: ByteArray, rawType: RawType?): ImportResult {
        val o = JSONObject(String(bytes, Charsets.UTF_8))
        val arr = o.optJSONArray("cards")
        val cards = ArrayList<CardData>()
        if (arr != null) for (i in 0 until arr.length()) cards += CardData.fromJson(arr.getJSONObject(i).getJSONObject("card"))
        else if (o.has("card")) cards += CardData.fromJson(o.getJSONObject("card"))
        return if (cards.isEmpty()) ImportResult.Failed("No cards found in this JSON file") else ImportResult.Ok(cards)
    }
}

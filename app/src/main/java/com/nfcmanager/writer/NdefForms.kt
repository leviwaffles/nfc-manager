package com.nfcmanager.writer

import android.net.Uri
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import com.nfcmanager.nfc.CardData
import com.nfcmanager.util.hexOrNull
import com.nfcmanager.util.toHex
import org.json.JSONArray
import org.json.JSONObject
import java.time.format.DateTimeFormatter

/** Turns NDEF records back into Custom data forms, and stores forms as JSON. */
object NdefForms {

    /** Drafts for every record that maps to a template, plus a note for each that doesn't. */
    fun fromCard(card: CardData): Pair<List<RecordDraft>, List<String>> {
        val drafts = ArrayList<RecordDraft>()
        val notes = ArrayList<String>()
        card.ndef.forEachIndexed { i, r ->
            val rec = runCatching {
                NdefRecord(r.tnf.toShort(), r.typeHex.hexOrNull() ?: ByteArray(0), r.id.hexOrNull() ?: ByteArray(0), r.payloadHex.hexOrNull() ?: ByteArray(0))
            }.getOrNull()
            val d = rec?.let { runCatching { fromRecord(it) }.getOrNull() }
            if (d != null) drafts += d else if (r.tnf != NdefRecord.TNF_EMPTY.toInt()) notes += "Record ${i + 1} (${r.type.ifEmpty { "TNF ${r.tnf}" }}) has no matching template and was left out."
        }
        return drafts to notes
    }

    fun fromRecord(r: NdefRecord): RecordDraft? {
        val type = String(r.type, Charsets.US_ASCII)
        return when (r.tnf) {
            NdefRecord.TNF_WELL_KNOWN -> when {
                r.type.contentEquals(NdefRecord.RTD_URI) -> r.toUri()?.let { fromUri(it.toString()) }
                r.type.contentEquals(NdefRecord.RTD_TEXT) -> text(r.payload)?.let { (lang, t) -> RecordDraft(TemplateType.TEXT, mapOf("text" to t, "lang" to lang)) }
                r.type.contentEquals(NdefRecord.RTD_SMART_POSTER) -> {
                    val inner = NdefMessage(r.payload).records
                    val url = inner.firstOrNull { it.tnf == NdefRecord.TNF_WELL_KNOWN && it.type.contentEquals(NdefRecord.RTD_URI) }?.toUri()?.toString() ?: return null
                    val title = inner.firstOrNull { it.tnf == NdefRecord.TNF_WELL_KNOWN && it.type.contentEquals(NdefRecord.RTD_TEXT) }?.let { text(it.payload)?.second } ?: ""
                    RecordDraft(TemplateType.SMART_POSTER, mapOf("url" to url, "title" to title))
                }
                else -> null
            }
            NdefRecord.TNF_ABSOLUTE_URI -> fromUri(type)
            NdefRecord.TNF_EXTERNAL_TYPE -> if (type == "android.com:pkg") RecordDraft(TemplateType.APP, mapOf("pkg" to String(r.payload))) else null
            NdefRecord.TNF_MIME_MEDIA -> when (type.lowercase()) {
                "application/vnd.wfa.wsc" -> wifi(r.payload)
                "text/vcard", "text/x-vcard" -> vcard(String(r.payload))
                "text/calendar" -> calendar(String(r.payload))
                "application/vnd.bluetooth.ep.oob" -> bluetooth(r.payload)
                else -> {
                    val s = runCatching { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(r.payload)).toString() }.getOrNull()
                    val printable = s != null && s.all { !it.isISOControl() || it == '\n' || it == '\r' || it == '\t' }
                    RecordDraft(TemplateType.MIME, mapOf("mime" to type, "payload" to if (printable) s!! else "0x" + r.payload.toHex()))
                }
            }
            else -> null
        }
    }

    /** Recognizes the link-style templates so a WhatsApp or review link edits as one. */
    fun fromUri(u: String): RecordDraft {
        val uri = Uri.parse(u)
        val scheme = uri.scheme?.lowercase() ?: ""
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: ""
        val path = uri.pathSegments
        fun q(k: String) = runCatching { uri.getQueryParameter(k) }.getOrNull() ?: ""
        fun opaque() = u.substringAfter(':').substringBefore('?')
        fun opaqueQuery(k: String) = u.substringAfter('?', "").split('&').firstOrNull { it.startsWith("$k=") }?.substringAfter('=')?.let(Uri::decode) ?: ""
        return when {
            scheme == "tel" -> RecordDraft(TemplateType.PHONE, mapOf("phone" to opaque()))
            scheme == "sms" || scheme == "smsto" -> RecordDraft(TemplateType.SMS, mapOf("phone" to opaque(), "body" to opaqueQuery("body")))
            scheme == "mailto" -> RecordDraft(TemplateType.EMAIL, mapOf("to" to Uri.decode(opaque()), "cc" to opaqueQuery("cc"), "subject" to opaqueQuery("subject"), "body" to opaqueQuery("body")))
            scheme == "geo" -> {
                val (lat, lon) = opaque().split(',').let { it.getOrElse(0) { "" } to it.getOrElse(1) { "" } }
                val label = opaqueQuery("q").substringAfter('(', "").removeSuffix(")")
                RecordDraft(TemplateType.GEO, mapOf("lat" to lat, "lon" to lon, "label" to label))
            }
            host == "wa.me" && path.size == 1 -> RecordDraft(TemplateType.WHATSAPP, mapOf("phone" to "+" + path[0], "text" to q("text")))
            host == "google.com" && path.take(2) == listOf("maps", "dir") && q("destination").isNotEmpty() ->
                RecordDraft(TemplateType.DIRECTIONS, mapOf("dest" to q("destination"), "mode" to q("travelmode").ifEmpty { "driving" }))
            host == "search.google.com" && q("placeid").isNotEmpty() -> RecordDraft(TemplateType.REVIEW, mapOf("place" to q("placeid")))
            host == "paypal.me" && path.isNotEmpty() -> RecordDraft(TemplateType.PAYMENT, mapOf("service" to "paypal", "user" to path[0], "amount" to path.getOrElse(1) { "" }))
            host == "account.venmo.com" && path.size == 2 && path[0] == "u" -> RecordDraft(TemplateType.PAYMENT, mapOf("service" to "venmo", "user" to path[1]))
            host == "cash.app" && path.isNotEmpty() -> RecordDraft(TemplateType.PAYMENT, mapOf("service" to "cashapp", "user" to path[0].removePrefix("$"), "amount" to path.getOrElse(1) { "" }))
            else -> social(host, path) ?: RecordDraft(TemplateType.LINK, mapOf("url" to u))
        }
    }

    private fun social(host: String, path: List<String>): RecordDraft? {
        fun d(n: String, user: String) = RecordDraft(TemplateType.SOCIAL, mapOf("network" to n, "user" to user))
        val one = path.singleOrNull()
        return when {
            host == "instagram.com" && one != null -> d("instagram", one)
            host == "tiktok.com" && one?.startsWith("@") == true -> d("tiktok", one.removePrefix("@"))
            (host == "x.com" || host == "twitter.com") && one != null -> d("x", one)
            host == "facebook.com" && one != null -> d("facebook", one)
            host == "linkedin.com" && path.size == 2 && path[0] == "in" -> d("linkedin", path[1])
            host == "youtube.com" && one?.startsWith("@") == true -> d("youtube", one.removePrefix("@"))
            host == "threads.net" && one?.startsWith("@") == true -> d("threads", one.removePrefix("@"))
            host == "github.com" && one != null -> d("github", one)
            host == "open.spotify.com" && path.size == 2 && path[0] == "user" -> d("spotify", path[1])
            else -> null
        }
    }

    /** NFC Forum Text record: status byte (UTF-16 flag + language length), language, text. */
    private fun text(p: ByteArray): Pair<String, String>? {
        if (p.isEmpty()) return null
        val status = p[0].toInt()
        val langLen = status and 0x3F
        if (1 + langLen > p.size) return null
        val lang = String(p, 1, langLen, Charsets.US_ASCII)
        val cs = if (status and 0x80 != 0) Charsets.UTF_16 else Charsets.UTF_8
        return lang.substringBefore('-').lowercase() to String(p, 1 + langLen, p.size - 1 - langLen, cs)
    }

    /** Reads the SSID, key and security type out of a Wi-Fi Simple Configuration credential. */
    private fun wifi(p: ByteArray): RecordDraft? {
        val m = HashMap<Int, ByteArray>()
        fun walk(b: ByteArray) {
            var i = 0
            while (i + 4 <= b.size) {
                val id = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
                val len = ((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF)
                if (i + 4 + len > b.size) break
                val v = b.copyOfRange(i + 4, i + 4 + len)
                if (id == 0x100E) walk(v) else m.putIfAbsent(id, v)
                i += 4 + len
            }
        }
        walk(p)
        val ssid = m[0x1045]?.let { String(it) } ?: return null
        fun short(id: Int) = m[id]?.takeIf { it.size >= 2 }?.let { ((it[0].toInt() and 0xFF) shl 8) or (it[1].toInt() and 0xFF) } ?: 0
        val auth = short(0x1003); val enc = short(0x100F)
        val name = when {
            enc == 0x0002 -> "WEP"
            auth == 0x0001 -> "OPEN"
            auth == 0x0002 || auth == 0x0004 -> "WPA"
            else -> "WPA2"
        }
        return RecordDraft(TemplateType.WIFI, mapOf("ssid" to ssid, "auth" to name, "password" to (m[0x1027]?.let { String(it) } ?: "")))
    }

    private fun unescape(s: String) = s.replace("\\n", "\n").replace("\\N", "\n").replace("\\,", ",").replace("\\;", ";").replace("\\\\", "\\")

    /** Content lines of a vCard/iCalendar, unfolded, as (NAME, value) with parameters dropped. */
    private fun props(text: String): List<Pair<String, String>> =
        text.replace("\r\n ", "").replace("\n ", "").lines().mapNotNull { line ->
            val c = line.indexOf(':')
            if (c <= 0) null else line.substring(0, c).substringBefore(';').uppercase() to line.substring(c + 1)
        }

    /** Splits on unescaped ';'. */
    private fun parts(v: String): List<String> = Regex("(?<!\\\\);").split(v).map { unescape(it) }

    private fun vcard(text: String): RecordDraft {
        val p = props(text)
        fun first(k: String) = p.firstOrNull { it.first == k }?.second ?: ""
        val n = parts(first("N"))
        var firstName = n.getOrElse(1) { "" }; var last = n.getOrElse(0) { "" }
        if (firstName.isEmpty() && last.isEmpty()) unescape(first("FN")).split(' ', limit = 2).let { firstName = it[0]; last = it.getOrElse(1) { "" } }
        return RecordDraft(TemplateType.VCARD, mapOf(
            "first" to firstName, "last" to last, "org" to parts(first("ORG")).first(), "title" to unescape(first("TITLE")),
            "phone" to first("TEL"), "email" to first("EMAIL"), "url" to first("URL"),
            "address" to parts(first("ADR")).filter { it.isNotBlank() }.joinToString(", "), "note" to unescape(first("NOTE"))
        ))
    }

    private fun calendar(text: String): RecordDraft {
        val p = props(text)
        fun first(k: String) = p.firstOrNull { it.first == k }?.second ?: ""
        fun time(v: String): String = runCatching {
            if (v.length == 8) java.time.LocalDate.parse(v, DateTimeFormatter.BASIC_ISO_DATE).toString()
            else java.time.LocalDateTime.parse(v.removeSuffix("Z").take(15), DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss"))
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
        }.getOrDefault("")
        val allDayEnd = first("DTEND").let { if (it.length == 8) time(it) else null }
        val start = time(first("DTSTART"))
        return RecordDraft(TemplateType.CALENDAR, mapOf(
            "title" to unescape(first("SUMMARY")), "start" to start,
            // A one-day all-day event ends at the next midnight; leave End blank so it round-trips.
            "end" to if (allDayEnd != null && start.isNotEmpty() && java.time.LocalDate.parse(start).plusDays(1).toString() == allDayEnd) "" else time(first("DTEND")),
            "location" to unescape(first("LOCATION")), "desc" to unescape(first("DESCRIPTION"))
        ))
    }

    private fun bluetooth(p: ByteArray): RecordDraft? {
        if (p.size < 8) return null
        val mac = p.copyOfRange(2, 8).reversed().joinToString(":") { "%02X".format(it) }
        var name = ""
        var i = 8
        while (i < p.size) {
            val len = p[i].toInt() and 0xFF
            if (len == 0 || i + 1 + len > p.size) break
            val t = p[i + 1].toInt() and 0xFF
            if (t == 0x08 || t == 0x09) name = String(p, i + 2, len - 1)
            i += 1 + len
        }
        return RecordDraft(TemplateType.BLUETOOTH, mapOf("mac" to mac, "name" to name))
    }

    // ---- saved form templates ----

    fun toJson(drafts: List<RecordDraft>): String = JSONArray().also { a ->
        drafts.forEach { d -> a.put(JSONObject().put("t", d.template.name).put("f", JSONObject(d.fields))) }
    }.toString()

    fun fromJson(s: String): List<RecordDraft> = runCatching {
        val a = JSONArray(s)
        (0 until a.length()).mapNotNull { i ->
            val o = a.getJSONObject(i)
            val t = runCatching { TemplateType.valueOf(o.getString("t")) }.getOrNull() ?: return@mapNotNull null
            val f = o.optJSONObject("f") ?: JSONObject()
            RecordDraft(t, f.keys().asSequence().associateWith { f.optString(it) })
        }
    }.getOrDefault(emptyList())
}

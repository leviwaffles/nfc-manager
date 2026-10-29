package com.nfcmanager.writer

import android.net.Uri
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import com.nfcmanager.util.hexOrNull
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

enum class TemplateType(val label: String) {
    LINK("Link (URL)"), SMART_POSTER("Link with a title (Smart Poster)"), MIRROR("Link with tap counter / UID (NTAG21x)"),
    TEXT("Plain text"), WIFI("Wi-Fi credentials"), PHONE("Phone number"), SMS("SMS"), EMAIL("Email"),
    WHATSAPP("WhatsApp chat"), SOCIAL("Social profile"), REVIEW("Google review link"), PAYMENT("Payment link"),
    VCARD("Contact (vCard)"), GEO("Geo location"), DIRECTIONS("Map directions"), CALENDAR("Calendar event"),
    BLUETOOTH("Bluetooth connection"), APP("App launch (AAR)"), MIME("Raw MIME / custom")
}

/** How a field is entered: picks the keyboard, masking, or a dropdown. */
enum class FieldKind { TEXT, URL, PHONE, EMAIL, PASSWORD, PACKAGE, CHOICE }

data class FieldSpec(
    val key: String, val label: String, val hint: String = "", val multiline: Boolean = false,
    val kind: FieldKind = FieldKind.TEXT, val required: Boolean = false,
    /** CHOICE only: stored value to display label. The first entry is the default. */
    val options: List<Pair<String, String>> = emptyList(),
    /** Hides the field (and skips its checks) for some values of the other fields. */
    val showIf: (Map<String, String>) -> Boolean = { true },
)

/** One record of a Custom data message: a template and what was typed into it. */
data class RecordDraft(val template: TemplateType, val fields: Map<String, String> = emptyMap())

/** Where a tap-counter link wants the chip to mirror its UID and/or counter, found by searching the written bytes. */
data class MirrorSpec(val uid: Boolean, val counter: Boolean, val anchor: String, val placeholder: String)

/** What a phone does with a template's record, for the line under the form. */
data class Compat(val android: String, val iphone: String)

/** Builds NDEF messages from simple form fields. */
object NdefTemplates {
    private val WIFI_AUTH = listOf("WPA2" to "WPA2 / WPA3 (most networks)", "WPA" to "WPA (older)", "WEP" to "WEP (legacy)", "OPEN" to "Open (no password)")
    private val LANGS = listOf(
        "en" to "English", "es" to "Spanish", "fr" to "French", "de" to "German", "it" to "Italian", "pt" to "Portuguese",
        "nl" to "Dutch", "pl" to "Polish", "ru" to "Russian", "ar" to "Arabic", "hi" to "Hindi", "ja" to "Japanese", "ko" to "Korean", "zh" to "Chinese"
    )
    private val MIRROR_MODES = listOf("uid" to "Chip UID", "count" to "Tap counter", "both" to "UID and tap counter")
    val SOCIAL = listOf(
        "instagram" to "Instagram", "tiktok" to "TikTok", "x" to "X (Twitter)", "facebook" to "Facebook", "linkedin" to "LinkedIn",
        "youtube" to "YouTube", "threads" to "Threads", "github" to "GitHub", "spotify" to "Spotify (user ID)"
    )
    private val PAY = listOf("paypal" to "PayPal.me", "venmo" to "Venmo", "cashapp" to "Cash App")
    private val TRAVEL = listOf("driving" to "Driving", "walking" to "Walking", "bicycling" to "Cycling", "transit" to "Transit")
    private const val APP_HINT = "Open in app: package name (optional)"
    private val MAC = Regex("([0-9A-F]{2}:){5}[0-9A-F]{2}")
    private val PHONE = Regex("^\\+?[0-9*#][0-9*# ().-]{2,}$")
    private val EMAIL = Regex("^[^@\\s,]+@[^@\\s,]+\\.[^@\\s,]+$")
    private val PACKAGE = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")
    private val MIME_TYPE = Regex("^[a-zA-Z0-9][a-zA-Z0-9!#&^_.+-]*/[a-zA-Z0-9!#&^_.+-]+$")
    private val PARAM = Regex("^[A-Za-z0-9_-]{1,16}$")
    private val HANDLE = Regex("^[A-Za-z0-9._-]{1,64}$")
    private val PLACE_ID = Regex("^[A-Za-z0-9_-]{10,}$")
    private val AMOUNT = Regex("^\\d{1,7}(\\.\\d{1,2})?$")
    private val DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    fun fields(t: TemplateType): List<FieldSpec> = when (t) {
        TemplateType.LINK -> listOf(
            FieldSpec("url", "URL", "example.com", kind = FieldKind.URL, required = true),
            FieldSpec("pkg", APP_HINT, "com.example.app", kind = FieldKind.PACKAGE)
        )
        TemplateType.SMART_POSTER -> listOf(
            FieldSpec("url", "URL", "example.com", kind = FieldKind.URL, required = true),
            FieldSpec("title", "Title", "Office Wi-Fi guide", required = true)
        )
        TemplateType.MIRROR -> listOf(
            FieldSpec("url", "Base URL", "example.com/t", kind = FieldKind.URL, required = true),
            FieldSpec("mirror", "Add to the link", kind = FieldKind.CHOICE, options = MIRROR_MODES),
            FieldSpec("param", "Parameter name", "default: ${defaultParam(null)}")
        )
        TemplateType.TEXT -> listOf(FieldSpec("text", "Text", "", true, required = true), FieldSpec("lang", "Language", kind = FieldKind.CHOICE, options = LANGS))
        TemplateType.WIFI -> listOf(
            FieldSpec("ssid", "Network name (SSID)", required = true),
            FieldSpec("auth", "Security", kind = FieldKind.CHOICE, options = WIFI_AUTH),
            FieldSpec("password", "Password", kind = FieldKind.PASSWORD, required = true, showIf = { !isOpen(it["auth"]) })
        )
        TemplateType.PHONE -> listOf(FieldSpec("phone", "Phone number", "+15551234567", kind = FieldKind.PHONE, required = true))
        TemplateType.SMS -> listOf(FieldSpec("phone", "Phone number", kind = FieldKind.PHONE, required = true), FieldSpec("body", "Message", "", true))
        TemplateType.EMAIL -> listOf(
            FieldSpec("to", "To", "name@example.com", kind = FieldKind.EMAIL, required = true),
            FieldSpec("cc", "CC", kind = FieldKind.EMAIL),
            FieldSpec("subject", "Subject"), FieldSpec("body", "Body", "", true)
        )
        TemplateType.WHATSAPP -> listOf(
            FieldSpec("phone", "Phone number with country code", "+1 555 123 4567", kind = FieldKind.PHONE, required = true),
            FieldSpec("text", "Pre-filled message (optional)", "", true)
        )
        TemplateType.SOCIAL -> listOf(
            FieldSpec("network", "Network", kind = FieldKind.CHOICE, options = SOCIAL),
            FieldSpec("user", "Username", "yourname", required = true)
        )
        TemplateType.REVIEW -> listOf(FieldSpec("place", "Google Place ID", "ChIJ...", required = true))
        TemplateType.PAYMENT -> listOf(
            FieldSpec("service", "Service", kind = FieldKind.CHOICE, options = PAY),
            FieldSpec("user", "Username", "yourname", required = true),
            FieldSpec("amount", "Amount (optional)", "10.00", showIf = { (it["service"] ?: "paypal") != "venmo" })
        )
        TemplateType.VCARD -> listOf(
            FieldSpec("first", "First name"), FieldSpec("last", "Last name"), FieldSpec("org", "Organization"), FieldSpec("title", "Job title"),
            FieldSpec("phone", "Phone", kind = FieldKind.PHONE), FieldSpec("email", "Email", kind = FieldKind.EMAIL),
            FieldSpec("url", "Website", kind = FieldKind.URL), FieldSpec("address", "Address", "", true), FieldSpec("note", "Note", "", true)
        )
        TemplateType.GEO -> listOf(
            FieldSpec("lat", "Latitude", "35.0844", required = true), FieldSpec("lon", "Longitude", "-106.6504", required = true),
            FieldSpec("label", "Label (optional)", "Front entrance")
        )
        TemplateType.DIRECTIONS -> listOf(
            FieldSpec("dest", "Destination: address or lat,lon", "1600 Amphitheatre Pkwy, Mountain View", required = true),
            FieldSpec("mode", "Travel mode", kind = FieldKind.CHOICE, options = TRAVEL)
        )
        TemplateType.CALENDAR -> listOf(
            FieldSpec("title", "Event title", required = true),
            FieldSpec("start", "Starts", "2026-11-03 14:00 (or a date for all day)", required = true),
            FieldSpec("end", "Ends (optional)", "2026-11-03 15:00"),
            FieldSpec("location", "Location"), FieldSpec("desc", "Description", "", true)
        )
        TemplateType.BLUETOOTH -> listOf(
            FieldSpec("mac", "Bluetooth MAC address", "AA:BB:CC:DD:EE:FF", required = true),
            FieldSpec("name", "Device name (optional)")
        )
        TemplateType.APP -> listOf(FieldSpec("pkg", "Android package name", "com.example.app", kind = FieldKind.PACKAGE, required = true))
        TemplateType.MIME -> listOf(
            FieldSpec("mime", "MIME type", "application/x-custom", required = true),
            FieldSpec("payload", "Payload (text, or hex prefixed with 0x)", "", true),
            FieldSpec("pkg", APP_HINT, "com.example.app", kind = FieldKind.PACKAGE)
        )
    }

    /** One plain line on what tapping does. iPhones only act on web, phone, SMS and email links without an app. */
    fun compat(t: TemplateType): Compat = when (t) {
        TemplateType.LINK, TemplateType.WHATSAPP, TemplateType.SOCIAL, TemplateType.REVIEW, TemplateType.PAYMENT, TemplateType.DIRECTIONS ->
            Compat("opens the link", "opens the link")
        TemplateType.SMART_POSTER -> Compat("opens the link", "opens the link; the title may not show")
        TemplateType.MIRROR -> Compat("opens the link with the chip's values", "opens the link with the chip's values")
        TemplateType.PHONE -> Compat("offers to call", "offers to call")
        TemplateType.SMS -> Compat("opens a text message", "opens a text message")
        TemplateType.EMAIL -> Compat("opens an email draft", "opens an email draft")
        TemplateType.TEXT -> Compat("shows the text", "ignored without an NFC reader app")
        TemplateType.WIFI -> Compat("offers to join the network", "ignored")
        TemplateType.VCARD -> Compat("offers to add the contact", "ignored without an NFC reader app")
        TemplateType.GEO -> Compat("opens a maps app", "ignored without an NFC reader app")
        TemplateType.CALENDAR -> Compat("only if a calendar app handles NFC events (many don't)", "ignored")
        TemplateType.BLUETOOTH -> Compat("offers to pair (depends on the phone)", "ignored")
        TemplateType.APP -> Compat("opens the app, or its Play Store page", "ignored")
        TemplateType.MIME -> Compat("only if an app handles this MIME type", "ignored without an NFC reader app")
    }

    fun visibleFields(t: TemplateType, f: Map<String, String>): List<FieldSpec> = fields(t).filter { it.showIf(f) }

    private fun isOpen(auth: String?) = auth?.uppercase().let { it == "OPEN" || it == "NONE" }
    private fun choice(t: TemplateType, key: String, f: Map<String, String>): String =
        f[key]?.takeIf { it.isNotEmpty() } ?: fields(t).first { it.key == key }.options.first().first

    /** What's still missing before the record can be built, in plain language (null when nothing is). */
    fun missing(t: TemplateType, f: Map<String, String>): String? {
        if (t == TemplateType.VCARD && (f["first"] ?: "").isBlank() && (f["last"] ?: "").isBlank()) return "Enter a first or last name."
        val names = visibleFields(t, f).filter { it.required && (f[it.key] ?: "").isBlank() }.map { it.label }
        return if (names.isEmpty()) null else "Fill in: " + names.joinToString(", ") + "."
    }

    /** Per-field problems with what the user typed, keyed by field. Blank fields are left to [missing]. */
    fun errors(t: TemplateType, f: Map<String, String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (s in visibleFields(t, f)) {
            val raw = f[s.key] ?: ""
            if (raw.isBlank()) continue
            fieldError(t, s, raw.trim(), raw, f)?.let { out[s.key] = it }
        }
        if (t == TemplateType.CALENDAR && out.isEmpty()) {
            val s = parseWhen(f["start"] ?: ""); val e = parseWhen(f["end"] ?: "")
            if (s != null && e != null && e.first <= s.first) out["end"] = "The end must be after the start."
            if (s != null && e != null && s.second != e.second) out["end"] = "Use a date and time for both, or a date for both."
        }
        return out
    }

    private fun fieldError(t: TemplateType, s: FieldSpec, v: String, raw: String, f: Map<String, String>): String? = when {
        t == TemplateType.BLUETOOTH && s.key == "mac" ->
            if (MAC.matches(v.replace("-", ":").uppercase())) null else "Use six pairs of hex digits, like AA:BB:CC:DD:EE:FF."
        t == TemplateType.WIFI && s.key == "ssid" -> if (v.toByteArray().size > 32) "Network names are at most 32 bytes." else null
        t == TemplateType.WIFI && s.key == "password" -> wifiPasswordError(raw, (f["auth"] ?: "WPA2").uppercase())
        t == TemplateType.GEO && s.key == "lat" -> if (v.toDoubleOrNull()?.let { it in -90.0..90.0 } == true) null else "Latitude is a number from -90 to 90."
        t == TemplateType.GEO && s.key == "lon" -> if (v.toDoubleOrNull()?.let { it in -180.0..180.0 } == true) null else "Longitude is a number from -180 to 180."
        t == TemplateType.GEO && s.key == "label" -> if ('(' in v || ')' in v) "Labels can't contain parentheses." else null
        t == TemplateType.MIME && s.key == "mime" -> if (MIME_TYPE.matches(v)) null else "Use type/subtype, like text/plain or application/x-custom."
        t == TemplateType.MIME && s.key == "payload" ->
            if (v.startsWith("0x") && v.removePrefix("0x").hexOrNull() == null) "After 0x, use pairs of hex digits (0-9, A-F)." else null
        t == TemplateType.MIRROR && s.key == "param" -> if (PARAM.matches(v)) null else "Letters, digits, - or _, up to 16."
        t == TemplateType.MIRROR && s.key == "url" -> urlError(v) ?: if ('#' in v) "The link can't contain #; the chip's values must be the last part." else null
        t == TemplateType.WHATSAPP && s.key == "phone" ->
            if (v.filter(Char::isDigit).length in 7..15 && PHONE.matches(v)) null else "Use the full number with country code, e.g. +1 555 123 4567."
        (t == TemplateType.SOCIAL || t == TemplateType.PAYMENT) && s.key == "user" ->
            if (HANDLE.matches(v.removePrefix("@").removePrefix("$"))) null else "Just the username: letters, digits, dot, dash or underscore."
        t == TemplateType.PAYMENT && s.key == "amount" -> if (AMOUNT.matches(v)) null else "Use a plain amount like 10 or 10.50."
        t == TemplateType.REVIEW && s.key == "place" -> if (PLACE_ID.matches(v)) null else "Place IDs look like ChIJN1t_tDeuEmsRUsoyG83frY4."
        t == TemplateType.CALENDAR && (s.key == "start" || s.key == "end") ->
            if (parseWhen(v) != null) null else "Use 2026-11-03 14:00, or 2026-11-03 for all day."
        else -> when (s.kind) {
            FieldKind.URL -> urlError(v)
            FieldKind.PHONE -> if (PHONE.matches(v)) null else "Use digits, spaces or dashes, with an optional leading +."
            FieldKind.EMAIL -> if (v.split(',').all { EMAIL.matches(it.trim()) }) null else "That doesn't look like an email address."
            FieldKind.PACKAGE -> if (PACKAGE.matches(v)) null else "Package names look like com.example.app."
            else -> null
        }
    }

    private fun urlError(v: String): String? {
        if (v.any { it.isWhitespace() }) return "A link can't contain spaces."
        val u = runCatching { Uri.parse(normalizeUrl(v)) }.getOrNull() ?: return "That doesn't look like a link."
        val host = u.host.orEmpty()
        if ((u.scheme == "http" || u.scheme == "https") && !(host.contains('.') || host == "localhost")) return "That doesn't look like a web address."
        return null
    }

    /** Length rules the Wi-Fi handler enforces; a wrong-length key fails only when the tag is tapped. */
    private fun wifiPasswordError(p: String, auth: String): String? {
        val hex = p.all { it.isDigit() || it.uppercaseChar() in 'A'..'F' }
        return when (auth) {
            "WEP" -> if (p.length == 5 || p.length == 13 || (hex && (p.length == 10 || p.length == 26))) null else "WEP keys are 5 or 13 characters (or 10 or 26 hex digits)."
            else -> if (p.length in 8..63 || (hex && p.length == 64)) null else "WPA passwords are 8 to 63 characters."
        }
    }

    /** "2026-11-03 14:00" or "2026-11-03" -> (local date-time, isAllDay). */
    fun parseWhen(s: String): Pair<LocalDateTime, Boolean>? {
        val v = s.trim().replace('T', ' ')
        runCatching { return LocalDateTime.parse(v, DATE_TIME) to false }
        runCatching { return LocalDate.parse(v).atStartOfDay() to true }
        return null
    }

    /** Adds https:// when the user typed only a host. */
    fun normalizeUrl(raw: String): String {
        val s = raw.trim()
        return if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(s)) s else "https://$s"
    }

    fun linkMessage(raw: String): NdefMessage? {
        if (raw.isBlank()) return null
        return try { NdefMessage(arrayOf(NdefRecord.createUri(normalizeUrl(raw)))) } catch (e: Exception) { null }
    }

    // ---- tap counter / UID mirror ----

    private fun defaultParam(mode: String?) = when (mode) { "count" -> "n"; "both" -> "id"; else -> "uid" }

    /** The ASCII the chip overwrites: 14 hex chars of UID, 6 of counter, or both joined by 'x'. */
    private fun placeholder(mode: String) = when (mode) { "count" -> "000000"; "both" -> "00000000000000x000000"; else -> "00000000000000" }

    fun mirrorSpec(d: RecordDraft): MirrorSpec {
        val mode = choice(TemplateType.MIRROR, "mirror", d.fields)
        val param = (d.fields["param"] ?: "").trim().ifEmpty { defaultParam(mode) }
        return MirrorSpec(uid = mode != "count", counter = mode != "uid", anchor = "$param=", placeholder = placeholder(mode))
    }

    fun mirrorUrl(d: RecordDraft): String {
        val base = normalizeUrl((d.fields["url"] ?: "").trim())
        val m = mirrorSpec(d)
        return base + (if ('?' in base) "&" else "?") + m.anchor + m.placeholder
    }

    /** First tap-counter record of a message, if any. Only one per tag is supported. */
    fun mirrorSpec(drafts: List<RecordDraft>): MirrorSpec? = drafts.firstOrNull { it.template == TemplateType.MIRROR }?.let { mirrorSpec(it) }

    // ---- building ----

    fun build(t: TemplateType, f: Map<String, String>): NdefMessage? = build(listOf(RecordDraft(t, f)))

    /** All records in order; null if any record is incomplete or invalid. */
    fun build(drafts: List<RecordDraft>): NdefMessage? {
        if (drafts.isEmpty() || drafts.count { it.template == TemplateType.MIRROR } > 1) return null
        val recs = ArrayList<NdefRecord>()
        for (d in drafts) recs += records(d.template, d.fields) ?: return null
        return runCatching { NdefMessage(recs.toTypedArray()) }.getOrNull()
    }

    fun records(t: TemplateType, f: Map<String, String>): List<NdefRecord>? {
        fun v(k: String) = (f[k] ?: "").trim()
        if (missing(t, f) != null || errors(t, f).isNotEmpty()) return null
        return try {
            val rec: NdefRecord = when (t) {
                TemplateType.LINK -> NdefRecord.createUri(normalizeUrl(v("url")))
                TemplateType.SMART_POSTER -> {
                    val inner = NdefMessage(arrayOf(NdefRecord.createUri(normalizeUrl(v("url"))), NdefRecord.createTextRecord("en", v("title"))))
                    NdefRecord(NdefRecord.TNF_WELL_KNOWN, NdefRecord.RTD_SMART_POSTER, ByteArray(0), inner.toByteArray())
                }
                TemplateType.MIRROR -> NdefRecord.createUri(mirrorUrl(RecordDraft(t, f)))
                TemplateType.TEXT -> NdefRecord.createTextRecord(choice(t, "lang", f), f["text"] ?: "")
                TemplateType.WIFI -> {
                    val auth = choice(t, "auth", f)
                    // The password is used exactly as typed: leading/trailing spaces can be part of it.
                    NdefRecord.createMime("application/vnd.wfa.wsc", wifiPayload(v("ssid"), if (isOpen(auth)) "" else f["password"] ?: "", auth))
                }
                TemplateType.BLUETOOTH -> {
                    // Bluetooth Secure Simple Pairing OOB record: length (LE) + BD_ADDR (reversed) + optional EIR name.
                    val mac = v("mac").replace("-", ":").uppercase()
                    val addr = mac.split(":").map { it.toInt(16).toByte() }.reversed().toByteArray()
                    val nameBytes = v("name").toByteArray().let { if (it.size > 60) it.copyOf(60) else it }
                    val eir = if (nameBytes.isEmpty()) ByteArray(0) else byteArrayOf((nameBytes.size + 1).toByte(), 0x09) + nameBytes
                    val total = 2 + 6 + eir.size
                    NdefRecord.createMime("application/vnd.bluetooth.ep.oob", byteArrayOf((total and 0xFF).toByte(), (total shr 8).toByte()) + addr + eir)
                }
                TemplateType.PHONE -> NdefRecord.createUri("tel:" + v("phone"))
                TemplateType.SMS -> {
                    val body = v("body")
                    NdefRecord.createUri("sms:" + v("phone") + if (body.isNotEmpty()) "?body=" + Uri.encode(body) else "")
                }
                TemplateType.EMAIL -> {
                    val q = listOfNotNull(
                        v("cc").takeIf { it.isNotEmpty() }?.let { "cc=" + Uri.encode(it, "@,") },
                        v("subject").takeIf { it.isNotEmpty() }?.let { "subject=" + Uri.encode(it) },
                        v("body").takeIf { it.isNotEmpty() }?.let { "body=" + Uri.encode(it) }
                    ).joinToString("&")
                    NdefRecord.createUri("mailto:" + v("to") + if (q.isNotEmpty()) "?$q" else "")
                }
                TemplateType.WHATSAPP -> {
                    val text = v("text")
                    NdefRecord.createUri("https://wa.me/" + v("phone").filter(Char::isDigit) + if (text.isNotEmpty()) "?text=" + Uri.encode(text) else "")
                }
                TemplateType.SOCIAL -> NdefRecord.createUri(socialUrl(choice(t, "network", f), v("user").removePrefix("@")))
                TemplateType.REVIEW -> NdefRecord.createUri("https://search.google.com/local/writereview?placeid=" + v("place"))
                TemplateType.PAYMENT -> {
                    val u = v("user").removePrefix("@").removePrefix("$"); val amt = v("amount")
                    NdefRecord.createUri(when (choice(t, "service", f)) {
                        "venmo" -> "https://account.venmo.com/u/$u"
                        "cashapp" -> "https://cash.app/\$$u" + if (amt.isNotEmpty()) "/$amt" else ""
                        else -> "https://paypal.me/$u" + if (amt.isNotEmpty()) "/$amt" else ""
                    })
                }
                TemplateType.VCARD -> NdefRecord.createMime("text/vcard", vcard(f).toByteArray())
                TemplateType.GEO -> {
                    val lat = v("lat").toDouble(); val lon = v("lon").toDouble(); val label = v("label")
                    NdefRecord.createUri("geo:$lat,$lon" + if (label.isNotEmpty()) "?q=$lat,$lon(" + Uri.encode(label) + ")" else "")
                }
                TemplateType.DIRECTIONS -> NdefRecord.createUri(
                    "https://www.google.com/maps/dir/?api=1&destination=" + Uri.encode(v("dest")) + "&travelmode=" + choice(t, "mode", f))
                TemplateType.CALENDAR -> NdefRecord.createMime("text/calendar", ics(f).toByteArray())
                TemplateType.APP -> NdefRecord.createApplicationRecord(v("pkg"))
                TemplateType.MIME -> {
                    val p = (f["payload"] ?: "").trim()
                    val bytes = if (p.startsWith("0x")) p.removePrefix("0x").hexOrNull()!! else p.toByteArray()
                    NdefRecord.createMime(v("mime"), bytes)
                }
            }
            // An Android Application Record goes last: Android then opens that app (or its Play Store page) instead of the default handler.
            val app = v("pkg").takeIf { (t == TemplateType.LINK || t == TemplateType.MIME) && it.isNotEmpty() }?.let { NdefRecord.createApplicationRecord(it) }
            listOfNotNull(rec, app)
        } catch (e: Exception) {
            null
        }
    }

    fun socialUrl(network: String, user: String): String = when (network) {
        "tiktok" -> "https://www.tiktok.com/@$user"
        "x" -> "https://x.com/$user"
        "facebook" -> "https://www.facebook.com/$user"
        "linkedin" -> "https://www.linkedin.com/in/$user"
        "youtube" -> "https://www.youtube.com/@$user"
        "threads" -> "https://www.threads.net/@$user"
        "github" -> "https://github.com/$user"
        "spotify" -> "https://open.spotify.com/user/$user"
        else -> "https://www.instagram.com/$user"
    }

    /** vCard 3.0 text values escape backslash, comma, semicolon and newlines. */
    private fun esc(s: String) = s.trim().replace("\\", "\\\\").replace(",", "\\,").replace(";", "\\;").replace("\r\n", "\\n").replace("\n", "\\n")

    private fun vcard(f: Map<String, String>): String {
        fun v(k: String) = (f[k] ?: "").trim()
        val sb = StringBuilder("BEGIN:VCARD\r\nVERSION:3.0\r\n")
        sb.append("N:${esc(v("last"))};${esc(v("first"))};;;\r\nFN:${esc((v("first") + " " + v("last")).trim())}\r\n")
        if (v("org").isNotEmpty()) sb.append("ORG:${esc(v("org"))}\r\n")
        if (v("title").isNotEmpty()) sb.append("TITLE:${esc(v("title"))}\r\n")
        if (v("phone").isNotEmpty()) sb.append("TEL:${v("phone")}\r\n")
        if (v("email").isNotEmpty()) sb.append("EMAIL:${v("email")}\r\n")
        if (v("url").isNotEmpty()) sb.append("URL:${normalizeUrl(v("url"))}\r\n")
        // The whole address goes in the street part; phones show it as typed.
        if (v("address").isNotEmpty()) sb.append("ADR:;;${esc(v("address").lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", "))};;;;\r\n")
        if (v("note").isNotEmpty()) sb.append("NOTE:${esc(v("note"))}\r\n")
        sb.append("END:VCARD\r\n")
        return sb.toString()
    }

    private val ICS_DT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
    private val ICS_D = DateTimeFormatter.ofPattern("yyyyMMdd")

    /** A one-event iCalendar file. Times are "floating": the reader's own time zone. */
    private fun ics(f: Map<String, String>): String {
        fun v(k: String) = (f[k] ?: "").trim()
        val (start, allDay) = parseWhen(v("start"))!!
        val end = parseWhen(v("end"))?.first ?: if (allDay) start.plusDays(1) else start.plusHours(1)
        fun dt(name: String, t: LocalDateTime) = if (allDay) "$name;VALUE=DATE:${t.format(ICS_D)}" else "$name:${t.format(ICS_DT)}"
        fun icsEsc(s: String) = s.replace("\\", "\\\\").replace(",", "\\,").replace(";", "\\;").replace("\n", "\\n")
        val lines = mutableListOf(
            "BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//NFC Card Manager//EN", "BEGIN:VEVENT",
            "UID:" + Integer.toHexString((v("title") + v("start")).hashCode()) + "@nfccardmanager",
            "DTSTAMP:" + start.atOffset(ZoneOffset.UTC).format(ICS_DT) + "Z",
            dt("DTSTART", start), dt("DTEND", end), "SUMMARY:" + icsEsc(v("title"))
        )
        if (v("location").isNotEmpty()) lines += "LOCATION:" + icsEsc(v("location"))
        if (v("desc").isNotEmpty()) lines += "DESCRIPTION:" + icsEsc(v("desc"))
        lines += listOf("END:VEVENT", "END:VCALENDAR")
        return lines.joinToString("\r\n") + "\r\n"
    }

    private fun tlv(id: Int, data: ByteArray): ByteArray {
        val o = ByteArrayOutputStream()
        o.write(id shr 8); o.write(id and 0xFF)
        o.write(data.size shr 8); o.write(data.size and 0xFF)
        o.write(data)
        return o.toByteArray()
    }

    /** Wi-Fi Simple Configuration credential TLV, as understood by Android's Wi-Fi NFC handler. */
    private fun wifiPayload(ssid: String, pass: String, authName: String): ByteArray {
        val name = authName.uppercase()
        val open = name == "OPEN" || name == "NONE"
        val auth = when {
            open -> 0x0001
            name == "WEP" -> 0x0001
            name == "WPA" -> 0x0002
            else -> 0x0020
        }
        val enc = when {
            open -> 0x0001
            name == "WEP" -> 0x0002
            else -> 0x0008
        }
        val cred = ByteArrayOutputStream()
        cred.write(tlv(0x1026, byteArrayOf(1)))
        cred.write(tlv(0x1045, ssid.toByteArray()))
        cred.write(tlv(0x1003, byteArrayOf((auth shr 8).toByte(), auth.toByte())))
        cred.write(tlv(0x100F, byteArrayOf((enc shr 8).toByte(), enc.toByte())))
        cred.write(tlv(0x1027, pass.toByteArray()))
        cred.write(tlv(0x1020, ByteArray(6) { 0xFF.toByte() }))
        return tlv(0x100E, cred.toByteArray())
    }
}

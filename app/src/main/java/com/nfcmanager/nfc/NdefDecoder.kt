package com.nfcmanager.nfc

import android.nfc.NdefMessage
import android.nfc.NdefRecord
import com.nfcmanager.util.toHex

/** Turns NDEF records into readable text / URI / MIME summaries. */
object NdefDecoder {
    private val uriPrefixes = arrayOf(
        "", "http://www.", "https://www.", "http://", "https://", "tel:", "mailto:",
        "ftp://anonymous:anonymous@", "ftp://ftp.", "ftps://", "sftp://", "smb://", "nfs://", "ftp://",
        "dav://", "news:", "telnet://", "imap:", "rtsp://", "urn:", "pop:", "sip:", "sips:", "tftp:",
        "btspp://", "btl2cap://", "btgoep://", "tcpobex://", "irdaobex://", "file://",
        "urn:epc:id:", "urn:epc:tag:", "urn:epc:pat:", "urn:epc:raw:", "urn:epc:", "urn:nfc:"
    )

    private fun tnfName(t: Short): String = when (t.toInt()) {
        0 -> "Empty"; 1 -> "Well Known"; 2 -> "MIME"; 3 -> "Absolute URI"; 4 -> "External"; 5 -> "Unknown"; 6 -> "Unchanged"
        else -> "?"
    }

    fun tnfLabel(tnf: Int) = "${tnfName(tnf.toShort())} ($tnf)"

    fun parse(msg: NdefMessage?): List<NdefRecordInfo> = msg?.records?.map { info(it) } ?: emptyList()

    fun info(r: NdefRecord): NdefRecordInfo {
        val type = when (r.tnf) {
            NdefRecord.TNF_WELL_KNOWN, NdefRecord.TNF_MIME_MEDIA, NdefRecord.TNF_EXTERNAL_TYPE, NdefRecord.TNF_ABSOLUTE_URI ->
                String(r.type, Charsets.UTF_8)
            else -> ""
        }
        return NdefRecordInfo(
            r.tnf.toInt(), type, r.type.toHex(), r.payload.toHex(),
            decode(r), if (r.id.isEmpty()) "" else r.id.toHex()
        )
    }

    fun decode(r: NdefRecord): String {
        val p = r.payload
        return try {
            when (r.tnf) {
                NdefRecord.TNF_WELL_KNOWN -> when {
                    r.type.contentEquals(NdefRecord.RTD_TEXT) -> {
                        val status = p[0].toInt()
                        val langLen = status and 0x3F
                        val cs = if (status and 0x80 != 0) Charsets.UTF_16 else Charsets.UTF_8
                        "Text [${String(p, 1, langLen, Charsets.US_ASCII)}]: " + String(p, 1 + langLen, p.size - 1 - langLen, cs)
                    }
                    r.type.contentEquals(NdefRecord.RTD_URI) -> {
                        val idx = p[0].toInt() and 0xFF
                        (uriPrefixes.getOrNull(idx) ?: "") + String(p, 1, p.size - 1, Charsets.UTF_8)
                    }
                    r.type.contentEquals(NdefRecord.RTD_SMART_POSTER) ->
                        "Smart Poster: " + parse(NdefMessage(p)).joinToString(" | ") { it.decoded }
                    else -> "Payload (hex): ${p.toHex()}"
                }
                NdefRecord.TNF_MIME_MEDIA -> {
                    val mime = String(r.type, Charsets.UTF_8)
                    when {
                        mime.startsWith("text/") || mime.contains("json") || mime.contains("vcard", true) -> String(p, Charsets.UTF_8)
                        mime == "application/vnd.wfa.wsc" -> "Wi-Fi credential (${p.size} bytes)"
                        else -> "MIME $mime, ${p.size} bytes"
                    }
                }
                NdefRecord.TNF_ABSOLUTE_URI -> String(r.type, Charsets.UTF_8)
                NdefRecord.TNF_EXTERNAL_TYPE -> {
                    val t = String(r.type, Charsets.UTF_8)
                    if (t == "android.com:pkg") "Android app: " + String(p, Charsets.UTF_8) else "External $t: ${p.toHex()}"
                }
                NdefRecord.TNF_EMPTY -> "(empty record)"
                else -> "Payload (hex): ${p.toHex()}"
            }
        } catch (e: Exception) {
            "Could not decode (${e.javaClass.simpleName}); payload hex: ${p.toHex()}"
        }
    }
}

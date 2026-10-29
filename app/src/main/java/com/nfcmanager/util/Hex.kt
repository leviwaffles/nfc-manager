package com.nfcmanager.util

/** Hex / formatting helpers shared across the app. */
fun ByteArray.toHex(sep: String = ""): String = joinToString(sep) { "%02X".format(it) }

fun String.hexToBytes(): ByteArray {
    val s = filter { !it.isWhitespace() && it != ':' && it != '-' }
    require(s.length % 2 == 0) { "Odd number of hex digits" }
    return ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

fun String.hexOrNull(): ByteArray? = try { hexToBytes() } catch (e: Exception) { null }

/** "04A1B2" -> "04 A1 B2" */
fun String.spacedHex(): String = chunked(2).joinToString(" ")

fun ByteArray.asciiView(): String =
    String(CharArray(size) { i -> val c = this[i].toInt() and 0xFF; if (c in 32..126) c.toChar() else '.' })

fun formatBytes(n: Long): String = when {
    n < 1024 -> "$n B"
    n < 1024 * 1024 -> "%.1f KB".format(n / 1024.0)
    else -> "%.1f MB".format(n / 1048576.0)
}

fun sanitizeFileName(s: String): String =
    s.replace(Regex("[^A-Za-z0-9._ -]"), "_").trim().ifEmpty { "card" }.take(60)

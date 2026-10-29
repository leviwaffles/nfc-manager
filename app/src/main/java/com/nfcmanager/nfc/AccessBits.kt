package com.nfcmanager.nfc

import com.nfcmanager.util.hexOrNull

/** Decodes MIFARE Classic sector-trailer access bits. */
object AccessBits {
    private val data = mapOf(
        "000" to "read A|B, write A|B, inc A|B, dec A|B (transport)",
        "010" to "read A|B, write never",
        "100" to "read A|B, write B",
        "110" to "read A|B, write B, inc B, dec A|B",
        "001" to "read A|B, write never, dec A|B (value)",
        "011" to "read B, write B",
        "101" to "read B, write never",
        "111" to "no access"
    )
    private val trailer = mapOf(
        "000" to "KeyA: write A | Access: read A | KeyB: read+write A",
        "010" to "KeyA: never | Access: read A | KeyB: read A",
        "100" to "KeyA: write B | Access: read A|B | KeyB: write B",
        "110" to "KeyA: never | Access: read A|B | KeyB: never",
        "001" to "KeyA: write A | Access: read+write A | KeyB: read+write A (transport)",
        "011" to "KeyA: write B | Access: read A|B, write B | KeyB: write B",
        "101" to "KeyA: never | Access: read A|B, write B | KeyB: never",
        "111" to "KeyA: never | Access: read A|B | KeyB: never"
    )

    fun isValid(t: ByteArray): Boolean {
        if (t.size != 16) return false
        val b6 = t[6].toInt() and 0xFF; val b7 = t[7].toInt() and 0xFF; val b8 = t[8].toInt() and 0xFF
        return (b6 and 0x0F) == (b7.shr(4).inv() and 0x0F) &&
            b6.shr(4) == (b8 and 0x0F).inv() and 0x0F &&
            (b7 and 0x0F) == (b8.shr(4).inv() and 0x0F)
    }

    /** Returns one line per block group, or null if the trailer is unreadable/invalid. */
    fun decode(trailerHex: String, blocksInSector: Int): List<String>? {
        val t = trailerHex.hexOrNull() ?: return null
        if (!isValid(t)) return null
        val c1 = (t[7].toInt() and 0xFF) shr 4
        val c2 = t[8].toInt() and 0x0F
        val c3 = (t[8].toInt() and 0xFF) shr 4
        val lines = ArrayList<String>()
        for (g in 0..3) {
            val code = "${(c1 shr g) and 1}${(c2 shr g) and 1}${(c3 shr g) and 1}"
            val label = if (g < 3) {
                if (blocksInSector == 4) "block $g" else "blocks ${g * 5}-${g * 5 + 4}"
            } else "trailer"
            val desc = if (g == 3) trailer[code] else data[code]
            lines += "$label  C1C2C3=$code  ${desc ?: "?"}"
        }
        return lines
    }
}

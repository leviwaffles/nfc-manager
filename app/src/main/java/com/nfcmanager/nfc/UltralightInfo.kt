package com.nfcmanager.nfc

import android.nfc.tech.MifareUltralight

/** Layout of a Type 2 tag. cfgStart = first configuration page (-1 = none). */
data class UlInfo(val name: String, val totalPages: Int, val userEnd: Int, val cfgStart: Int) {
    val isNtag: Boolean get() = name.startsWith("NTAG")
}

object UltralightInfo {
    fun byPageCount(n: Int): UlInfo? = when (n) {
        16 -> UlInfo("MIFARE Ultralight", 16, 15, -1)
        20 -> UlInfo("MIFARE Ultralight EV1 (MF0UL11)", 20, 15, 16)
        41 -> UlInfo("MIFARE Ultralight EV1 (MF0UL21)", 41, 35, 37)
        45 -> UlInfo("NTAG213", 45, 39, 41)
        48 -> UlInfo("MIFARE Ultralight C", 48, 39, 42)
        135 -> UlInfo("NTAG215", 135, 129, 131)
        231 -> UlInfo("NTAG216", 231, 225, 227)
        else -> null
    }

    /** Must be called on a connected MifareUltralight. Uses GET_VERSION when the chip supports it. */
    fun detect(mfu: MifareUltralight): UlInfo {
        try {
            val v = mfu.transceive(byteArrayOf(0x60))
            if (v != null && v.size >= 8) {
                val type = v[2].toInt() and 0xFF
                val storage = v[6].toInt() and 0xFF
                when {
                    type == 0x04 && storage == 0x0F -> return byPageCount(45)!!
                    type == 0x04 && storage == 0x11 -> return byPageCount(135)!!
                    type == 0x04 && storage == 0x13 -> return byPageCount(231)!!
                    type == 0x03 && storage == 0x0B -> return byPageCount(20)!!
                    type == 0x03 && storage == 0x0E -> return byPageCount(41)!!
                }
            }
        } catch (e: Exception) {
            // Chip doesn't understand GET_VERSION; the connection may need to be reset.
            try { mfu.close(); mfu.connect() } catch (_: Exception) {}
        }
        return if (mfu.type == MifareUltralight.TYPE_ULTRALIGHT_C) byPageCount(48)!! else byPageCount(16)!!
    }
}

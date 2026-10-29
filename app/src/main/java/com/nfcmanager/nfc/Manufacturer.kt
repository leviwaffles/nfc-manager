package com.nfcmanager.nfc

/** Best-effort manufacturer guess from the first UID byte (ISO/IEC 7816-6 registry). */
object Manufacturer {
    fun guess(uidHex: String): String {
        if (uidHex.length < 2) return "Unknown"
        return when (uidHex.substring(0, 2).uppercase()) {
            "04" -> "NXP Semiconductors"
            "02" -> "STMicroelectronics"
            "05" -> "Infineon Technologies"
            "07" -> "Texas Instruments"
            "08" -> "Random ID (single-size UID starting with 08 is randomised)"
            "16" -> "EM Microelectronic"
            "1D" -> "Fujitsu"
            "28" -> "Sony (FeliCa)"
            "2A" -> "Innovision"
            "37" -> "Kovio"
            "44" -> "Broadcom"
            else -> "Unknown (first UID byte ${uidHex.substring(0, 2)})"
        }
    }
}

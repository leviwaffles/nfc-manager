package com.nfcmanager.writer

/** What the user says the blank card is. Used for capacity/compatibility checks before writing. */
enum class TargetType(val label: String, val userBytes: Int) {
    AUTO("Auto-detect", 0),
    NTAG213("NTAG213", 144),
    NTAG215("NTAG215", 504),
    NTAG216("NTAG216", 888),
    ULTRALIGHT("MIFARE Ultralight", 48),
    CLASSIC_1K("MIFARE Classic 1K", 1024),
    CLASSIC_4K("MIFARE Classic 4K", 4096),
    MAGIC_GEN2("Magic Classic Gen2 / CUID (writable block 0)", 1024),
    MAGIC_GEN1A("Magic Classic Gen1a (backdoor)", 1024),
    NDEF_FORMATABLE("Blank NDEF-formattable card", 0);

    val isClassic: Boolean
        get() = this == CLASSIC_1K || this == CLASSIC_4K || this == MAGIC_GEN2 || this == MAGIC_GEN1A

    val isUltralight: Boolean
        get() = this == NTAG213 || this == NTAG215 || this == NTAG216 || this == ULTRALIGHT

    /** Approximate NDEF capacity in bytes (0 = unknown until the card is detected). */
    val ndefCapacity: Int
        get() = when (this) {
            NTAG213 -> 137
            NTAG215 -> 492
            NTAG216 -> 868
            ULTRALIGHT -> 46
            CLASSIC_1K, MAGIC_GEN2, MAGIC_GEN1A -> 716
            CLASSIC_4K -> 3356
            else -> 0
        }
}

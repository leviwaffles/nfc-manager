package com.nfcmanager.importers

/** .bin / .dump raw binary. Size decides the type when unambiguous; otherwise the user must pick. */
object RawImporter : CardImporter {
    override val id = "raw"
    override val label = "Raw binary dump (.bin / .dump / hex)"

    override fun matches(name: String, text: String?, bytes: ByteArray) =
        name.endsWith(".bin", true) || name.endsWith(".dump", true) || name.endsWith(".dmp", true) || name.endsWith(".hex", true)

    fun guess(size: Int): RawType? = when (size) {
        320 -> RawType.CLASSIC_MINI; 1024 -> RawType.CLASSIC_1K; 2048 -> RawType.CLASSIC_2K; 4096 -> RawType.CLASSIC_4K
        64 -> RawType.ULTRALIGHT; 180, 144 -> RawType.NTAG213; 540, 504 -> RawType.NTAG215; 924, 888 -> RawType.NTAG216
        else -> null
    }

    override fun parse(name: String, bytes: ByteArray, rawType: RawType?): ImportResult {
        val t = rawType ?: guess(bytes.size)
            ?: return ImportResult.NeedsType("Can't tell the card type from a ${bytes.size}-byte file. Pick the type.", null)
        val src = "import:raw"
        return when (t) {
            RawType.NDEF_MESSAGE -> CardBuilder.ndef("", bytes, src)?.let { ImportResult.Ok(listOf(it)) }
                ?: ImportResult.Failed("Bytes are not a valid NDEF message")
            RawType.CLASSIC_MINI, RawType.CLASSIC_1K, RawType.CLASSIC_2K, RawType.CLASSIC_4K -> {
                if (bytes.size % 16 != 0) return ImportResult.Failed("Size ${bytes.size} is not a multiple of 16 bytes")
                val blocks = bytes.toList().chunked(16).map { c -> c.joinToString("") { "%02X".format(it) } }
                ImportResult.Ok(listOf(CardBuilder.classic("", "", "", blocks, src)))
            }
            else -> {
                if (bytes.size % 4 != 0) return ImportResult.Failed("Size ${bytes.size} is not a multiple of 4 bytes")
                var pages = bytes.toList().chunked(4).map { c -> c.joinToString("") { "%02X".format(it) } }
                // User-area-only dumps (no UID/config pages): pad so the layout matches the chip.
                val total = when (t) { RawType.NTAG213 -> 45; RawType.NTAG215 -> 135; RawType.NTAG216 -> 231; else -> 16 }
                if (pages.size < total && bytes.size == (total - 9) * 4) pages = List(4) { "00000000" } + pages + List(5) { "00000000" }
                ImportResult.Ok(listOf(CardBuilder.ultralight("", "", "", pages, t.label.substringBefore(" (").takeIf { t != RawType.ULTRALIGHT }, src)))
            }
        }
    }
}

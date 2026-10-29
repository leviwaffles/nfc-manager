package com.nfcmanager.importers

/** MIFARE Classic Tool dump: "+Sector: N" headers followed by 32-hex-digit block lines ('-' = unreadable). */
object MctImporter : CardImporter {
    override val id = "mct"
    override val label = "MIFARE Classic Tool .mct"

    override fun matches(name: String, text: String?, bytes: ByteArray) =
        text != null && (name.endsWith(".mct", true) || text.trimStart().startsWith("+Sector:"))

    override fun parse(name: String, bytes: ByteArray, rawType: RawType?): ImportResult {
        val blocks = ArrayList<String>()
        for (raw in String(bytes, Charsets.UTF_8).lines()) {
            val l = raw.trim()
            if (l.isEmpty() || l.startsWith("+Sector")) continue
            when {
                l.matches(Regex("[0-9A-Fa-f]{32}")) -> blocks += l.uppercase()
                l.matches(Regex("-{32}")) -> blocks += ""
                else -> return ImportResult.Failed("Unexpected line in .mct file: ${l.take(40)}")
            }
        }
        if (blocks.isEmpty()) return ImportResult.Failed("No block data found")
        if (blocks.size !in listOf(20, 64, 128, 256)) return ImportResult.Failed("Block count ${blocks.size} doesn't match a Classic card")
        return ImportResult.Ok(listOf(CardBuilder.classic("", "", "", blocks, "import:mct")))
    }
}

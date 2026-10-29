package com.nfcmanager.emulation

import android.nfc.cardemulation.HostApduService
import android.os.Bundle
import com.nfcmanager.util.toHex

/**
 * Host Card Emulation. Two behaviours:
 *  1. NFC Forum Type 4 Tag: presents the saved card's NDEF message read-only.
 *  2. Replay: answers SELECT for recorded ISO-DEP AIDs with the recorded response.
 */
class EmulationService : HostApduService() {
    private var appSelected = false
    private var selectedFile = 0   // 0 none, 1 = CC, 2 = NDEF

    private val ok = byteArrayOf(0x90.toByte(), 0x00)
    private val notFound = byteArrayOf(0x6A, 0x82.toByte())
    private val insNotSupported = byteArrayOf(0x6D, 0x00)
    private val badOffset = byteArrayOf(0x6B, 0x00)

    override fun processCommandApdu(apdu: ByteArray, extras: Bundle?): ByteArray {
        if (!EmulationState.isActive()) return notFound
        val cfg = EmulationState.config.value ?: return notFound
        if (apdu.size < 4) return insNotSupported
        val ins = apdu[1].toInt() and 0xFF
        val p1 = apdu[2].toInt() and 0xFF
        val p2 = apdu[3].toInt() and 0xFF

        // SELECT by AID
        if (ins == 0xA4 && p1 == 0x04) {
            val lc = if (apdu.size > 4) apdu[4].toInt() and 0xFF else 0
            if (apdu.size < 5 + lc) return notFound
            val aid = apdu.copyOfRange(5, 5 + lc).toHex().uppercase()
            cfg.aids[aid]?.let {
                appSelected = false
                EmulationState.lastEvent.value = "Reader selected $aid"
                return it
            }
            if (aid == EmulationState.NDEF_AID && cfg.ndef != null) {
                appSelected = true; selectedFile = 0
                EmulationState.lastEvent.value = "Reader selected the NDEF application"
                return ok
            }
            return notFound
        }
        // SELECT file (CC = E103, NDEF = E104)
        if (ins == 0xA4 && p1 == 0x00 && appSelected && apdu.size >= 7) {
            return when (((apdu[5].toInt() and 0xFF) shl 8) or (apdu[6].toInt() and 0xFF)) {
                0xE103 -> { selectedFile = 1; ok }
                0xE104 -> { selectedFile = 2; ok }
                else -> notFound
            }
        }
        // READ BINARY
        if (ins == 0xB0 && appSelected && selectedFile != 0) {
            val ndef = cfg.ndef ?: return notFound
            val file = if (selectedFile == 1) capabilityContainer(ndef.size + 2) else byteArrayOf((ndef.size shr 8).toByte(), ndef.size.toByte()) + ndef
            val offset = (p1 shl 8) or p2
            var le = if (apdu.size > 4) apdu[4].toInt() and 0xFF else 256
            if (le == 0) le = 256
            if (offset > file.size) return badOffset
            EmulationState.lastEvent.value = "Reader read the NDEF message"
            return file.copyOfRange(offset, minOf(file.size, offset + le)) + ok
        }
        return insNotSupported
    }

    /** 15-byte Capability Container: read-only NDEF file E104. */
    private fun capabilityContainer(maxNdef: Int): ByteArray = byteArrayOf(
        0x00, 0x0F, 0x20, 0x00, 0x3B, 0x00, 0x34,
        0x04, 0x06, 0xE1.toByte(), 0x04, (maxNdef shr 8).toByte(), maxNdef.toByte(), 0x00, 0xFF.toByte()
    )

    override fun onDeactivated(reason: Int) { appSelected = false; selectedFile = 0 }
}

package com.nfcmanager.emulation

import android.content.ComponentName
import android.content.Context
import android.nfc.NfcAdapter
import android.nfc.cardemulation.CardEmulation
import android.content.pm.PackageManager
import com.nfcmanager.nfc.CardData
import com.nfcmanager.util.hexOrNull
import kotlinx.coroutines.flow.MutableStateFlow

/** Shared between the Emulate screen and the HCE service. config == null means emulation is off. */
object EmulationState {
    const val NDEF_AID = "D2760000850101"

    class Config(
        val cardId: Long, val name: String, val ndef: ByteArray?,
        val aids: Map<String, ByteArray>, val expiresAt: Long   // 0 = no timeout
    )

    val config = MutableStateFlow<Config?>(null)
    val lastEvent = MutableStateFlow("")

    fun isActive(): Boolean {
        val c = config.value ?: return false
        if (c.expiresAt != 0L && System.currentTimeMillis() > c.expiresAt) { config.value = null; return false }
        return true
    }

    fun start(ctx: Context, cardId: Long, name: String, card: CardData, timeoutMs: Long) {
        val aids = card.isoDepAids.mapNotNull { (k, v) -> v.hexOrNull()?.let { k.uppercase() to it } }.toMap()
        val ndef = card.ndefBytes().takeIf { it.isNotEmpty() }
        config.value = Config(cardId, name, ndef, aids, if (timeoutMs > 0) System.currentTimeMillis() + timeoutMs else 0)
        lastEvent.value = "Waiting for a reader..."
        try {
            val adapter = NfcAdapter.getDefaultAdapter(ctx)
            if (adapter != null && aids.isNotEmpty()) {
                CardEmulation.getInstance(adapter).registerAidsForService(
                    ComponentName(ctx, EmulationService::class.java), CardEmulation.CATEGORY_OTHER, aids.keys.toList()
                )
            }
        } catch (_: Exception) { }
    }

    fun stop() { config.value = null }

    fun hceSupported(ctx: Context) = ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_NFC_HOST_CARD_EMULATION)

    /** True if another service currently owns the NDEF AID (e.g. a wallet or another NFC app). */
    fun ndefAidConflict(ctx: Context): Boolean = try {
        val adapter = NfcAdapter.getDefaultAdapter(ctx)
        adapter != null && !CardEmulation.getInstance(adapter)
            .isDefaultServiceForAid(ComponentName(ctx, EmulationService::class.java), NDEF_AID)
    } catch (_: Exception) { false }
}

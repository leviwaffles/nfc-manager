package com.nfcmanager.nfc

import android.app.Activity
import android.content.Context
import android.nfc.NfcAdapter
import android.nfc.Tag
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import com.nfcmanager.emulation.EmulationState
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow

enum class NfcState { UNSUPPORTED, OFF, ON }

fun nfcState(ctx: Context): NfcState {
    val a = NfcAdapter.getDefaultAdapter(ctx) ?: return NfcState.UNSUPPORTED
    return if (a.isEnabled) NfcState.ON else NfcState.OFF
}

/**
 * Single owner of NFC reader mode. Screens that want tags call acquire()/release()
 * (via the NfcListener composable); discovered tags are broadcast on [tags].
 */
object NfcHub {
    val tags = MutableSharedFlow<Tag>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Last tag the phone reported (UID + technologies); shown on screen to help diagnose reads. */
    val lastSeen = kotlinx.coroutines.flow.MutableStateFlow("")
    /** False when the user has switched NFC off inside the app (Settings). */
    @Volatile var appEnabled = true
    private var activity: Activity? = null
    private var users = 0
    private const val FLAGS = NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
        NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V

    private var watchingEmulation = false

    fun attach(a: Activity) {
        activity = a
        // Emulation starting, stopping or timing out flips reader mode (see apply()).
        if (!watchingEmulation) { watchingEmulation = true; MainScope().launch { EmulationState.config.collect { apply() } } }
        apply()
    }
    fun detach(a: Activity) {
        if (activity === a) {
            runCatching { NfcAdapter.getDefaultAdapter(a)?.disableReaderMode(a) }
            activity = null
        }
    }
    /** Re-arming reader mode makes a card already resting on the phone get read again for the new listener. */
    fun acquire() { users++; apply() }
    /** Leaves reader mode alone, so a write still talking to the tag isn't cut off. */
    fun release() { users = maxOf(0, users - 1) }

    fun refresh() = apply()

    private fun apply() {
        val a = activity ?: return
        val adapter = NfcAdapter.getDefaultAdapter(a) ?: return
        try {
            // Reader mode stays on whenever the app is in front, even with no screen listening, so Android
            // never hands a tag to another app or its "New tag" screen; unwanted tags are just dropped.
            // It's off while emulating, because reader mode also switches card emulation off.
            if (appEnabled && adapter.isEnabled && !EmulationState.isActive()) {
                adapter.enableReaderMode(a, NfcAdapter.ReaderCallback { tag ->
                    if (users == 0) return@ReaderCallback
                    lastSeen.value = tag.id.joinToString("") { "%02X".format(it) } + "  [" + tag.techList.joinToString(", ") { t -> t.substringAfterLast('.') } + "]"
                    tags.tryEmit(tag)
                }, FLAGS, null)
            } else {
                adapter.disableReaderMode(a)
            }
        } catch (_: Exception) { }
    }
}

/** Receive tags while this composable is in the composition. */
@Composable
fun NfcListener(enabled: Boolean = true, onTag: (Tag) -> Unit) {
    val cb by rememberUpdatedState(onTag)
    DisposableEffect(enabled) {
        if (enabled) NfcHub.acquire()
        onDispose { if (enabled) NfcHub.release() }
    }
    LaunchedEffect(enabled) {
        if (enabled) NfcHub.tags.collect { cb(it) }
    }
}

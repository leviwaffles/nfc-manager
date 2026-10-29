package com.nfcmanager.nfc

import android.content.ComponentName
import android.content.pm.PackageManager
import com.nfcmanager.NfcApp
import com.nfcmanager.emulation.EmulationService
import com.nfcmanager.emulation.EmulationState

/**
 * In-app NFC on/off. Android does not let apps flip the phone's NFC radio, so this switches off
 * the app's own reader mode and card emulation (the HCE service is disabled while off).
 */
object NfcSwitch {
    fun init(app: NfcApp) = apply(app, app.prefs.nfcEnabled.value)

    fun set(app: NfcApp, on: Boolean) {
        app.prefs.setNfcEnabled(on)
        apply(app, on)
    }

    private fun apply(app: NfcApp, on: Boolean) {
        NfcHub.appEnabled = on
        if (!on) EmulationState.stop()
        runCatching {
            app.packageManager.setComponentEnabledSetting(
                ComponentName(app, EmulationService::class.java),
                if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP
            )
        }
        NfcHub.refresh()
    }
}

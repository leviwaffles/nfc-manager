package com.nfcmanager

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow

/** Small settings store backed by SharedPreferences, exposed as StateFlows. */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    val appLock = MutableStateFlow(sp.getBoolean("appLock", false))
    val blockScreens = MutableStateFlow(sp.getBoolean("blockScreens", false))
    val gridView = MutableStateFlow(sp.getBoolean("gridView", false))
    val nfcEnabled = MutableStateFlow(sp.getBoolean("nfcEnabled", true))
    val themeMode = MutableStateFlow(sp.getString("theme", "system") ?: "system")   // system | light | dark
    val disclaimerOk = MutableStateFlow(sp.getBoolean("disclaimerOk", false))
    val customKeys = MutableStateFlow((sp.getStringSet("keys", emptySet()) ?: emptySet()).toList().sorted())

    fun setAppLock(v: Boolean) { sp.edit().putBoolean("appLock", v).apply(); appLock.value = v }
    fun setBlockScreens(v: Boolean) { sp.edit().putBoolean("blockScreens", v).apply(); blockScreens.value = v }
    fun setGridView(v: Boolean) { sp.edit().putBoolean("gridView", v).apply(); gridView.value = v }
    fun setNfcEnabled(v: Boolean) { sp.edit().putBoolean("nfcEnabled", v).apply(); nfcEnabled.value = v }
    fun setThemeMode(v: String) { sp.edit().putString("theme", v).apply(); themeMode.value = v }
    fun acceptDisclaimer() { sp.edit().putBoolean("disclaimerOk", true).apply(); disclaimerOk.value = true }
    fun addKey(hex: String) { val n = (customKeys.value + hex.uppercase()).distinct().sorted(); sp.edit().putStringSet("keys", n.toSet()).apply(); customKeys.value = n }
    fun removeKey(hex: String) { val n = customKeys.value - hex; sp.edit().putStringSet("keys", n.toSet()).apply(); customKeys.value = n }
}

package com.nfcmanager.util

import android.content.Context
import android.content.Intent

data class InstalledApp(val label: String, val pkg: String)

object InstalledApps {
    /** Apps with a launcher icon, sorted by name. */
    fun launchable(ctx: Context): List<InstalledApp> {
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .map { InstalledApp(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
            .distinctBy { it.pkg }
            .sortedBy { it.label.lowercase() }
    }
}

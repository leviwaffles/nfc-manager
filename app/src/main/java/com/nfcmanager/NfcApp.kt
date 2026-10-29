package com.nfcmanager

import android.app.Application
import com.nfcmanager.data.AppDatabase
import com.nfcmanager.data.Repository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class NfcApp : Application() {
    val prefs by lazy { Prefs(this) }
    val db by lazy { AppDatabase.build(this) }
    val repo by lazy { Repository(db) }

    override fun onCreate() {
        super.onCreate()
        com.nfcmanager.nfc.NfcSwitch.init(this)
        // Empty anything that has been in the trash for more than 30 days.
        CoroutineScope(Dispatchers.IO).launch { runCatching { repo.purgeExpiredTrash() } }
    }
}

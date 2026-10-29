package com.nfcmanager

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nfcmanager.nfc.NfcHub
import com.nfcmanager.security.Security
import com.nfcmanager.ui.AppRoot
import com.nfcmanager.ui.EmptyState
import com.nfcmanager.ui.theme.NfcTheme

class MainActivity : FragmentActivity() {
    private var stoppedAt = 0L
    private var authenticating = false
    private val locked = mutableStateOf(false)
    private val app get() = application as NfcApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) takeLaunchTarget(intent)
        locked.value = app.prefs.appLock.value
        setContent {
            val mode by app.prefs.themeMode.collectAsStateWithLifecycle()
            val dark = when (mode) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
            SideEffect {
                // Keep status/navigation bar icons readable for the chosen theme.
                val style = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            NfcTheme(darkTheme = dark) {
                val lockOn by app.prefs.appLock.collectAsStateWithLifecycle()
                if (lockOn && locked.value) {
                    Surface(Modifier.fillMaxSize()) {
                        Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            EmptyState(Icons.Outlined.Lock, "Locked", "Unlock to view your saved cards.") {
                                Button(onClick = { authenticate() }) { Text("Unlock") }
                            }
                        }
                    }
                } else AppRoot()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeLaunchTarget(intent)
    }

    private fun takeLaunchTarget(i: Intent?) {
        i?.getStringExtra(LaunchTarget.EXTRA)?.let { LaunchTarget.route.value = it; i.removeExtra(LaunchTarget.EXTRA) }
    }

    private fun authenticate() {
        if (authenticating) return
        authenticating = true
        Security.prompt(this, onOk = { authenticating = false; locked.value = false }, onFail = { authenticating = false })
    }

    override fun onStart() {
        super.onStart()
        if (app.prefs.appLock.value && !authenticating && stoppedAt > 0 && System.currentTimeMillis() - stoppedAt > 30_000) locked.value = true
    }

    override fun onResume() {
        super.onResume()
        NfcHub.attach(this)
        if (app.prefs.appLock.value && locked.value) authenticate()
    }

    override fun onPause() { NfcHub.detach(this); super.onPause() }
    override fun onStop() { stoppedAt = System.currentTimeMillis(); super.onStop() }
}

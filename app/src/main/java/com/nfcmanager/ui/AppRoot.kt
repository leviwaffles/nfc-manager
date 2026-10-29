@file:OptIn(ExperimentalMaterial3Api::class)

package com.nfcmanager.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.nfcmanager.LaunchTarget
import com.nfcmanager.NfcApp
import com.nfcmanager.ui.cards.CardDetailScreen
import com.nfcmanager.ui.cards.CardsScreen
import com.nfcmanager.ui.cards.CompareScreen
import com.nfcmanager.ui.scan.ScanLogScreen
import com.nfcmanager.ui.emulate.EmulateScreen
import com.nfcmanager.ui.importexport.ImportScreen
import com.nfcmanager.ui.scan.ScanScreen
import com.nfcmanager.ui.settings.SettingsScreen
import com.nfcmanager.ui.settings.TrashScreen
import com.nfcmanager.ui.write.WriteHistoryScreen
import com.nfcmanager.ui.write.WriteScreen

private data class Tab(val route: String, val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

private val TABS = listOf(
    Tab("cards", "Cards", Icons.Outlined.FolderOpen),
    Tab("scan", "Scan", Icons.Outlined.Nfc),
    Tab("write", "Write", Icons.Outlined.Edit),
    Tab("emulate", "Emulate", Icons.Outlined.CreditCard),
    Tab("settings", "Settings", Icons.Outlined.Settings)
)

@Composable
fun AppRoot() {
    val nav = rememberNavController()
    val app = LocalContext.current.applicationContext as NfcApp
    val accepted by app.prefs.disclaimerOk.collectAsStateWithLifecycle()
    val entry by nav.currentBackStackEntryAsState()
    val current = entry?.destination?.route?.substringBefore('?')

    // Always land on the tab's own screen (no saved/restored nested screens, which could leave the bar stuck).
    fun goTab(route: String) {
        if (route == "cards") { nav.popBackStack("cards", false); return }
        nav.navigate(route) {
            popUpTo("cards") { inclusive = false }
            launchSingleTop = true
        }
    }

    // Quick Settings tile (and any other launcher shortcut) asks for a tab here.
    val target by LaunchTarget.route.collectAsStateWithLifecycle()
    LaunchedEffect(target) { target?.let { goTab(it); LaunchTarget.route.value = null } }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (current in TABS.map { it.route }) {
                NavigationBar(containerColor = MaterialTheme.colorScheme.background) {
                    TABS.forEach { t ->
                        NavigationBarItem(
                            selected = current == t.route, onClick = { goTab(t.route) },
                            icon = { Icon(t.icon, t.label) }, label = { Text(t.label, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall) },
                            colors = NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primaryContainer)
                        )
                    }
                }
            }
        }
    ) { pad ->
        NavHost(nav, startDestination = "cards", modifier = Modifier.padding(pad)) {
            composable("cards") { CardsScreen(onOpenCard = { nav.navigate("card/$it") }, onWrite = { nav.navigate("write?cardId=$it") }, onImport = { nav.navigate("import") }, onTrash = { nav.navigate("trash") }) }
            composable("scan") { ScanScreen(onSaved = {}, onLog = { nav.navigate("scanlog") }) }
            composable("scanlog") { ScanLogScreen(onBack = { nav.popBackStack() }, onCompare = { a, b -> nav.navigate("compare/$a/$b") }) }
            composable("compare/{a}/{b}") { be ->
                CompareScreen(be.arguments?.getString("a") ?: "", be.arguments?.getString("b") ?: "") { nav.popBackStack() }
            }
            composable("write?cardId={cardId}", arguments = listOf(navArgument("cardId") { type = NavType.LongType; defaultValue = -1L })) { be ->
                WriteScreen(be.arguments?.getLong("cardId") ?: -1L, onHistory = { nav.navigate("history") }, onSaved = {})
            }
            composable("emulate?cardId={cardId}", arguments = listOf(navArgument("cardId") { type = NavType.LongType; defaultValue = -1L })) { be ->
                EmulateScreen(be.arguments?.getLong("cardId") ?: -1L)
            }
            composable("settings") { SettingsScreen(onHistory = { nav.navigate("history") }, onTrash = { nav.navigate("trash") }, onImport = { nav.navigate("import") }) }
            composable("card/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { be ->
                CardDetailScreen(be.arguments?.getLong("id") ?: -1L, onBack = { nav.popBackStack() },
                    onEmulate = { nav.navigate("emulate?cardId=$it") }, onWrite = { nav.navigate("write?cardId=$it") },
                    onCompare = { a, b -> nav.navigate("compare/$a/$b") })
            }
            composable("trash") { TrashScreen { nav.popBackStack() } }
            composable("history") { WriteHistoryScreen { nav.popBackStack() } }
            composable("import") { ImportScreen { nav.popBackStack() } }
        }
    }

    if (!accepted) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Before you start") },
            text = {
                Text("NFC Card Manager is for cards you own or are authorized to use and program. Copying access-control, payment or transit cards without permission may be illegal, and those systems often use protections that make copies unusable anyway.\n\nSaved card data can be sensitive, so the database is encrypted; you can also turn on app lock in Settings.",
                    fontWeight = FontWeight.Normal)
            },
            confirmButton = { TextButton(onClick = { app.prefs.acceptDisclaimer() }) { Text("I understand") } }
        )
    }
}

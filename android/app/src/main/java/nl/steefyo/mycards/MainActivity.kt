package nl.steefyo.mycards

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import kotlinx.coroutines.flow.MutableStateFlow
import nl.steefyo.mycards.ui.CardScreen
import nl.steefyo.mycards.ui.EditScreen
import nl.steefyo.mycards.ui.HomeScreen
import nl.steefyo.mycards.ui.ScanScreen
import nl.steefyo.mycards.ui.CardsTheme

class MainActivity : ComponentActivity() {
    private val openCard = MutableStateFlow<Long?>(null)
    private val openRoute = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handle(intent)
        setContent {
            CardsTheme { AppNav(openCard, openRoute) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        val id = intent?.getLongExtra(EXTRA_CARD_ID, -1L) ?: -1L
        if (id >= 0) openCard.value = id
        // Used by the screenshot workflow (see .github/workflows/screenshots.yml).
        if (intent?.getBooleanExtra(DemoData.EXTRA_SEED, false) == true) {
            lifecycleScope.launch { DemoData.seedIfEmpty(this@MainActivity) }
        }
        intent?.getStringExtra(DemoData.EXTRA_ROUTE)?.let { route ->
            if (DemoData.isAllowedRoute(route)) {
                lifecycleScope.launch {
                    if (route.endsWith("crop=true")) DemoData.prepareCropSource(this@MainActivity)
                    openRoute.value = route
                }
            }
        }
    }

    companion object {
        const val EXTRA_CARD_ID = "card_id"

        /** Opens the app straight on a card's barcode (used by widgets, shortcuts, tile). */
        fun cardIntent(context: Context, cardId: Long): Intent =
            Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .setData(Uri.parse("mycards://card/$cardId"))
                .putExtra(EXTRA_CARD_ID, cardId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
}

@Composable
private fun AppNav(openCard: MutableStateFlow<Long?>, openRoute: MutableStateFlow<String?>) {
    val nav = rememberNavController()

    NavHost(navController = nav, startDestination = "home") {
        composable("home") {
            HomeScreen(
                onOpen = { id -> nav.navigate("card/$id") },
                onAdd = { group -> nav.navigate("edit/-1?group=${group ?: -1}") },
            )
        }
        composable(
            "card/{id}",
            arguments = listOf(navArgument("id") { type = NavType.LongType }),
        ) { entry ->
            CardScreen(
                id = entry.arguments?.getLong("id") ?: -1L,
                onBack = { nav.popBackStack() },
                onEdit = { id -> nav.navigate("edit/$id") },
            )
        }
        composable("scan") {
            ScanScreen(onBack = { nav.popBackStack() })
        }
        composable(
            "edit/{id}?crop={crop}&group={group}&color={color}",
            arguments = listOf(
                navArgument("id") { type = NavType.LongType },
                navArgument("crop") { type = NavType.BoolType; defaultValue = false },
                navArgument("group") { type = NavType.LongType; defaultValue = -1L },
                navArgument("color") { type = NavType.BoolType; defaultValue = false },
            ),
        ) { entry ->
            EditScreen(
                id = entry.arguments?.getLong("id") ?: -1L,
                openCrop = entry.arguments?.getBoolean("crop") ?: false,
                initialGroup = entry.arguments?.getLong("group")?.takeIf { it >= 0 },
                openColor = entry.arguments?.getBoolean("color") ?: false,
                onScan = { nav.navigate("scan") },
                onSaved = { id -> nav.navigate("card/$id") { popUpTo("home") } },
                onDeleted = { nav.popBackStack("home", inclusive = false) },
                onBack = { nav.popBackStack() },
            )
        }
    }

    // Widget / shortcut / tile asked for a specific card.
    val pending by openCard.collectAsState()
    LaunchedEffect(pending) {
        val id = pending ?: return@LaunchedEffect
        nav.navigate("card/$id") { popUpTo("home") }
        openCard.value = null
    }
    val route by openRoute.collectAsState()
    LaunchedEffect(route) {
        val r = route ?: return@LaunchedEffect
        nav.navigate(r) { popUpTo("home") }
        openRoute.value = null
    }
}

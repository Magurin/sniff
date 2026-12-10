package app.sniff.ui

import android.net.Uri
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.activity.compose.ReportDrawn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.sniff.AppContainer
import app.sniff.ui.home.HomeScreen
import app.sniff.ui.onboarding.OnboardingScreen
import app.sniff.ui.settings.SettingsScreen
import app.sniff.ui.token.TokenScreen
import com.solanamobile.seekerconnect.compose.SeekerConnectDialogs
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import app.sniff.ui.search.SearchScreen
import app.sniff.ui.wallet.WalletScreen
import app.sniff.ui.watch.WatchlistScreen

/**
 * Navigation routes. Open the token screen from outside with [SniffIntents.openToken].
 *
 * [HOME] and [SEARCH] take optional query arguments; navigate to the plain route (or the
 * builders below), never to the `*_PATTERN` strings.
 */
object Routes {
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
    const val SETTINGS = "settings"
    const val TOKEN = "token/{address}"
    const val SEARCH = "search"
    const val WATCHLIST = "watchlist"
    const val WALLET = "wallet"

    const val ARG_DEMO = "demo"
    const val ARG_QUERY = "q"
    internal const val HOME_PATTERN = "$HOME?$ARG_DEMO={$ARG_DEMO}"
    internal const val SEARCH_PATTERN = "$SEARCH?$ARG_QUERY={$ARG_QUERY}"

    fun token(address: String) = "token/" + Uri.encode(address)

    /** Home that starts the live demo right away (the end of onboarding). */
    fun homeWithDemo() = "$HOME?$ARG_DEMO=true"

    /** Search with [query] already typed. */
    fun search(query: String) = "$SEARCH?$ARG_QUERY=" + Uri.encode(query)
}

/**
 * UI root: onboarding gate, navigation, and the Seeker Connect dialogs (rendered once here).
 *
 * @param pendingMint mint from [SniffIntents.EXTRA_MINT]; consumed with [onMintConsumed]
 */
@Composable
fun SniffRoot(container: AppContainer, pendingMint: StateFlow<String?>, onMintConsumed: () -> Unit) {
    val onboardingFlow = remember(container) { container.settings.settings.map { it.onboardingDone } }
    val onboardingDone by onboardingFlow.collectAsStateWithLifecycle(initialValue = null)
    val mint by pendingMint.collectAsStateWithLifecycle()

    // Surface (not Box) so screens inherit onBackground as their content color.
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        val done = onboardingDone
        if (done != null) {
            val nav = rememberNavController()
            // Fixed at first composition: finishing onboarding navigates instead of swapping the graph.
            val start = remember { if (done) Routes.HOME_PATTERN else Routes.ONBOARDING }
            SniffNavHost(nav, startDestination = start)
            // Start-up metric (time to full display): the first screen is composed, not just the
            // empty background drawn while the settings load. No visible effect.
            ReportDrawn()
            LaunchedEffect(mint) {
                val m = mint ?: return@LaunchedEffect
                nav.navigate(Routes.token(m)) { launchSingleTop = true }
                onMintConsumed()
            }
        }
    }
    SeekerConnectDialogs(container.seekerWallet.dialogs)
}

/** Home (with its trending list), popping back to it when it is on the stack. */
private fun NavHostController.backToHome() {
    if (!popBackStack(Routes.HOME, inclusive = false)) navigate(Routes.HOME) { launchSingleTop = true }
}

/**
 * The back arrow of a screen above Home. A second tap during the pop animation finds nothing
 * below Home: popping then would empty the stack and leave a blank screen.
 */
private fun NavHostController.back() {
    if (previousBackStackEntry != null) popBackStack()
}

@Composable
private fun SniffNavHost(nav: NavHostController, startDestination: String) {
    NavHost(
        navController = nav,
        startDestination = startDestination,
        enterTransition = { slideInHorizontally { it / 5 } + fadeIn() },
        exitTransition = { fadeOut() },
        popEnterTransition = { fadeIn() },
        popExitTransition = { slideOutHorizontally { it / 5 } + fadeOut() },
    ) {
        composable(Routes.ONBOARDING) {
            OnboardingScreen(onFinished = { showDemo ->
                nav.navigate(if (showDemo) Routes.homeWithDemo() else Routes.HOME) {
                    popUpTo(Routes.ONBOARDING) { inclusive = true }
                    launchSingleTop = true
                }
            })
        }
        composable(
            Routes.HOME_PATTERN,
            arguments = listOf(navArgument(Routes.ARG_DEMO) { type = NavType.BoolType; defaultValue = false }),
        ) { entry ->
            val autoDemo = entry.savedStateHandle.get<Boolean>(Routes.ARG_DEMO) ?: false
            HomeScreen(
                onOpenToken = { nav.navigate(Routes.token(it)) },
                onOpenSettings = { nav.navigate(Routes.SETTINGS) { launchSingleTop = true } },
                onOpenRoute = { nav.navigate(it) { launchSingleTop = true } },
                autoStartDemo = autoDemo,
                // Once: back on home later (or after rotation) the demo does not start again.
                onAutoStartDemoConsumed = { entry.savedStateHandle[Routes.ARG_DEMO] = false },
            )
        }
        composable(
            Routes.SEARCH_PATTERN,
            arguments = listOf(navArgument(Routes.ARG_QUERY) { type = NavType.StringType; defaultValue = "" }),
        ) { entry ->
            SearchScreen(
                onBack = { nav.back() },
                onOpenToken = { nav.navigate(Routes.token(it)) },
                initialQuery = entry.arguments?.getString(Routes.ARG_QUERY).orEmpty(),
            )
        }
        composable(Routes.WATCHLIST) {
            WatchlistScreen(
                onBack = { nav.back() },
                onOpenToken = { nav.navigate(Routes.token(it)) },
                onOpenWallet = { nav.navigate(Routes.WALLET) { launchSingleTop = true } },
                onBrowseTrending = { nav.backToHome() },
            )
        }
        composable(Routes.WALLET) {
            WalletScreen(
                onBack = { nav.back() },
                onOpenToken = { nav.navigate(Routes.token(it)) },
                onBrowseTrending = { nav.backToHome() },
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(onBack = { nav.back() })
        }
        composable(Routes.TOKEN, arguments = listOf(navArgument("address") { type = NavType.StringType })) { entry ->
            val address = entry.arguments?.getString("address").orEmpty()
            TokenScreen(address = address, onBack = {
                if (!nav.popBackStack()) nav.navigate(Routes.HOME) { popUpTo(0) }
            })
        }
    }
}

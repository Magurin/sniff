package app.sniff.ui

import android.net.Uri
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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

/** Navigation routes. Open the token screen from outside with [SniffIntents.openToken]. */
object Routes {
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
    const val SETTINGS = "settings"
    const val TOKEN = "token/{address}"
    const val SEARCH = "search"
    const val WATCHLIST = "watchlist"
    const val WALLET = "wallet"

    fun token(address: String) = "token/" + Uri.encode(address)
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
            val start = remember { if (done) Routes.HOME else Routes.ONBOARDING }
            SniffNavHost(nav, startDestination = start)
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
            OnboardingScreen(onFinished = {
                nav.navigate(Routes.HOME) { popUpTo(Routes.ONBOARDING) { inclusive = true } }
            })
        }
        composable(Routes.HOME) {
            HomeScreen(
                onOpenToken = { nav.navigate(Routes.token(it)) },
                onOpenSettings = { nav.navigate(Routes.SETTINGS) { launchSingleTop = true } },
                onOpenRoute = { nav.navigate(it) { launchSingleTop = true } },
            )
        }
        composable(Routes.SEARCH) {
            SearchScreen(onBack = { nav.popBackStack() }, onOpenToken = { nav.navigate(Routes.token(it)) })
        }
        composable(Routes.WATCHLIST) {
            WatchlistScreen(
                onBack = { nav.popBackStack() },
                onOpenToken = { nav.navigate(Routes.token(it)) },
                onOpenWallet = { nav.navigate(Routes.WALLET) { launchSingleTop = true } },
                onBrowseTrending = { nav.backToHome() },
            )
        }
        composable(Routes.WALLET) {
            WalletScreen(
                onBack = { nav.popBackStack() },
                onOpenToken = { nav.navigate(Routes.token(it)) },
                onBrowseTrending = { nav.backToHome() },
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(onBack = { nav.popBackStack() })
        }
        composable(Routes.TOKEN, arguments = listOf(navArgument("address") { type = NavType.StringType })) { entry ->
            val address = entry.arguments?.getString("address").orEmpty()
            TokenScreen(address = address, onBack = {
                if (!nav.popBackStack()) nav.navigate(Routes.HOME) { popUpTo(0) }
            })
        }
    }
}

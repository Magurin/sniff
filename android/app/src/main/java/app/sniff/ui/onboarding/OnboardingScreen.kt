package app.sniff.ui.onboarding

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.sniff.appContainer
import app.sniff.core.model.WalletSession
import app.sniff.ui.components.Format
import app.sniff.ui.components.Pill
import app.sniff.ui.components.PrimaryButton
import app.sniff.ui.components.SniffCard
import app.sniff.ui.components.SniffIcons
import app.sniff.ui.components.SniffMark
import app.sniff.ui.components.toUiError
import app.sniff.ui.settings.rememberAccessState
import app.sniff.ui.theme.SniffTheme
import app.sniff.ui.theme.SniffType
import com.solanamobile.seekerconnect.compose.SeekerConnectButton
import kotlinx.coroutines.launch

enum class OnboardingStep { WELCOME, WALLET, ALERTS, NOTIFY, PRIVACY }

data class OnboardingUiState(
    val step: OnboardingStep,
    val wallet: WalletSession? = null,
    val walletError: String? = null,
    val connecting: Boolean = false,
    val listenerEnabled: Boolean = false,
    val canPostNotifications: Boolean = false,
)

@Composable
fun OnboardingScreen(onFinished: () -> Unit) {
    val container = LocalContext.current.appContainer
    val wallet by container.wallet.session.collectAsStateWithLifecycle()
    val access = rememberAccessState()
    val host = LocalActivity.current as? ComponentActivity
    val scope = rememberCoroutineScope()
    var step by rememberSaveable { mutableIntStateOf(0) }
    var connecting by remember { mutableStateOf(false) }
    var walletError by remember { mutableStateOf<String?>(null) }
    val steps = OnboardingStep.entries

    OnboardingContent(
        state = OnboardingUiState(steps[step], wallet, walletError, connecting, access.listenerEnabled, access.canPostNotifications),
        onNext = {
            if (step < steps.lastIndex) {
                step++
            } else {
                scope.launch {
                    container.settings.update { it.copy(onboardingDone = true) }
                    onFinished()
                }
            }
        },
        onBack = { if (step > 0) step-- },
        onConnect = {
            if (host != null) {
                connecting = true
                walletError = null
                scope.launch {
                    walletError = try {
                        container.wallet.connect(host)
                        null
                    } catch (e: Exception) {
                        e.toUiError().let { "${it.title}. ${it.message}" }
                    }
                    connecting = false
                }
            }
        },
        onOpenListenerSettings = access.openListenerSettings,
        onRequestNotifications = access.requestPostNotifications,
    )
}

@Composable
fun OnboardingContent(
    state: OnboardingUiState,
    onNext: () -> Unit,
    onBack: () -> Unit,
    onConnect: () -> Unit,
    onOpenListenerSettings: () -> Unit,
    onRequestNotifications: () -> Unit,
) {
    val step = state.step
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .background(Brush.verticalGradient(0f to MaterialTheme.colorScheme.primary.copy(alpha = 0.14f), 0.45f to Color.Transparent)),
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                StepDots(step.ordinal, OnboardingStep.entries.size, Modifier.weight(1f))
                if (step != OnboardingStep.WELCOME && step != OnboardingStep.PRIVACY) {
                    TextButton(onClick = onNext, modifier = Modifier.testTag("skip")) { Text("Skip", color = SniffTheme.colors.muted) }
                }
            }
            AnimatedContent(
                targetState = step,
                transitionSpec = { (slideInHorizontally { it / 6 } + fadeIn()) togetherWith fadeOut() },
                modifier = Modifier.weight(1f),
                label = "onboardingStep",
            ) { s ->
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
                    when (s) {
                        OnboardingStep.WELCOME -> Welcome()
                        OnboardingStep.WALLET -> WalletStep(state, onConnect)
                        OnboardingStep.ALERTS -> AlertsStep(state.listenerEnabled, onOpenListenerSettings)
                        OnboardingStep.NOTIFY -> NotifyStep(state.canPostNotifications, onRequestNotifications)
                        OnboardingStep.PRIVACY -> PrivacyStep()
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (step != OnboardingStep.WELCOME) {
                    TextButton(onClick = onBack) { Text("Back", color = SniffTheme.colors.muted) }
                    Spacer(Modifier.width(8.dp))
                }
                PrimaryButton(
                    text = when (step) {
                        OnboardingStep.WELCOME -> "Get started"
                        OnboardingStep.PRIVACY -> "Start sniffing"
                        else -> "Continue"
                    },
                    onClick = onNext,
                    modifier = Modifier.weight(1f).testTag("onboardingNext"),
                )
            }
        }
    }
}

@Composable
private fun StepDots(current: Int, count: Int, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(count) { i ->
            Box(
                Modifier
                    .height(6.dp)
                    .width(if (i == current) 22.dp else 6.dp)
                    .clip(CircleShape)
                    .background(if (i <= current) MaterialTheme.colorScheme.primary else SniffTheme.colors.line),
            )
        }
    }
}

@Composable
private fun StepHeader(icon: ImageVector?, title: String, body: String) {
    if (icon != null) {
        Box(Modifier.size(64.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(30.dp), tint = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(20.dp))
    }
    Text(title, style = MaterialTheme.typography.headlineMedium)
    Spacer(Modifier.height(10.dp))
    Text(body, style = MaterialTheme.typography.bodyLarge, color = SniffTheme.colors.muted)
}

@Composable
private fun ColumnScope.Welcome() {
    SniffMark(88.dp, Modifier.align(Alignment.Start))
    Spacer(Modifier.height(16.dp))
    StepHeader(null, "Know the token before you buy it", "Sniff turns any Solana token address on your phone into a plain-English verdict in seconds.")
    Spacer(Modifier.height(24.dp))
    Bullet(SniffIcons.Bell, "Catches addresses from your chats, shares and clipboard")
    Bullet(SniffIcons.Search, "Explains every red flag with CoinGecko on-chain data")
    Bullet(SniffIcons.Flag, "Flag scams and buy with a tap of your Seeker wallet")
}

@Composable
private fun Bullet(icon: ImageVector, text: String) {
    Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(14.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun WalletStep(state: OnboardingUiState, onConnect: () -> Unit) {
    StepHeader(
        SniffIcons.Wallet,
        "Connect your wallet",
        "Your wallet signs scam/legit votes (free, no transaction) and buys. Sniff never sees your keys. You can do this later.",
    )
    Spacer(Modifier.height(24.dp))
    val wallet = state.wallet
    if (wallet == null) {
        SeekerConnectButton(onClick = onConnect, modifier = Modifier.fillMaxWidth().testTag("connect"), enabled = !state.connecting)
        state.walletError?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.danger)
        }
    } else {
        SniffCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(SniffIcons.CheckCircle, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Column {
                    Text("Wallet connected", style = MaterialTheme.typography.titleSmall)
                    Text(Format.shortAddress(wallet.address, 6, 6), style = SniffType.mono, color = SniffTheme.colors.muted)
                }
            }
        }
    }
}

@Composable
private fun AlertsStep(enabled: Boolean, onOpenSettings: () -> Unit) {
    StepHeader(
        SniffIcons.Bell,
        "Catch addresses in chats",
        "Allow notification access and Sniff checks token addresses as they arrive in Telegram, X, Discord and other chats you pick.",
    )
    Spacer(Modifier.height(20.dp))
    SniffCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Notification access", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Pill(if (enabled) "On" else "Off", if (enabled) SniffTheme.colors.noRedFlags else SniffTheme.colors.unknown)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "Android will show a strong warning. Sniff only looks for token addresses; message text stays on your phone.",
            style = MaterialTheme.typography.bodySmall,
            color = SniffTheme.colors.muted,
        )
        if (!enabled) {
            Spacer(Modifier.height(12.dp))
            PrimaryButton("Open settings", onOpenSettings, Modifier.fillMaxWidth().testTag("openListenerSettings"), icon = SniffIcons.OpenInNew)
        }
    }
}

@Composable
private fun NotifyStep(granted: Boolean, onRequest: () -> Unit) {
    StepHeader(
        SniffIcons.Bolt,
        "Get the verdict right away",
        "Sniff shows a notification with the verdict, so you see the red flags before you open the chart.",
    )
    Spacer(Modifier.height(20.dp))
    if (granted) {
        Pill("Notifications allowed", SniffTheme.colors.noRedFlags, icon = SniffIcons.Check)
    } else {
        PrimaryButton("Allow notifications", onRequest, Modifier.fillMaxWidth().testTag("allowNotifications"), icon = SniffIcons.Bell)
    }
}

@Composable
private fun PrivacyStep() {
    StepHeader(SniffIcons.Lock, "What leaves your phone", "Short version: only the token address.")
    Spacer(Modifier.height(20.dp))
    SniffCard {
        PrivacyLine("Sniff's server gets the token address and nothing else, then asks CoinGecko about it.")
        PrivacyLine("Message text and screenshots are read on your phone. They are never uploaded or logged.")
        PrivacyLine("Votes are signed text messages. No funds move and no fees are paid.")
        PrivacyLine("Turn chat alerts off at any time in Settings.")
    }
    Spacer(Modifier.height(12.dp))
    Text(
        "Verdicts describe observable facts. They are not financial advice.",
        style = MaterialTheme.typography.bodySmall,
        color = SniffTheme.colors.muted,
        textAlign = TextAlign.Start,
    )
}

@Composable
private fun PrivacyLine(text: String) {
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
        Icon(SniffIcons.Check, null, Modifier.size(18.dp).padding(top = 2.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

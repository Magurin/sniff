package app.sniff.ui.onboarding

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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.sniff.appContainer
import app.sniff.ui.components.Pill
import app.sniff.ui.components.PrimaryButton
import app.sniff.ui.components.SecondaryButton
import app.sniff.ui.components.SniffCard
import app.sniff.ui.components.SniffIcons
import app.sniff.ui.components.SniffMark
import app.sniff.ui.components.rememberStackActions
import app.sniff.ui.settings.rememberAccessState
import app.sniff.ui.theme.SniffTheme
import kotlinx.coroutines.launch

/**
 * Welcome, what chat alerts do (and what leaves the phone), the two permissions they need, then a
 * live check. No wallet step: voting and buying connect the wallet when they first need it.
 */
enum class OnboardingStep { WELCOME, ALERTS, NOTIFY, READY }

data class OnboardingUiState(
    val step: OnboardingStep,
    val listenerEnabled: Boolean = false,
    val canPostNotifications: Boolean = false,
) {
    /** Both switches of chat alerts are on. */
    val alertsReady: Boolean get() = listenerEnabled && canPostNotifications
}

/** @param onFinished called once onboarding is stored as done; `true` = start the live demo on home */
@Composable
fun OnboardingScreen(onFinished: (showDemo: Boolean) -> Unit) {
    val container = LocalContext.current.appContainer
    val access = rememberAccessState()
    val scope = rememberCoroutineScope()
    var step by rememberSaveable { mutableIntStateOf(0) }
    val steps = OnboardingStep.entries
    val finish: (Boolean) -> Unit = { demo ->
        scope.launch {
            container.settings.update { it.copy(onboardingDone = true) }
            onFinished(demo)
        }
    }

    OnboardingContent(
        state = OnboardingUiState(steps[step], access.listenerEnabled, access.canPostNotifications),
        onNext = { if (step < steps.lastIndex) step++ else finish(true) },
        onBack = { if (step > 0) step-- },
        onOpenListenerSettings = access.openListenerSettings,
        onRequestNotifications = access.requestPostNotifications,
        onSkipDemo = { finish(false) },
    )
}

/**
 * @param onNext next step; on [OnboardingStep.READY] it finishes and starts the live demo
 * @param onSkipDemo [OnboardingStep.READY]: finish without the demo
 */
@Composable
fun OnboardingContent(
    state: OnboardingUiState,
    onNext: () -> Unit,
    onBack: () -> Unit,
    onOpenListenerSettings: () -> Unit,
    onRequestNotifications: () -> Unit,
    onSkipDemo: () -> Unit,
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
                if (step == OnboardingStep.ALERTS || step == OnboardingStep.NOTIFY) {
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
                        OnboardingStep.ALERTS -> AlertsStep()
                        OnboardingStep.NOTIFY -> NotifyStep(state, onOpenListenerSettings, onRequestNotifications)
                        OnboardingStep.READY -> ReadyStep(state.alertsReady)
                    }
                }
            }
            val next: @Composable (Modifier) -> Unit = { modifier ->
                PrimaryButton(
                    text = when (step) {
                        OnboardingStep.WELCOME -> "Get started"
                        OnboardingStep.READY -> "Show me a live check"
                        else -> "Continue"
                    },
                    onClick = onNext,
                    modifier = modifier.testTag("onboardingNext"),
                    icon = if (step == OnboardingStep.READY) SniffIcons.PlayCircle else null,
                )
            }
            if (rememberStackActions()) {
                // Large font or narrow screen: the main button gets the full width, Back goes under it.
                next(Modifier.fillMaxWidth())
                if (step != OnboardingStep.WELCOME) {
                    TextButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                        Text("Back", color = SniffTheme.colors.muted)
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (step != OnboardingStep.WELCOME) {
                        TextButton(onClick = onBack) { Text("Back", color = SniffTheme.colors.muted) }
                        Spacer(Modifier.width(8.dp))
                    }
                    next(Modifier.weight(1f))
                }
            }
            if (step == OnboardingStep.READY) {
                TextButton(onClick = onSkipDemo, modifier = Modifier.align(Alignment.CenterHorizontally).testTag("skipDemo")) {
                    Text("Skip, go to home", color = SniffTheme.colors.muted)
                }
            }
        }
    }
}

@Composable
private fun StepDots(current: Int, count: Int, modifier: Modifier) {
    Row(
        modifier.clearAndSetSemantics { contentDescription = "Step ${current + 1} of $count" },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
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
    Text(title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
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
    Bullet(SniffIcons.Wallet, "Vote on scams and buy with your Seeker wallet when you need to")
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
private fun AlertsStep() {
    StepHeader(
        SniffIcons.Bell,
        "Catch risky tokens in your chats",
        "When a token address lands in Telegram, X, Discord, WhatsApp, Signal or a browser notification, Sniff checks it and pops the verdict up over the chat.",
    )
    Spacer(Modifier.height(20.dp))
    SniffCard(modifier = Modifier.testTag("privacyCard")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(SniffIcons.Lock, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(10.dp))
            Text("Only the token address leaves your phone", style = MaterialTheme.typography.titleSmall)
        }
        Spacer(Modifier.height(6.dp))
        CheckLine("Message text and screenshots are read on your phone. They are never uploaded or logged.")
        CheckLine("Sniff's server gets the address and asks CoinGecko about it.")
        CheckLine("Votes are signed text messages. No funds move and no fees are paid.")
        CheckLine("Turn chat alerts off at any time in Settings.")
    }
    Spacer(Modifier.height(12.dp))
    Text(
        "Verdicts describe observable facts. They are not financial advice.",
        style = MaterialTheme.typography.bodySmall,
        color = SniffTheme.colors.muted,
    )
}

@Composable
private fun CheckLine(text: String) {
    Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
        Icon(SniffIcons.Check, null, Modifier.size(18.dp).padding(top = 2.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun NotifyStep(state: OnboardingUiState, onOpenListenerSettings: () -> Unit, onRequestNotifications: () -> Unit) {
    StepHeader(
        SniffIcons.Bolt,
        "Turn on chat alerts",
        "Android asks for two things, one at a time. Share, text selection and paste work without them.",
    )
    Spacer(Modifier.height(20.dp))
    PermissionCard(
        number = 1,
        title = "Read chat notifications",
        body = "Lets Sniff spot token addresses in new notifications from Telegram, X, Discord, WhatsApp, Signal and " +
            "common browsers (change the list in Settings). Android shows a strong " +
            "warning here: Sniff only looks for addresses, and the message text stays on your phone. " +
            // Android 13+ blocks this switch for an APK installed from a browser or a file manager.
            "If the switch is greyed out, open Sniff's App info, tap the three-dot menu and choose Allow restricted settings.",
        granted = state.listenerEnabled,
        action = "Open settings",
        actionIcon = SniffIcons.OpenInNew,
        onAction = onOpenListenerSettings,
        tag = "openListenerSettings",
    )
    Spacer(Modifier.height(12.dp))
    PermissionCard(
        number = 2,
        title = "Show verdict alerts",
        body = "Lets Sniff pop the verdict up over your chat, with one long buzz for Danger, so you see the red flags before you open the chart.",
        granted = state.canPostNotifications,
        action = "Allow notifications",
        actionIcon = SniffIcons.Bell,
        onAction = onRequestNotifications,
        tag = "allowNotifications",
    )
}

@Composable
private fun PermissionCard(
    number: Int,
    title: String,
    body: String,
    granted: Boolean,
    action: String,
    actionIcon: ImageVector,
    onAction: () -> Unit,
    tag: String,
) {
    SniffCard {
        // "1, Read chat notifications, Off" in one TalkBack stop.
        Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(26.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) { Text(number.toString(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) }
            Spacer(Modifier.width(10.dp))
            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Pill(if (granted) "On" else "Off", if (granted) SniffTheme.colors.noRedFlags else SniffTheme.colors.unknown, icon = if (granted) SniffIcons.Check else null)
        }
        Spacer(Modifier.height(6.dp))
        Text(body, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted)
        if (!granted) {
            Spacer(Modifier.height(12.dp))
            SecondaryButton(action, onAction, Modifier.fillMaxWidth().testTag(tag), icon = actionIcon)
        }
    }
}

@Composable
private fun ReadyStep(alertsReady: Boolean) {
    StepHeader(
        SniffIcons.PlayCircle,
        "Let's catch one",
        "Sniff makes up a chat message with a real token address, a risky one when it can find one, and runs it " +
            "through the same check as a real chat. The alert drops in a few seconds later.",
    )
    Spacer(Modifier.height(20.dp))
    SniffCard(modifier = Modifier.testTag("readyStatus")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (alertsReady) SniffIcons.CheckCircle else SniffIcons.Info,
                null,
                Modifier.size(20.dp),
                tint = if (alertsReady) SniffTheme.colors.noRedFlags else SniffTheme.colors.caution,
            )
            Spacer(Modifier.width(10.dp))
            Text(
                if (alertsReady) "Chat alerts are on" else "Chat alerts are off",
                style = MaterialTheme.typography.titleSmall,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            if (alertsReady) {
                "Addresses that arrive in your chats are checked as they come in."
            } else {
                "You can still share, select or paste addresses. Turn alerts on later from the home screen or Settings."
            },
            style = MaterialTheme.typography.bodySmall,
            color = SniffTheme.colors.muted,
        )
    }
}

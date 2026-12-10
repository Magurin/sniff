package app.sniff.ui.home

import app.sniff.capture.CheckResult
import app.sniff.capture.NotificationCapture
import app.sniff.capture.RepeatGate
import app.sniff.capture.TokenCheck
import app.sniff.core.model.Settings
import app.sniff.core.model.TokenListItem
import app.sniff.core.model.VerdictResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A real mainnet token the demo "receives" in a chat message. */
data class DemoToken(val symbol: String, val mint: String)

/**
 * "Try a live demo": a judge installs the APK without any crypto chat, so the demo makes up the
 * chat message and feeds it to the same [NotificationCapture] the notification listener uses
 * (extraction, `fast` verdict, history, alert). It calls the pipeline directly because the
 * listener ignores Sniff's own notifications, and it uses a fresh [RepeatGate] so the per-token
 * pause does not swallow a repeated demo.
 */
class LiveDemo(
    private val ownPackage: String,
    private val check: TokenCheck,
    private val alert: (VerdictResponse) -> Unit,
) {
    /** Runs one simulated chat message through the pipeline. */
    suspend fun run(token: DemoToken): DemoOutcome {
        var alerted: VerdictResponse? = null
        val capture = NotificationCapture(
            ownPackage = ownPackage,
            settings = { Settings(notificationCaptureEnabled = true, allowedPackages = setOf(DEMO_PACKAGE)) },
            ownWallet = { null },
            check = check,
            gate = RepeatGate(),
            // The demo "app" is not a real package, so the alert gets no Mute action.
            alert = { verdict, _ ->
                alerted = verdict
                alert(verdict)
            },
        )
        val results = capture.onPosted(DEMO_PACKAGE, messageFor(token))
        alerted?.let { return DemoOutcome.Alerted(it) }
        return when (val r = results.firstOrNull()) {
            // A partial verdict's CAUTION means "not checked": show it like a failed check.
            is CheckResult.Found -> if (r.verdict.verdict.partial) {
                DemoOutcome.Failed(PARTIAL, "Some CoinGecko data was unavailable, so not every check ran. Try again in a moment.")
            } else {
                DemoOutcome.Alerted(r.verdict)
            }
            is CheckResult.Failed -> DemoOutcome.Failed(r.code, r.message)
            is CheckResult.NotFound -> DemoOutcome.Failed("NOT_FOUND", "CoinGecko has no data for this token right now.")
            null -> DemoOutcome.Failed("NO_ADDRESS", "No address found in the message.")
        }
    }

    companion object {
        /** Stands in for the chat app's package in history ("Live demo"). Never a real package. */
        const val DEMO_PACKAGE = "app.sniff.demo"

        /** [DemoOutcome.Failed.code] when the backend answered with a partial verdict. */
        const val PARTIAL = "PARTIAL"

        /** How the demo's source is named in history and in the alert ("From Live demo"). */
        const val SOURCE_LABEL = "Live demo"

        val WIF = DemoToken("WIF", "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm")
        val BONK = DemoToken("BONK", "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263")

        /** The made-up chat message. Plain text only: it goes through the extractor like a real one. */
        fun messageFor(token: DemoToken): String =
            "gm frens, just aped into \$${token.symbol} 👀 CA: ${token.mint} not financial advice"

        /**
         * The demo token for run number [run] (0-based): a risky token from the "new" list when
         * one is known (the demo should show Sniff catching something), then WIF, then BONK, and
         * around again.
         */
        fun tokenFor(run: Int, risky: TokenListItem?): DemoToken {
            val rotation = listOfNotNull(
                risky?.takeIf { it.mint != WIF.mint && it.mint != BONK.mint }?.let { DemoToken(it.symbol.trim().removePrefix("$").ifBlank { "NEW" }, it.mint) },
                WIF,
                BONK,
            )
            return rotation[Math.floorMod(run, rotation.size)]
        }
    }
}

sealed interface DemoOutcome {
    data class Alerted(val verdict: VerdictResponse) : DemoOutcome
    data class Failed(val code: String, val message: String) : DemoOutcome
}

/** What the demo card shows. */
sealed interface DemoUiState {
    data object Idle : DemoUiState

    /** Waiting (briefly) for the "new" list, to pick a risky token for the made-up message. */
    data object Preparing : DemoUiState

    data class Running(val token: DemoToken, val message: String, val step: DemoStep) : DemoUiState

    data class Done(
        val token: DemoToken,
        val message: String,
        val outcome: DemoOutcome,
        /** False when Sniff may not post notifications: the card then says how to allow them. */
        val notified: Boolean,
    ) : DemoUiState
}

enum class DemoStep(val label: String) {
    MESSAGE("A chat message arrives"),
    ADDRESS("Sniff finds the token address"),
    CHECKING("Checking CoinGecko on-chain data"),
}

/** Runs the demo with short pauses between steps so a viewer can follow what happens. */
class LiveDemoController(
    private val demo: LiveDemo,
    private val scope: CoroutineScope,
    /** A risky token from the "new" list, or null; may wait briefly for the list to load. */
    private val risky: suspend () -> TokenListItem?,
    private val canNotify: () -> Boolean,
    private val stepDelayMs: Long = 700,
) {
    private val _state = MutableStateFlow<DemoUiState>(DemoUiState.Idle)
    val state: StateFlow<DemoUiState> = _state.asStateFlow()
    private var runs = 0
    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        val run = runs++
        job = scope.launch {
            _state.value = DemoUiState.Preparing
            val pick = try {
                risky()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            val token = LiveDemo.tokenFor(run, pick)
            val message = LiveDemo.messageFor(token)
            _state.value = DemoUiState.Running(token, message, DemoStep.MESSAGE)
            delay(stepDelayMs)
            _state.update { DemoUiState.Running(token, message, DemoStep.ADDRESS) }
            delay(stepDelayMs)
            _state.update { DemoUiState.Running(token, message, DemoStep.CHECKING) }
            val outcome = try {
                demo.run(token)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DemoOutcome.Failed("ERROR", e.message ?: e.javaClass.simpleName)
            }
            _state.value = DemoUiState.Done(token, message, outcome, notified = outcome is DemoOutcome.Alerted && canNotify())
        }
    }

    fun dismiss() {
        job?.cancel()
        _state.value = DemoUiState.Idle
    }
}

package app.sniff.ui.watch

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.sniff.core.model.Depth
import app.sniff.core.model.VerdictLevel
import app.sniff.ui.components.toUiError
import app.sniff.watch.WatchCheckResult
import app.sniff.watch.WatchChecker
import app.sniff.watch.WatchRules
import app.sniff.watch.WatchedToken
import app.sniff.watch.WatchlistStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class WatchlistUiState(
    /** In display order; null until the store has loaded. */
    val items: List<WatchedToken>? = null,
    val checking: Boolean = false,
    /** Outcome of the last "Check now". */
    val lastRun: RunMessage? = null,
)

data class RunMessage(val text: String, val isError: Boolean)

class WatchlistViewModel(
    private val store: WatchlistStore,
    private val checker: WatchChecker,
    private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private data class Local(val checking: Boolean = false, val lastRun: RunMessage? = null)

    private val local = MutableStateFlow(Local())

    val state: StateFlow<WatchlistUiState> = combine(store.items, local) { items, l ->
        WatchlistUiState(WatchRules.displayOrder(items), l.checking, l.lastRun)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WatchlistUiState())

    fun checkNow() {
        if (local.value.checking) return
        local.update { it.copy(checking = true) }
        viewModelScope.launch {
            val message = try {
                summarize(checker.checkAll(forceRefresh = true))
            } catch (e: Exception) {
                val ui = e.toUiError()
                RunMessage("${ui.title}. ${ui.message}", isError = true)
            }
            local.update { Local(checking = false, lastRun = message) }
        }
    }

    suspend fun remove(mint: String): WatchedToken? = store.remove(mint)

    fun restore(token: WatchedToken) {
        viewModelScope.launch { store.restore(token) }
    }

    /** Clears the "changed" marker; call when the user opens the token. */
    fun opened(mint: String) {
        viewModelScope.launch { store.markSeen(mint) }
    }

    /**
     * Debug builds only: pretends the last check found no red flags, so the next check reports
     * whatever the token has now as "got worse". Lets the alert be demoed on a fixture token.
     */
    fun debugResetBaseline(mint: String) {
        viewModelScope.launch {
            store.update(mint) {
                it.copy(
                    level = VerdictLevel.NO_RED_FLAGS,
                    dangerSignalIds = emptyList(),
                    warnSignalIds = emptyList(),
                    lastDepth = Depth.FAST,
                    lastCheckedAt = it.lastCheckedAt ?: clock(),
                    change = null,
                )
            }
        }
    }

    companion object {
        /** The line under "Check now". Null when there was nothing to check. */
        fun summarize(r: WatchCheckResult): RunMessage? {
            if (r.total == 0) return null
            if (r.checked == 0 && r.failed == 0) {
                // Only "no verdict right now" answers (or everything left for later): not an error.
                return RunMessage("No new verdicts right now. Sniff asks again on the next check.", isError = false)
            }
            if (r.checked == 0) {
                val ui = r.firstError?.toUiError()
                return RunMessage(ui?.let { "${it.title}. ${it.message}" } ?: "Couldn't check your tokens. Try again.", isError = true)
            }
            val tokens = if (r.total == 1) "1 token" else "${r.total} tokens"
            val head = if (r.failed > 0 || r.deferred > 0 || r.pending > 0) "Checked ${r.checked} of $tokens" else "Checked $tokens"
            val tail = when (val n = r.alerts.size) {
                0 -> if (r.failed > 0) "${r.failed} failed" else "nothing got worse"
                1 -> "1 got worse"
                else -> "$n got worse"
            }
            return RunMessage("$head · $tail", isError = r.failed > 0 && r.alerts.isEmpty())
        }
    }
}

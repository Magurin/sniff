package app.sniff.ui.token

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.sniff.core.model.ActivityResponse
import app.sniff.core.model.ChartResponse
import app.sniff.core.model.ChartTimeframe
import app.sniff.core.model.Depth
import app.sniff.core.model.HistoryStore
import app.sniff.core.model.HoldersResponse
import app.sniff.core.model.SniffApi
import app.sniff.core.model.VerdictRepository
import app.sniff.core.model.VerdictResponse
import app.sniff.data.recordVerdict
import app.sniff.ui.components.Load
import app.sniff.ui.components.UiError
import app.sniff.ui.components.toUiError
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TokenUiState(
    /** Address the screen was opened with (mint or pool). */
    val address: String,
    val verdict: Load<VerdictResponse> = Load.Loading,
    /** True while a fast verdict is shown and the full one is loading. */
    val deepening: Boolean = false,
    /**
     * Why the last full check did not load while a verdict stays on screen (a quick check that
     * could not be deepened, or a refresh that failed). Null while loading and after a success.
     */
    val refreshError: UiError? = null,
    val timeframe: ChartTimeframe = ChartTimeframe.HOUR,
    val chart: Load<ChartResponse> = Load.Loading,
    val holders: Load<HoldersResponse> = Load.Loading,
    val activity: Load<ActivityResponse> = Load.Loading,
) {
    /**
     * The tappable line under the verdict when the full check failed and the screen kept what it
     * had: a quick check that was never deepened, or a full check that could not be refreshed.
     */
    val refreshNotice: String?
        get() {
            val error = refreshError ?: return null
            val shown = verdict.valueOrNull ?: return null
            return if (shown.verdict.depth == Depth.FAST) {
                "Full check didn't load (${error.title}). Tap to retry"
            } else {
                "Couldn't refresh (${error.title}). Tap to retry"
            }
        }

    /** Which check the verdict on screen came from, for the line under it. */
    fun depthNote(shown: VerdictResponse): String = when {
        deepening -> "Quick check · loading the full check…"
        shown.verdict.depth == Depth.FULL -> "Full check"
        refreshError != null -> "Quick check only"
        else -> "Quick check"
    }
}

/** Full report for one token: full verdict, then chart, holders and activity in parallel. */
class TokenViewModel(
    address: String,
    private val verdicts: VerdictRepository,
    private val api: SniffApi,
    private val history: HistoryStore,
) : ViewModel() {
    private val _state = MutableStateFlow(TokenUiState(address))
    val state: StateFlow<TokenUiState> = _state.asStateFlow()
    private var chartJob: Job? = null

    init {
        verdicts.cached(address)?.let { cached ->
            _state.update { it.copy(verdict = Load.Ready(cached), deepening = cached.verdict.depth == Depth.FAST) }
            loadDetails(cached.mint)
        }
        refresh(force = false)
    }

    fun refresh(force: Boolean = true) {
        val address = _state.value.address
        _state.update { s ->
            val shown = s.verdict.valueOrNull
            s.copy(
                verdict = if (shown != null) s.verdict else Load.Loading,
                // A retry from the quick check shows the same progress as the first load.
                deepening = shown?.verdict?.depth == Depth.FAST,
                refreshError = null,
            )
        }
        viewModelScope.launch {
            try {
                val v = verdicts.get(address, Depth.FULL, forceRefresh = force)
                val hadMint = _state.value.verdict.valueOrNull?.mint
                _state.update { it.copy(verdict = Load.Ready(v), deepening = false, refreshError = null) }
                runCatching { history.recordVerdict(address, v) }
                if (force || hadMint != v.mint) loadDetails(v.mint)
            } catch (e: Throwable) {
                val error = e.toUiError()
                _state.update { s ->
                    // Keep the verdict on screen if the full one fails, and say that it failed.
                    if (s.verdict is Load.Ready) s.copy(deepening = false, refreshError = error) else s.copy(verdict = Load.Failed(error))
                }
            }
        }
    }

    fun selectTimeframe(tf: ChartTimeframe) {
        if (tf == _state.value.timeframe) return
        _state.update { it.copy(timeframe = tf) }
        _state.value.verdict.valueOrNull?.let { loadChart(it.mint) }
    }

    fun retryDetails() {
        _state.value.verdict.valueOrNull?.let { loadDetails(it.mint) }
    }

    private fun loadDetails(mint: String) {
        loadChart(mint)
        _state.update { it.copy(holders = Load.Loading, activity = Load.Loading) }
        viewModelScope.launch {
            val r = load { api.holders(mint) }
            _state.update { it.copy(holders = r) }
        }
        viewModelScope.launch {
            val r = load { api.activity(mint) }
            _state.update { it.copy(activity = r) }
        }
    }

    private fun loadChart(mint: String) {
        chartJob?.cancel()
        val tf = _state.value.timeframe
        _state.update { it.copy(chart = Load.Loading) }
        chartJob = viewModelScope.launch {
            val r = load { api.chart(mint, tf) }
            _state.update { it.copy(chart = r) }
        }
    }

    private suspend fun <T> load(block: suspend () -> T): Load<T> = try {
        Load.Ready(block())
    } catch (e: Throwable) {
        Load.Failed(e.toUiError())
    }
}

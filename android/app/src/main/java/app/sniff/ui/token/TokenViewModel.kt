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
    val timeframe: ChartTimeframe = ChartTimeframe.HOUR,
    val chart: Load<ChartResponse> = Load.Loading,
    val holders: Load<HoldersResponse> = Load.Loading,
    val activity: Load<ActivityResponse> = Load.Loading,
)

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
        if (_state.value.verdict !is Load.Ready) _state.update { it.copy(verdict = Load.Loading) }
        viewModelScope.launch {
            try {
                val v = verdicts.get(address, Depth.FULL, forceRefresh = force)
                val hadMint = _state.value.verdict.valueOrNull?.mint
                _state.update { it.copy(verdict = Load.Ready(v), deepening = false) }
                runCatching { history.recordVerdict(address, v) }
                if (force || hadMint != v.mint) loadDetails(v.mint)
            } catch (e: Throwable) {
                val error = e.toUiError()
                _state.update { s ->
                    // Keep a fast verdict on screen if the full one fails.
                    if (s.verdict is Load.Ready) s.copy(deepening = false) else s.copy(verdict = Load.Failed(error))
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

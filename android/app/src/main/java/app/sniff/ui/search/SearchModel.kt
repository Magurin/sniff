package app.sniff.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.sniff.core.extract.TokenExtractor
import app.sniff.core.model.SniffApi
import app.sniff.core.model.TokenListResponse
import app.sniff.ui.components.Load
import app.sniff.ui.components.toUiError
import app.sniff.ui.home.AddressInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SearchUiState(
    val query: String = "",
    /** A Solana address in the query (bare or inside a link): offered as "Check this address". */
    val address: String? = null,
    /** Null while the query is too short to search. */
    val results: Load<TokenListResponse>? = null,
    /** A search is in flight; [results] may still show the previous query's answer. */
    val loading: Boolean = false,
)

/** Debounced `GET /v1/search`: ticker, name or address, 2–64 characters. */
class SearchModel(
    private val api: SniffApi,
    private val scope: CoroutineScope,
    private val debounceMs: Long = DEBOUNCE_MS,
) {
    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state.asStateFlow()
    private var job: Job? = null

    fun onQuery(text: String) {
        val address = addressIn(text)
        _state.update { it.copy(query = text, address = address) }
        val q = searchTerm(text)
        if (q == null) {
            job?.cancel()
            _state.update { it.copy(results = null, loading = false) }
            return
        }
        launchSearch(q, debounceMs)
    }

    /**
     * Starts with [text] already typed (a ticker entered in the home field): searches right away,
     * without the typing debounce. Ignored once the user has typed something.
     */
    fun prefill(text: String) {
        if (text.isBlank() || _state.value.query.isNotEmpty()) return
        _state.update { it.copy(query = text, address = addressIn(text)) }
        searchTerm(text)?.let { launchSearch(it, 0) }
    }

    /** A suggestion chip ("bonk") replaces the query and searches right away, without the typing debounce. */
    fun suggest(text: String) {
        _state.update { it.copy(query = text, address = addressIn(text)) }
        val q = searchTerm(text) ?: return
        launchSearch(q, 0)
    }

    fun retry() {
        searchTerm(_state.value.query)?.let { launchSearch(it, 0) }
    }

    private fun launchSearch(q: String, wait: Long) {
        job?.cancel()
        job = scope.launch {
            delay(wait)
            _state.update { it.copy(loading = true, results = if (it.results is Load.Failed) Load.Loading else it.results ?: Load.Loading) }
            val result: Load<TokenListResponse> = try {
                Load.Ready(api.search(q))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Load.Failed(e.toUiError())
            }
            _state.update { it.copy(results = result, loading = false) }
        }
    }

    companion object {
        const val DEBOUNCE_MS = 350L
        const val MIN_CHARS = 2
        const val MAX_CHARS = 64

        /** Quick searches offered before anything is typed. */
        val SUGGESTIONS = listOf("bonk", "jup", "SKR")

        /** A real (32-byte) Solana address in [text], bare or inside a link. */
        fun addressIn(text: String): String? = AddressInput.extract(text)?.takeIf { TokenExtractor.isAddress(it) }

        /** What to send as `q`: the address when there is one, else the trimmed text; null if too short. */
        fun searchTerm(text: String): String? {
            val q = addressIn(text) ?: text.trim().take(MAX_CHARS).trim()
            return q.takeIf { it.length >= MIN_CHARS }
        }
    }
}

class SearchViewModel(api: SniffApi, initialQuery: String = "") : ViewModel() {
    val model = SearchModel(api, viewModelScope)

    init {
        model.prefill(initialQuery)
    }
}

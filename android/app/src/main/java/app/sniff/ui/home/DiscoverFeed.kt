package app.sniff.ui.home

import app.sniff.core.model.DiscoverList
import app.sniff.core.model.SniffApi
import app.sniff.core.model.TokenListItem
import app.sniff.core.model.TokenListResponse
import app.sniff.core.model.VerdictLevel
import app.sniff.ui.components.Load
import app.sniff.ui.components.UiError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DiscoverUiState(
    val selected: DiscoverList = DiscoverList.TRENDING,
    /** Absent = not requested yet. */
    val lists: Map<DiscoverList, Load<TokenListResponse>> = emptyMap(),
    val refreshing: Boolean = false,
) {
    val current: Load<TokenListResponse>? get() = lists[selected]

    /**
     * The section stays out of sight until something could load: an endpoint that errors (not
     * deployed, rate limited, offline) hides it instead of showing a broken card.
     */
    val visible: Boolean get() = lists.isEmpty() || lists.values.any { it !is Load.Failed }
}

/**
 * Discover lists on the home screen (`GET /v1/discover`). Both lists are fetched up front: the
 * tab switch is then instant and the live demo can pick a risky token from "new".
 */
class DiscoverFeed(private val api: SniffApi, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow(DiscoverUiState())
    val state: StateFlow<DiscoverUiState> = _state.asStateFlow()
    private val jobs = HashMap<DiscoverList, Job>()

    /** Loads whatever has not loaded yet. Idempotent. */
    fun start() {
        DiscoverList.entries.forEach { list ->
            val current = _state.value.lists[list]
            if (current == null || current is Load.Failed) load(list)
        }
    }

    fun select(list: DiscoverList) {
        _state.update { it.copy(selected = list) }
        val current = _state.value.lists[list]
        if (current == null || current is Load.Failed) load(list)
    }

    /** Pull to refresh: reloads both lists, keeping what is on screen until the new data lands. */
    fun refresh() {
        _state.update { it.copy(refreshing = true) }
        DiscoverList.entries.forEach { load(it, keepShown = true) }
    }

    /** First DANGER (else CAUTION) token of the "new" list, for the live demo. */
    fun riskyNewToken(): TokenListItem? {
        val items = _state.value.lists[DiscoverList.NEW]?.valueOrNull?.items.orEmpty()
        return items.firstOrNull { it.level == VerdictLevel.DANGER } ?: items.firstOrNull { it.level == VerdictLevel.CAUTION }
    }

    private fun load(list: DiscoverList, keepShown: Boolean = false) {
        if (jobs[list]?.isActive == true) {
            if (!keepShown) return
            jobs[list]?.cancel()
        }
        val shown = _state.value.lists[list]
        if (!(keepShown && shown is Load.Ready)) setList(list, Load.Loading)
        jobs[list] = scope.launch {
            val result: Load<TokenListResponse> = try {
                Load.Ready(api.discover(list))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Includes NotImplementedError from fakes and old builds: the section just hides.
                Load.Failed(UiError(UiError.Kind.OTHER, "Not available right now", e.message ?: e.javaClass.simpleName))
            }
            val previous = _state.value.lists[list]
            // A failed refresh keeps the list that was already on screen.
            setList(list, if (result is Load.Failed && previous is Load.Ready) previous else result)
            if (jobs.filterKeys { it != list }.values.none { it.isActive }) _state.update { it.copy(refreshing = false) }
        }
    }

    private fun setList(list: DiscoverList, value: Load<TokenListResponse>) {
        _state.update { it.copy(lists = it.lists + (list to value)) }
    }
}

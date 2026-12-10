package app.sniff.ui.home

import app.sniff.core.model.DiscoverList
import app.sniff.core.model.SniffApi
import app.sniff.core.model.TokenListItem
import app.sniff.core.model.TokenListResponse
import app.sniff.core.model.VerdictLevel
import app.sniff.ui.components.Format
import app.sniff.ui.components.Load
import app.sniff.ui.components.UiError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Duration
import java.time.Instant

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

    /** The risky token of the "new" list ([DemoPick]): the live demo's lead and a "Try one" chip. */
    val riskyNew: TokenListItem?
        get() = DemoPick.pick(lists[DiscoverList.NEW]?.valueOrNull?.items.orEmpty(), Instant.now())
}

/**
 * Which "new on Solana" token the live demo and the "Try one" chip lead with. The story is "check
 * before you ape", so a DANGER token people can still buy beats one already at zero: first a
 * DANGER token still trading ([LIVE_LIQUIDITY_USD] of liquidity or more, a 24 h change above
 * [LIVE_MIN_CHANGE_PCT], a pool younger than [LIVE_MAX_POOL_AGE]); then a DANGER token with
 * [MIN_LIQUIDITY_USD] or more that has not crashed either (the "new" list is pre-filtered to
 * $10k of reserve, so liquidity alone lets a token at -95% through); then a CAUTION token; then
 * any DANGER token. List order within a tier. Pure, unit-tested.
 */
object DemoPick {
    const val LIVE_LIQUIDITY_USD = 20_000.0
    const val LIVE_MIN_CHANGE_PCT = -50.0
    val LIVE_MAX_POOL_AGE: Duration = Duration.ofHours(48)
    const val MIN_LIQUIDITY_USD = 5_000.0

    fun pick(items: List<TokenListItem>, now: Instant): TokenListItem? {
        val danger = items.filter { it.level == VerdictLevel.DANGER }
        return danger.firstOrNull { stillTrading(it, now) }
            ?: danger.firstOrNull { (it.liquidityUsd.number() ?: 0.0) >= MIN_LIQUIDITY_USD && notCrashed(it) }
            ?: items.firstOrNull { it.level == VerdictLevel.CAUTION }
            ?: danger.firstOrNull()
    }

    /** Liquid, not crashed and young; an unknown figure does not qualify. */
    internal fun stillTrading(item: TokenListItem, now: Instant): Boolean {
        val liquidity = item.liquidityUsd.number() ?: return false
        val created = item.poolCreatedAt?.let(Format::parseInstant) ?: return false
        // A pool "created" moments in the future is the phone's clock running slow: young.
        val age = Duration.between(created, now)
        return liquidity >= LIVE_LIQUIDITY_USD && notCrashed(item) && age < LIVE_MAX_POOL_AGE
    }

    /** A known 24 h change above [LIVE_MIN_CHANGE_PCT]; an unknown change does not qualify. */
    internal fun notCrashed(item: TokenListItem): Boolean {
        val change = item.priceChangeH24.number() ?: return false
        return change > LIVE_MIN_CHANGE_PCT
    }

    private fun String?.number(): Double? = this?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() }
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

    /** The risky token of the "new" list ([DemoPick]), for the live demo. */
    fun riskyNewToken(): TokenListItem? = _state.value.riskyNew

    /**
     * [riskyNewToken], waiting up to [timeoutMs] for the "new" list while it is still loading (the
     * demo started right after onboarding runs while the list is in flight).
     */
    suspend fun awaitRiskyNewToken(timeoutMs: Long = RISKY_WAIT_MS): TokenListItem? {
        withTimeoutOrNull(timeoutMs) {
            state.first { s -> s.lists[DiscoverList.NEW].let { it != null && it !is Load.Loading } }
        }
        return riskyNewToken()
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

    companion object {
        /** The "new" list takes 2 to 2.5 s to rebuild cold; a phone on mobile data needs the margin. */
        const val RISKY_WAIT_MS = 8_000L
    }
}

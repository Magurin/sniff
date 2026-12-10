package app.sniff.ui.wallet

import app.sniff.core.model.ActivityResponse
import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.Attribution
import app.sniff.core.model.ChartResponse
import app.sniff.core.model.ChartTimeframe
import app.sniff.core.model.Depth
import app.sniff.core.model.FlagRequest
import app.sniff.core.model.FlagResponse
import app.sniff.core.model.HealthResponse
import app.sniff.core.model.HoldersResponse
import app.sniff.core.model.NameResponse
import app.sniff.core.model.NonceResponse
import app.sniff.core.model.GenesisStatus
import app.sniff.core.model.SeekerStatusResponse
import app.sniff.core.model.SkrBalance
import app.sniff.wallet.InMemorySeekerPerkStore
import app.sniff.wallet.SeekerStatusRepository
import app.sniff.core.model.SniffApi
import app.sniff.core.model.SniffApiException
import app.sniff.core.model.SwapExecuteRequest
import app.sniff.core.model.SwapExecuteResponse
import app.sniff.core.model.SwapOrderResponse
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictResponse
import app.sniff.core.model.WalletSession
import app.sniff.core.model.WalletToken
import app.sniff.core.model.WalletTokensResponse
import app.sniff.ui.components.Load
import app.sniff.ui.components.UiError
import app.sniff.watch.WatchlistStore
import app.sniff.watch.memoryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WalletHoldingsTest {

    private fun token(mint: String, level: VerdictLevel?, value: String? = "1") =
        WalletToken(mint = mint, name = mint, symbol = mint, level = level, amountUi = "1", amountRaw = "1", decimals = 0, valueUsd = value)

    // --- pure helpers ---

    @Test
    fun riskFirstKeepsValueOrderInsideGroups() {
        val items = listOf(
            token("big", VerdictLevel.NO_RED_FLAGS),
            token("c1", VerdictLevel.CAUTION),
            token("none", null),
            token("d1", VerdictLevel.DANGER),
            token("unk", VerdictLevel.UNKNOWN),
            token("c2", VerdictLevel.CAUTION),
            token("d2", VerdictLevel.DANGER),
        )
        assertEquals(listOf("d1", "d2", "c1", "c2", "big", "none", "unk"), WalletHoldings.riskFirst(items).map { it.mint })
    }

    @Test
    fun totalSumsPricedValuesExactly() {
        assertEquals("0.3", WalletHoldings.totalUsd(listOf(token("a", null, "0.1"), token("b", null, "0.2"), token("c", null, null), token("d", null, "x"))))
        assertEquals("1000", WalletHoldings.totalUsd(listOf(token("a", null, "999.50"), token("b", null, "0.5"))))
        assertNull(WalletHoldings.totalUsd(listOf(token("a", null, null))))
        assertNull(WalletHoldings.totalUsd(emptyList()))
    }

    @Test
    fun riskyIsDangerAndCautionOnly() {
        assertTrue(WalletHoldings.isRisky(VerdictLevel.DANGER))
        assertTrue(WalletHoldings.isRisky(VerdictLevel.CAUTION))
        assertEquals(false, WalletHoldings.isRisky(VerdictLevel.UNKNOWN))
        assertEquals(false, WalletHoldings.isRisky(null))
    }

    @Test
    fun missingEndpointIsNotNoToken() {
        val notFound = WalletHoldings.errorOf(SniffApiException(ApiErrorCode.NOT_FOUND, "nope", 404))
        assertEquals(UiError.Kind.NOT_READY, notFound.kind)
        assertEquals(UiError.Kind.NOT_READY, WalletHoldings.errorOf(NotImplementedError("walletTokens")).kind)
        assertEquals(UiError.Kind.OFFLINE, WalletHoldings.errorOf(SniffApiException(ApiErrorCode.NETWORK, "x")).kind)
    }

    // --- view model ---

    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setMain() = Dispatchers.setMain(dispatcher)

    @After
    fun resetMain() = Dispatchers.resetMain()

    private val attribution = Attribution("Data provided by CoinGecko", "https://www.coingecko.com")

    private fun session(address: String) = WalletSession(address, ByteArray(32), null, true)

    @Test
    fun loadsNameAndTokensForTheConnectedWallet() = runTest(dispatcher) {
        val api = WalletApi().apply {
            tokens = { WalletTokensResponse(it, listOf(token("ok", VerdictLevel.NO_RED_FLAGS), token("bad", VerdictLevel.DANGER)), attribution = attribution) }
            name = { NameResponse(it, "me.skr") }
        }
        val sessions = MutableStateFlow<WalletSession?>(null)
        val store = WatchlistStore(memoryStore())
        val vm = WalletHoldingsViewModel(api, sessions, store)
        assertNull(vm.state.value.address)

        sessions.value = session("W1")
        val s = vm.state.value
        assertEquals("W1", s.address)
        assertEquals("me.skr", s.skrName)
        assertEquals(listOf("bad", "ok"), s.items.map { it.mint })

        assertEquals(1, vm.watchRisky().added)
        assertEquals(listOf("bad"), store.current().map { it.mint })
        assertEquals(0, vm.watchRisky().added)

        sessions.value = null
        assertNull(vm.state.value.address)
    }

    @Test
    fun nameFailureFallsBackAndTokenFailureIsShown() = runTest(dispatcher) {
        val api = WalletApi().apply {
            tokens = { throw SniffApiException(ApiErrorCode.NOT_FOUND, "no route", 404) }
            name = { throw SniffApiException(ApiErrorCode.UPSTREAM, "down", 502) }
        }
        val vm = WalletHoldingsViewModel(api, MutableStateFlow(session("W1")), WatchlistStore(memoryStore()))
        val s = vm.state.value
        assertNull(s.skrName)
        assertEquals(UiError.Kind.NOT_READY, (s.tokens as Load.Failed).error.kind)
    }

    @Test
    fun seekerStatusShowsBadgeSkrAndName() = runTest(dispatcher) {
        val api = WalletApi().apply {
            tokens = { WalletTokensResponse(it, listOf(token("a", null)), attribution = attribution) }
            seeker = {
                SeekerStatusResponse(it, GenesisStatus(true, "Sgt"), SkrBalance("1500", "1500000000", "40"), skrName = "seeker.skr")
            }
        }
        val perks = InMemorySeekerPerkStore()
        val vm = WalletHoldingsViewModel(api, MutableStateFlow(session("W1")), WatchlistStore(memoryStore()), SeekerStatusRepository(api, perks))
        val s = vm.state.value
        assertTrue(s.genesisHolder)
        assertEquals("1500000000", s.seeker!!.skr!!.amountRaw)
        // `/name` had none: the Seeker status's `.skr` name is used.
        assertEquals("seeker.skr", s.displayName)
        assertEquals(app.sniff.core.model.Skr.LOGO_URL, s.skrLogoUrl)
        assertEquals("W1", perks.holderWallet)
    }

    @Test
    fun missingSeekerEndpointHidesTheSection() = runTest(dispatcher) {
        val api = WalletApi().apply {
            tokens = { WalletTokensResponse(it, listOf(token("a", null)), attribution = attribution) }
            seeker = { throw SniffApiException(ApiErrorCode.NOT_FOUND, "no route", 404) }
        }
        val vm = WalletHoldingsViewModel(
            api, MutableStateFlow(session("W1")), WatchlistStore(memoryStore()), SeekerStatusRepository(api, InMemorySeekerPerkStore()),
        )
        val s = vm.state.value
        assertNull(s.seeker)
        assertEquals(false, s.genesisHolder)
        assertTrue(s.tokens is Load.Ready)
    }

    @Test
    fun failedRefreshKeepsTheList() = runTest(dispatcher) {
        var fail = false
        val api = WalletApi().apply {
            tokens = {
                if (fail) throw SniffApiException(ApiErrorCode.NETWORK, "offline")
                WalletTokensResponse(it, listOf(token("a", null)), attribution = attribution)
            }
        }
        val vm = WalletHoldingsViewModel(api, MutableStateFlow(session("W1")), WatchlistStore(memoryStore()))
        fail = true
        vm.refresh()
        val s = vm.state.value
        assertTrue(s.tokens is Load.Ready)
        assertEquals(false, s.refreshing)
    }

    private class WalletApi : SniffApi {
        var tokens: (String) -> WalletTokensResponse = { error("no tokens") }
        var name: (String) -> NameResponse = { NameResponse(it, null) }
        var seeker: (String) -> SeekerStatusResponse = { throw NotImplementedError("seekerStatus") }

        override suspend fun walletTokens(wallet: String): WalletTokensResponse = tokens(wallet)
        override suspend fun seekerStatus(wallet: String): SeekerStatusResponse = seeker(wallet)
        override suspend fun skrName(wallet: String): NameResponse = name(wallet)

        override suspend fun health(): HealthResponse = error("unused")
        override suspend fun verdict(address: String, depth: Depth): VerdictResponse = error("unused")
        override suspend fun chart(mint: String, tf: ChartTimeframe): ChartResponse = error("unused")
        override suspend fun holders(mint: String): HoldersResponse = error("unused")
        override suspend fun activity(mint: String): ActivityResponse = error("unused")
        override suspend fun nonce(wallet: String): NonceResponse = error("unused")
        override suspend fun flag(request: FlagRequest): FlagResponse = error("unused")
        override suspend fun swapOrder(mint: String, lamports: Long, taker: String): SwapOrderResponse = error("unused")
        override suspend fun swapExecute(request: SwapExecuteRequest): SwapExecuteResponse = error("unused")
    }
}

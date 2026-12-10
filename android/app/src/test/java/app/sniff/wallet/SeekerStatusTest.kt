package app.sniff.wallet

import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.GenesisStatus
import app.sniff.core.model.SeekerStatusResponse
import app.sniff.core.model.SniffApi
import app.sniff.core.model.SniffApiException
import app.sniff.trade.FakeApi
import app.sniff.watch.WatchScheduler
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SeekerStatusTest {
    private var now = 0L
    private var answer: (String) -> SeekerStatusResponse = { SeekerStatusResponse(it, GenesisStatus(holder = true)) }
    private var calls = 0
    private val api = object : SniffApi by FakeApi() {
        override suspend fun seekerStatus(wallet: String): SeekerStatusResponse {
            calls++
            return answer(wallet)
        }
    }
    private val store = InMemorySeekerPerkStore()
    private val flips = mutableListOf<Boolean>()
    private val repo = SeekerStatusRepository(api, store, onHolderChanged = { flips += it }, clock = { now })

    @Test
    fun holderIsPersistedAndReschedulesOnce() = runTest {
        assertTrue(repo.status("W1")!!.genesis.holder)
        assertEquals("W1", store.holderWallet)
        assertTrue(repo.isHolder("W1"))
        assertFalse(repo.isHolder("W2"))
        assertEquals(listOf(true), flips)

        // Cached for 10 minutes like the backend.
        now += SeekerStatusRepository.TTL_MS - 1
        repo.status("W1")
        assertEquals(1, calls)
        repo.status("W1", forceRefresh = true)
        assertEquals(2, calls)
        assertEquals(listOf(true), flips)
    }

    @Test
    fun noLongerAHolderClearsTheFlag() = runTest {
        repo.status("W1")
        answer = { SeekerStatusResponse(it, GenesisStatus(holder = false)) }
        now += SeekerStatusRepository.TTL_MS
        assertFalse(repo.status("W1")!!.genesis.holder)
        assertNull(store.holderWallet)
        assertNull(repo.holderWallet.value)
        assertEquals(listOf(true, false), flips)
    }

    @Test
    fun anotherWalletTakesOverTheFlag() = runTest {
        repo.status("W1")
        repo.status("W2")
        assertEquals("W2", store.holderWallet)
        assertEquals(listOf(true), flips) // still a holder: the interval doesn't change
    }

    @Test
    fun missingEndpointOrFailureIsNullAndKeepsTheFlag() = runTest {
        store.holderWallet = "W1"
        val r = SeekerStatusRepository(api, store, onHolderChanged = { flips += it })
        answer = { throw SniffApiException(ApiErrorCode.NOT_FOUND, "no route", 404) }
        assertNull(r.status("W1"))
        answer = { throw SniffApiException(ApiErrorCode.NETWORK, "offline") }
        assertNull(r.status("W1"))
        assertNull(SeekerStatusRepository(FakeApi(), store).status("W1")) // default: NotImplementedError
        assertEquals("W1", store.holderWallet)
        assertTrue(r.isHolder("W1"))
        assertTrue(flips.isEmpty())
    }

    @Test
    fun answerForAnotherWalletIsIgnored() = runTest {
        answer = { SeekerStatusResponse("Someone", GenesisStatus(holder = true)) }
        assertNull(repo.status("W1"))
        assertNull(store.holderWallet)
    }

    @Test
    fun holdersGetTheShorterWatchInterval() {
        assertEquals(30L, WatchScheduler.intervalMinutes(genesisHolder = true))
        assertEquals(60L, WatchScheduler.intervalMinutes(genesisHolder = false))
        assertEquals(WatchScheduler.INTERVAL_MINUTES, WatchScheduler.intervalMinutes(false))
    }
}

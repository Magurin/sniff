package app.sniff.trade

import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.SniffApiException
import app.sniff.core.model.Vote
import app.sniff.core.model.WalletErrorKind
import app.sniff.core.model.WalletException
import com.funkatronics.encoders.Base58
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class VoteFlowTest {
    private val api = FakeApi()
    private val service = TradeService(api, FakeWallet(session()), { 0L })

    /** Same text as the backend's own test (worker/test/flags.test.ts) and contracts/api.md. */
    private val expected =
        "Sniff vote\n" +
            "mint: $BONK\n" +
            "vote: scam\n" +
            "nonce: 0123456789abcdef0123456789abcdef\n" +
            "issued: 2026-12-08T20:45:00Z"

    @Test
    fun signsTheContractMessageByteForByte() = runTest {
        var signed: ByteArray? = null
        val signature = ByteArray(64) { it.toByte() }

        val response = service.castVote(BONK, Vote.SCAM) { bytes -> signed = bytes; signature }

        val bytes = signed!!
        assertArrayEquals(expected.toByteArray(Charsets.UTF_8), bytes)
        assertTrue("no CR", bytes.none { it == '\r'.code.toByte() })
        assertTrue("no trailing LF", bytes.last() != '\n'.code.toByte())
        assertEquals(4, bytes.count { it == '\n'.code.toByte() })

        assertEquals(listOf(WALLET), api.nonceCalls)
        val request = api.flagCalls.single()
        assertEquals(BONK, request.mint)
        assertEquals(Vote.SCAM, request.vote)
        assertEquals(WALLET, request.wallet)
        assertEquals(expected, request.message)
        assertArrayEquals(signature, Base58.decode(request.signature))
        assertEquals(3, response.community.scam)
    }

    @Test
    fun legitVoteUsesWireName() = runTest {
        service.castVote(BONK, Vote.LEGIT) { ByteArray(64) }
        assertTrue(api.flagCalls.single().message.contains("\nvote: legit\n"))
    }

    @Test
    fun issuedIsCopiedVerbatim() = runTest {
        api.nonceResponse = api.nonceResponse.copy(issuedAt = "2026-12-09T10:11:12.345Z")
        service.castVote(BONK, Vote.SCAM) { ByteArray(64) }
        assertTrue(api.flagCalls.single().message.endsWith("\nissued: 2026-12-09T10:11:12.345Z"))
    }

    @Test
    fun notConnected() = runTest {
        val s = TradeService(api, FakeWallet(null), { 0L })
        val e = assertThrowsTrade { s.castVote(BONK, Vote.SCAM) { ByteArray(64) } }
        assertEquals(TradeErrorKind.NOT_CONNECTED, e.kind)
        assertTrue(api.nonceCalls.isEmpty())
    }

    @Test
    fun declinedInWalletSendsNothing() = runTest {
        val e = assertThrowsTrade {
            service.castVote(BONK, Vote.SCAM) { throw WalletException(WalletErrorKind.DECLINED, "You declined.") }
        }
        assertEquals(TradeErrorKind.DECLINED, e.kind)
        assertEquals("You declined.", e.message)
        assertTrue(api.flagCalls.isEmpty())
    }

    @Test
    fun rejectedSignatureIsReadable() = runTest {
        api.flagError = SniffApiException(ApiErrorCode.INVALID_SIGNATURE, "nonce used", 401)
        val e = assertThrowsTrade { service.castVote(BONK, Vote.SCAM) { ByteArray(64) } }
        assertEquals(TradeErrorKind.FAILED, e.kind)
        assertTrue(e.message!!.contains("signature"))
    }

    @Test
    fun wrongSignatureLengthIsRejectedLocally() = runTest {
        val e = assertThrowsTrade { service.castVote(BONK, Vote.SCAM) { ByteArray(96) } }
        assertEquals(TradeErrorKind.FAILED, e.kind)
        assertTrue(api.flagCalls.isEmpty())
    }
}

inline fun assertThrowsTrade(block: () -> Unit): TradeException {
    try {
        block()
    } catch (e: TradeException) {
        return e
    }
    fail("expected TradeException")
    throw AssertionError()
}

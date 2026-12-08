package app.sniff.wallet

import app.sniff.core.model.WalletErrorKind
import app.sniff.wallet.SeekerConnectWalletGateway.Companion.toWalletException
import com.solanamobile.seekerconnect.SeekerConnectException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WalletMessagesTest {
    @Test
    fun everyCodeHasAMessageForEveryOperation() {
        for (code in SeekerConnectException.Code.entries) for (op in WalletOperation.entries) {
            val text = WalletMessages.forCode(code, op, "detail")
            assertTrue("$code/$op", text.isNotBlank() && !text.contains(code.name))
        }
    }

    @Test
    fun sessionClosedAfterSignAndSendWarnsNotToRetry() {
        val send = WalletMessages.forCode(SeekerConnectException.Code.SESSION_CLOSED, WalletOperation.SIGN_AND_SEND)
        assertTrue(send.contains("may already be on chain"))
        val sign = WalletMessages.forCode(SeekerConnectException.Code.SESSION_CLOSED, WalletOperation.SIGN_TRANSACTION)
        assertTrue(sign.contains("Nothing was sent"))
    }

    @Test
    fun walletErrorKeepsShortDetailOnly() {
        val code = SeekerConnectException.Code.WALLET_ERROR
        assertEquals(
            "The wallet couldn't complete the request. (-32002)",
            WalletMessages.forCode(code, WalletOperation.SIGN_MESSAGE, "-32002"),
        )
        assertFalse(WalletMessages.forCode(code, WalletOperation.SIGN_MESSAGE, "x".repeat(500)).contains("xxx"))
    }

    @Test
    fun mapsCodesToKinds() {
        fun kind(code: SeekerConnectException.Code) =
            SeekerConnectException(code, "raw", null).toWalletException(WalletOperation.CONNECT).kind
        assertEquals(WalletErrorKind.NO_WALLET, kind(SeekerConnectException.Code.NO_WALLET_FOUND))
        assertEquals(WalletErrorKind.DECLINED, kind(SeekerConnectException.Code.AUTHORIZATION_DECLINED))
        assertEquals(WalletErrorKind.DECLINED, kind(SeekerConnectException.Code.REQUEST_DECLINED))
        assertEquals(WalletErrorKind.SESSION_CLOSED, kind(SeekerConnectException.Code.SESSION_CLOSED))
        assertEquals(WalletErrorKind.CANCELLED, kind(SeekerConnectException.Code.CANCELLED))
        assertEquals(WalletErrorKind.FAILED, kind(SeekerConnectException.Code.WALLET_ERROR))
        assertEquals(WalletErrorKind.FAILED, kind(SeekerConnectException.Code.ASSOCIATION_FAILED))
    }

    @Test
    fun seekerDevice() {
        assertTrue(SeekerDevice.matches("Solana Mobile Inc.", "Seeker"))
        assertTrue(SeekerDevice.matches("Solana Mobile", "SKR-1"))
        assertFalse(SeekerDevice.matches("Solana Mobile Inc.", "Saga"))
        assertFalse(SeekerDevice.matches("Google", "sdk_gphone64_x86_64"))
        assertFalse(SeekerDevice.matches(null, null))
        assertEquals("AbCd…WxYz", shortenAddress("AbCdefghijklmnopWxYz"))
    }
}

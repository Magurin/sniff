package app.sniff.trade

import app.sniff.wallet.MemoTestTransaction
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

class FormattingTest {
    @Test
    fun sol() {
        assertEquals("0", formatSol(0))
        assertEquals("0.01", formatSol(10_000_000))
        assertEquals("1.2345", formatSol(1_234_567_890))
        assertEquals("0", formatSol(1))
    }

    @Test
    fun percent() {
        assertEquals("0%", formatPercent("0"))
        assertEquals("<0.01%", formatPercent("0.001"))
        assertEquals("0.01%", formatPercent("0.0123"))
        assertEquals("12.35%", formatPercent("12.345"))
        assertEquals("1.5%", formatPercent("-1.5"))
    }

    @Test
    fun customAmount() {
        assertEquals(50_000_000L, solToLamports("0.05"))
        assertEquals(1_500_000_000L, solToLamports(" 1,5 "))
        assertEquals(1L, solToLamports("0.000000001"))
        assertNull(solToLamports("0.0000000001"))
        assertNull(solToLamports("0"))
        assertNull(solToLamports("-1"))
        assertNull(solToLamports("abc"))
    }

    @Test
    fun rpcBalance() {
        assertEquals(
            12345L,
            SolanaRpc.parseBalance("""{"jsonrpc":"2.0","result":{"context":{"slot":1},"value":12345},"id":1}"""),
        )
    }

    @Test(expected = IOException::class)
    fun rpcError() {
        SolanaRpc.parseBalance("""{"jsonrpc":"2.0","error":{"code":-32005,"message":"rate"},"id":1}""")
    }

    @Test
    fun transactionMessageSkipsSignatures() {
        val tx = MemoTestTransaction.build(ByteArray(32) { 3 }, "m")
        assertEquals(1 to 1, SolanaTransaction.signatureCount(tx))
        assertArrayEquals(MemoTestTransaction.messageOf(tx), SolanaTransaction.messageOf(tx))
    }
}

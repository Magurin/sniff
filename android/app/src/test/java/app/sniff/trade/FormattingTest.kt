package app.sniff.trade

import app.sniff.core.model.SwapOrderResponse
import app.sniff.wallet.MemoTestTransaction
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.math.BigInteger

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
    fun tokenAmounts() {
        assertEquals(BigInteger.valueOf(1_500_000), uiToRaw(" 1,5 ", 6))
        assertEquals(BigInteger.ONE, uiToRaw("0.000001", 6))
        assertNull(uiToRaw("0.0000001", 6))
        assertNull(uiToRaw("0", 6))
        assertNull(uiToRaw("-1", 6))
        assertNull(uiToRaw("abc", 6))
        assertEquals(BigInteger.valueOf(7), uiToRaw("7", 0))
        assertEquals("1.5", rawToUi(BigInteger.valueOf(1_500_000), 6))
        assertEquals("0", rawToUi(BigInteger.ZERO, 6))
        assertEquals("1000", rawToUi(BigInteger.valueOf(1000), 0))
    }

    @Test
    fun percentPresets() {
        val raw = BigInteger.valueOf(1_000_003)
        assertEquals(BigInteger.valueOf(250_000), percentOf(raw, 25))
        assertEquals(BigInteger.valueOf(500_001), percentOf(raw, 50))
        assertEquals(raw, percentOf(raw, 100))
    }

    @Test
    fun worstCase() {
        val o = SwapOrderResponse("r", "", "1", "0", "1", "100", null, 0, "iris")
        assertNull(worstCaseOutUi(o))
        assertEquals("99", worstCaseOutUi(o.copy(slippageBps = 100)))
        assertEquals("98.5", worstCaseOutUi(o.copy(minOutAmountUi = "98.5", slippageBps = 100)))
        assertEquals("0.0495", worstCaseOutUi(o.copy(outAmountUi = "0.05", slippageBps = 100)))
        assertNull(worstCaseOutUi(o.copy(slippageBps = 20_000)))
    }

    @Test
    fun rpcTokenBalanceSumsAccountsOfTheMint() {
        val body = """
            {"jsonrpc":"2.0","id":1,"result":{"context":{"slot":1},"value":[
              {"pubkey":"A","account":{"owner":"TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb","data":{"program":"spl-token-2022","parsed":{"type":"account","info":{"mint":"$BONK","owner":"$WALLET","tokenAmount":{"amount":"1500000","decimals":5,"uiAmountString":"15"}}}}}},
              {"pubkey":"B","account":{"owner":"TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA","data":{"program":"spl-token","parsed":{"type":"account","info":{"mint":"$BONK","owner":"$WALLET","tokenAmount":{"amount":"500000","decimals":5,"uiAmountString":"5"}}}}}}
            ]}}
        """.trimIndent()
        val b = SolanaRpc.parseTokenBalance(BONK, body)
        assertEquals(BigInteger.valueOf(2_000_000), b.amountRaw)
        assertEquals(5, b.decimals)
        assertEquals("20", b.amountUi)
    }

    @Test
    fun rpcNoTokenAccountsMeansEmpty() {
        val b = SolanaRpc.parseTokenBalance(BONK, """{"jsonrpc":"2.0","id":1,"result":{"context":{"slot":1},"value":[]}}""")
        assertTrue(b.isEmpty)
        assertNull(b.decimals)
    }

    @Test
    fun rpcBlockHeight() {
        assertEquals(312L, SolanaRpc.parseBlockHeight("""{"jsonrpc":"2.0","result":312,"id":1}"""))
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

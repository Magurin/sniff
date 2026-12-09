package app.sniff.ui.trade

import app.sniff.trade.BONK
import app.sniff.trade.TokenBalance
import app.sniff.trade.session
import app.sniff.ui.components.Load
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger

class SellUiStateTest {
    private val target = SellTarget(BONK, "BONK", decimals = 5)
    private fun held(raw: Long, decimals: Int? = 5) =
        SellUiState(target, wallet = session(), holding = Load.Ready(TokenBalance(BONK, BigInteger.valueOf(raw), decimals)))

    @Test
    fun presetsAreSharesOfTheHolding() {
        val s = held(1_000_001)
        assertEquals(BigInteger.valueOf(1_000_001), s.amountRaw) // default 100%
        assertEquals(BigInteger.valueOf(250_000), s.copy(percent = 25).amountRaw)
        assertEquals(BigInteger.valueOf(500_000), s.copy(percent = 50).amountRaw)
    }

    @Test
    fun customUsesTokenDecimalsAndStaysWithinHolding() {
        val s = held(1_000_000).copy(percent = null)
        assertEquals(BigInteger.valueOf(250_000), s.copy(customText = "2.5").amountRaw)
        assertNull(s.copy(customText = "10.00001").amountRaw)
        assertTrue(s.copy(customText = "10.00001").exceedsHolding)
        assertFalse(s.copy(customText = "10").exceedsHolding)
        assertNull(s.copy(customText = "0.000001").amountRaw) // more decimals than the token has
    }

    @Test
    fun nothingToSellWithoutAHolding() {
        assertNull(held(0, decimals = null).amountRaw)
        assertNull(SellUiState(target, wallet = session()).amountRaw)
        assertNull(SellUiState(target, wallet = session(), holding = Load.Loading).amountRaw)
    }

    @Test
    fun walletDecimalsWinOverTheVerdicts() {
        val s = held(1_000_000, decimals = 6).copy(percent = null, customText = "1")
        assertEquals(BigInteger.valueOf(1_000_000), s.amountRaw)
    }
}

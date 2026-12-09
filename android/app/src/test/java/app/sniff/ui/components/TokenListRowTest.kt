package app.sniff.ui.components

import app.sniff.core.model.TokenListItem
import org.junit.Assert.assertEquals
import org.junit.Test

class TokenListRowTest {
    @Test
    fun marketLine() {
        val base = TokenListItem(mint = "m", name = "n", symbol = "S")
        assertEquals("", base.marketLine())
        assertEquals("Liq $1.2M · Raydium", base.copy(liquidityUsd = "1200000", dex = "raydium").marketLine())
        assertEquals("Liq $41.2K", base.copy(liquidityUsd = "41200", dex = " ").marketLine())
        assertEquals("Pump-amm", base.copy(dex = "pump-amm").marketLine())
    }
}

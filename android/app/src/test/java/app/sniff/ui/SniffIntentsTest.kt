package app.sniff.ui

import app.sniff.data.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SniffIntentsTest {

    @Test
    fun acceptsSolanaAddressesOnly() {
        val bonk = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263"
        assertEquals(bonk, SniffIntents.validMint(bonk))
        assertEquals(bonk, SniffIntents.validMint("  $bonk\n"))
        assertNull(SniffIntents.validMint(null))
        assertNull(SniffIntents.validMint(""))
        assertNull(SniffIntents.validMint("not a mint"))
        // Base58 alphabet excludes 0, O, I and l.
        assertNull(SniffIntents.validMint("0ezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263"))
        // 44 base58 characters that decode to 33 bytes.
        assertNull(SniffIntents.validMint("rtACAXgo8c4MkaacXsr7yc4GDJ3r7ZVc2qz5VMgZfZDm"))
        assertNull(SniffIntents.validMint("https://evil.example/$bonk"))
        assertNull(SniffIntents.validMint(bonk.repeat(100)))
    }

    @Test
    fun fixtureMintsStillOpen() {
        // Debug builds open fixture tokens from alerts: their mints must pass too.
        listOf(Fixtures.danger, Fixtures.caution).forEach { v ->
            assertEquals(v.mint, SniffIntents.validMint(v.mint))
        }
    }
}

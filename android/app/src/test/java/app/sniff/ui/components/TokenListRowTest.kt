package app.sniff.ui.components

import app.sniff.core.model.LookalikeOf
import app.sniff.core.model.TokenListItem
import app.sniff.core.model.VerdictLevel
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

    @Test
    fun lookalikeLabel() {
        val base = TokenListItem(mint = "m", name = "n", symbol = "WIF")
        assertEquals(null, base.lookalikeLabel())
        assertEquals("Look-alike of \$WIF", base.copy(lookalikeOf = LookalikeOf("WIF", "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm")).lookalikeLabel())
        assertEquals("Look-alike of \$WIF", base.copy(lookalikeOf = LookalikeOf("\$WIF", "x")).lookalikeLabel())
        assertEquals("Look-alike of EKpQ…zcjm", base.copy(lookalikeOf = LookalikeOf(" ", "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm")).lookalikeLabel())
    }

    @Test
    fun lookalikeWithoutRedFlagsGetsSofterWordsNotANeutralChip() {
        // The quick check's NO_RED_FLAGS can turn CAUTION on the full check (impersonation is only
        // looked up from cache at quick depth): the chip keeps its warning styling (one label type,
        // always caution in TokenListRow), only the words soften.
        val copy = TokenListItem(mint = "m", name = "n", symbol = "WIF", lookalikeOf = LookalikeOf("WIF", "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm"))
        assertEquals("Not the real \$WIF", copy.copy(level = VerdictLevel.NO_RED_FLAGS).lookalikeLabel())
        assertEquals("Look-alike of \$WIF", copy.copy(level = VerdictLevel.CAUTION).lookalikeLabel())
        assertEquals("Look-alike of \$WIF", copy.copy(level = VerdictLevel.DANGER).lookalikeLabel())
        assertEquals("unchecked", "Look-alike of \$WIF", copy.copy(level = null).lookalikeLabel())
        assertEquals("unknown", "Look-alike of \$WIF", copy.copy(level = VerdictLevel.UNKNOWN).lookalikeLabel())
        assertEquals(
            "Not the real EKpQ…zcjm",
            copy.copy(level = VerdictLevel.NO_RED_FLAGS, lookalikeOf = LookalikeOf("", "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm")).lookalikeLabel(),
        )
    }

    @Test
    fun searchItemParsesLookalikeOf() {
        val json = """{"mint":"m","name":"dogwifhat","symbol":"WIF","lookalikeOf":{"symbol":"WIF","mint":"real"}}"""
        val item = app.sniff.core.model.SniffJson.decodeFromString(TokenListItem.serializer(), json)
        assertEquals(LookalikeOf("WIF", "real"), item.lookalikeOf)
        assertEquals(null, app.sniff.core.model.SniffJson.decodeFromString(TokenListItem.serializer(), """{"mint":"m","name":"n","symbol":"S"}""").lookalikeOf)
    }
}

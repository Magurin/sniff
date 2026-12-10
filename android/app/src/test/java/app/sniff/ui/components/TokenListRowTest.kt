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
        assertEquals(null, base.lookalikeChip())
        assertEquals("Look-alike of \$WIF", base.copy(lookalikeOf = LookalikeOf("WIF", "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm")).lookalikeChip()?.label)
        assertEquals("Look-alike of \$WIF", base.copy(lookalikeOf = LookalikeOf("\$WIF", "x")).lookalikeChip()?.label)
        assertEquals("Look-alike of EKpQ…zcjm", base.copy(lookalikeOf = LookalikeOf(" ", "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm")).lookalikeChip()?.label)
    }

    @Test
    fun lookalikeWithoutRedFlagsIsNeutral() {
        val copy = TokenListItem(mint = "m", name = "n", symbol = "WIF", lookalikeOf = LookalikeOf("WIF", "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm"))
        assertEquals(LookalikeChip("Not the real \$WIF", warning = false), copy.copy(level = VerdictLevel.NO_RED_FLAGS).lookalikeChip())
        assertEquals(LookalikeChip("Look-alike of \$WIF", warning = true), copy.copy(level = VerdictLevel.CAUTION).lookalikeChip())
        assertEquals(LookalikeChip("Look-alike of \$WIF", warning = true), copy.copy(level = VerdictLevel.DANGER).lookalikeChip())
        assertEquals("unchecked keeps the warning", true, copy.copy(level = null).lookalikeChip()?.warning)
        assertEquals("unknown keeps the warning", true, copy.copy(level = VerdictLevel.UNKNOWN).lookalikeChip()?.warning)
        assertEquals(
            "Not the real EKpQ…zcjm",
            copy.copy(level = VerdictLevel.NO_RED_FLAGS, lookalikeOf = LookalikeOf("", "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm")).lookalikeChip()?.label,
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

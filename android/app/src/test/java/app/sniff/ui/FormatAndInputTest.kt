package app.sniff.ui

import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.SniffApiException
import app.sniff.core.model.WalletErrorKind
import app.sniff.core.model.WalletException
import app.sniff.data.Fixtures
import app.sniff.ui.components.Format
import app.sniff.ui.components.UiError
import app.sniff.ui.components.toUiError
import app.sniff.ui.home.AddressInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class FormatAndInputTest {

    @Test
    fun usdCompact() {
        assertEquals("$6.15K", Format.usdCompact("6150"))
        assertEquals("$41.2K", Format.usdCompact("41200"))
        assertEquals("$18.4M", Format.usdCompact("18400000"))
        assertEquals("$1.89B", Format.usdCompact("1890000000"))
        assertEquals("$412", Format.usdCompact("412"))
        assertEquals("$1M", Format.usdCompact("999999.9"))
        assertEquals("$1K", Format.usdCompact("999.96"))
        assertEquals("1.23M", Format.amountCompact("1234567.8"))
        assertEquals("0.2427", Format.amountCompact("0.242718"))
        assertEquals(Format.DASH, Format.usdCompact(null))
        assertEquals(Format.DASH, Format.usdCompact("n/a"))
    }

    @Test
    fun priceCompressesLeadingZeros() {
        assertEquals("$0.0₄412", Format.price("0.0000412"))
        assertEquals("$0.0₄214", Format.price("0.0000214"))
        assertEquals("$0.00318", Format.price("0.00318"))
        assertEquals("$1.50", Format.price("1.5"))
        assertEquals("$64,250.10", Format.price("64250.1"))
        assertEquals("$0.0₁₂1", Format.price("0.0000000000001"))
        assertEquals(Format.DASH, Format.price(null))
    }

    @Test
    fun percents() {
        assertEquals("−12.4%", Format.signedPercent("-12.4"))
        assertEquals("+210.5%", Format.signedPercent("210.5"))
        assertEquals("+0.1%", Format.signedPercent("0.1"))
        assertEquals("0%", Format.signedPercent("0"))
        assertEquals("28.4%", Format.percent("28.4"))
        assertEquals("0.01%", Format.percent("0.0123"))
        assertEquals("<0.01%", Format.percent("0.001"))
        assertEquals(Format.DASH, Format.signedPercent(null))
    }

    @Test
    fun hugePercentsAreGroupedWithoutDecimals() {
        // A token that rose 4,110x: "+411057.3%" was unreadable.
        assertEquals("+411,057%", Format.signedPercent("411057.3"))
        assertEquals("+1,000%", Format.signedPercent("1000"))
        assertEquals("+1,235%", Format.signedPercent("1234.5"))
        assertEquals("−12,346%", Format.signedPercent("-12345.6"))
        assertEquals("+1,234,568%", Format.signedPercent("1234567.89"))
        assertEquals("2,500%", Format.percent("2500.4"))
        // A value that rounds up to 1,000 is written like 1,000.
        assertEquals("+1,000%", Format.signedPercent("999.95"))
        assertEquals("−1,000%", Format.signedPercent("-999.99"))
        assertEquals("1,000%", Format.percent("999.96"))
        // Below 1,000 nothing changes.
        assertEquals("+999.9%", Format.signedPercent("999.94"))
        assertEquals("−999.9%", Format.signedPercent("-999.94"))
        assertEquals("+999%", Format.signedPercent("999"))
        assertEquals("999.9%", Format.percent("999.94"))
        assertEquals("+12.3%", Format.signedPercent("12.34"))
        assertEquals("+1.23%", Format.signedPercent("1.234"))
        assertEquals(Format.DASH, Format.signedPercent(null))
        assertEquals(Format.DASH, Format.signedPercent("n/a"))
        assertEquals(Format.DASH, Format.signedPercent(""))
        assertEquals(Format.DASH, Format.percent("garbage"))
    }

    @Test
    fun solAndLamports() {
        assertEquals("0.01", Format.sol(10_000_000))
        assertEquals("0.1", Format.sol(100_000_000))
        assertEquals(250_000_000L, Format.lamportsOf("0.25"))
        assertEquals(250_000_000L, Format.lamportsOf("0,25"))
        assertNull(Format.lamportsOf("0"))
        assertNull(Format.lamportsOf("-1"))
        assertNull(Format.lamportsOf("abc"))
        assertNull(Format.lamportsOf("0.0000000001"))
    }

    @Test
    fun ages() {
        val now = Instant.parse("2026-12-09T11:28:00Z")
        assertEquals("47m", Format.age(Instant.parse("2026-12-09T10:41:00Z"), now))
        assertEquals("2d", Format.age(Instant.parse("2026-12-07T08:00:00Z"), now))
        assertEquals("3y", Format.age(Instant.parse("2023-01-05T00:00:00Z"), now))
        assertEquals("just now", Format.ago(now, now))
        assertEquals("DezX…B263", Format.shortAddress(Fixtures.noRedFlags.mint))
    }

    @Test
    fun addressInputFindsMintsInTextAndLinks() {
        val bonk = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263"
        assertEquals(bonk, AddressInput.extract(bonk))
        assertEquals(bonk, AddressInput.extract("  ape now $bonk !!"))
        assertEquals(bonk, AddressInput.extract("https://pump.fun/coin/$bonk"))
        assertEquals(bonk, AddressInput.extract("https://dexscreener.com/solana/$bonk?ref=x"))
        // A transaction signature (88 chars) is not an address.
        assertNull(AddressInput.extract("5VERv8NMvzbJMEkV8xnrLkEaWRtSz9CosKDYjCJjBRnbJLgp8uirBgmQpjKhoR4tjF3ZpRzrFmBV6UjKdiSZkQUW"))
        // 0, O, I, l are not base58.
        assertNull(AddressInput.extract("DezXAZ8z7PnrnRJjz0wXBoRgixCa6xjnB7YaB1pPB263"))
        assertNull(AddressInput.extract("hello"))
        assertTrue(AddressInput.problem("hello") != null)
        assertNull(AddressInput.problem(""))
    }

    @Test
    fun errorsMapToReadableStates() {
        assertEquals(UiError.Kind.OFFLINE, SniffApiException(ApiErrorCode.NETWORK, "x").toUiError().kind)
        val notFound = SniffApiException(ApiErrorCode.NOT_FOUND, "x", 404).toUiError()
        assertEquals(UiError.Kind.NOT_FOUND, notFound.kind)
        assertFalse(notFound.retryable)
        assertEquals("Try again in 12 s.", SniffApiException(ApiErrorCode.RATE_LIMITED, "x", 429, 12).toUiError().message)
        assertEquals(UiError.Kind.INSUFFICIENT_SOL, SniffApiException(ApiErrorCode.INSUFFICIENT_SOL, "x", 409).toUiError().kind)
        assertEquals(UiError.Kind.DECLINED, WalletException(WalletErrorKind.DECLINED, "no").toUiError().kind)
        assertEquals(UiError.Kind.NOT_READY, NotImplementedError().toUiError().kind)
    }

    @Test
    fun noUserFacingCopySaysSafe() {
        val sources = java.io.File(checkNotNull(System.getProperty("user.dir")), "src/main").walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "xml") }
        val offenders = sources.filter { f ->
            f.readLines().any { line ->
                // Only string literals: user-facing copy, not identifiers like "isSafe" in code.
                Regex("\"[^\"]*\\b(safe|guaranteed)\\b[^\"]*\"", RegexOption.IGNORE_CASE).containsMatchIn(line)
            }
        }.map { it.name }.toList()
        assertTrue("'safe'/'guaranteed' in UI strings: $offenders", offenders.isEmpty())
    }
}

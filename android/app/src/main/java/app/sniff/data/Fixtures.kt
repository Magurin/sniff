package app.sniff.data

import app.sniff.core.model.ActivityResponse
import app.sniff.core.model.Attribution
import app.sniff.core.model.Candle
import app.sniff.core.model.ChartResponse
import app.sniff.core.model.ChartTimeframe
import app.sniff.core.model.HolderCountPoint
import app.sniff.core.model.HolderDistribution
import app.sniff.core.model.HoldersResponse
import app.sniff.core.model.LargeTrade
import app.sniff.core.model.LiquidityEvent
import app.sniff.core.model.LiquidityEventKind
import app.sniff.core.model.SniffJson
import app.sniff.core.model.TopHolder
import app.sniff.core.model.TradeKind
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictResponse
import java.time.Instant
import java.util.Locale
import kotlin.math.max
import kotlin.math.sin

/**
 * The four contract fixtures plus synthetic chart, holders and activity data shaped to match
 * each level. For previews and the debug demo addresses only: never shown as real data
 * outside debug builds.
 */
object Fixtures {
    val danger: VerdictResponse by lazy { parse(FixtureVerdictJson.DANGER) }
    val caution: VerdictResponse by lazy { parse(FixtureVerdictJson.CAUTION) }
    val noRedFlags: VerdictResponse by lazy { parse(FixtureVerdictJson.NO_RED_FLAGS) }
    val unknown: VerdictResponse by lazy { parse(FixtureVerdictJson.UNKNOWN) }

    val all: List<VerdictResponse> get() = listOf(danger, caution, noRedFlags, unknown)

    /** Fixture verdict for an address (mint or main pool), or null. */
    fun verdictFor(address: String): VerdictResponse? =
        all.firstOrNull { it.mint == address || it.market.mainPool?.address == address }

    private val attribution = Attribution("Data provided by CoinGecko", "https://www.coingecko.com")

    private fun parse(json: String): VerdictResponse = SniffJson.decodeFromString(VerdictResponse.serializer(), json)

    /** The fixtures' `asOf`. Synthetic data is anchored here unless a `now` is passed. */
    val AS_OF: Instant = Instant.parse("2026-12-09T11:28:00Z")

    /**
     * Moves the fixture's timestamps so that `asOf` is [now], keeping relative ages (pool age,
     * "updated … ago") meaningful on a device whose clock differs from the fixtures.
     */
    fun shiftedTo(v: VerdictResponse, now: Instant): VerdictResponse {
        val offset = java.time.Duration.between(Instant.parse(v.asOf), now)
        val pool = v.market.mainPool?.let { p -> p.copy(createdAt = p.createdAt?.let { Instant.parse(it).plus(offset).toString() }) }
        return v.copy(asOf = now.toString(), market = v.market.copy(mainPool = pool))
    }

    fun chart(v: VerdictResponse, tf: ChartTimeframe = ChartTimeframe.HOUR, at: Instant = AS_OF): ChartResponse {
        val nowSec = at.epochSecond
        val pool = v.market.mainPool?.address
        val price = v.market.priceUsd?.toDoubleOrNull()
        if (pool == null || price == null) return ChartResponse(v.mint, "", tf, emptyList(), attribution)
        val step = when (tf) {
            ChartTimeframe.MINUTE -> 60L
            ChartTimeframe.HOUR -> 3600L
            ChartTimeframe.DAY -> 86_400L
        }
        val n = when (v.verdict.level) {
            VerdictLevel.DANGER -> if (tf == ChartTimeframe.MINUTE) 48 else 12
            else -> 96
        }
        val seed = v.mint.hashCode()
        val closes = DoubleArray(n) { i ->
            val t = i / (n - 1.0)
            val noise = 0.04 * sin(i * 1.7 + seed) + 0.025 * sin(i * 0.53 + seed * 0.3)
            val shape = when (v.verdict.level) {
                // Pump then dump into the current price.
                VerdictLevel.DANGER -> 0.8 + 2.6 * sin(t * Math.PI * 0.9) * (1 - t * 0.6) - 0.4 * t
                VerdictLevel.CAUTION -> 0.82 + 0.25 * t + 0.08 * sin(t * 9)
                else -> 0.97 + 0.05 * t
            }
            max(shape + noise, 0.05)
        }
        val scale = price / closes.last()
        val start = nowSec - step * n
        val candles = closes.mapIndexed { i, c ->
            val close = c * scale
            val open = (if (i == 0) c else closes[i - 1]) * scale
            Candle(
                timeSec = start + step * i,
                open = open.str(),
                high = (max(open, close) * 1.02).str(),
                low = (minOf(open, close) * 0.98).str(),
                close = close.str(),
                volumeUsd = (1500 + 900 * sin(i * 0.9 + seed)).str(),
            )
        }
        return ChartResponse(v.mint, pool, tf, candles, attribution)
    }

    fun holders(v: VerdictResponse, at: Instant = AS_OF): HoldersResponse = when (v.verdict.level) {
        VerdictLevel.DANGER -> HoldersResponse(
            mint = v.mint,
            count = 412,
            distribution = HolderDistribution("82.0", "7.4", "4.1", "6.5"),
            top = listOf(
                TopHolder(1, "9xQeWvG816bUx9EPjHmaT23yvVM2ZWbrrpZb9PusVFin", null, "31.2", "12854", "11920"),
                TopHolder(2, "5Q544fKrFoe6tsEbD7S8EmxGTJYAKtTVhAW5Q5pge4j1", "PumpSwap pool", "14.9", "6139", null),
                TopHolder(3, "7YttLkHDoNj9wyDur5pM1ejNaAvT9X4eqaYcHQqtj2G5", null, "11.0", "4532", "4410"),
                TopHolder(4, "3h1zGmCwsRJnVk5BuRNMLsPaQu1y2aqXqXDWYCgrp5UG", null, "9.6", "3955", "3802"),
                TopHolder(5, "BQ72nSv9f3PRyRKCBnHLVrerrv37CYTHm5h3s9VSGQDV", null, "6.1", "2513", "2300"),
            ),
            trend7d = trend(at, 40, 180, 390, 520, 480, 430, 412),
            attribution = attribution,
        )
        VerdictLevel.CAUTION -> HoldersResponse(
            mint = v.mint,
            count = 6120,
            distribution = HolderDistribution("24.0", "9.8", "11.2", "55.0"),
            top = listOf(
                TopHolder(1, "5Q544fKrFoe6tsEbD7S8EmxGTJYAKtTVhAW5Q5pge4j1", "Raydium pool", "6.2", "197160", null),
                TopHolder(2, "AC5RDfQFmDS1deWZos921JfqscXdByf8BKHs5ACWjtW2", "Bybit", "4.4", "139920", null),
                TopHolder(3, "9xQeWvG816bUx9EPjHmaT23yvVM2ZWbrrpZb9PusVFin", null, "3.1", "98580", "41200"),
            ),
            trend7d = trend(at, 4200, 4650, 5010, 5400, 5720, 5980, 6120),
            attribution = attribution,
        )
        VerdictLevel.NO_RED_FLAGS -> HoldersResponse(
            mint = v.mint,
            count = 982_114,
            distribution = HolderDistribution("21.0", "8.3", "9.6", "61.1"),
            top = listOf(
                TopHolder(1, "9AhKqLR67hwapvG8SA2JFXaCshXc9nALJjpKaHZrsbkw", "Binance", "4.9", "92610000", null),
                TopHolder(2, "5Q544fKrFoe6tsEbD7S8EmxGTJYAKtTVhAW5Q5pge4j1", "Orca pool", "3.2", "60480000", null),
                TopHolder(3, "AC5RDfQFmDS1deWZos921JfqscXdByf8BKHs5ACWjtW2", "Bybit", "2.7", "51030000", null),
                TopHolder(4, "H8sMJSCQxfKiFTCfDR3DUMLPwcRbM61LGFJ8N4dK3WjS", "Coinbase", "2.1", "39690000", null),
            ),
            trend7d = trend(at, 978_100, 978_900, 979_600, 980_200, 980_900, 981_500, 982_114),
            attribution = attribution,
        )
        VerdictLevel.UNKNOWN -> HoldersResponse(v.mint, null, null, emptyList(), emptyList(), attribution)
    }

    fun activity(v: VerdictResponse, at: Instant = AS_OF): ActivityResponse {
        val t = { minutesAgo: Long -> at.minusSeconds(minutesAgo * 60).toString() }
        return when (v.verdict.level) {
            VerdictLevel.DANGER -> ActivityResponse(
                mint = v.mint,
                largeTrades = listOf(
                    LargeTrade("4sGjMW1sUnHzSxGspuhpqLDx6wiyjNtZAMdL4VZHirAn", TradeKind.SELL, "1840", "9xQeWvG816bUx9EPjHmaT23yvVM2ZWbrrpZb9PusVFin", t(6)),
                    LargeTrade("5UfDuX7WXY18keiz9mZ6zKkY8JyNuLDFz2QGBeY4zW8W", TradeKind.SELL, "1210", "7YttLkHDoNj9wyDur5pM1ejNaAvT9X4eqaYcHQqtj2G5", t(14)),
                    LargeTrade("3Z8rfxBn9QnS4pLrhoTFcwdpNNj4uGG2mhqY6NfFZ5mU", TradeKind.BUY, "640", "3h1zGmCwsRJnVk5BuRNMLsPaQu1y2aqXqXDWYCgrp5UG", t(31)),
                ),
                liquidityEvents = listOf(
                    LiquidityEvent("2bXLQ4c1PjVNqAbW6fTNb2iTEbmDy1c8GXVZEfWkAHVR", LiquidityEventKind.REMOVE, "2900", t(9)),
                    LiquidityEvent("61bK6mY1Hgk7bwGaHPDRoGh2xyk6sRyWPkBXR7ckbvqy", LiquidityEventKind.ADD, "9050", t(47)),
                ),
                liquidityEventsSupported = true,
                attribution = attribution,
            )
            VerdictLevel.CAUTION -> ActivityResponse(
                mint = v.mint,
                largeTrades = listOf(
                    LargeTrade("4sGjMW1sUnHzSxGspuhpqLDx6wiyjNtZAMdL4VZHirAn", TradeKind.BUY, "8400", "9xQeWvG816bUx9EPjHmaT23yvVM2ZWbrrpZb9PusVFin", t(22)),
                    LargeTrade("5UfDuX7WXY18keiz9mZ6zKkY8JyNuLDFz2QGBeY4zW8W", TradeKind.SELL, "5100", "7YttLkHDoNj9wyDur5pM1ejNaAvT9X4eqaYcHQqtj2G5", t(95)),
                ),
                liquidityEvents = emptyList(),
                liquidityEventsSupported = false,
                attribution = attribution,
            )
            VerdictLevel.NO_RED_FLAGS -> ActivityResponse(
                mint = v.mint,
                largeTrades = listOf(
                    LargeTrade("4sGjMW1sUnHzSxGspuhpqLDx6wiyjNtZAMdL4VZHirAn", TradeKind.BUY, "412000", "9AhKqLR67hwapvG8SA2JFXaCshXc9nALJjpKaHZrsbkw", t(3)),
                    LargeTrade("5UfDuX7WXY18keiz9mZ6zKkY8JyNuLDFz2QGBeY4zW8W", TradeKind.SELL, "268000", "AC5RDfQFmDS1deWZos921JfqscXdByf8BKHs5ACWjtW2", t(18)),
                    LargeTrade("3Z8rfxBn9QnS4pLrhoTFcwdpNNj4uGG2mhqY6NfFZ5mU", TradeKind.BUY, "190500", "H8sMJSCQxfKiFTCfDR3DUMLPwcRbM61LGFJ8N4dK3WjS", t(41)),
                ),
                liquidityEvents = emptyList(),
                liquidityEventsSupported = false,
                attribution = attribution,
            )
            VerdictLevel.UNKNOWN -> ActivityResponse(v.mint, emptyList(), emptyList(), false, attribution)
        }
    }

    private fun trend(at: Instant, vararg counts: Long): List<HolderCountPoint> {
        val day = 86_400L
        return counts.mapIndexed { i, c -> HolderCountPoint(at.epochSecond - day * (counts.size - 1 - i), c) }
    }

    private fun Double.str(): String = String.format(Locale.US, "%.10g", this).trimEnd('0').trimEnd('.')
}

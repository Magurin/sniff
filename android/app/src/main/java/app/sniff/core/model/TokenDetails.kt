package app.sniff.core.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.long

// DTOs for the token detail endpoints: /chart, /holders, /activity. See contracts/api.md.

@Serializable
enum class ChartTimeframe(val wire: String) {
    @SerialName("minute") MINUTE("minute"),
    @SerialName("hour") HOUR("hour"),
    @SerialName("day") DAY("day"),
}

@Serializable
data class ChartResponse(
    val mint: String,
    /** Pool the candles come from; null when the token has no pools (contract v1.3). */
    val pool: String? = null,
    val tf: ChartTimeframe,
    /** Oldest first, at most 200. */
    val candles: List<Candle>,
    val attribution: Attribution,
)

/** Wire form: `[unixSec, "o", "h", "l", "c", "vUsd"]`. */
@Serializable(with = CandleSerializer::class)
data class Candle(
    val timeSec: Long,
    val open: String,
    val high: String,
    val low: String,
    val close: String,
    val volumeUsd: String,
)

@Serializable
data class HoldersResponse(
    val mint: String,
    val count: Long? = null,
    val distribution: HolderDistribution? = null,
    /** Empty when the backend runs without the CoinGecko Analyst plan. */
    val top: List<TopHolder> = emptyList(),
    /** Empty when the backend runs without the CoinGecko Analyst plan. */
    val trend7d: List<HolderCountPoint> = emptyList(),
    val attribution: Attribution,
)

/** Percent of supply held by holder rank buckets. */
@Serializable
data class HolderDistribution(
    val top10: String? = null,
    @SerialName("11_20") val rank11to20: String? = null,
    @SerialName("21_40") val rank21to40: String? = null,
    val rest: String? = null,
)

@Serializable
data class TopHolder(
    val rank: Int,
    val address: String,
    val label: String? = null,
    val percentage: String,
    val valueUsd: String? = null,
    val unrealizedPnlUsd: String? = null,
)

/** Wire form: `[unixSec, count]`. */
@Serializable(with = HolderCountPointSerializer::class)
data class HolderCountPoint(
    val timeSec: Long,
    val count: Long,
)

@Serializable
data class ActivityResponse(
    val mint: String,
    /** Rows with a `kind` this build does not know are dropped. */
    @Serializable(with = LargeTradeListSerializer::class)
    val largeTrades: List<LargeTrade> = emptyList(),
    /** Rows with a `kind` this build does not know are dropped. */
    @Serializable(with = LiquidityEventListSerializer::class)
    val liquidityEvents: List<LiquidityEvent> = emptyList(),
    /** False when the main pool's DEX has no liquidity-event feed (only PumpSwap and Meteora DAMM v2 do). */
    val liquidityEventsSupported: Boolean,
    val attribution: Attribution,
)

@Serializable
enum class TradeKind {
    @SerialName("buy") BUY,
    @SerialName("sell") SELL,
}

@Serializable
data class LargeTrade(
    val txHash: String,
    val kind: TradeKind,
    val volumeUsd: String,
    val wallet: String,
    val at: String,
)

@Serializable
enum class LiquidityEventKind {
    @SerialName("add") ADD,
    @SerialName("remove") REMOVE,
}

@Serializable
data class LiquidityEvent(
    val txHash: String,
    val kind: LiquidityEventKind,
    val volumeUsd: String,
    val at: String,
)

internal object LargeTradeListSerializer : DropInvalidListSerializer<LargeTrade>(LargeTrade.serializer())

internal object LiquidityEventListSerializer : DropInvalidListSerializer<LiquidityEvent>(LiquidityEvent.serializer())

internal object CandleSerializer : KSerializer<Candle> {
    override val descriptor: SerialDescriptor = JsonArray.serializer().descriptor

    override fun deserialize(decoder: Decoder): Candle {
        val array = decoder.tupleOf(6)
        return Candle(
            timeSec = array[0].asLong(),
            open = array[1].asDecimal(),
            high = array[2].asDecimal(),
            low = array[3].asDecimal(),
            close = array[4].asDecimal(),
            volumeUsd = array[5].asDecimal(),
        )
    }

    override fun serialize(encoder: Encoder, value: Candle) {
        encoder.writeTuple(
            JsonPrimitive(value.timeSec),
            JsonPrimitive(value.open),
            JsonPrimitive(value.high),
            JsonPrimitive(value.low),
            JsonPrimitive(value.close),
            JsonPrimitive(value.volumeUsd),
        )
    }
}

internal object HolderCountPointSerializer : KSerializer<HolderCountPoint> {
    override val descriptor: SerialDescriptor = JsonArray.serializer().descriptor

    override fun deserialize(decoder: Decoder): HolderCountPoint {
        val array = decoder.tupleOf(2)
        return HolderCountPoint(timeSec = array[0].asLong(), count = array[1].asLong())
    }

    override fun serialize(encoder: Encoder, value: HolderCountPoint) {
        encoder.writeTuple(JsonPrimitive(value.timeSec), JsonPrimitive(value.count))
    }
}

private fun Decoder.tupleOf(size: Int): JsonArray {
    val json = this as? JsonDecoder ?: throw SerializationException("Tuple DTOs decode from JSON only")
    val array = json.decodeJsonElement() as? JsonArray ?: throw SerializationException("Expected a JSON array")
    if (array.size < size) throw SerializationException("Expected $size elements, got ${array.size}")
    return array
}

private fun Encoder.writeTuple(vararg items: JsonElement) {
    val json = this as? JsonEncoder ?: throw SerializationException("Tuple DTOs encode to JSON only")
    json.encodeJsonElement(JsonArray(items.toList()))
}

private fun JsonElement.asLong(): Long =
    (this as? JsonPrimitive)?.long ?: throw SerializationException("Expected a number, got $this")

/** Accepts both `"1.23"` and `1.23` so a backend slip does not break the chart. */
private fun JsonElement.asDecimal(): String =
    (this as? JsonPrimitive)?.contentOrNull ?: throw SerializationException("Expected a decimal, got $this")

package app.sniff.core.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder

// Contract: "clients must tolerate unknown fields, signal ids and enum values". A new enum value
// from a newer backend must not fail the whole response, so the wire enums decode leniently.

/**
 * An enum on the wire as a string: known values map to their constant, anything else to
 * [fallback]. Encodes exactly as before ([wire]), so stored JSON (history, watchlist) round-trips.
 */
open class LenientEnumSerializer<T : Enum<T>>(
    serialName: String,
    private val entries: List<T>,
    private val fallback: T,
    private val wire: (T) -> String = { it.name },
) : KSerializer<T> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor(serialName, PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: T) = encoder.encodeString(wire(value))

    override fun deserialize(decoder: Decoder): T {
        val raw = decoder.decodeString()
        return entries.firstOrNull { wire(it) == raw }
            ?: entries.firstOrNull { wire(it).equals(raw.trim(), ignoreCase = true) }
            ?: fallback
    }
}

/** Unknown level → [VerdictLevel.UNKNOWN] (no badge colour, no alert). */
object VerdictLevelSerializer : LenientEnumSerializer<VerdictLevel>(
    "app.sniff.VerdictLevel", VerdictLevel.entries, VerdictLevel.UNKNOWN,
)

/** Unknown depth → [Depth.FAST] (the shallower check: never claims more than it saw). */
object DepthSerializer : LenientEnumSerializer<Depth>("app.sniff.Depth", Depth.entries, Depth.FAST, { it.wire })

/** Unknown severity → [Severity.INFO]: the signal is still listed, as a note, never as a pass. */
object SeveritySerializer : LenientEnumSerializer<Severity>("app.sniff.Severity", Severity.entries, Severity.INFO, { it.wire })

/** Unknown resolution → [ResolvedFrom.TOKEN] (only changes a "from pool" label). */
object ResolvedFromSerializer : LenientEnumSerializer<ResolvedFrom>(
    "app.sniff.ResolvedFrom", ResolvedFrom.entries, ResolvedFrom.TOKEN, { it.wire },
)

/**
 * A JSON array whose elements that fail to decode (e.g. an unknown `kind`) are dropped instead of
 * failing the whole response.
 */
open class DropInvalidListSerializer<T>(private val element: KSerializer<T>) : KSerializer<List<T>> {
    private val strict = ListSerializer(element)

    override val descriptor: SerialDescriptor = strict.descriptor

    override fun serialize(encoder: Encoder, value: List<T>) = strict.serialize(encoder, value)

    override fun deserialize(decoder: Decoder): List<T> {
        val json = decoder as? JsonDecoder ?: return strict.deserialize(decoder)
        val array = json.decodeJsonElement() as? JsonArray ?: throw SerializationException("Expected a JSON array")
        return array.mapNotNull { item ->
            try {
                json.json.decodeFromJsonElement(element, item)
            } catch (_: SerializationException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }
}

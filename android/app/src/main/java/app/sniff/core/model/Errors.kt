package app.sniff.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Body of every non-2xx response: `{ "error": { "code": "...", "message": "..." } }`. */
@Serializable
data class ApiErrorBody(val error: ApiErrorDetail)

@Serializable
data class ApiErrorDetail(
    /** One of [ApiErrorCode]; kept as a string so unknown codes still parse. */
    val code: String,
    val message: String,
)

object ApiErrorCode {
    const val BAD_REQUEST = "BAD_REQUEST"
    const val NOT_FOUND = "NOT_FOUND"
    const val RATE_LIMITED = "RATE_LIMITED"
    const val UPSTREAM = "UPSTREAM"
    const val INVALID_SIGNATURE = "INVALID_SIGNATURE"
    const val INSUFFICIENT_SOL = "INSUFFICIENT_SOL"
    const val SWAP_FAILED = "SWAP_FAILED"

    /** Client-side: no connection, timeout, or a body that does not parse. */
    const val NETWORK = "NETWORK"
}

/**
 * The only exception [SniffApi] implementations throw.
 *
 * @property code An [ApiErrorCode] value.
 * @property httpStatus HTTP status, or null for [ApiErrorCode.NETWORK].
 * @property retryAfterSec From the `Retry-After` header on [ApiErrorCode.RATE_LIMITED].
 */
class SniffApiException(
    val code: String,
    message: String,
    val httpStatus: Int? = null,
    val retryAfterSec: Long? = null,
    cause: Throwable? = null,
) : Exception(message, cause)

/** The one Json configuration for the backend contract. */
val SniffJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    // Contract: clients tolerate unknown enum values. An unknown value in an optional field
    // (e.g. verdict.fastLevel, a list item's level) falls back to its default instead of failing.
    coerceInputValues = true
}

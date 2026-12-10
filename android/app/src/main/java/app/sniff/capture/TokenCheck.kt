package app.sniff.capture

import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.CaptureSource
import app.sniff.core.model.Depth
import app.sniff.core.model.HistoryEntry
import app.sniff.core.model.HistoryStore
import app.sniff.core.model.SniffApiException
import app.sniff.core.model.VerdictRepository
import app.sniff.core.model.VerdictResponse
import kotlinx.coroutines.CancellationException

/** Outcome of checking one captured address. */
sealed interface CheckResult {
    val address: String

    data class Found(override val address: String, val verdict: VerdictResponse) : CheckResult

    /** The backend knows neither a token nor a pool at this address (or rejected it as malformed). */
    data class NotFound(override val address: String) : CheckResult

    /** Network, rate limit or upstream failure: worth retrying later. */
    data class Failed(override val address: String, val code: String, val message: String) : CheckResult
}

/**
 * Asks for a verdict and writes the capture to history. Shared by every capture path.
 * Only the extracted address goes to the backend; no source text is stored or sent.
 */
class TokenCheck(
    private val verdicts: VerdictRepository,
    private val history: HistoryStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun check(
        address: String,
        source: CaptureSource,
        sourcePackage: String? = null,
        depth: Depth = Depth.FAST,
    ): CheckResult {
        val result = try {
            CheckResult.Found(address, verdicts.get(address, depth))
        } catch (e: SniffApiException) {
            when (e.code) {
                ApiErrorCode.NOT_FOUND, ApiErrorCode.BAD_REQUEST -> CheckResult.NotFound(address)
                else -> CheckResult.Failed(address, e.code, e.message ?: e.code)
            }
        }
        record(result, source, sourcePackage)
        return result
    }

    private suspend fun record(result: CheckResult, source: CaptureSource, sourcePackage: String?) {
        // Unknown addresses are mostly false positives of the extractor: keep them out of history.
        val entry = when (result) {
            is CheckResult.NotFound -> return
            is CheckResult.Failed -> HistoryEntry(
                address = result.address,
                source = source,
                sourcePackage = sourcePackage,
                capturedAtEpochMs = clock(),
            )
            // A partial verdict's level only means "not every check ran": keep the token, not the
            // level, so the row reads "Tap to check" instead of a CAUTION nobody found.
            is CheckResult.Found -> HistoryEntry(
                address = result.address,
                mint = result.verdict.mint,
                symbol = result.verdict.token.symbol,
                name = result.verdict.token.name,
                level = result.verdict.verdict.level.takeUnless { result.verdict.verdict.partial },
                headline = result.verdict.verdict.headline.takeUnless { result.verdict.verdict.partial },
                source = source,
                sourcePackage = sourcePackage,
                capturedAtEpochMs = clock(),
            )
        }
        try {
            history.record(entry)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // History is best effort; the verdict still reaches the user.
        }
    }
}

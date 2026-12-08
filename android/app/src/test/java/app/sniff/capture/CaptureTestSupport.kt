package app.sniff.capture

import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.Depth
import app.sniff.core.model.HistoryEntry
import app.sniff.core.model.HistoryStore
import app.sniff.core.model.SniffApiException
import app.sniff.core.model.SniffJson
import app.sniff.core.model.VerdictRepository
import app.sniff.core.model.VerdictResponse
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

object Fixtures {
    private val dir = File(checkNotNull(System.getProperty("sniff.contractsDir")), "fixtures")

    fun verdict(name: String): VerdictResponse =
        SniffJson.decodeFromString(VerdictResponse.serializer(), File(dir, "verdict-$name.json").readText())

    fun verdictFor(mint: String, name: String = "danger"): VerdictResponse = verdict(name).copy(mint = mint)
}

/** Answers from [answers] by address; unknown addresses are NOT_FOUND. Records every call. */
class FakeVerdicts(private val answers: Map<String, () -> VerdictResponse>) : VerdictRepository {
    val calls = mutableListOf<Pair<String, Depth>>()

    override suspend fun get(address: String, depth: Depth, forceRefresh: Boolean): VerdictResponse {
        calls += address to depth
        val answer = answers[address] ?: throw SniffApiException(ApiErrorCode.NOT_FOUND, "not found", 404)
        return answer()
    }

    override fun cached(address: String): VerdictResponse? = null
}

class FakeHistory(private val failing: Boolean = false) : HistoryStore {
    val recorded = mutableListOf<HistoryEntry>()
    override val entries: Flow<List<HistoryEntry>> = MutableStateFlow(emptyList())

    override suspend fun record(entry: HistoryEntry) {
        if (failing) throw IllegalStateException("disk full")
        recorded += entry
    }

    override suspend fun remove(address: String) = Unit
    override suspend fun clear() = Unit
}

class FakeClock(var now: Long = 1_000_000L) : () -> Long {
    override fun invoke(): Long = now
}

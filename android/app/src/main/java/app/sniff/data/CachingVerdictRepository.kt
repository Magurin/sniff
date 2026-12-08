package app.sniff.data

import app.sniff.core.model.Depth
import app.sniff.core.model.SniffApi
import app.sniff.core.model.VerdictRepository
import app.sniff.core.model.VerdictResponse

/** [VerdictRepository] with an in-memory TTL cache. Stub; owner: stream U. */
class CachingVerdictRepository(private val api: SniffApi) : VerdictRepository {
    override suspend fun get(address: String, depth: Depth, forceRefresh: Boolean): VerdictResponse = TODO("Stream U")
    override fun cached(address: String): VerdictResponse? = null
}

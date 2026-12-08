package app.sniff.data

import app.sniff.core.model.Depth
import app.sniff.core.model.SniffApi
import app.sniff.core.model.VerdictRepository
import app.sniff.core.model.VerdictResponse
import java.util.concurrent.ConcurrentHashMap

/**
 * [VerdictRepository] with an in-memory cache that honors each response's `cacheTtlSec`.
 *
 * - A cached `full` verdict also answers `fast` requests; a `fast` one never answers `full`.
 * - Entries are stored under the captured address and under the resolved mint, so a pool
 *   address captured from a notification warms the cache for the token screen.
 */
class CachingVerdictRepository(
    private val api: SniffApi,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxEntries: Int = 200,
) : VerdictRepository {

    private class Entry(val response: VerdictResponse, val fetchedAtMs: Long) {
        fun isFresh(now: Long): Boolean = now - fetchedAtMs < response.cacheTtlSec * 1000L
        fun answers(depth: Depth): Boolean = response.verdict.depth == Depth.FULL || depth == Depth.FAST
    }

    private val cache = ConcurrentHashMap<String, Entry>()

    override suspend fun get(address: String, depth: Depth, forceRefresh: Boolean): VerdictResponse {
        if (!forceRefresh) {
            val hit = cache[address]
            if (hit != null && hit.isFresh(clock()) && hit.answers(depth)) return hit.response
        }
        val response = api.verdict(address, depth)
        val entry = Entry(response, clock())
        cache[address] = entry
        if (response.mint != address) {
            val existing = cache[response.mint]
            // Do not replace a fresh full verdict for the mint with a fast one.
            if (existing == null || !existing.isFresh(entry.fetchedAtMs) || entry.answers(Depth.FULL) || !existing.answers(Depth.FULL)) {
                cache[response.mint] = entry
            }
        }
        trim()
        return response
    }

    override fun cached(address: String): VerdictResponse? =
        cache[address]?.takeIf { it.isFresh(clock()) }?.response

    private fun trim() {
        if (cache.size <= maxEntries) return
        cache.entries.sortedBy { it.value.fetchedAtMs }
            .take(cache.size - maxEntries)
            .forEach { cache.remove(it.key, it.value) }
    }
}

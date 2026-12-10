package app.sniff.data

import app.sniff.core.model.ActivityResponse
import app.sniff.core.model.ChartResponse
import app.sniff.core.model.ChartTimeframe
import app.sniff.core.model.Community
import app.sniff.core.model.Depth
import app.sniff.core.model.FlagRequest
import app.sniff.core.model.FlagResponse
import app.sniff.core.model.HoldersResponse
import app.sniff.core.model.Severity
import app.sniff.core.model.SniffApi
import app.sniff.core.model.VerdictResponse
import app.sniff.core.model.Vote
import app.sniff.core.model.WatchCheckItem
import app.sniff.core.model.WatchCheckResponse
import kotlinx.coroutines.delay

/**
 * Debug-only [SniffApi] decorator: addresses starting with `Fixture` (the contract fixtures'
 * mints and pools) are answered locally with fixture data; everything else goes to [delegate].
 * Lets every screen run on the emulator without a backend. Wired only when `BuildConfig.DEBUG`.
 *
 * The no-red-flags fixture carries the real BONK mint, so it is reached through its fixture
 * pool address; detail calls for a mint are served locally only after its verdict was.
 */
class FixtureSniffApi(
    private val delegate: SniffApi,
    private val latencyMs: Long = 450,
    private val clock: () -> java.time.Instant = java.time.Instant::now,
) : SniffApi by delegate {

    private val votes = java.util.concurrent.ConcurrentHashMap<String, Community>()
    private val servedMints = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    override suspend fun verdict(address: String, depth: Depth): VerdictResponse {
        if (!isFixture(address)) {
            return delegate.verdict(address, depth).also { servedMints.remove(it.mint) }
        }
        val fixture = checkNotNull(Fixtures.verdictFor(address))
        delay(latencyMs)
        servedMints += fixture.mint
        return Fixtures.shiftedTo(fixture, clock()).copy(community = votes[fixture.mint] ?: fixture.community)
    }

    private fun fixtureFor(mint: String): VerdictResponse? =
        if (isFixture(mint) || mint in servedMints) Fixtures.verdictFor(mint) else null

    override suspend fun chart(mint: String, tf: ChartTimeframe): ChartResponse {
        val fixture = fixtureFor(mint) ?: return delegate.chart(mint, tf)
        delay(latencyMs)
        return Fixtures.chart(fixture, tf, clock())
    }

    override suspend fun holders(mint: String): HoldersResponse {
        val fixture = fixtureFor(mint) ?: return delegate.holders(mint)
        delay(latencyMs)
        return Fixtures.holders(fixture, clock())
    }

    override suspend fun activity(mint: String): ActivityResponse {
        val fixture = fixtureFor(mint) ?: return delegate.activity(mint)
        delay(latencyMs)
        return Fixtures.activity(fixture, clock())
    }

    /** Fixture mints are not real tokens: the backend would reject the vote, so count it locally. */
    override suspend fun flag(request: FlagRequest): FlagResponse {
        val fixture = fixtureFor(request.mint) ?: return delegate.flag(request)
        delay(latencyMs)
        val current = votes[fixture.mint] ?: fixture.community
        val updated = when (request.vote) {
            Vote.SCAM -> current.copy(scam = current.scam + 1)
            Vote.LEGIT -> current.copy(legit = current.legit + 1)
        }
        votes[fixture.mint] = updated
        return FlagResponse(updated, verified = false)
    }

    /** Fixture mints on the watchlist are answered locally; the rest go to the backend in one call. */
    override suspend fun watchCheck(mints: List<String>): WatchCheckResponse {
        val (local, remote) = mints.partition { isFixture(it) }
        if (local.isEmpty()) return delegate.watchCheck(mints)
        val remoteResponse = if (remote.isEmpty()) null else delegate.watchCheck(remote)
        delay(latencyMs)
        val asOf = clock().toString()
        val localItems = local.map { mint ->
            val v = checkNotNull(Fixtures.verdictFor(mint))
            WatchCheckItem(
                mint = mint,
                level = v.verdict.level,
                headline = v.verdict.headline,
                signalIds = v.signals.filter { it.severity == Severity.DANGER || it.severity == Severity.WARN }.map { it.id }.distinct(),
                depth = Depth.FAST,
                asOf = asOf,
            )
        }
        return WatchCheckResponse(remoteResponse?.items.orEmpty() + localItems, remoteResponse?.attribution)
    }

    companion object {
        fun isFixture(address: String): Boolean =
            address.startsWith("Fixture") && Fixtures.verdictFor(address) != null
    }
}

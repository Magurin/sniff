package app.sniff.data

import app.sniff.core.model.ActivityResponse
import app.sniff.core.model.ChartResponse
import app.sniff.core.model.ChartTimeframe
import app.sniff.core.model.Community
import app.sniff.core.model.Depth
import app.sniff.core.model.FlagRequest
import app.sniff.core.model.FlagResponse
import app.sniff.core.model.HoldersResponse
import app.sniff.core.model.SniffApi
import app.sniff.core.model.VerdictResponse
import app.sniff.core.model.Vote
import kotlinx.coroutines.delay

/**
 * Debug-only [SniffApi] decorator: the contract fixture addresses (`Fixture…`) are answered
 * locally with fixture data; everything else goes to [delegate]. Lets every screen run on the
 * emulator without a backend. Wired only when `BuildConfig.DEBUG`.
 */
class FixtureSniffApi(
    private val delegate: SniffApi,
    private val latencyMs: Long = 450,
) : SniffApi by delegate {

    private val votes = mutableMapOf<String, Community>()

    override suspend fun verdict(address: String, depth: Depth): VerdictResponse {
        val fixture = Fixtures.verdictFor(address) ?: return delegate.verdict(address, depth)
        delay(latencyMs)
        return fixture.copy(community = votes[fixture.mint] ?: fixture.community)
    }

    override suspend fun chart(mint: String, tf: ChartTimeframe): ChartResponse {
        val fixture = Fixtures.verdictFor(mint) ?: return delegate.chart(mint, tf)
        delay(latencyMs)
        return Fixtures.chart(fixture, tf)
    }

    override suspend fun holders(mint: String): HoldersResponse {
        val fixture = Fixtures.verdictFor(mint) ?: return delegate.holders(mint)
        delay(latencyMs)
        return Fixtures.holders(fixture)
    }

    override suspend fun activity(mint: String): ActivityResponse {
        val fixture = Fixtures.verdictFor(mint) ?: return delegate.activity(mint)
        delay(latencyMs)
        return Fixtures.activity(fixture)
    }

    /** Fixture mints are not real tokens: the backend would reject the vote, so count it locally. */
    override suspend fun flag(request: FlagRequest): FlagResponse {
        val fixture = Fixtures.verdictFor(request.mint) ?: return delegate.flag(request)
        delay(latencyMs)
        val current = votes[fixture.mint] ?: fixture.community
        val updated = when (request.vote) {
            Vote.SCAM -> current.copy(scam = current.scam + 1)
            Vote.LEGIT -> current.copy(legit = current.legit + 1)
        }
        votes[fixture.mint] = updated
        return FlagResponse(updated, verified = false)
    }

    companion object {
        fun isFixture(address: String): Boolean = Fixtures.verdictFor(address) != null
    }
}

package app.sniff.ui.components

import app.sniff.core.model.VerdictLevel
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FeltVerdictsTest {

    @Before fun before() = FeltVerdicts.clear()

    @After fun after() = FeltVerdicts.clear()

    @Test fun handOffToAnotherSurfaceDoesNotBuzzTwice() {
        // The sheet felt DANGER for the mint; "Full report" opens the token screen 300 ms later.
        FeltVerdicts.record(MINT, VerdictLevel.DANGER, 1_000)
        val recently = FeltVerdicts.recentlyFelt(MINT, VerdictLevel.DANGER, 1_300)
        assertTrue(recently)
        assertFalse(VerdictSummary.buzzOnArrival(null, VerdictLevel.DANGER, recently))
    }

    @Test fun aChangeOfLevelOrAnotherTokenStillBuzzes() {
        FeltVerdicts.record(MINT, VerdictLevel.CAUTION, 1_000)
        assertFalse(FeltVerdicts.recentlyFelt(MINT, VerdictLevel.DANGER, 1_300))
        assertFalse(FeltVerdicts.recentlyFelt("other", VerdictLevel.CAUTION, 1_300))
        assertFalse(FeltVerdicts.recentlyFelt(null, VerdictLevel.CAUTION, 1_300))
        assertTrue(VerdictSummary.buzzOnArrival(VerdictLevel.CAUTION, VerdictLevel.DANGER, recentlyFelt = false))
        assertTrue(VerdictSummary.buzzOnArrival(null, VerdictLevel.DANGER, recentlyFelt = false))
    }

    @Test fun theMemoryExpiresSoALaterVisitIsFeltAgain() {
        FeltVerdicts.record(MINT, VerdictLevel.DANGER, 1_000)
        assertTrue(FeltVerdicts.recentlyFelt(MINT, VerdictLevel.DANGER, 1_000 + FeltVerdicts.WINDOW_MS - 1))
        assertFalse(FeltVerdicts.recentlyFelt(MINT, VerdictLevel.DANGER, 1_000 + FeltVerdicts.WINDOW_MS))
    }

    @Test fun keepsOnlyTheMostRecentMints() {
        FeltVerdicts.record(MINT, VerdictLevel.DANGER, 1_000)
        repeat(20) { FeltVerdicts.record("m$it", VerdictLevel.CAUTION, 1_001L + it) }
        assertFalse(FeltVerdicts.recentlyFelt(MINT, VerdictLevel.DANGER, 1_100))
        assertTrue(FeltVerdicts.recentlyFelt("m19", VerdictLevel.CAUTION, 1_100))
    }

    private companion object {
        const val MINT = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263"
    }
}

package app.sniff.ui.components

import app.sniff.capture.Fixtures
import app.sniff.core.model.Community
import app.sniff.core.model.Severity
import app.sniff.core.model.SniffJson
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VerdictSummaryTest {

    @Test fun countsRedFlagsOrChecksPassed() {
        assertEquals(VerdictCount(4, "red flags"), VerdictSummary.count(Fixtures.verdict("danger")))
        assertEquals(VerdictCount(2, "red flags"), VerdictSummary.count(Fixtures.verdict("caution")))
        assertEquals(VerdictCount(4, "checks passed"), VerdictSummary.count(Fixtures.verdict("no-red-flags")))
        assertNull(VerdictSummary.count(Fixtures.verdict("unknown")))
        assertEquals("4 red flags", VerdictSummary.count(Fixtures.verdict("danger"))?.text)
    }

    @Test fun singularLabels() {
        val v = Fixtures.verdict("caution")
        val one = v.copy(signals = v.signals.filterIndexed { i, s -> i == 0 || s.severity == Severity.OK })
        assertEquals("1 red flag", VerdictSummary.count(one)?.text)
        val nrf = Fixtures.verdict("no-red-flags")
        assertEquals("1 check passed", VerdictSummary.count(nrf.copy(signals = nrf.signals.take(1)))?.text)
    }

    @Test fun countDescriptionNamesTheLevel() {
        val v = Fixtures.verdict("danger")
        assertEquals("Danger, 4 red flags", VerdictSummary.countDescription(v.verdict.level, VerdictSummary.count(v)))
        assertEquals("Unknown", VerdictSummary.countDescription(VerdictLevel.UNKNOWN, null))
    }

    @Test fun passedLineCountsPassesAndNotes() {
        assertEquals("✓ 1 check passed · 1 note", VerdictSummary.passedLine(Fixtures.verdict("danger").signals))
        assertEquals("✓ 3 checks passed", VerdictSummary.passedLine(Fixtures.verdict("caution").signals))
        assertEquals("1 note", VerdictSummary.passedLine(Fixtures.verdict("unknown").signals))
        assertNull(VerdictSummary.passedLine(emptyList()))
    }

    @Test fun exitSentence() {
        assertEquals("Selling \$1k now would cost about 28%", VerdictSummary.exitSentence("28.4"))
        assertEquals("Selling \$1k now would cost about 4.8%", VerdictSummary.exitSentence("4.8"))
        assertEquals("Selling \$1k now would cost about 5%", VerdictSummary.exitSentence("5.0"))
        assertEquals("Selling \$1k now would cost about less than 1%", VerdictSummary.exitSentence("0.05"))
        assertNull(VerdictSummary.exitSentence(null))
        assertNull(VerdictSummary.exitSentence("n/a"))
    }

    @Test fun communityLine() {
        assertNull(VerdictSummary.communityLine(Community()))
        assertEquals("14 traders say scam · 6 Seeker-verified", VerdictSummary.communityLine(Community(14, 1, 6, 0)))
        assertEquals("3 traders say legit · 1 Seeker-verified", VerdictSummary.communityLine(Community(2, 3, 0, 1)))
        assertEquals("1 trader says scam", VerdictSummary.communityLine(Community(1, 0)))
        assertEquals("2 traders say scam", VerdictSummary.communityLine(Community(2, 2)))
    }

    @Test fun levelChangeOnlyWhenTheFullCheckFoundMore() {
        assertEquals("Caution → Danger", VerdictSummary.levelChange(VerdictLevel.CAUTION, VerdictLevel.DANGER))
        assertEquals("No red flags → Caution", VerdictSummary.levelChange(VerdictLevel.NO_RED_FLAGS, VerdictLevel.CAUTION))
        assertNull(VerdictSummary.levelChange(null, VerdictLevel.DANGER))
        assertNull(VerdictSummary.levelChange(VerdictLevel.DANGER, VerdictLevel.DANGER))
        assertNull(VerdictSummary.levelChange(VerdictLevel.DANGER, VerdictLevel.CAUTION))
        assertNull(VerdictSummary.levelChange(VerdictLevel.UNKNOWN, VerdictLevel.DANGER))
    }

    @Test fun checkedAtIsUtc() {
        assertEquals("Checked 9 Dec 2026, 11:28 UTC", VerdictSummary.checkedAt("2026-12-09T11:28:00Z"))
        assertNull(VerdictSummary.checkedAt("yesterday"))
    }

    @Test fun v12VerdictFieldsAreOptionalAndParsed() {
        val base = Fixtures.verdict("danger")
        assertFalse(base.verdict.partial)
        assertNull(base.verdict.fastLevel)
        val json = SniffJson.encodeToString(VerdictResponse.serializer(), base)
            .replace("\"depth\":\"full\"", "\"depth\":\"full\",\"partial\":true,\"fastLevel\":\"CAUTION\"")
        val v = SniffJson.decodeFromString(VerdictResponse.serializer(), json)
        assertTrue(v.verdict.partial)
        assertEquals(VerdictLevel.CAUTION, v.verdict.fastLevel)
    }

    @Test fun headlineSignalsPreferRedFlags() {
        val danger = Fixtures.verdict("danger").signals
        assertTrue(danger.headlineSignals(3).all { it.severity == Severity.DANGER || it.severity == Severity.WARN })
        val nrf = Fixtures.verdict("no-red-flags").signals
        assertEquals(nrf.take(3), nrf.headlineSignals(3))
    }

    @Test fun actionsStackOnLargeFontsAndNarrowScreens() {
        assertFalse(shouldStackActions(1f, 400))
        assertFalse(shouldStackActions(1.15f, 360))
        assertTrue(shouldStackActions(1.3f, 400))
        assertTrue(shouldStackActions(1f, 340))
    }
}

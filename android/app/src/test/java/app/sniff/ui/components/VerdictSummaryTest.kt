package app.sniff.ui.components

import app.sniff.capture.Fixtures
import app.sniff.core.model.Community
import app.sniff.core.model.Severity
import app.sniff.core.model.Signal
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
        assertEquals(VerdictCount(4, "checks run"), VerdictSummary.count(Fixtures.verdict("no-red-flags")))
        assertNull(VerdictSummary.count(Fixtures.verdict("unknown")))
        assertEquals("4 red flags", VerdictSummary.count(Fixtures.verdict("danger"))?.text)
    }

    @Test fun heroCountIsLeftOutWhenTheHeadlineSaysIt() {
        val nrf = Fixtures.verdict("no-red-flags")
        // Fixture headline does not quote the count: the badge stays.
        assertEquals(VerdictCount(4, "checks run"), VerdictSummary.heroCount(nrf))
        val said = nrf.copy(verdict = nrf.verdict.copy(headline = "No red flags in 4 checks"))
        assertNull(VerdictSummary.heroCount(said))
        // A different number, or the number inside a bigger one, is not the same fact.
        val other = nrf.copy(verdict = nrf.verdict.copy(headline = "No red flags in 14 checks"))
        assertEquals(VerdictCount(4, "checks run"), VerdictSummary.heroCount(other))
        val danger = Fixtures.verdict("danger")
        assertEquals(VerdictCount(4, "red flags"), VerdictSummary.heroCount(danger))
        assertNull(VerdictSummary.heroCount(danger.copy(verdict = danger.verdict.copy(headline = "4 red flags in the pool"))))
        assertNull(VerdictSummary.heroCount(Fixtures.verdict("unknown")))
    }

    @Test fun buzzOnlyForANewKnownLevel() {
        assertTrue(VerdictSummary.buzzOnArrival(null, VerdictLevel.DANGER))
        assertTrue(VerdictSummary.buzzOnArrival(VerdictLevel.CAUTION, VerdictLevel.DANGER))
        assertFalse(VerdictSummary.buzzOnArrival(VerdictLevel.DANGER, VerdictLevel.DANGER))
        assertFalse(VerdictSummary.buzzOnArrival(null, VerdictLevel.UNKNOWN))
        assertFalse(VerdictSummary.buzzOnArrival(VerdictLevel.CAUTION, null))
    }

    @Test fun singularLabels() {
        val v = Fixtures.verdict("caution")
        val one = v.copy(signals = v.signals.filterIndexed { i, s -> i == 0 || s.severity == Severity.OK })
        assertEquals("1 red flag", VerdictSummary.count(one)?.text)
        val nrf = Fixtures.verdict("no-red-flags")
        assertEquals("1 check run", VerdictSummary.count(nrf.copy(signals = nrf.signals.take(1)))?.text)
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

    private fun sig(id: String, severity: Severity, title: String) = Signal(id, severity, title, "detail", source = "tokens/{mint}")

    @Test fun heroNoteExplainsANoRedFlagsVerdict() {
        val ok = sig("liquidity", Severity.OK, "Deep liquidity")
        val note = sig("mint_authority", Severity.INFO, "Mint authority held by the issuer")
        val note2 = sig("top10_share", Severity.INFO, "Concentrated supply")
        val warn = sig("fdv_liquidity", Severity.WARN, "Valuation far above liquidity")
        val nrf = VerdictLevel.NO_RED_FLAGS
        assertEquals("1 note: mint authority held by the issuer", VerdictSummary.heroNote(nrf, listOf(note, ok)))
        assertEquals("2 notes: mint authority held by the issuer and 1 more", VerdictSummary.heroNote(nrf, listOf(note, note2, ok)))
        // Warns are why the headline says "major": they speak first.
        assertEquals("1 minor flag: valuation far above liquidity", VerdictSummary.heroNote(nrf, listOf(warn, note, ok)))
        assertEquals(
            "2 minor flags: valuation far above liquidity and 1 more",
            VerdictSummary.heroNote(nrf, listOf(warn, sig("sell_pressure", Severity.WARN, "Heavy selling"), ok)),
        )
        assertEquals("acronyms keep their case", "1 note: LP not locked", VerdictSummary.heroNote(nrf, listOf(sig("lp_unlocked", Severity.INFO, "LP not locked"))))
        assertNull("every check passed", VerdictSummary.heroNote(nrf, listOf(ok)))
        assertNull(VerdictSummary.heroNote(VerdictLevel.CAUTION, listOf(warn, note)))
        assertNull(VerdictSummary.heroNote(VerdictLevel.DANGER, listOf(note)))
        assertNull(VerdictSummary.heroNote(VerdictLevel.UNKNOWN, listOf(note)))
        assertNull(VerdictSummary.heroNote(Fixtures.verdict("danger")))
    }

    @Test fun partialVerdictsGetNoHeroNote() {
        val note = sig("early_traders_exited", Severity.INFO, "Early traders cashed out")
        val base = Fixtures.verdict("no-red-flags")
        val withNote = base.copy(signals = base.signals + note)
        assertEquals("1 note: early traders cashed out", VerdictSummary.heroNote(withNote))
        assertEquals("1 note: early traders cashed out", VerdictSummary.sheetHeroNote(withNote))
        val partial = withNote.copy(verdict = withNote.verdict.copy(partial = true))
        assertNull(VerdictSummary.heroNote(partial))
        assertNull(VerdictSummary.sheetHeroNote(partial))
    }

    @Test fun sheetHeroNoteLeavesTheMinorFlagToItsRow() {
        // The sheet shows a NO_RED_FLAGS warn as its first row: the hero must not repeat it.
        val warn = sig("liquidity", Severity.WARN, "Modest liquidity")
        val note = sig("early_traders_exited", Severity.INFO, "Early traders cashed out")
        val base = Fixtures.verdict("no-red-flags")
        val v = base.copy(signals = base.signals + warn + note)
        assertEquals("1 minor flag: modest liquidity", VerdictSummary.heroNote(v))
        assertEquals("1 note: early traders cashed out", VerdictSummary.sheetHeroNote(v))
        assertNull("a warn alone: the row says it", VerdictSummary.sheetHeroNote(base.copy(signals = base.signals + warn)))
        assertNull(VerdictSummary.sheetHeroNote(Fixtures.verdict("danger")))
    }

    @Test fun heroNoteHasTwoLines() {
        // 48 characters from a real signal title: more than one bodyMedium line on a 360 dp phone.
        val line = VerdictSummary.heroNote(VerdictLevel.NO_RED_FLAGS, listOf(sig("insider_pnl", Severity.WARN, "Early wallets sitting on big gains")))
        assertEquals("1 minor flag: early wallets sitting on big gains", line)
        assertEquals(2, VerdictSummary.HERO_NOTE_MAX_LINES)
    }

    @Test fun flagsHeadingSaysMinorUnderNoRedFlags() {
        val warn = sig("liquidity", Severity.WARN, "Modest liquidity")
        val danger = sig("honeypot", Severity.DANGER, "Cannot sell")
        assertEquals("1 minor flag", VerdictSummary.flagsHeading(VerdictLevel.NO_RED_FLAGS, listOf(warn)))
        assertEquals("2 minor flags", VerdictSummary.flagsHeading(VerdictLevel.NO_RED_FLAGS, listOf(warn, warn)))
        assertEquals("1 red flag", VerdictSummary.flagsHeading(VerdictLevel.CAUTION, listOf(warn)))
        assertEquals("2 red flags", VerdictSummary.flagsHeading(VerdictLevel.DANGER, listOf(danger, warn)))
        assertEquals("a danger signal is never minor", "1 red flag", VerdictSummary.flagsHeading(VerdictLevel.NO_RED_FLAGS, listOf(danger)))
    }

    @Test fun moreLabelNamesWhatIsHidden() {
        val danger = VerdictLevel.DANGER
        assertEquals("+7 more red flags", VerdictSummary.moreLabel(danger, 7, 0))
        assertEquals("+1 more red flag", VerdictSummary.moreLabel(danger, 1, 0))
        assertEquals("+3 more checks", VerdictSummary.moreLabel(danger, 2, 1))
        assertEquals("+1 more note", VerdictSummary.moreLabel(danger, 0, 1))
        assertEquals("+2 more notes", VerdictSummary.moreLabel(VerdictLevel.NO_RED_FLAGS, 0, 2))
        assertEquals("+1 more minor flag", VerdictSummary.moreLabel(VerdictLevel.NO_RED_FLAGS, 1, 0))
        assertNull(VerdictSummary.moreLabel(danger, 0, 0))
        assertEquals("7 more red flags in the full report", VerdictSummary.moreDescription(danger, 7, 0))
        assertEquals("3 more checks in the full report", VerdictSummary.moreDescription(VerdictLevel.CAUTION, 2, 1))
        assertNull(VerdictSummary.moreDescription(danger, 0, 0))
    }

    @Test fun moreLabelDoesNotRecountNotesTheHeroNamed() {
        val nrf = VerdictLevel.NO_RED_FLAGS
        // Hero "1 note: early traders cashed out": the link must not add "+1 more note".
        assertEquals("Read the note in the full report", VerdictSummary.moreLabel(nrf, 0, 1, notesInHero = true))
        assertEquals("Read the 2 notes in the full report", VerdictSummary.moreLabel(nrf, 0, 2, notesInHero = true))
        assertEquals("Read the note in the full report", VerdictSummary.moreDescription(nrf, 0, 1, notesInHero = true))
        assertEquals("only the hidden flags are more", "+1 more minor flag", VerdictSummary.moreLabel(nrf, 1, 2, notesInHero = true))
        assertEquals("1 more minor flag in the full report", VerdictSummary.moreDescription(nrf, 1, 2, notesInHero = true))
        assertNull(VerdictSummary.moreLabel(nrf, 0, 0, notesInHero = true))
        assertEquals("without a hero note, notes are counted", "+1 more note", VerdictSummary.moreLabel(nrf, 0, 1, notesInHero = false))
    }

    @Test fun exitSentence() {
        assertEquals("Selling \$1k now would cost about 28%", VerdictSummary.exitSentence("28.4"))
        assertEquals("Selling \$1k now would cost about 4.8%", VerdictSummary.exitSentence("4.8"))
        assertEquals("Selling \$1k now would cost about 5%", VerdictSummary.exitSentence("5.0"))
        assertEquals("Selling \$1k now would cost less than 1%", VerdictSummary.exitSentence("0.05"))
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

    @Test fun levelChangeIsNotShownForAPartialVerdict() {
        // A failed call raised No red flags to Caution: nothing was "found".
        assertNull(VerdictSummary.levelChange(VerdictLevel.NO_RED_FLAGS, VerdictLevel.CAUTION, partial = true))
        assertNull(VerdictSummary.levelChange(VerdictLevel.CAUTION, VerdictLevel.DANGER, partial = true))
        assertEquals(
            "No red flags → Caution",
            VerdictSummary.levelChange(VerdictLevel.NO_RED_FLAGS, VerdictLevel.CAUTION, partial = false),
        )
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
        val danger = Fixtures.verdict("danger")
        assertTrue(danger.headlineSignals(3).all { it.severity == Severity.DANGER || it.severity == Severity.WARN })
        val nrf = Fixtures.verdict("no-red-flags")
        assertEquals(nrf.signals.take(3), nrf.headlineSignals(3))
    }

    @Test fun headlineSignalComesFirstWhenTheHeadlineQuotesItsValue() {
        // "FDV is 77x the pool liquidity" is about fdv_liquidity even when liquidity is listed first.
        val caution = Fixtures.verdict("caution")
        val reordered = caution.copy(signals = caution.signals.sortedBy { if (it.id == "liquidity") 0 else 1 })
        assertEquals("liquidity", reordered.signals.first().id)
        assertEquals("fdv_liquidity", reordered.headlineSignals(1).single().id)
        assertEquals(listOf("fdv_liquidity", "liquidity"), VerdictSummary.redFlagsHeadlineFirst(reordered).map { it.id })

        // Danger: "Top 10 wallets hold 82% of supply" names top10_share, though liquidity ranks first by priority.
        val danger = Fixtures.verdict("danger")
        val moved = danger.copy(signals = danger.signals.sortedBy { if (it.id == "top10_share") 1 else 0 })
        assertEquals("top10_share", VerdictSummary.headlineSignal(VerdictLevel.DANGER, danger.verdict.headline, moved.signals)?.id)
        assertEquals("top10_share", moved.headlineSignals(3).first().id)
        // A 4th red flag behind the headline still makes the 3-signal share card.
        val last = danger.copy(
            verdict = danger.verdict.copy(headline = "Heavy selling"),
            signals = danger.signals,
        )
        assertEquals("sell_pressure", last.headlineSignals(3).first().id)
        assertEquals(3, last.headlineSignals(3).size)
    }

    @Test fun headlineSignalFallsBackToTheBackendPriority() {
        val danger = Fixtures.verdict("danger")
        // No title or value in the headline: the backend's pick among danger signals (liquidity before top10_share).
        assertEquals("liquidity", VerdictSummary.headlineSignal(VerdictLevel.DANGER, "Something else", danger.signals)?.id)
        // Value match is by whole token: "182%" does not quote "82%".
        assertEquals("liquidity", VerdictSummary.headlineSignal(VerdictLevel.DANGER, "Up 182% today", danger.signals)?.id)
        // No red flag to point at: the order stays.
        assertNull(VerdictSummary.headlineSignal(VerdictLevel.NO_RED_FLAGS, "No red flags", danger.signals))
        assertEquals(VerdictSummary.redFlags(danger.signals), VerdictSummary.redFlagsHeadlineFirst(VerdictLevel.UNKNOWN, "x", danger.signals))
        val partial = danger.copy(signals = danger.signals.filter { it.severity == Severity.OK })
        assertNull(VerdictSummary.headlineSignal(VerdictLevel.CAUTION, "Some checks could not run right now", partial.signals))
    }

    @Test fun headlineQuotesASignedValueWithoutItsSign() {
        fun flag(id: String, severity: Severity, title: String, value: String?) =
            Signal(id = id, severity = severity, title = title, detail = "", value = value, source = "pools/{pool}")
        val signals = listOf(
            // Ranks before price_crash by priority, so only the quoted value can pick the crash.
            flag("few_sellers", Severity.WARN, "Fewer sellers than buyers", "210/900"),
            flag("price_crash", Severity.WARN, "Price falling", "-76%"),
            flag("pool_age", Severity.WARN, "Young pool", "9h"),
        )
        assertEquals("price_crash", VerdictSummary.headlineSignal(VerdictLevel.CAUTION, "Price down 76% in 1 hour", signals)?.id)
        assertEquals(
            listOf("price_crash", "few_sellers", "pool_age"),
            VerdictSummary.redFlagsHeadlineFirst(VerdictLevel.CAUTION, "Price down 76% in 1 hour", signals).map { it.id },
        )
        // The typographic minus the app prints, and a plus sign.
        val typed = signals.map { if (it.id == "price_crash") it.copy(value = "−76%") else it }
        assertEquals("price_crash", VerdictSummary.headlineSignal(VerdictLevel.CAUTION, "Price down 76% in 1 hour", typed)?.id)
        val up = signals.map { if (it.id == "price_crash") it.copy(id = "price_spike", title = "Price spike", value = "+340%") else it }
        assertEquals("price_spike", VerdictSummary.headlineSignal(VerdictLevel.CAUTION, "Price up 340% in 24 hours", up)?.id)
        // Still a whole token: "-76%" is not quoted by "176%" or "7.76%".
        assertEquals("few_sellers", VerdictSummary.headlineSignal(VerdictLevel.CAUTION, "Up 176% today", signals)?.id)
        assertEquals("few_sellers", VerdictSummary.headlineSignal(VerdictLevel.CAUTION, "Fee is 7.76% now", signals)?.id)
        // A bare sign is not a value.
        val bare = signals.map { if (it.id == "price_crash") it.copy(value = "-") else it }
        assertEquals("few_sellers", VerdictSummary.headlineSignal(VerdictLevel.CAUTION, "Price down - a lot", bare)?.id)
    }

    @Test fun staleFlagIsOptionalAndParsed() {
        val base = Fixtures.verdict("danger")
        assertFalse(base.stale)
        val json = SniffJson.encodeToString(VerdictResponse.serializer(), base).replaceFirst("{", "{\"stale\":true,")
        assertTrue(SniffJson.decodeFromString(VerdictResponse.serializer(), json).stale)
        assertEquals("Data may be out of date (CoinGecko unreachable)", VerdictSummary.STALE_NOTE)
    }

    @Test fun actionsStackOnLargeFontsAndNarrowScreens() {
        assertFalse(shouldStackActions(1f, 400))
        assertFalse(shouldStackActions(1.15f, 360))
        assertTrue(shouldStackActions(1.3f, 400))
        assertTrue(shouldStackActions(1f, 340))
    }
}

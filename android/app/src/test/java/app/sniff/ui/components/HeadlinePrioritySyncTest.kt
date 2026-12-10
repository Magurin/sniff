package app.sniff.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * The app copies the worker's `HEADLINE_PRIORITY` (worker/src/verdict/engine.ts) to find the signal a
 * headline is about. This test fails when the two lists drift apart; it is skipped when the worker
 * sources are not next to the app (e.g. a build from the android/ folder alone).
 */
class HeadlinePrioritySyncTest {

    private fun engineSource(): File? =
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "worker/src/verdict/engine.ts") }
            .firstOrNull { it.isFile }

    @Test
    fun matchesTheWorkersList() {
        val engine = engineSource()
        assumeTrue("worker sources not found", engine != null)
        val text = engine!!.readText()
        val block = Regex("""HEADLINE_PRIORITY[^=]*=\s*\[(.*?)];""", RegexOption.DOT_MATCHES_ALL)
            .find(text)?.groupValues?.get(1) ?: error("HEADLINE_PRIORITY not found in $engine")
        val workerIds = Regex(""""([a-z0-9_]+)"""").findAll(block).map { it.groupValues[1] }.toList()
        assertEquals(workerIds, VerdictSummary.HEADLINE_PRIORITY)
    }
}

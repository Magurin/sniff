package app.sniff.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Generates the baseline profile (AOT-compiled at install) and the startup profile (dex layout)
 * for Sniff's main paths. Run on a connected device or emulator, Android 13+ without root:
 *
 * ```
 * ./gradlew :app:generateReleaseBaselineProfile
 * ```
 *
 * The rules land in app/src/release/generated/baselineProfiles/ and are committed with the code.
 * Regenerate after large UI changes. The journeys use the live backend (discover, search, verdicts);
 * offline they still cover start-up and the screens' empty and error states. Iterations are capped
 * low: one journey takes minutes on an emulator, and an unstable last iteration still yields rules.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    /** Cold start to the first frame of home (or onboarding on a fresh install): also the startup profile. */
    @Test
    fun startup() = rule.collect(PACKAGE, maxIterations = 6, stableIterations = 2, includeInStartupProfile = true) {
        pressHome()
        startActivityAndWait()
        passOnboarding()
        device.wait(Until.hasObject(By.res("homeList")), TIMEOUT_MS)
    }

    /** Home scrolling, a pasted address (verdict sheet), search, and the token screen with its chart. */
    @Test
    fun journeys() = rule.collect(PACKAGE, maxIterations = 4, stableIterations = 2, includeInStartupProfile = false) {
        pressHome()
        startActivityAndWait()
        passOnboarding()
        step { checkPastedAddress() }
        ensureHome()
        step { searchAndOpenToken() }
        ensureHome()
        step { scrollHome() }
    }

    /**
     * A fresh install opens on onboarding: page through it to home. Taps are retried: on a slow
     * device the views are recomposed under UiAutomator's feet.
     */
    private fun MacrobenchmarkScope.passOnboarding() {
        repeat(8) {
            if (device.hasObject(By.res("homeList"))) return
            val next = ONBOARDING_STEPS.firstNotNullOfOrNull { label -> device.findObject(By.text(label)) }
            if (next == null) {
                device.wait(Until.hasObject(By.res("homeList")), 3_000)
            } else {
                runCatching { next.click() }
                device.waitForIdle()
            }
        }
        device.wait(Until.hasObject(By.res("homeList")), TIMEOUT_MS)
    }

    /** One journey step; a step that trips on a slow device or a flaky network does not end the run. */
    private inline fun step(block: () -> Unit) {
        try {
            block()
        } catch (_: StaleObjectException) {
            // The screen changed under the selector: go on with the next step.
        } catch (_: NullPointerException) {
            // An object went away between find and use.
        }
    }

    /** Back on home after a step that may have left the app (one back press too many). */
    private fun MacrobenchmarkScope.ensureHome() {
        if (device.currentPackageName != PACKAGE) startActivityAndWait()
        device.wait(Until.hasObject(By.res("homeList")), TIMEOUT_MS)
    }

    /** Swipes rather than flings: on a slow emulator a fling often reports no scroll and stops. */
    private fun MacrobenchmarkScope.swipeList(list: UiObject2, down: Boolean, times: Int) {
        val r = list.visibleBounds
        val x = r.centerX()
        val top = r.top + r.height() / 5
        val bottom = r.bottom - r.height() / 5
        repeat(times) {
            if (down) device.swipe(x, bottom, x, top, 20) else device.swipe(x, top, x, bottom, 20)
            device.waitForIdle()
        }
    }

    private fun MacrobenchmarkScope.scrollHome() {
        val list = device.wait(Until.findObject(By.res("homeList")), TIMEOUT_MS) ?: return
        // Discover lists load from the network: wait for them, then scroll through their logos.
        device.wait(Until.hasObject(By.textContains("Trending")), TIMEOUT_MS)
        swipeList(list, down = true, times = 4)
        swipeList(list, down = false, times = 4)
    }

    private fun MacrobenchmarkScope.checkPastedAddress() {
        val field = device.wait(Until.findObject(By.res("addressField")), TIMEOUT_MS) ?: return
        val input = field.findObject(By.clazz("android.widget.EditText")) ?: field
        input.text = BONK
        device.wait(Until.findObject(By.res("checkButton")), TIMEOUT_MS)?.click()
        // The verdict sheet: wait for its verdict, then close it (and the keyboard, if still up).
        device.wait(Until.hasObject(By.textContains("check")), TIMEOUT_MS)
        device.waitForIdle()
        device.pressBack()
        device.waitForIdle()
    }

    private fun MacrobenchmarkScope.searchAndOpenToken() {
        val search = device.wait(Until.findObject(By.res("searchButton")), TIMEOUT_MS) ?: return
        search.click()
        val field = device.wait(Until.findObject(By.res("searchField")), TIMEOUT_MS) ?: return
        val input = field.findObject(By.clazz("android.widget.EditText")) ?: field
        input.text = "bonk"
        device.wait(Until.hasObject(By.textStartsWith("Solana tokens")), TIMEOUT_MS)
        device.pressBack() // the keyboard
        device.waitForIdle()
        val list = device.findObject(By.res("searchList")) ?: return
        swipeList(list, down = true, times = 1)
        swipeList(list, down = false, times = 1)
        // First result row: the first clickable child after the section label.
        val row = device.findObject(By.res("searchList"))?.children?.firstOrNull { it.isClickable } ?: return
        row.click()
        val token = device.wait(Until.findObject(By.res("tokenList")), TIMEOUT_MS) ?: return
        device.wait(Until.hasObject(By.res("price")), TIMEOUT_MS)
        // Another timeframe redraws the chart.
        device.findObject(By.res("tf:1d"))?.click()
        device.waitForIdle()
        swipeList(token, down = true, times = 3)
        swipeList(token, down = false, times = 3)
        device.pressBack() // token -> search
        device.waitForIdle()
        device.pressBack() // search -> home
        device.waitForIdle()
    }

    private companion object {
        const val PACKAGE = "app.sniff"
        const val TIMEOUT_MS = 15_000L

        val ONBOARDING_STEPS = listOf("Get started", "Continue", "Skip, go to home")

        /** A long-lived token with a verdict, chart and holders. */
        const val BONK = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263"
    }
}

package app.sniff.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.sniff.core.model.VerdictLevel
import app.sniff.core.model.VerdictResponse
import app.sniff.ui.share.VerdictShareAction
import app.sniff.ui.theme.SniffTheme

/** Font scale above which three buttons across start to clip. */
const val STACK_FONT_SCALE = 1.15f

/** Screen width below which three buttons across start to clip. */
const val STACK_WIDTH_DP = 360

/** One button in an action row and its share of the row's width. */
private class ActionSlot(val weight: Float = 1f, val content: @Composable (Modifier) -> Unit)

/** Whether action rows should stack: three buttons across would clip. Pure, unit-tested. */
fun shouldStackActions(fontScale: Float, screenWidthDp: Int): Boolean =
    fontScale > STACK_FONT_SCALE || screenWidthDp < STACK_WIDTH_DP

/** [shouldStackActions] for the current screen. */
@Composable
fun rememberStackActions(): Boolean =
    shouldStackActions(LocalDensity.current.fontScale, LocalConfiguration.current.screenWidthDp)

/**
 * The actions under a verdict, in the order the verdict asks for.
 *
 * DANGER: the primary action protects others: "Warn your chat" (danger-coloured, shares the
 * verdict card), then "Vote scam" (opens the vote panel with Scam picked), then "Buy anyway" as
 * a quiet text button. Other levels keep Buy as the primary action.
 *
 * Rows switch from three across to two per row at large font scales and on narrow screens.
 *
 * @param onDetails shows a "Details" button when set (the sheet; the token screen is the details)
 * @param showSell a wallet is connected: show Sell; [sellEnabled] when it holds the token
 * @param tagPrefix test-tag prefix, e.g. "sheet" → "sheetBuy"
 */
@Composable
fun VerdictActionBar(
    v: VerdictResponse,
    onBuy: () -> Unit,
    onVote: () -> Unit,
    onVoteScam: () -> Unit,
    modifier: Modifier = Modifier,
    onDetails: (() -> Unit)? = null,
    showSell: Boolean = false,
    sellEnabled: Boolean = false,
    onSell: () -> Unit = {},
    buyLabel: String = "Buy",
    tagPrefix: String = "verdict",
) {
    val stack = rememberStackActions()
    val level = v.verdict.level
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (level == VerdictLevel.DANGER) {
            val warn: @Composable (Modifier) -> Unit = { m ->
                VerdictShareAction(v, m) { busy, share ->
                    PrimaryButton(
                        "Warn your chat",
                        share,
                        Modifier.fillMaxWidth().testTag("${tagPrefix}Warn"),
                        icon = SniffIcons.Chat,
                        color = SniffTheme.colors.danger,
                        loading = busy,
                    )
                }
            }
            val voteScam: @Composable (Modifier) -> Unit = { m ->
                SecondaryButton("Vote scam", onVoteScam, m.testTag("${tagPrefix}VoteScam"), icon = SniffIcons.ThumbDown)
            }
            if (stack) {
                warn(Modifier.fillMaxWidth())
                voteScam(Modifier.fillMaxWidth())
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    voteScam(Modifier.weight(1f))
                    warn(Modifier.weight(1.3f))
                }
            }
            val extras = ArrayList<ActionSlot>(2)
            if (onDetails != null) extras += ActionSlot { m -> SecondaryButton("Full report", onDetails, m.testTag("${tagPrefix}Details")) }
            if (showSell) extras += ActionSlot { m -> SecondaryButton("Sell", onSell, m.testTag("${tagPrefix}Sell"), enabled = sellEnabled) }
            if (extras.isNotEmpty()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    extras.forEach { slot -> slot.content(Modifier.weight(slot.weight)) }
                }
            }
            TextButton(
                onClick = onBuy,
                modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp).testTag("${tagPrefix}Buy"),
                colors = ButtonDefaults.textButtonColors(contentColor = SniffTheme.colors.muted),
            ) {
                Text("Buy anyway", style = MaterialTheme.typography.labelLarge)
            }
        } else {
            val unknown = level == VerdictLevel.UNKNOWN
            val buttons = ArrayList<ActionSlot>(4)
            if (onDetails != null) buttons += ActionSlot { m -> SecondaryButton("Full report", onDetails, m.testTag("${tagPrefix}Details")) }
            buttons += ActionSlot { m -> SecondaryButton("Vote", onVote, m.testTag("${tagPrefix}Vote"), icon = SniffIcons.Flag) }
            if (showSell) buttons += ActionSlot { m -> SecondaryButton("Sell", onSell, m.testTag("${tagPrefix}Sell"), enabled = sellEnabled) }
            val buy = ActionSlot(if (buttons.size == 1) 2f else 1f) { m ->
                PrimaryButton(buyLabel, onBuy, m.testTag("${tagPrefix}Buy"), enabled = !unknown, icon = SniffIcons.Bolt)
            }
            buttons += buy
            val rows: List<List<ActionSlot>> = when {
                buttons.size <= 2 -> listOf(buttons)
                buttons.size == 3 && !stack -> listOf(buttons)
                // Secondaries on one row, Buy full width below.
                buttons.size == 3 -> listOf(buttons.dropLast(1), listOf(buy))
                else -> buttons.chunked(2)
            }
            rows.forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { slot -> slot.content(Modifier.weight(slot.weight)) }
                }
            }
        }
    }
}

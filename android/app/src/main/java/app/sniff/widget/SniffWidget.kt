package app.sniff.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontFamily
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.sniff.MainActivity
import app.sniff.R
import app.sniff.appContainer
import app.sniff.capture.ClipboardCheckActivity
import app.sniff.core.model.HistoryEntry
import app.sniff.core.model.VerdictLevel
import app.sniff.ui.SniffIntents
import app.sniff.ui.theme.Palette
import app.sniff.watch.WatchedToken
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlin.coroutines.cancellation.CancellationException

/** Home-screen receiver for [SniffWidget]; declared in the manifest with `xml/sniff_widget_info`. */
class SniffWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SniffWidget()
}

/**
 * "Sniff watch": the watched tokens with their level and "changed" marker, else the latest
 * checks. Reads only the local watchlist and history (never the network): the background
 * re-check and capture fill them, and [SniffWidgetUpdater] redraws after they write.
 */
class SniffWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val container = context.appContainer
        val watchlist = container.watchlist.items.orEmpty()
        val history = container.history.entries.orEmpty()
        // Read once up front so the first frame already has the rows (no empty-state flash).
        val firstWatched = firstOrEmpty(watchlist)
        val firstHistory = firstOrEmpty(history)
        provideContent {
            val watched by watchlist.collectAsState(firstWatched)
            val entries by history.collectAsState(firstHistory)
            WidgetBody(watched, entries)
        }
    }

    private fun <T> Flow<List<T>>.orEmpty(): Flow<List<T>> = catch { e ->
        if (e is CancellationException) throw e
        emit(emptyList())
    }

    private suspend fun <T> firstOrEmpty(flow: Flow<List<T>>): List<T> = try {
        flow.first()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }
}

// Dark brand colours (ui/theme Palette); the widget is always dark, like the launcher icon.
private val Bg = ColorProvider(Palette.Ink)
private val TextColor = ColorProvider(Palette.Text)
private val Muted = ColorProvider(Palette.Muted)
private val OnLevel = ColorProvider(Palette.Ink)

private fun levelColor(level: VerdictLevel?): Color = when (level) {
    VerdictLevel.DANGER -> Palette.Red
    VerdictLevel.CAUTION -> Palette.Amber
    VerdictLevel.NO_RED_FLAGS -> Palette.Mint
    VerdictLevel.UNKNOWN, null -> Palette.Slate
}

private fun levelBadge(level: VerdictLevel?): Int = when (level) {
    VerdictLevel.DANGER -> R.drawable.widget_badge_danger
    VerdictLevel.CAUTION -> R.drawable.widget_badge_caution
    VerdictLevel.NO_RED_FLAGS -> R.drawable.widget_badge_ok
    VerdictLevel.UNKNOWN, null -> R.drawable.widget_badge_unknown
}

@Composable
private fun WidgetBody(watched: List<WatchedToken>, history: List<HistoryEntry>) {
    val context = LocalContext.current
    val size = LocalSize.current
    val fallback = watched.isEmpty() && history.isNotEmpty()
    val content = WidgetContentMapper.map(
        watched = watched,
        history = history,
        now = System.currentTimeMillis(),
        maxRows = WidgetLayout.rowsFor(size.height.value, withSectionLabel = fallback),
    )
    val narrow = size.width.value < WidgetLayout.NARROW_WIDTH

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .background(ImageProvider(R.drawable.widget_background))
            .padding(horizontal = 12.dp, vertical = WidgetLayout.PADDING_V.dp),
    ) {
        Header(context)
        when (content.mode) {
            WidgetMode.WATCHLIST -> Rows(context, content.rows, narrow)
            WidgetMode.RECENT -> {
                SectionLabel(context.getString(R.string.widget_recent_label))
                Rows(context, content.rows, narrow)
            }
            WidgetMode.EMPTY -> Empty(context)
        }
        Spacer(GlanceModifier.defaultWeight())
        Footer(context, content.more)
    }
}

@Composable
private fun Header(context: Context) {
    val title = context.getString(R.string.widget_title)
    Row(
        modifier = GlanceModifier.fillMaxWidth().height(WidgetLayout.HEADER.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = GlanceModifier
                .defaultWeight()
                .clickable(openApp(context))
                .semantics { contentDescription = context.getString(R.string.widget_open_app_description) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                provider = ImageProvider(R.drawable.widget_mark),
                contentDescription = null,
                modifier = GlanceModifier.size(20.dp),
            )
            Spacer(GlanceModifier.width(8.dp))
            Text(
                text = title,
                style = TextStyle(color = TextColor, fontSize = 15.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
            )
        }
        Box(
            modifier = GlanceModifier
                .background(ImageProvider(R.drawable.widget_paste_background))
                .padding(horizontal = 12.dp, vertical = 5.dp)
                .clickable(paste(context))
                .semantics { contentDescription = context.getString(R.string.widget_paste_description) },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = context.getString(R.string.widget_paste),
                style = TextStyle(color = OnLevel, fontSize = 12.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = TextStyle(color = Muted, fontSize = 11.sp),
        maxLines = 1,
        modifier = GlanceModifier.height(WidgetLayout.SECTION_LABEL.dp),
    )
}

@Composable
private fun Rows(context: Context, rows: List<WidgetRow>, narrow: Boolean) {
    val ageWidth = WidgetLayout.ageColumnWidth(context.resources.configuration.fontScale)
    rows.forEach { TokenRow(context, it, narrow, ageWidth) }
}

@Composable
private fun TokenRow(context: Context, row: WidgetRow, narrow: Boolean, ageWidth: Int) {
    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .height(WidgetLayout.ROW.dp)
            .clickable(openToken(context, row.target))
            .semantics { contentDescription = row.contentDescription },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = row.symbol,
            style = TextStyle(color = TextColor, fontSize = 14.sp, fontWeight = FontWeight.Medium),
            maxLines = 1,
            modifier = GlanceModifier.defaultWeight(),
        )
        if (row.changed) {
            val markerColor = if (row.worse) Palette.Red else Palette.Mint
            Text(
                text = context.getString(if (row.worse) R.string.widget_marker_worse else R.string.widget_marker_changed),
                style = TextStyle(color = ColorProvider(markerColor), fontSize = 11.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
            )
            Spacer(GlanceModifier.width(8.dp))
        }
        // Tinted pill as in the app's lists: level colour at 14 % with a level-coloured label.
        Box(
            modifier = GlanceModifier
                .background(ImageProvider(levelBadge(row.level)))
                .padding(horizontal = 8.dp, vertical = 2.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = row.levelLabel.uppercase(),
                style = TextStyle(color = ColorProvider(levelColor(row.level)), fontSize = 10.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
            )
        }
        if (!narrow) {
            // Last, in a fixed-width column: ages line up whatever the pill's width.
            Text(
                text = row.age ?: "–",
                style = TextStyle(color = Muted, fontSize = 11.sp, fontFamily = FontFamily.Monospace, textAlign = TextAlign.End),
                maxLines = 1,
                modifier = GlanceModifier.width(ageWidth.dp),
            )
        }
    }
}

@Composable
private fun Empty(context: Context) {
    Text(
        text = context.getString(R.string.widget_empty),
        style = TextStyle(color = Muted, fontSize = 12.sp),
        maxLines = 3,
        modifier = GlanceModifier.fillMaxWidth().padding(top = 4.dp).clickable(openApp(context)),
    )
}

@Composable
private fun Footer(context: Context, more: Int) {
    Row(
        modifier = GlanceModifier.fillMaxWidth().height(WidgetLayout.FOOTER.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = context.getString(R.string.widget_attribution),
            style = TextStyle(color = Muted, fontSize = 10.sp),
            maxLines = 1,
            modifier = GlanceModifier.defaultWeight(),
        )
        if (more > 0) {
            Text(
                text = context.getString(R.string.widget_more, more),
                style = TextStyle(color = Muted, fontSize = 10.sp),
                maxLines = 1,
                modifier = GlanceModifier.clickable(openApp(context)),
            )
        }
    }
}

private fun openApp(context: Context): Action =
    actionStartActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

/** The token screen; a distinct data URI per mint keeps each row's PendingIntent apart. */
private fun openToken(context: Context, mint: String): Action =
    actionStartActivity(SniffIntents.openToken(context, mint).setData(Uri.parse("sniff://widget/token/$mint")))

/**
 * The clipboard check the Quick Settings tile uses: a focused, transparent activity reads the
 * clipboard (Android 10+ allows only the focused app) and opens the verdict sheet over the home screen.
 */
private fun paste(context: Context): Action =
    actionStartActivity(Intent(context, ClipboardCheckActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

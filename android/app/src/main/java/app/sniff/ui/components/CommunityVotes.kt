package app.sniff.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.sniff.core.model.Community
import app.sniff.ui.theme.SniffTheme
import app.sniff.ui.theme.SniffType

/** Seeker Genesis Token holder mark. */
@Composable
fun SeekerVerifiedMark(modifier: Modifier = Modifier, label: String = "Seeker verified") {
    Pill(label, MaterialTheme.colorScheme.primary, modifier, icon = SniffIcons.Verified)
}

/**
 * Scam vs legit votes as a split bar. When Seeker-verified votes exist (one per Seeker Genesis
 * Token) they lead: unverified votes are easy to fake, so all votes move to a smaller line.
 * `verified*` are a subset of the totals.
 */
@Composable
fun CommunityVotes(community: Community, modifier: Modifier = Modifier) {
    val total = community.scam + community.legit
    val verifiedTotal = community.verifiedScam + community.verifiedLegit
    val colors = SniffTheme.colors
    Column(modifier.fillMaxWidth()) {
        if (total == 0) {
            Text("No votes yet. Be the first to vote.", style = MaterialTheme.typography.bodyMedium, color = colors.muted)
            return@Column
        }
        val leadVerified = verifiedTotal > 0
        val scam = if (leadVerified) community.verifiedScam else community.scam
        val legit = if (leadVerified) community.verifiedLegit else community.legit
        if (leadVerified) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(SniffIcons.Verified, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(6.dp))
                Text("Seeker-verified votes", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.height(6.dp))
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                Text("$scam", style = MaterialTheme.typography.headlineSmall.merge(SniffType.numeric), color = colors.danger)
                Text("say scam", style = MaterialTheme.typography.bodySmall, color = colors.muted)
            }
            Column(Modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.End) {
                Text("$legit", style = MaterialTheme.typography.headlineSmall.merge(SniffType.numeric), color = colors.noRedFlags)
                Text("say legit", style = MaterialTheme.typography.bodySmall, color = colors.muted)
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (scam > 0) Box(Modifier.weight(scam.toFloat()).fillMaxHeight().background(colors.danger))
            if (legit > 0) Box(Modifier.weight(legit.toFloat()).fillMaxHeight().background(colors.noRedFlags))
        }
        if (leadVerified) {
            Spacer(Modifier.height(12.dp))
            Text(
                "All votes: ${community.scam} scam · ${community.legit} legit. Unverified votes are easy to fake.",
                style = MaterialTheme.typography.bodySmall.merge(SniffType.numeric),
                color = colors.muted,
            )
        }
    }
}

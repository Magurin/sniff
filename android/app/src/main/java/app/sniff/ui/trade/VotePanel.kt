package app.sniff.ui.trade

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.sniff.core.model.Vote
import app.sniff.ui.components.CommunityVotes
import app.sniff.ui.components.ErrorPanel
import app.sniff.ui.components.PrimaryButton
import app.sniff.ui.components.SeekerVerifiedMark
import app.sniff.ui.components.SniffCard
import app.sniff.ui.components.SniffIcons
import app.sniff.ui.theme.SniffTheme

/** Stateful vote panel; [viewModel] is keyed per token by the caller. */
@Composable
fun VotePanel(viewModel: VoteViewModel, onBack: () -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val host = LocalActivity.current as? ComponentActivity
    VotePanelContent(
        state = state,
        onChoose = viewModel::choose,
        onConnect = { host?.let(viewModel::connect) },
        onSubmit = { host?.let(viewModel::submit) },
        onRetry = viewModel::backToChoosing,
        onBack = onBack,
        onDone = onDone,
        modifier = modifier,
    )
}

@Composable
fun VotePanelContent(
    state: VoteUiState,
    onChoose: (Vote) -> Unit,
    onConnect: () -> Unit,
    onSubmit: () -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
        PanelHeader("Scam or legit? \$${state.symbol}", onBack)
        when (val stage = state.stage) {
            is VoteStage.Counted -> CountedView(stage, onDone)
            is VoteStage.Failed -> {
                ErrorPanel(stage.error, onRetry = null)
                PrimaryButton("Back", onRetry, Modifier.fillMaxWidth())
            }
            else -> VoteForm(state, onChoose, onConnect, onSubmit)
        }
    }
}

@Composable
private fun VoteForm(state: VoteUiState, onChoose: (Vote) -> Unit, onConnect: () -> Unit, onSubmit: () -> Unit) {
    val colors = SniffTheme.colors
    Text("Tell other traders what you think of this token.", style = MaterialTheme.typography.bodyMedium, color = colors.muted)
    Spacer(Modifier.height(16.dp))
    Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ChoiceCard("Scam", "Rug, honeypot or fake", SniffIcons.ThumbDown, colors.danger, state.choice == Vote.SCAM, Modifier.weight(1f).testTag("voteScam")) { onChoose(Vote.SCAM) }
        ChoiceCard("Legit", "Looks like a real project", SniffIcons.ThumbUp, colors.noRedFlags, state.choice == Vote.LEGIT, Modifier.weight(1f).testTag("voteLegit")) { onChoose(Vote.LEGIT) }
    }
    Spacer(Modifier.height(16.dp))
    SniffCard {
        Text("Community so far", style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(10.dp))
        CommunityVotes(state.community)
    }
    Spacer(Modifier.height(14.dp))
    if (state.wallet != null && state.seekerVerified) {
        SeekerVerifiedMark(Modifier.testTag("voteSeekerVerified"), label = "Your vote counts as Seeker-verified")
        Spacer(Modifier.height(10.dp))
    }
    Row(verticalAlignment = Alignment.Top) {
        Icon(SniffIcons.Lock, null, Modifier.size(16.dp).padding(top = 2.dp), tint = colors.muted)
        Spacer(Modifier.width(8.dp))
        Text(
            "Your wallet signs a short text message. It's free: no transaction, no fees. One vote per wallet; " +
                "holders of a Seeker Genesis Token are counted as verified.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.muted,
        )
    }
    Spacer(Modifier.height(16.dp))
    if (state.wallet == null) {
        PrimaryButton("Connect wallet", onConnect, Modifier.fillMaxWidth(), icon = SniffIcons.Wallet, loading = state.connecting)
        state.connectError?.let {
            Text(it.title + ". " + it.message, style = MaterialTheme.typography.bodySmall, color = colors.danger, modifier = Modifier.padding(top = 8.dp))
        }
    } else {
        val awaiting = state.stage == VoteStage.AwaitingWallet
        val choice = state.choice
        PrimaryButton(
            text = when {
                awaiting -> "Sign in your wallet"
                choice == Vote.SCAM -> "Vote scam"
                choice == Vote.LEGIT -> "Vote legit"
                else -> "Pick scam or legit"
            },
            onClick = onSubmit,
            modifier = Modifier.fillMaxWidth().testTag("voteSubmit"),
            enabled = choice != null,
            loading = awaiting,
            icon = if (choice == Vote.LEGIT) SniffIcons.ThumbUp else SniffIcons.ThumbDown,
            color = when (choice) {
                Vote.SCAM -> colors.danger
                else -> MaterialTheme.colorScheme.primary
            },
        )
    }
}

@Composable
private fun ChoiceCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    color: Color,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Surface(
        modifier = modifier.clip(MaterialTheme.shapes.large).selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        shape = MaterialTheme.shapes.large,
        color = if (selected) color.copy(alpha = 0.14f) else SniffTheme.colors.raised,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) color else SniffTheme.colors.line),
    ) {
        Column(Modifier.padding(16.dp)) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(color.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(22.dp), tint = color)
            }
            Spacer(Modifier.height(12.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, color = if (selected) color else MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = SniffTheme.colors.muted)
        }
    }
}

@Composable
private fun CountedView(stage: VoteStage.Counted, onDone: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(64.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(SniffIcons.Check, null, Modifier.size(34.dp), tint = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(14.dp))
        Text("Vote counted", style = MaterialTheme.typography.headlineSmall)
        if (stage.verified) {
            Spacer(Modifier.height(8.dp))
            SeekerVerifiedMark(label = "Counted as Seeker verified")
        }
        Spacer(Modifier.height(16.dp))
        SniffCard { CommunityVotes(stage.community) }
        Spacer(Modifier.height(16.dp))
        PrimaryButton("Done", onDone, Modifier.fillMaxWidth())
    }
}

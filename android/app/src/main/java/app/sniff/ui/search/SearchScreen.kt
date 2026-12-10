package app.sniff.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.sniff.appContainer
import app.sniff.ui.components.CoinGeckoAttribution
import app.sniff.ui.components.ErrorPanel
import app.sniff.ui.components.Format
import app.sniff.ui.components.Load
import app.sniff.ui.components.PrimaryButton
import app.sniff.ui.components.SectionLabel
import app.sniff.ui.components.SniffCard
import app.sniff.ui.components.SniffIcons
import app.sniff.ui.components.TokenListRow
import app.sniff.ui.components.TokenListRowSkeleton
import app.sniff.ui.components.TokenLogos
import app.sniff.ui.theme.SniffTheme
import app.sniff.ui.theme.SniffType

/**
 * Search by ticker, name or address (`GET /v1/search`).
 *
 * @param initialQuery text typed in the home field that is not an address (a ticker): searched
 *   right away, with the keyboard left closed so the results are in view.
 */
@Composable
fun SearchScreen(onBack: () -> Unit, onOpenToken: (String) -> Unit, initialQuery: String = "") {
    val context = LocalContext.current
    val container = context.appContainer
    val vm: SearchViewModel = viewModel { SearchViewModel(container.api, initialQuery) }
    val state by vm.model.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { TokenLogos.init(context) }
    LaunchedEffect(state.results) {
        state.results?.valueOrNull?.items?.forEach { TokenLogos.put(it.mint, it.imageUrl) }
    }
    SearchContent(
        state,
        onQuery = vm.model::onQuery,
        onBack = onBack,
        onOpenToken = onOpenToken,
        onRetry = vm.model::retry,
        autoFocus = initialQuery.isBlank(),
        onSuggestion = vm.model::suggest,
    )
}

@Composable
fun SearchContent(
    state: SearchUiState,
    onQuery: (String) -> Unit,
    onBack: () -> Unit,
    onOpenToken: (String) -> Unit,
    onRetry: () -> Unit,
    autoFocus: Boolean = true,
    onSuggestion: (String) -> Unit = onQuery,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    if (autoFocus) LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val open: (String) -> Unit = { mint ->
        keyboard?.hide()
        onOpenToken(mint)
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(SniffIcons.Back, contentDescription = "Back") }
            OutlinedTextField(
                value = state.query,
                onValueChange = onQuery,
                modifier = Modifier.weight(1f).focusRequester(focus).testTag("searchField"),
                placeholder = { Text("Ticker, name or address") },
                leadingIcon = { Icon(SniffIcons.Search, null, tint = SniffTheme.colors.muted) },
                trailingIcon = if (state.query.isNotEmpty()) {
                    { IconButton(onClick = { onQuery("") }) { Icon(SniffIcons.Close, contentDescription = "Clear", tint = SniffTheme.colors.muted) } }
                } else {
                    null
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    val address = state.address
                    if (address != null) open(address) else keyboard?.hide()
                }),
                shape = MaterialTheme.shapes.medium,
                colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = SniffTheme.colors.line),
            )
        }
        Box(Modifier.fillMaxWidth().height(2.dp).padding(horizontal = 16.dp)) {
            if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth().testTag("searchProgress"))
        }
        LazyColumn(
            Modifier.fillMaxSize().testTag("searchList"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            state.address?.let { address ->
                item("address") { CheckAddressCard(address) { open(address) } }
            }
            when (val results = state.results) {
                null -> if (state.address == null) {
                    item("hint") {
                        SearchHint { term ->
                            keyboard?.hide()
                            onSuggestion(term)
                        }
                    }
                }
                Load.Loading -> items(4) { TokenListRowSkeleton() }
                is Load.Failed -> item("error") { ErrorPanel(results.error, onRetry) }
                is Load.Ready -> {
                    val items = results.value.items
                    if (items.isEmpty()) {
                        if (state.address == null) item("empty") { NoMatches(state.query) }
                    } else {
                        item("label") { SectionLabel(
                                if (state.address != null) "Pools and tokens" else "Solana tokens · ${items.size}",
                                // TalkBack announces the result count as it changes while typing.
                                Modifier.padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                            ) }
                        items(items, key = { "r:" + it.mint }) { TokenListRow(it, onClick = { open(it.mint) }) }
                    }
                    item("attribution") {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CoinGeckoAttribution(results.value.attribution) }
                    }
                }
            }
            item("bottom") { Spacer(Modifier.navigationBarsPadding()) }
        }
    }
}

@Composable
private fun CheckAddressCard(address: String, onCheck: () -> Unit) {
    SniffCard(modifier = Modifier.testTag("checkAddressCard")) {
        Text("Looks like a Solana address", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(2.dp))
        Text(Format.shortAddress(address, 6, 6), style = SniffType.mono, color = SniffTheme.colors.muted)
        Spacer(Modifier.height(10.dp))
        PrimaryButton("Check this address", onCheck, Modifier.fillMaxWidth().testTag("checkAddressButton"), icon = SniffIcons.Search)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchHint(onSuggestion: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 32.dp, start = 16.dp, end = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Find any Solana token", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(4.dp))
        Text(
            "Type a ticker or a name, like BONK or dogwifhat, or paste a mint, a pool or a link.",
            style = MaterialTheme.typography.bodyMedium,
            color = SniffTheme.colors.muted,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "Open a result for its verdict: red flags in plain English, what selling would cost, and how the community voted.",
            style = MaterialTheme.typography.bodyMedium,
            color = SniffTheme.colors.muted,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Text("Try", style = MaterialTheme.typography.labelLarge, color = SniffTheme.colors.muted)
        Spacer(Modifier.height(4.dp))
        FlowRow(
            Modifier.testTag("searchSuggestions"),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            SearchModel.SUGGESTIONS.forEach { term ->
                SuggestionChip(
                    onClick = { onSuggestion(term) },
                    label = { Text(term, style = MaterialTheme.typography.labelLarge) },
                    icon = { Icon(SniffIcons.Search, null, Modifier.size(16.dp)) },
                    modifier = Modifier.testTag("suggestion:$term"),
                    shape = CircleShape,
                    colors = SuggestionChipDefaults.suggestionChipColors(
                        labelColor = MaterialTheme.colorScheme.onSurface,
                        iconContentColor = MaterialTheme.colorScheme.primary,
                    ),
                    border = SuggestionChipDefaults.suggestionChipBorder(enabled = true, borderColor = SniffTheme.colors.line),
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        HorizontalDivider(Modifier.width(48.dp), color = SniffTheme.colors.line)
        Spacer(Modifier.height(8.dp))
        CoinGeckoAttribution(null)
    }
}

@Composable
private fun NoMatches(query: String) {
    Column(
        Modifier.fillMaxWidth().padding(top = 32.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("No Solana tokens match “${query.trim()}”", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(4.dp))
        Text(
            "Check the spelling, or paste the token address.",
            style = MaterialTheme.typography.bodyMedium,
            color = SniffTheme.colors.muted,
            textAlign = TextAlign.Center,
        )
    }
}

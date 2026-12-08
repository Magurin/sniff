package app.sniff.trade

import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.sniff.AppContainer
import app.sniff.core.model.Community
import app.sniff.core.model.Vote
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface VoteState {
    data object Idle : VoteState

    /** The wallet is open for the signature (then the vote is posted). Disable the vote buttons. */
    data class Signing(val vote: Vote) : VoteState

    /** Show the new counts. [verified] = counted as a Seeker Genesis Token holder vote. */
    data class Done(val mint: String, val vote: Vote, val community: Community, val verified: Boolean) : VoteState

    /** [kind] NOT_CONNECTED → show connect; DECLINED → quiet hint; else an error line with retry. */
    data class Failed(val vote: Vote, val kind: TradeErrorKind, val message: String) : VoteState
}

/**
 * Signed community vote for one token screen. `viewModel(factory = VoteViewModel.factory(container))`,
 * then [vote] with the current activity. On [VoteState.Done] replace the screen's `community` counts.
 */
class VoteViewModel(private val trade: TradeService) : ViewModel() {
    private val _state = MutableStateFlow<VoteState>(VoteState.Idle)
    val state: StateFlow<VoteState> = _state.asStateFlow()

    fun vote(host: ComponentActivity, mint: String, vote: Vote) {
        if (_state.value is VoteState.Signing) return
        _state.value = VoteState.Signing(vote)
        viewModelScope.launch {
            _state.value = try {
                val response = trade.vote(host, mint, vote)
                VoteState.Done(mint, vote, response.community, response.verified)
            } catch (e: TradeException) {
                VoteState.Failed(vote, e.kind, e.message.orEmpty())
            }
        }
    }

    fun reset() {
        if (_state.value !is VoteState.Signing) _state.value = VoteState.Idle
    }

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer { VoteViewModel(container.trade) }
        }
    }
}

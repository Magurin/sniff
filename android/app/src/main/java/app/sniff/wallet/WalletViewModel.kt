package app.sniff.wallet

import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.sniff.AppContainer
import app.sniff.core.model.WalletErrorKind
import app.sniff.core.model.WalletException
import app.sniff.core.model.WalletGateway
import app.sniff.core.model.WalletSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Everything a wallet card / connect button needs. */
data class WalletUiState(
    /** True until the cached session has been loaded at startup; show neither "Connect" nor an address yet. */
    val restoring: Boolean = true,
    val session: WalletSession? = null,
    /** Display-only badge. Verified votes are decided by the backend (Seeker Genesis Token). */
    val isSeekerDevice: Boolean = false,
    /** A wallet request is in flight; disable the buttons. */
    val busy: Boolean = false,
    /** User-facing error from the last action; clear with [WalletViewModel.clearError]. */
    val error: String? = null,
) {
    val connected: Boolean get() = session != null
    val address: String? get() = session?.address

    /** "AbCd…WxYz" for compact display. */
    val shortAddress: String? get() = session?.address?.let(::shortenAddress)

    /** False: the wallet can only sign-and-send, so only single-signer routes can be traded (trade/BroadcastPlan). */
    val canSignSwaps: Boolean get() = session?.supportsSignTransactions == true
}

fun shortenAddress(address: String): String =
    if (address.length <= 10) address else "${address.take(4)}…${address.takeLast(4)}"

/**
 * Wallet connection state for the UI. Get it with
 * `viewModel(factory = WalletViewModel.factory(container))`; pass the current activity to [connect].
 */
class WalletViewModel(
    private val wallet: WalletGateway,
    isSeekerDevice: Boolean,
) : ViewModel() {

    private val local = MutableStateFlow(WalletUiState(isSeekerDevice = isSeekerDevice))

    val state: StateFlow<WalletUiState> = combine(local, wallet.session) { s, session ->
        s.copy(session = session)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, local.value)

    init {
        viewModelScope.launch {
            try {
                wallet.restore()
            } catch (_: Exception) {
                // A broken cache just means "not connected".
            } finally {
                local.value = local.value.copy(restoring = false)
            }
        }
    }

    fun connect(host: ComponentActivity) = launchAction { wallet.connect(host) }

    fun disconnect() = launchAction { wallet.disconnect() }

    fun clearError() {
        local.value = local.value.copy(error = null)
    }

    private fun launchAction(action: suspend () -> Unit) {
        if (local.value.busy) return
        local.value = local.value.copy(busy = true, error = null)
        viewModelScope.launch {
            val error = try {
                action()
                null
            } catch (e: WalletException) {
                // Cancelling is the user's own choice: no red text.
                if (e.kind == WalletErrorKind.CANCELLED) null else e.message
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Anything else (a wallet app misbehaving, a bug below): the buttons must come back.
                GENERIC_ERROR
            }
            local.value = local.value.copy(busy = false, error = error)
        }
    }

    companion object {
        /** Shown for a failure that is not a [WalletException]. */
        const val GENERIC_ERROR = "Couldn't reach the wallet. Try again."

        fun factory(container: AppContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer { WalletViewModel(container.wallet, SeekerDevice.isSeeker) }
        }
    }
}

package app.sniff.wallet

import android.content.Context
import androidx.activity.ComponentActivity
import app.sniff.core.model.WalletErrorKind
import app.sniff.core.model.WalletException
import app.sniff.core.model.WalletGateway
import app.sniff.core.model.WalletSession
import app.sniff.trade.TransactionSender
import com.solanamobile.seekerconnect.DappIdentity
import com.solanamobile.seekerconnect.SeekerConnect
import com.solanamobile.seekerconnect.SeekerConnectConfig
import com.solanamobile.seekerconnect.SeekerConnectException
import com.solanamobile.seekerconnect.StoredAuthorization
import com.solanamobile.seekerconnect.android.MwaSeekerLink
import com.solanamobile.seekerconnect.android.SharedPreferencesAuthorizationCache
import com.solanamobile.seekerconnect.compose.SeekerConnectDialogState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * [WalletGateway] on Seeker Connect 0.2.0 (verified against mock-mwa-wallet on the emulator).
 * Every [WalletException] it throws carries a user-facing English message (see [WalletMessages]).
 * Owner: stream W.
 */
class SeekerConnectWalletGateway(context: Context, scope: CoroutineScope) : WalletGateway, TransactionSender {

    /** Render with `SeekerConnectDialogs(dialogs)` once, at the root of the UI. */
    val dialogs = SeekerConnectDialogState()

    private val seekerConnect = SeekerConnect(
        SeekerConnectConfig(
            // Resolved against IDENTITY_URI (MWA wants a relative path): docs/brand on GitHub Pages.
            identity = DappIdentity(name = "Sniff", uri = IDENTITY_URI, icon = "brand/icon-512.png"),
            chain = CHAIN,
        ),
        MwaSeekerLink(context),
        SharedPreferencesAuthorizationCache(context),
        dialogs,
    )

    override val session: StateFlow<WalletSession?> = seekerConnect.authorization
        .map { it?.toSession() }
        .stateIn(scope, SharingStarted.Eagerly, null)

    init {
        // Loads the cached authorization so `session` is populated after a process restart.
        scope.launch { seekerConnect.restore() }
    }

    override suspend fun restore(): WalletSession? = seekerConnect.restore()?.toSession()

    override suspend fun connect(host: ComponentActivity): WalletSession =
        mapErrors(WalletOperation.CONNECT) { seekerConnect.connect(host).toSession() }

    override suspend fun signMessage(host: ComponentActivity, message: ByteArray): ByteArray {
        val address = currentSession().address
        return mapErrors(WalletOperation.SIGN_MESSAGE) {
            // MWA sign_messages returns the signed payload: message bytes followed by the 64-byte signature.
            val signed = seekerConnect.signMessages(host, listOf(address), listOf(message)).single()
            if (signed.size < SIGNATURE_LEN) {
                throw WalletException(WalletErrorKind.FAILED, "The wallet returned an invalid signature.")
            }
            signed.copyOfRange(signed.size - SIGNATURE_LEN, signed.size)
        }
    }

    override suspend fun signTransaction(host: ComponentActivity, transaction: ByteArray): ByteArray {
        if (!currentSession().supportsSignTransactions) {
            throw WalletException(WalletErrorKind.FAILED, WalletMessages.CANT_SIGN_SWAPS)
        }
        return mapErrors(WalletOperation.SIGN_TRANSACTION) {
            seekerConnect.signTransactions(host, listOf(transaction)).single()
        }
    }

    /**
     * For wallets without `solana:signTransactions`, on single-signer routes only (trade/BroadcastPlan): the wallet signs AND
     * broadcasts. Never retry on [WalletErrorKind.SESSION_CLOSED]: the transaction may have landed.
     * Returns the raw signature.
     */
    override suspend fun signAndSendTransaction(host: ComponentActivity, transaction: ByteArray): ByteArray {
        currentSession()
        return mapErrors(WalletOperation.SIGN_AND_SEND) {
            seekerConnect.signAndSendTransactions(host, listOf(transaction)).single()
        }
    }

    override suspend fun disconnect() = seekerConnect.disconnect()

    /** The live session, or the cached one if the startup restore has not finished yet. */
    private suspend fun currentSession(): WalletSession =
        session.value ?: restore() ?: throw WalletException(WalletErrorKind.FAILED, WalletMessages.NOT_CONNECTED)

    private inline fun <T> mapErrors(operation: WalletOperation, block: () -> T): T = try {
        block()
    } catch (e: SeekerConnectException) {
        throw e.toWalletException(operation)
    }

    private fun StoredAuthorization.toSession(): WalletSession {
        val account = accounts.first()
        return WalletSession(
            address = account.address,
            publicKey = account.publicKey,
            label = account.label,
            supportsSignTransactions = FEATURE_SIGN_TRANSACTIONS in capabilities.features,
        )
    }

    companion object {
        fun SeekerConnectException.toWalletException(operation: WalletOperation): WalletException {
            val kind = when (code) {
                SeekerConnectException.Code.NO_WALLET_FOUND -> WalletErrorKind.NO_WALLET
                SeekerConnectException.Code.AUTHORIZATION_DECLINED,
                SeekerConnectException.Code.REQUEST_DECLINED -> WalletErrorKind.DECLINED
                SeekerConnectException.Code.SESSION_CLOSED -> WalletErrorKind.SESSION_CLOSED
                SeekerConnectException.Code.CANCELLED -> WalletErrorKind.CANCELLED
                SeekerConnectException.Code.ASSOCIATION_FAILED,
                SeekerConnectException.Code.WALLET_ERROR -> WalletErrorKind.FAILED
            }
            return WalletException(kind, WalletMessages.forCode(code, operation, message), this)
        }


        /** Exact chain id Seeker Connect expects (its DEFAULT_SEEKER_CHAIN). */
        const val CHAIN = "solana:mainnet"

        /** Shown by the wallet in its consent UI. TODO(W/S): our public site once it exists. */
        const val IDENTITY_URI = "https://magurin.github.io/sniff/"

        const val FEATURE_SIGN_TRANSACTIONS = "solana:signTransactions"
        private const val SIGNATURE_LEN = 64
    }
}

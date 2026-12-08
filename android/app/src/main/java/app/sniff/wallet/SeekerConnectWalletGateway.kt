package app.sniff.wallet

import android.content.Context
import androidx.activity.ComponentActivity
import app.sniff.core.model.WalletErrorKind
import app.sniff.core.model.WalletException
import app.sniff.core.model.WalletGateway
import app.sniff.core.model.WalletSession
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
 * [WalletGateway] on Seeker Connect 0.2.0. Wave-0 baseline written by the lead and verified
 * against mock-mwa-wallet on the emulator (connect, signMessage). Owner from wave 1: stream W.
 */
class SeekerConnectWalletGateway(context: Context, scope: CoroutineScope) : WalletGateway {

    /** Render with `SeekerConnectDialogs(dialogs)` once, at the root of the UI. */
    val dialogs = SeekerConnectDialogState()

    private val seekerConnect = SeekerConnect(
        SeekerConnectConfig(
            identity = DappIdentity(name = "Sniff", uri = IDENTITY_URI, icon = null),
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
        mapErrors { seekerConnect.connect(host).toSession() }

    override suspend fun signMessage(host: ComponentActivity, message: ByteArray): ByteArray = mapErrors {
        val address = session.value?.address
            ?: throw WalletException(WalletErrorKind.FAILED, "Wallet not connected")
        // MWA sign_messages returns the signed payload: message bytes followed by the 64-byte signature.
        val signed = seekerConnect.signMessages(host, listOf(address), listOf(message)).single()
        check(signed.size >= SIGNATURE_LEN) { "Signed payload too short: ${signed.size}" }
        signed.copyOfRange(signed.size - SIGNATURE_LEN, signed.size)
    }

    override suspend fun signTransaction(host: ComponentActivity, transaction: ByteArray): ByteArray =
        mapErrors { seekerConnect.signTransactions(host, listOf(transaction)).single() }

    /**
     * Fallback for the Jupiter `/build` path only: the wallet signs AND broadcasts. Never retry on
     * [WalletErrorKind.SESSION_CLOSED]: the transaction may have landed. Returns the raw signature.
     */
    suspend fun signAndSendTransaction(host: ComponentActivity, transaction: ByteArray): ByteArray =
        mapErrors { seekerConnect.signAndSendTransactions(host, listOf(transaction)).single() }

    override suspend fun disconnect() = seekerConnect.disconnect()

    private inline fun <T> mapErrors(block: () -> T): T = try {
        block()
    } catch (e: SeekerConnectException) {
        val kind = when (e.code) {
            SeekerConnectException.Code.NO_WALLET_FOUND -> WalletErrorKind.NO_WALLET
            SeekerConnectException.Code.AUTHORIZATION_DECLINED,
            SeekerConnectException.Code.REQUEST_DECLINED -> WalletErrorKind.DECLINED
            SeekerConnectException.Code.SESSION_CLOSED -> WalletErrorKind.SESSION_CLOSED
            SeekerConnectException.Code.CANCELLED -> WalletErrorKind.CANCELLED
            SeekerConnectException.Code.ASSOCIATION_FAILED,
            SeekerConnectException.Code.WALLET_ERROR -> WalletErrorKind.FAILED
        }
        throw WalletException(kind, e.message ?: e.code.name, e)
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
        /** Exact chain id Seeker Connect expects (its DEFAULT_SEEKER_CHAIN). */
        const val CHAIN = "solana:mainnet"

        /** Shown by the wallet in its consent UI. TODO(W/S): our public site once it exists. */
        const val IDENTITY_URI = "https://github.com"

        const val FEATURE_SIGN_TRANSACTIONS = "solana:signTransactions"
        private const val SIGNATURE_LEN = 64
    }
}

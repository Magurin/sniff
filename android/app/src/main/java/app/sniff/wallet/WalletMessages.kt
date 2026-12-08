package app.sniff.wallet

import com.solanamobile.seekerconnect.SeekerConnectException

/** What we asked the wallet to do; decides how a failure is explained. */
enum class WalletOperation {
    CONNECT,
    SIGN_MESSAGE,

    /** Sign only; we broadcast later (Jupiter /execute), so a failure here sent nothing. */
    SIGN_TRANSACTION,

    /** The wallet signs and broadcasts; after SESSION_CLOSED the transaction may have landed. */
    SIGN_AND_SEND,
}

/** User-facing English text for Seeker Connect failures. Pure, so it is unit-tested. */
object WalletMessages {
    const val NOT_CONNECTED = "Connect a wallet first."
    const val CANT_SIGN_SWAPS = "This wallet can't sign swap transactions. Try another wallet app."

    fun forCode(code: SeekerConnectException.Code, operation: WalletOperation, detail: String? = null): String =
        when (code) {
            SeekerConnectException.Code.NO_WALLET_FOUND ->
                "No Solana wallet found. Install a wallet app that supports Mobile Wallet Adapter, then try again."
            SeekerConnectException.Code.ASSOCIATION_FAILED ->
                "Couldn't reach the wallet app. Open it once, then try again."
            SeekerConnectException.Code.AUTHORIZATION_DECLINED ->
                "The wallet declined the connection."
            SeekerConnectException.Code.REQUEST_DECLINED -> when (operation) {
                WalletOperation.CONNECT -> "The wallet declined the connection."
                WalletOperation.SIGN_MESSAGE -> "You declined to sign in the wallet. Nothing was sent."
                WalletOperation.SIGN_TRANSACTION,
                WalletOperation.SIGN_AND_SEND -> "You declined the transaction in the wallet. Nothing was sent."
            }
            SeekerConnectException.Code.CANCELLED -> "Cancelled."
            SeekerConnectException.Code.SESSION_CLOSED -> when (operation) {
                WalletOperation.CONNECT -> "The wallet closed before connecting. Try again."
                WalletOperation.SIGN_MESSAGE,
                WalletOperation.SIGN_TRANSACTION -> "The wallet closed before signing. Nothing was sent. Try again."
                WalletOperation.SIGN_AND_SEND ->
                    "The wallet closed before confirming. The transaction may already be on chain: " +
                        "check your wallet before trying again."
            }
            SeekerConnectException.Code.WALLET_ERROR -> {
                val base = "The wallet couldn't complete the request."
                val clean = detail?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_DETAIL }
                if (clean == null) base else "$base ($clean)"
            }
        }

    private const val MAX_DETAIL = 120
}

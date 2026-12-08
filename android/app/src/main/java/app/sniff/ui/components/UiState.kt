package app.sniff.ui.components

import app.sniff.BuildConfig
import app.sniff.core.model.ApiErrorCode
import app.sniff.core.model.SniffApiException
import app.sniff.core.model.WalletErrorKind
import app.sniff.core.model.WalletException
import app.sniff.trade.TradeErrorKind
import app.sniff.trade.TradeException
import kotlin.coroutines.cancellation.CancellationException

/** Async value for screens. */
sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
    data class Failed(val error: UiError) : Load<Nothing>

    val valueOrNull: T? get() = (this as? Ready<T>)?.value
}

/** A failure as the user should read it. */
data class UiError(
    val kind: Kind,
    val title: String,
    val message: String,
    val retryable: Boolean = true,
) {
    enum class Kind { OFFLINE, NOT_FOUND, BAD_ADDRESS, RATE_LIMITED, UPSTREAM, WALLET, DECLINED, NO_WALLET, INSUFFICIENT_SOL, NOT_READY, OTHER }
}

/** Maps API, wallet and stub failures to [UiError]. Rethrows cancellation. */
fun Throwable.toUiError(): UiError = when (this) {
    is CancellationException -> throw this
    is SniffApiException -> when (code) {
        ApiErrorCode.NETWORK -> UiError(
            UiError.Kind.OFFLINE,
            "Can't reach Sniff",
            "Check your connection and try again." + if (BuildConfig.DEBUG) " [${cause?.javaClass?.simpleName}: ${cause?.message ?: message}]" else "",
        )
        ApiErrorCode.NOT_FOUND -> UiError(
            UiError.Kind.NOT_FOUND,
            "No token at this address",
            "CoinGecko knows no Solana token or pool at this address.",
            retryable = false,
        )
        ApiErrorCode.BAD_REQUEST -> UiError(UiError.Kind.BAD_ADDRESS, "Not a Solana address", "Paste a token mint, a pool address or a link to one.", retryable = false)
        ApiErrorCode.RATE_LIMITED -> UiError(
            UiError.Kind.RATE_LIMITED,
            "Too many checks",
            retryAfterSec?.let { "Try again in $it s." } ?: "Wait a moment and try again.",
        )
        ApiErrorCode.UPSTREAM -> UiError(UiError.Kind.UPSTREAM, "Market data is not responding", "CoinGecko or Jupiter did not answer. Try again in a moment.")
        ApiErrorCode.INSUFFICIENT_SOL -> UiError(
            UiError.Kind.INSUFFICIENT_SOL,
            "Not enough SOL",
            "Your wallet needs this amount plus network fees. Top it up or pick a smaller amount.",
            retryable = false,
        )
        ApiErrorCode.SWAP_FAILED -> UiError(UiError.Kind.UPSTREAM, "Swap did not go through", message ?: "Jupiter could not execute the swap. Nothing was spent.")
        ApiErrorCode.INVALID_SIGNATURE -> UiError(UiError.Kind.WALLET, "Vote was not accepted", "The signature could not be verified. Try again.")
        else -> UiError(UiError.Kind.OTHER, "Something went wrong", message ?: code)
    }
    is WalletException -> when (kind) {
        WalletErrorKind.NO_WALLET -> UiError(UiError.Kind.NO_WALLET, "No wallet found", "Install a Solana wallet that supports Mobile Wallet Adapter.", retryable = false)
        WalletErrorKind.DECLINED -> UiError(UiError.Kind.DECLINED, "Declined in wallet", "Nothing was signed.")
        WalletErrorKind.CANCELLED -> UiError(UiError.Kind.DECLINED, "Cancelled", "Nothing was signed.")
        WalletErrorKind.SESSION_CLOSED -> UiError(UiError.Kind.WALLET, "Wallet closed", "The wallet closed before answering. Check your wallet before retrying.")
        WalletErrorKind.FAILED -> UiError(UiError.Kind.WALLET, "Wallet error", message ?: "The wallet reported an error.")
    }
    is TradeException -> when (kind) {
        TradeErrorKind.NOT_CONNECTED -> UiError(UiError.Kind.WALLET, "Connect a wallet", message ?: "Connect a wallet first.", retryable = false)
        TradeErrorKind.CANT_SIGN_SWAPS -> UiError(UiError.Kind.WALLET, "This wallet can't buy", message ?: "This wallet can't sign swaps.", retryable = false)
        TradeErrorKind.INSUFFICIENT_SOL -> UiError(
            UiError.Kind.INSUFFICIENT_SOL,
            "Not enough SOL",
            message?.removePrefix("Not enough SOL.")?.trim()?.ifEmpty { null } ?: "Top up or pick a smaller amount.",
            retryable = false,
        )
        TradeErrorKind.DECLINED -> UiError(UiError.Kind.DECLINED, "Declined in wallet", message ?: "Nothing was sent.")
        TradeErrorKind.OUTCOME_UNKNOWN -> UiError(UiError.Kind.UPSTREAM, "Outcome unknown", message ?: "Check your wallet before buying again.", retryable = false)
        TradeErrorKind.RATE_LIMITED -> UiError(UiError.Kind.RATE_LIMITED, "Too many requests", message ?: "Wait a moment and try again.")
        TradeErrorKind.FAILED -> UiError(UiError.Kind.OTHER, "Something went wrong", message ?: "Try again.")
    }
    is NotImplementedError -> UiError(UiError.Kind.NOT_READY, "Not available yet", "This action is not wired up in this build.", retryable = false)
    else -> UiError(UiError.Kind.OTHER, "Something went wrong", message ?: javaClass.simpleName)
}

package app.sniff.trade

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Picks who broadcasts a swap. Pure, unit-tested.
 *
 * A wallet with `solana:signTransactions` signs only and Jupiter `/execute` broadcasts. A wallet
 * without it can only sign-and-send, which works when the wallet's signature completes the
 * transaction: one signer, the wallet, paying the fee (Jupiter's aggregator routes `metis`, `dflow`,
 * `okx`). Jupiter Z (RFQ) needs the market maker's signature and gasless orders Jupiter's fee
 * payer signature, both added at `/execute`; those are refused for such wallets.
 */
object BroadcastPlan {
    private val CO_SIGNED_ROUTERS = setOf("jupiterz", "rfq")

    fun decide(canSignOnly: Boolean, canSignAndSend: Boolean, router: String, check: TxCheck): Broadcast {
        if (canSignOnly) return Broadcast.JUPITER
        if (!canSignAndSend) {
            throw TradeException(TradeErrorKind.CANT_SIGN_SWAPS, app.sniff.wallet.WalletMessages.CANT_SIGN_SWAPS)
        }
        val coSigned = router.lowercase() in CO_SIGNED_ROUTERS || check.requiredSignatures != 1 || check.walletSlot != 0
        if (coSigned) {
            throw TradeException(
                TradeErrorKind.CANT_SIGN_SWAPS,
                "Jupiter picked a route that it has to co-sign (market maker or gasless), and your wallet app " +
                    "can only sign and send in one step. Try a different amount, or a wallet that can sign without sending.",
                title = "This route needs another wallet",
            )
        }
        return Broadcast.WALLET
    }
}

/** What became of a signed transaction whose broadcast answer we didn't get. */
sealed interface Landing {
    val signature: String

    /** Confirmed on chain without error. */
    data class Landed(override val signature: String) : Landing

    /** Confirmed on chain but the transaction failed (only the network fee was spent). */
    data class FailedOnChain(override val signature: String, val error: String) : Landing

    /** Not on chain and its blockhash expired: it can never land. */
    data class NotLanded(override val signature: String) : Landing

    /** Couldn't tell in time. */
    data class Unknown(override val signature: String) : Landing
}

/**
 * Polls `getSignatureStatuses` until the transaction is confirmed, or the chain passes
 * [lastValidBlockHeight] without it (then it can't land any more), or [maxWaitMs] runs out.
 */
class LandingWatcher(
    private val statuses: SignatureStatusSource,
    private val heights: BlockHeightSource?,
    private val pollMs: Long = POLL_MS,
    private val maxWaitMs: Long = MAX_WAIT_MS,
) {
    suspend fun await(signature: String, lastValidBlockHeight: Long?): Landing {
        var waited = 0L
        while (true) {
            val status = attempt { statuses.signatureStatus(signature) }
            if (status != null) {
                status.err?.let { return Landing.FailedOnChain(signature, it) }
                if (status.isConfirmed) return Landing.Landed(signature)
            } else if (lastValidBlockHeight != null && heights != null) {
                val height = attempt { heights.blockHeight() }
                if (height != null && height > lastValidBlockHeight) {
                    // One more look: it may have landed in the last blocks before expiry.
                    val last = attempt { statuses.signatureStatus(signature) }
                    return when {
                        last == null -> Landing.NotLanded(signature)
                        last.err != null -> Landing.FailedOnChain(signature, last.err)
                        else -> Landing.Landed(signature)
                    }
                }
            }
            if (waited >= maxWaitMs) return Landing.Unknown(signature)
            delay(pollMs)
            waited += pollMs
        }
    }

    private suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    companion object {
        const val POLL_MS = 2_000L

        /** A blockhash lives ~150 blocks (60–90 s); a bit more covers slow confirmation. */
        const val MAX_WAIT_MS = 100_000L
    }
}

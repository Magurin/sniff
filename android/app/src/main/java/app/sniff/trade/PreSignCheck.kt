package app.sniff.trade

import app.sniff.core.model.SwapOrderResponse
import com.funkatronics.encoders.Base58

enum class SwapSide { BUY, SELL }

/** Whether the token being bought or sold shows up in the transaction's own account list. */
enum class MintCheck {
    /** The mint is one of the message's static account keys. */
    SEEN,

    /**
     * Not among the static keys, but the message loads accounts from address lookup tables, so the
     * mint may be one of those. Checking would mean fetching the tables: we say so instead.
     */
    NOT_VERIFIABLE,
}

/** What [PreSignCheck] confirmed about a transaction before the wallet opens. */
data class TxCheck(
    val side: SwapSide,
    /** True when the connected wallet is the fee payer (first signer). */
    val feePayerIsWallet: Boolean,
    /** The connected wallet's signature slot: the only slot the wallet may fill. */
    val walletSlot: Int,
    /** How many signatures the transaction needs in total (others are added by Jupiter at execute). */
    val requiredSignatures: Int,
    val mint: MintCheck,
) {
    /** One line for the confirm UI, e.g. "Checked: pays from your wallet, buys BONK". */
    fun summary(symbol: String): String {
        val who = if (feePayerIsWallet) "pays from your wallet" else "signed by your wallet, network fee paid by the route"
        val what = when (mint) {
            MintCheck.SEEN -> if (side == SwapSide.BUY) "buys $symbol" else "sells $symbol"
            MintCheck.NOT_VERIFIABLE -> "$symbol is in a lookup table, not checked on this device"
        }
        return "Checked: $who, $what"
    }
}

/**
 * Looks at Jupiter's unsigned transaction before it goes to the wallet. Pure Kotlin.
 *
 * Refuses (throws [TradeException] with [PreSignCheck.TITLE]) when:
 * - the bytes are not one well-formed legacy or v0 transaction, or the signature slots don't match
 *   the message header;
 * - the connected wallet is not one of the transaction's signers;
 * - the order names a different token, a different SOL side, or a different input amount than asked;
 * - the token's mint is not in the transaction at all (no static key and no lookup tables).
 *
 * Cannot see: accounts inside address lookup tables, and what each program instruction does. The
 * wallet's own simulation is the second line of defence for that.
 */
object PreSignCheck {
    const val WSOL_MINT = "So11111111111111111111111111111111111111112"
    const val TITLE = "Stopped before signing"
    private const val NOTHING = "Sniff didn't open your wallet; nothing was signed. Get a new quote to try again."

    /**
     * @param transaction Jupiter's unsigned transaction bytes (signature section + message).
     * @param wallet The connected wallet's 32-byte public key.
     * @param mint The token the user chose to buy or sell.
     * @param expectedInAmount Raw input amount the user chose (lamports for a buy, token units for a sell).
     */
    fun check(
        transaction: ByteArray,
        wallet: ByteArray,
        side: SwapSide,
        mint: String,
        order: SwapOrderResponse,
        expectedInAmount: String,
    ): TxCheck {
        val (slots, message) = try {
            val (count, _) = SolanaTransaction.signatureCount(transaction)
            count to SolanaMessage.decode(SolanaTransaction.messageOf(transaction))
        } catch (e: IllegalArgumentException) {
            throw refuse("Jupiter's transaction couldn't be read.", e)
        }
        if (slots != message.numRequiredSignatures) {
            throw refuse("Jupiter's transaction has an unexpected number of signers.")
        }

        val slot = message.signerIndex(wallet)
        if (slot < 0) throw refuse("This transaction isn't for your connected wallet.")
        if (message.signers.count { it.contentEquals(wallet) } != 1) {
            throw refuse("This transaction lists your wallet as a signer more than once.")
        }

        val (input, output) = if (side == SwapSide.BUY) WSOL_MINT to mint else mint to WSOL_MINT
        val tokenWord = if (side == SwapSide.BUY) "buy" else "sell"
        order.inputMint?.let { if (it != input) throw refuse("The order would $tokenWord a different token than the one you picked.") }
        order.outputMint?.let { if (it != output) throw refuse("The order would $tokenWord a different token than the one you picked.") }
        order.inAmount?.let {
            if (it.toBigIntegerOrNull() != expectedInAmount.toBigIntegerOrNull()) {
                throw refuse("The order would spend a different amount than you chose.")
            }
        }

        val mintKey = try {
            Base58.decode(mint)
        } catch (e: Exception) {
            throw refuse("The token address is not valid.", e)
        }
        val mintCheck = when {
            message.hasStaticKey(mintKey) -> MintCheck.SEEN
            message.lookups.isNotEmpty() -> MintCheck.NOT_VERIFIABLE
            else -> throw refuse("This transaction doesn't touch the token you picked.")
        }

        return TxCheck(
            side = side,
            feePayerIsWallet = slot == 0,
            walletSlot = slot,
            requiredSignatures = message.numRequiredSignatures,
            mint = mintCheck,
        )
    }

    /**
     * After signing: the message (what gets executed) must be byte-identical, the wallet's slot
     * must now hold a signature and every other slot must be untouched.
     */
    fun verifySigned(unsigned: ByteArray, signed: ByteArray, walletSlot: Int) {
        val ok = try {
            val (count, _) = SolanaTransaction.signatureCount(unsigned)
            SolanaTransaction.signatureCount(signed).first == count &&
                SolanaTransaction.messageOf(unsigned).contentEquals(SolanaTransaction.messageOf(signed)) &&
                SolanaTransaction.signatureAt(signed, walletSlot).any { it != 0.toByte() } &&
                (0 until count).all { i ->
                    i == walletSlot ||
                        SolanaTransaction.signatureAt(unsigned, i).contentEquals(SolanaTransaction.signatureAt(signed, i))
                }
        } catch (_: IllegalArgumentException) {
            false
        }
        if (!ok) {
            throw TradeException(
                TradeErrorKind.FAILED,
                "The wallet returned a different transaction than the one quoted. Nothing was sent.",
                title = TITLE,
            )
        }
    }

    private fun refuse(reason: String, cause: Throwable? = null) =
        TradeException(TradeErrorKind.FAILED, "$reason $NOTHING", cause, title = TITLE)
}

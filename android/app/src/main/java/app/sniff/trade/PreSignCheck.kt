package app.sniff.trade

import app.sniff.core.model.Skr
import app.sniff.core.model.SwapOrderResponse
import com.funkatronics.encoders.Base58
import java.math.BigInteger
import java.security.MessageDigest

enum class SwapSide { BUY, SELL }

/** Whether the transaction was dry-run on Solana and its balance changes matched the order. */
enum class SimulationStatus {
    /** Not attempted (no RPC configured). */
    NOT_RUN,

    /** Simulated; the wallet's balance changes stayed within the order (see [SimulationCheck]). */
    VERIFIED,

    /** The RPC couldn't simulate (error or timeout). Only the static checks ran. */
    UNAVAILABLE,
}

/** Who broadcasts the signed swap. */
enum class Broadcast {
    /** The wallet signs only; Sniff hands the signed bytes to Jupiter `/execute`. */
    JUPITER,

    /** The wallet can't sign without sending: it signs and broadcasts itself (single-signer routes only). */
    WALLET,
}

/** What the pre-sign check confirmed about a transaction before the wallet opens. */
data class TxCheck(
    val side: SwapSide,
    /** True when the connected wallet is the fee payer (first signer). */
    val feePayerIsWallet: Boolean,
    /** The connected wallet's signature slot: the only slot the wallet may fill. */
    val walletSlot: Int,
    /** How many signatures the transaction needs in total (others are added by Jupiter at execute). */
    val requiredSignatures: Int,
    /** Display names of the swap programs called (e.g. "Jupiter"), in order. */
    val routers: List<String> = emptyList(),
    /** Upper bound of the network fee the wallet pays: base fee per signature plus priority fee. */
    val maxFeeLamports: Long = 0,
    val simulation: SimulationStatus = SimulationStatus.NOT_RUN,
    /** True when the simulation held the output to the order's minimum (`minOutAmount`). */
    val minOutVerified: Boolean = false,
    val broadcast: Broadcast = Broadcast.JUPITER,
    /** SHA-256 of the checked transaction bytes, so execute can tell the bytes didn't change. */
    val digest: String = "",
    /** What a buy pays with: wSOL (SOL) or [Skr.MINT]. Always wSOL for a sell. */
    val payMint: String = PreSignCheck.WSOL_MINT,
    /**
     * Decimals of what the swap pays out, as read on Solana (SOL's 9 for a sell; the token mint's
     * for a buy, null when the RPC couldn't read it). The order's UI amounts were checked against them.
     */
    val outDecimals: Int? = null,
) {
    val simulated: Boolean get() = simulation == SimulationStatus.VERIFIED

    /** A buy paid with SKR: SOL only covers network fees and rent. */
    val paysWithSkr: Boolean get() = side == SwapSide.BUY && payMint == Skr.MINT

    /**
     * One line for the confirm UI. Says only what was verified: with a simulation, what leaves and
     * arrives; without, that only the static checks passed.
     */
    fun summary(symbol: String): String {
        if (!simulated) return BASIC_ONLY
        val (spends, gets) = when {
            paysWithSkr -> "only the SKR you chose and SOL for fees" to symbol
            side == SwapSide.BUY -> "your SOL amount plus fees" to symbol
            else -> "only the $symbol you chose" to "SOL"
        }
        val arrives = if (minOutVerified) "gets at least the minimum $gets" else "gets $gets"
        return "Simulated on Solana: spends $spends, $arrives"
    }

    companion object {
        const val BASIC_ONLY = "Basic checks passed; simulation unavailable"
    }
}

/**
 * Static checks on Jupiter's unsigned transaction before it goes to the wallet. Pure Kotlin.
 *
 * Refuses (throws [TradeException] with [PreSignCheck.TITLE]) when:
 * - the bytes are not one well-formed legacy or v0 transaction, or the signature slots don't match
 *   the message header;
 * - the connected wallet is not one of the transaction's signers (exactly once);
 * - the order names a different token, SOL side or input amount than asked;
 * - a buy paid with SKR: the order doesn't say it spends SKR, spends SOL as input, or buys SKR
 *   itself; and the wallet may not move SOL at all (SOL only pays fees and rent);
 * - the token's mint is not among the transaction's accounts (lookup tables resolved);
 * - any top-level instruction calls a program outside [Programs.ALLOWED];
 * - a System, Token/Token-2022 or Associated Token instruction does something to the wallet a swap
 *   doesn't need ([checkInstruction]);
 * - the network fee the wallet would pay exceeds [MAX_FEE_LAMPORTS].
 *
 * Router instructions (Jupiter, DFlow, OKX, Jupiter Z) are opaque here: [SimulationCheck] covers them.
 */
object PreSignCheck {
    const val WSOL_MINT = "So11111111111111111111111111111111111111112"
    const val TITLE = "Stopped before signing"
    private const val NOTHING = "Sniff didn't open your wallet; nothing was signed. Get a new quote to try again."

    /** Base fee per signature. */
    const val LAMPORTS_PER_SIGNATURE = 5_000L

    /** The most network fee (base + priority) a swap may charge the wallet: 0.01 SOL. */
    const val MAX_FEE_LAMPORTS = 10_000_000L

    private const val DEFAULT_UNITS_PER_INSTRUCTION = 200_000L
    private const val MAX_UNITS = 1_400_000L

    /** Decodes [transaction]; refuses when it isn't one well-formed transaction. */
    fun decode(transaction: ByteArray): SolanaMessage {
        val (slots, message) = try {
            val (count, _) = SolanaTransaction.signatureCount(transaction)
            count to SolanaMessage.decode(SolanaTransaction.messageOf(transaction))
        } catch (e: IllegalArgumentException) {
            throw refuse("Jupiter's transaction couldn't be read.", e)
        }
        if (slots != message.numRequiredSignatures) {
            throw refuse("Jupiter's transaction has an unexpected number of signers.")
        }
        return message
    }

    /**
     * @param transaction Jupiter's unsigned transaction bytes (signature section + message).
     * @param wallet The connected wallet's 32-byte public key.
     * @param mint The token the user chose to buy or sell.
     * @param expectedInAmount Raw input amount the user chose (lamports for a buy, token units for a sell).
     * @param tables Contents of every address lookup table the message uses, by base58 address.
     * @param payMint What a buy pays with: [WSOL_MINT] (default) or [Skr.MINT]. Ignored for a sell.
     */
    fun check(
        transaction: ByteArray,
        wallet: ByteArray,
        side: SwapSide,
        mint: String,
        order: SwapOrderResponse,
        expectedInAmount: String,
        tables: Map<String, List<ByteArray>> = emptyMap(),
        payMint: String = WSOL_MINT,
    ): TxCheck {
        if (side == SwapSide.BUY && payMint !in PAY_MINTS) throw refuse("Sniff only pays with SOL or SKR.")
        val withSkr = side == SwapSide.BUY && payMint == Skr.MINT
        if (withSkr) {
            if (mint == Skr.MINT) throw refuse("Paying with SKR can't buy SKR itself.")
            // The backend always states the input of an SKR order; without it nothing proves SKR is what's spent.
            if (order.inputMint == null || order.inAmount == null) throw refuse("The order doesn't say it pays with SKR.")
            if ((order.inLamports.toBigIntegerOrNull() ?: BigInteger.ONE).signum() != 0) {
                throw refuse("The order would spend SOL although you chose to pay with SKR.")
            }
        }
        val message = decode(transaction)

        val slot = message.signerIndex(wallet)
        if (slot < 0) throw refuse("This transaction isn't for your connected wallet.")
        if (message.signers.count { it.contentEquals(wallet) } != 1) {
            throw refuse("This transaction lists your wallet as a signer more than once.")
        }

        val (input, output) = if (side == SwapSide.BUY) (if (withSkr) Skr.MINT else WSOL_MINT) to mint else mint to WSOL_MINT
        val tokenWord = if (side == SwapSide.BUY) "buy" else "sell"
        order.inputMint?.let { if (it != input) throw refuse("The order would $tokenWord a different token than the one you picked.") }
        order.outputMint?.let { if (it != output) throw refuse("The order would $tokenWord a different token than the one you picked.") }
        order.inAmount?.let {
            if (it.toBigIntegerOrNull() != expectedInAmount.toBigIntegerOrNull()) {
                throw refuse("The order would spend a different amount than you chose.")
            }
        }

        val mintKey = try {
            Base58.decode(mint).also { require(it.size == SolanaMessage.KEY_LEN) }
        } catch (e: Exception) {
            throw refuse("The token address is not valid.", e)
        }
        val keys = try {
            message.resolveKeys(tables)
        } catch (e: IllegalArgumentException) {
            throw refuse("Jupiter's transaction points outside its address tables.", e)
        }
        if (keys.none { it.contentEquals(mintKey) }) throw refuse("This transaction doesn't touch the token you picked.")

        val routers = mutableListOf<String>()
        var unitLimit: Long? = null
        var microLamportsPerUnit = 0L
        val ctx = Context(wallet.toBase58(), keys, message, solMayFundWsol = !withSkr)
        message.instructions.forEach { ix ->
            val program = message.staticKeys[ix.programIdIndex].toBase58()
            if (program !in Programs.ALLOWED) {
                throw refuse("The transaction calls a program Sniff doesn't recognise (${program.take(4)}…${program.takeLast(4)}).")
            }
            Programs.ROUTERS[program]?.let { if (it !in routers) routers += it }
            when (program) {
                Programs.COMPUTE_BUDGET -> when (ix.data.firstOrNull()?.toInt()) {
                    1, 4 -> Unit // heap frame, loaded-accounts limit
                    2 -> unitLimit = if (ix.data.size >= 5) u32(ix.data, 1) else throw refuse(BAD_INSTRUCTION)
                    3 -> microLamportsPerUnit = if (ix.data.size >= 9) u64(ix.data, 1).min(BigInteger.valueOf(Long.MAX_VALUE)).toLong() else throw refuse(BAD_INSTRUCTION)
                    else -> throw refuse(BAD_INSTRUCTION)
                }
                else -> checkInstruction(program, ix, ctx)
            }
        }

        val feePayerIsWallet = slot == 0
        val units = unitLimit ?: (DEFAULT_UNITS_PER_INSTRUCTION * message.instructions.count {
            message.staticKeys[it.programIdIndex].toBase58() != Programs.COMPUTE_BUDGET
        }).coerceAtMost(MAX_UNITS)
        val priority = BigInteger.valueOf(units).multiply(BigInteger.valueOf(microLamportsPerUnit))
            .add(BigInteger.valueOf(999_999)).divide(BigInteger.valueOf(1_000_000))
        val fee = if (feePayerIsWallet) {
            priority.add(BigInteger.valueOf(LAMPORTS_PER_SIGNATURE * message.numRequiredSignatures))
        } else {
            BigInteger.ZERO
        }
        if (fee > BigInteger.valueOf(MAX_FEE_LAMPORTS)) {
            throw refuse("The network fee would be over ${formatSol(MAX_FEE_LAMPORTS)} SOL.")
        }

        return TxCheck(
            side = side,
            feePayerIsWallet = feePayerIsWallet,
            walletSlot = slot,
            requiredSignatures = message.numRequiredSignatures,
            routers = routers,
            maxFeeLamports = fee.toLong(),
            digest = digest(transaction),
            payMint = if (withSkr) Skr.MINT else WSOL_MINT,
        )
    }

    /** What a buy may pay with. */
    val PAY_MINTS = setOf(WSOL_MINT, Skr.MINT)

    /** What a top-level instruction is checked against. */
    private class Context(
        val wallet: String,
        val keys: List<ByteArray>,
        val message: SolanaMessage,
        /** False for an SKR-paid buy: nothing needs wrapped SOL, so the wallet's SOL may not move at all. */
        val solMayFundWsol: Boolean,
    ) {
        val walletWsolAccount: String by lazy {
            Pda.associatedTokenAccount(Base58.decode(wallet), Base58.decode(WSOL_MINT)).toBase58()
        }

        fun account(ix: SolanaMessage.Instruction, position: Int): String? =
            ix.accounts.getOrNull(position)?.let { keys[it].toBase58() }

        fun touchesWallet(ix: SolanaMessage.Instruction): Boolean = ix.accounts.any { keys[it].toBase58() == wallet }
    }

    private const val BAD_INSTRUCTION = "The transaction has an instruction Sniff can't read."

    /**
     * System: the wallet may only fund its own wrapped-SOL account (Transfer, index 2), and not even
     * that on an SKR-paid buy; any other System instruction that names the wallet is refused
     * (CreateAccount funding, Assign, …).
     *
     * Token / Token-2022: Approve, ApproveChecked and SetAuthority are refused on any account;
     * CloseAccount must pay the rent back to the wallet; Transfer/Burn signed by the wallet are
     * refused (top-level swaps don't need them: the router moves the input); SyncNative,
     * InitializeAccount*, Revoke and read-only helpers pass; anything else naming the wallet is refused.
     *
     * Associated Token: Create / CreateIdempotent paid by the wallet must be for the wallet.
     */
    private fun checkInstruction(program: String, ix: SolanaMessage.Instruction, ctx: Context) {
        when (program) {
            Programs.SYSTEM -> {
                if (!ctx.touchesWallet(ix)) return
                val kind = if (ix.data.size >= 4) u32(ix.data, 0) else -1
                val ok = ctx.solMayFundWsol && kind == SYSTEM_TRANSFER && ix.data.size == 12 &&
                    ctx.account(ix, 0) == ctx.wallet && ctx.account(ix, 1) == ctx.walletWsolAccount
                if (!ok) throw refuse("The transaction would move SOL from your wallet somewhere other than the swap.")
            }
            Programs.TOKEN, Programs.TOKEN_2022 -> {
                val kind = ix.data.firstOrNull()?.toInt()?.and(0xff) ?: throw refuse(BAD_INSTRUCTION)
                when (kind) {
                    TOKEN_APPROVE, TOKEN_APPROVE_CHECKED ->
                        throw refuse("The transaction would let someone else spend tokens (token approval).")
                    TOKEN_SET_AUTHORITY ->
                        throw refuse("The transaction would change who controls a token account.")
                    TOKEN_CLOSE_ACCOUNT -> if (ctx.account(ix, 1) != ctx.wallet) {
                        throw refuse("The transaction would close a token account and send its balance away from your wallet.")
                    }
                    TOKEN_TRANSFER, TOKEN_BURN -> if (ctx.account(ix, 2) == ctx.wallet) throw refuse(TOKENS_LEAVE)
                    TOKEN_TRANSFER_CHECKED, TOKEN_BURN_CHECKED -> if (ctx.account(ix, 3) == ctx.wallet) throw refuse(TOKENS_LEAVE)
                    in TOKEN_HARMLESS -> Unit
                    else -> if (ctx.touchesWallet(ix)) throw refuse("The transaction has a token instruction a swap doesn't need.")
                }
            }
            Programs.ASSOCIATED_TOKEN -> {
                when (ix.data.firstOrNull()?.toInt() ?: 0) {
                    0, 1 -> if (ctx.account(ix, 0) == ctx.wallet && ctx.account(ix, 2) != ctx.wallet) {
                        throw refuse("The transaction would pay for someone else's token account.")
                    }
                    else -> if (ctx.touchesWallet(ix)) throw refuse("The transaction has a token instruction a swap doesn't need.")
                }
            }
            else -> Unit // Memo; routers are checked by simulation.
        }
    }

    private const val TOKENS_LEAVE = "The transaction would move tokens out of your wallet outside the swap."
    private const val SYSTEM_TRANSFER = 2L
    private const val TOKEN_TRANSFER = 3
    private const val TOKEN_APPROVE = 4
    private const val TOKEN_SET_AUTHORITY = 6
    private const val TOKEN_BURN = 8
    private const val TOKEN_CLOSE_ACCOUNT = 9
    private const val TOKEN_TRANSFER_CHECKED = 12
    private const val TOKEN_APPROVE_CHECKED = 13
    private const val TOKEN_BURN_CHECKED = 15

    /** InitializeAccount(1/16/18), Revoke(5), SyncNative(17), GetAccountDataSize(21), InitializeImmutableOwner(22), amount helpers(23/24). */
    private val TOKEN_HARMLESS = setOf(1, 5, 16, 17, 18, 21, 22, 23, 24)

    fun digest(transaction: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(transaction).joinToString("") { "%02x".format(it) }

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

    internal fun refuse(reason: String, cause: Throwable? = null) =
        TradeException(TradeErrorKind.FAILED, "$reason $NOTHING", cause, title = TITLE)
}

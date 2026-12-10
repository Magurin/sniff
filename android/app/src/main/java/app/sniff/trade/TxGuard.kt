package app.sniff.trade

import app.sniff.core.model.SwapOrderResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import java.math.BigInteger
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * Runs every check on a quoted swap transaction before the wallet opens:
 * 1. reads the address lookup tables it uses (required: without them the accounts can't be checked);
 * 2. [PreSignCheck] over the fully resolved accounts and every top-level instruction;
 * 3. a `simulateTransaction` dry run judged by [SimulationCheck]. If the RPC can't simulate, the
 *    check still passes but says so ([SimulationStatus.UNAVAILABLE]); then the order must at least
 *    state what it swaps (inputMint, outputMint, inAmount), or it is refused.
 *
 * [chain] null means no RPC: lookup-table transactions are refused, simulation is [SimulationStatus.NOT_RUN].
 *
 * A buy may pay with SKR ([payMint] = [app.sniff.core.model.Skr.MINT]): every step then treats SKR as
 * the input asset (the order must spend SKR, the dry run may take at most `inAmount` SKR and SOL
 * only for fees and rent).
 */
class TxGuard(
    private val chain: ChainReader?,
    private val tableTimeoutMs: Long = TABLE_TIMEOUT_MS,
    private val simulationTimeoutMs: Long = SIMULATION_TIMEOUT_MS,
) {
    /** Lookup tables only ever grow, and entries never change: safe to keep per process. */
    private val tables = ConcurrentHashMap<String, List<ByteArray>>()

    suspend fun inspect(
        transaction: ByteArray,
        wallet: ByteArray,
        side: SwapSide,
        mint: String,
        order: SwapOrderResponse,
        expectedInAmount: String,
        payMint: String = PreSignCheck.WSOL_MINT,
    ): TxCheck {
        val message = PreSignCheck.decode(transaction)
        val resolved = loadTables(message)
        val static = PreSignCheck.check(transaction, wallet, side, mint, order, expectedInAmount, resolved, payMint)
        if (side == SwapSide.SELL) {
            SimulationCheck.checkUiAmounts(uiAmounts(order), SOL_DECIMALS)
        }

        val sim = simulate(transaction, message, resolved, wallet.toBase58(), side, mint, order, expectedInAmount, static.payMint)
        val status = when {
            chain == null -> SimulationStatus.NOT_RUN
            sim.verified -> SimulationStatus.VERIFIED
            else -> SimulationStatus.UNAVAILABLE
        }
        // Decimals of what the swap pays out: SOL for a sell, the token's mint (read on Solana) for a buy.
        val outDecimals = if (side == SwapSide.SELL) SOL_DECIMALS else sim.mintDecimals
        if (side == SwapSide.BUY && outDecimals != null && !sim.verified) {
            // Read before a dry run that then failed: the order's UI amounts are still held to it.
            SimulationCheck.checkUiAmounts(uiAmounts(order), outDecimals)
        }
        if (status != SimulationStatus.VERIFIED && (order.inputMint == null || order.outputMint == null || order.inAmount == null)) {
            throw PreSignCheck.refuse(
                "The order doesn't say what it swaps, and Solana's dry run was unavailable, so Sniff couldn't verify it.",
            )
        }
        return static.copy(
            simulation = status,
            minOutVerified = status == SimulationStatus.VERIFIED && minOut(order) != null,
            outDecimals = outDecimals,
        )
    }

    /** Both (raw, UI) amount pairs of the order; a UI amount must be its raw amount in the mint's decimals. */
    private fun uiAmounts(order: SwapOrderResponse): List<Pair<String?, String?>> =
        listOf(order.outAmount to order.outAmountUi, order.minOutAmount to order.minOutAmountUi)

    /** Outcome of [simulate]: whether the dry run ran and passed, and the token mint's decimals if read. */
    private class Simulated(val verified: Boolean, val mintDecimals: Int?)

    /**
     * Before the wallet opens: the static checks again (tables are cached). When the bytes are the
     * ones [previous] checked, its simulation result stands; otherwise everything runs again.
     */
    suspend fun recheck(
        transaction: ByteArray,
        wallet: ByteArray,
        side: SwapSide,
        mint: String,
        order: SwapOrderResponse,
        expectedInAmount: String,
        previous: TxCheck?,
        payMint: String = PreSignCheck.WSOL_MINT,
    ): TxCheck {
        // A previous check of the same bytes for another input asset proves nothing about this one.
        if (previous == null || previous.digest != PreSignCheck.digest(transaction) || previous.payMint != payMint) {
            return inspect(transaction, wallet, side, mint, order, expectedInAmount, payMint)
        }
        val resolved = loadTables(PreSignCheck.decode(transaction))
        val static = PreSignCheck.check(transaction, wallet, side, mint, order, expectedInAmount, resolved, payMint)
        return static.copy(
            simulation = previous.simulation,
            minOutVerified = previous.minOutVerified,
            broadcast = previous.broadcast,
            outDecimals = previous.outDecimals,
        )
    }

    private suspend fun loadTables(message: SolanaMessage): Map<String, List<ByteArray>> {
        if (message.lookups.isEmpty()) return emptyMap()
        val names = message.lookups.map { it.account.toBase58() }.distinct()
        val missing = names.filterNot(tables::containsKey)
        if (missing.isNotEmpty()) {
            val reader = chain ?: throw tablesUnavailable(null)
            val accounts = try {
                withTimeout(tableTimeoutMs) { retryOnce { reader.accounts(missing) } }
            } catch (e: CancellationException) {
                if (e is kotlinx.coroutines.TimeoutCancellationException) throw tablesUnavailable(e)
                throw e
            } catch (e: Exception) {
                throw tablesUnavailable(e)
            }
            if (accounts.size != missing.size) throw tablesUnavailable(null)
            missing.zip(accounts).forEach { (name, account) ->
                val entries = try {
                    AddressLookupTable.parse(account ?: throw IllegalArgumentException("missing"))
                } catch (e: IllegalArgumentException) {
                    throw PreSignCheck.refuse("Jupiter's transaction uses an address table that doesn't exist.", e)
                }
                tables[name] = entries
            }
        }
        return names.associateWith { tables.getValue(it) }
    }

    /**
     * Dry run: [Simulated.verified] when simulated and accepted, false when the RPC couldn't
     * simulate; [Simulated.mintDecimals] once the token mint was read (even if the dry run then
     * failed). Throws on a refusal.
     */
    private suspend fun simulate(
        transaction: ByteArray,
        message: SolanaMessage,
        resolved: Map<String, List<ByteArray>>,
        wallet: String,
        side: SwapSide,
        mint: String,
        order: SwapOrderResponse,
        expectedInAmount: String,
        payMint: String,
    ): Simulated {
        val reader = chain ?: return Simulated(false, null)
        val keys = message.resolveKeys(resolved).map { it.toBase58() }
        val writable = keys.indices.filter(message::isWritable).map { keys[it] }.distinct()
        var decimals: Int? = null
        val outcome = try {
            withTimeout(simulationTimeoutMs) {
                val heads = reader.accountHeads(writable + mint)
                if (heads.size != writable.size + 1) throw java.io.IOException("RPC returned the wrong number of accounts")
                val pre = writable.zip(heads).toMap()
                decimals = TokenAccount.mintDecimals(heads.last())
                // The wallet, its token accounts, and accounts that don't exist yet (they may become its token accounts).
                val watch = writable.filter { a ->
                    a == wallet || pre[a]?.exists != true || TokenAccount.parse(pre[a])?.owner == wallet
                }
                val result = reader.simulate(Base64.getEncoder().encodeToString(transaction), watch)
                if (result.accounts.size != watch.size && result.err == null) throw java.io.IOException("RPC returned the wrong number of accounts")
                Triple(pre, watch.zip(result.accounts).toMap(), result.err)
            }
        } catch (e: CancellationException) {
            if (e is kotlinx.coroutines.TimeoutCancellationException) return Simulated(false, decimals)
            throw e
        } catch (_: Exception) {
            return Simulated(false, decimals)
        }
        val (pre, post, err) = outcome
        val mintDecimals = decimals
        if (side == SwapSide.BUY && mintDecimals != null) {
            SimulationCheck.checkUiAmounts(uiAmounts(order), mintDecimals)
        }
        SimulationCheck.evaluate(
            side = side,
            wallet = wallet,
            mint = mint,
            inAmount = expectedInAmount.toBigInteger(),
            minOut = minOut(order),
            pre = pre,
            post = post,
            err = err,
            payMint = payMint,
        )
        return Simulated(true, mintDecimals)
    }

    private fun minOut(order: SwapOrderResponse): BigInteger? = order.minOutAmount?.toBigIntegerOrNull()?.takeIf { it.signum() > 0 }

    private suspend fun <T> retryOnce(block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        block()
    }

    private fun tablesUnavailable(cause: Throwable?) = TradeException(
        TradeErrorKind.FAILED,
        "Couldn't read this transaction's address tables from Solana, so Sniff couldn't check it. " +
            "Nothing was signed. Try again.",
        cause,
        title = PreSignCheck.TITLE,
    )

    companion object {
        const val TABLE_TIMEOUT_MS = 6_000L
        const val SIMULATION_TIMEOUT_MS = 8_000L
    }
}

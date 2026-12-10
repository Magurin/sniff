package app.sniff.trade

import java.math.BigDecimal
import java.math.BigInteger

/**
 * Judges a `simulateTransaction` result by what happens to the wallet. Pure Kotlin.
 *
 * Only accounts the transaction loads writable can change, so the wallet's whole position is: its
 * own lamports, plus every writable token account it owns before or after. "SOL" below counts the
 * wallet's lamports plus the lamports of its token accounts (wrapped SOL and rent included), so
 * wrapping, unwrapping and a new token account's rent move value around without counting as a loss.
 *
 * Refuses when:
 * - the simulation failed (the swap would fail on chain now);
 * - the wallet account stops being a plain system account;
 * - a token account of the wallet gets another owner, a new delegate or a new close authority;
 * - buy: SOL drops by more than `inAmount` + [ALLOWANCE_LAMPORTS], or the token rises by less than
 *   `minOutAmount` (or not at all when the order has no minimum);
 * - buy paid with SKR: SKR drops by more than `inAmount`, SOL drops by more than
 *   [ALLOWANCE_LAMPORTS] (fees and rent only), or the token rises by less than `minOutAmount`;
 * - sell: the token drops by more than `inAmount`, or SOL rises by less than `minOutAmount` − [ALLOWANCE_LAMPORTS];
 * - any other token balance of the wallet drops.
 */
object SimulationCheck {
    /** Network fees (capped by [PreSignCheck.MAX_FEE_LAMPORTS]) plus rent for one new token account. */
    const val ATA_RENT_LAMPORTS = 2_039_280L
    const val ALLOWANCE_LAMPORTS = PreSignCheck.MAX_FEE_LAMPORTS + ATA_RENT_LAMPORTS

    class Balances(val solDelta: BigInteger, val tokenDeltas: Map<String, BigInteger>)

    /**
     * @param pre Account heads before (from [ChainReader.accountHeads]), by address; null = missing.
     * @param post The simulated accounts afterwards, by address; must contain [wallet].
     * @param inAmount Raw input the user chose (lamports on a buy, token units on a sell).
     * @param minOut The order's `minOutAmount` (raw output units), when it has one.
     * @param payMint What a buy pays with: wSOL (default; [inAmount] is lamports) or SKR ([inAmount]
     *   is raw SKR units). Ignored for a sell.
     */
    fun evaluate(
        side: SwapSide,
        wallet: String,
        mint: String,
        inAmount: BigInteger,
        minOut: BigInteger?,
        pre: Map<String, AccountState?>,
        post: Map<String, AccountState?>,
        err: String?,
        payMint: String = PreSignCheck.WSOL_MINT,
    ): Balances {
        val payToken = payMint.takeIf { side == SwapSide.BUY && it != PreSignCheck.WSOL_MINT }
        if (payToken != null && payToken == mint) throw PreSignCheck.refuse("Paying with a token can't buy that same token.")
        if (err != null) {
            throw PreSignCheck.refuse("A dry run on Solana says this swap would fail right now ($err).")
        }
        val walletPost = post[wallet]
        if (walletPost != null && walletPost.exists && (walletPost.owner != Programs.SYSTEM || walletPost.data.isNotEmpty())) {
            throw PreSignCheck.refuse("The transaction would hand control of your wallet account to a program.")
        }

        var solBefore = BigInteger.valueOf(pre[wallet]?.takeIf { it.exists }?.lamports ?: 0)
        var solAfter = BigInteger.valueOf(walletPost?.takeIf { it.exists }?.lamports ?: 0)
        val before = mutableMapOf<String, BigInteger>()
        val after = mutableMapOf<String, BigInteger>()

        for (address in post.keys) {
            if (address == wallet) continue
            val preAccount = pre[address]?.takeIf { it.exists }
            val postAccount = post[address]?.takeIf { it.exists }
            val preToken = TokenAccount.parse(preAccount)?.takeIf { it.owner == wallet }
            val postTokenAny = TokenAccount.parse(postAccount)
            val postToken = postTokenAny?.takeIf { it.owner == wallet }

            if (preToken != null && postAccount != null && postToken == null) {
                throw PreSignCheck.refuse("The transaction would hand one of your token accounts to someone else.")
            }
            if (postToken != null) {
                if (postToken.delegate != null && postToken.delegate != preToken?.delegate) {
                    throw PreSignCheck.refuse("The transaction would let someone else spend your tokens.")
                }
                if (postToken.closeAuthority != null && postToken.closeAuthority != preToken?.closeAuthority) {
                    throw PreSignCheck.refuse("The transaction would let someone else close one of your token accounts.")
                }
            }
            if (preToken != null) {
                solBefore += BigInteger.valueOf(preAccount!!.lamports)
                if (preToken.mint != PreSignCheck.WSOL_MINT) before.merge(preToken.mint, preToken.amount, BigInteger::add)
            }
            if (postToken != null) {
                solAfter += BigInteger.valueOf(postAccount!!.lamports)
                if (postToken.mint != PreSignCheck.WSOL_MINT) after.merge(postToken.mint, postToken.amount, BigInteger::add)
            }
        }

        val solDelta = solAfter - solBefore
        val deltas = (before.keys + after.keys).associateWith { (after[it] ?: BigInteger.ZERO) - (before[it] ?: BigInteger.ZERO) }
        val tokenDelta = deltas[mint] ?: BigInteger.ZERO
        val allowance = BigInteger.valueOf(ALLOWANCE_LAMPORTS)

        when {
            payToken != null -> {
                val paid = deltas[payToken] ?: BigInteger.ZERO
                if (paid < -inAmount) {
                    throw PreSignCheck.refuse("A dry run shows more SKR leaving than the amount you chose.")
                }
                if (solDelta < -allowance) {
                    throw PreSignCheck.refuse(
                        "A dry run shows the swap taking ${formatLamports(-solDelta)} SOL, more than network fees, though you chose to pay with SKR.",
                    )
                }
                val need = minOut ?: BigInteger.ONE
                if (tokenDelta < need) {
                    throw PreSignCheck.refuse("A dry run shows less of the token arriving than the order promises.")
                }
            }
            side == SwapSide.BUY -> {
                if (solDelta < -(inAmount + allowance)) {
                    throw PreSignCheck.refuse(
                        "A dry run shows the swap taking ${formatLamports(-solDelta)} SOL, more than the ${formatLamports(inAmount)} SOL you chose plus fees.",
                    )
                }
                val need = minOut ?: BigInteger.ONE
                if (tokenDelta < need) {
                    throw PreSignCheck.refuse("A dry run shows less of the token arriving than the order promises.")
                }
            }
            else -> {
                if (tokenDelta < -inAmount) {
                    throw PreSignCheck.refuse("A dry run shows more of the token leaving than you chose to sell.")
                }
                val need = (minOut ?: BigInteger.ZERO) - allowance
                if (solDelta < need) {
                    throw PreSignCheck.refuse("A dry run shows less SOL arriving than the order promises.")
                }
            }
        }
        deltas.forEach { (other, delta) ->
            if (other != mint && other != payToken && delta.signum() < 0) {
                throw PreSignCheck.refuse("A dry run shows another token leaving your wallet (${other.take(4)}…${other.takeLast(4)}).")
            }
        }
        return Balances(solDelta, deltas)
    }

    /**
     * The order's UI amounts must be its raw amounts in the mint's decimals, so the "at least" the
     * user reads is the minimum the simulation enforced. Null fields are skipped.
     */
    fun checkUiAmounts(rawToUi: List<Pair<String?, String?>>, decimals: Int) {
        rawToUi.forEach { (raw, ui) ->
            val r = raw?.toBigIntegerOrNull() ?: return@forEach
            val u = ui?.toBigDecimalOrNull() ?: return@forEach
            if (BigDecimal(r, decimals).compareTo(u) != 0) {
                throw PreSignCheck.refuse("The order's amounts don't add up.")
            }
        }
    }

    private fun formatLamports(v: BigInteger): String = formatSol(v.min(BigInteger.valueOf(Long.MAX_VALUE)).toLong())
}

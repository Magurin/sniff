package app.sniff.trade

import java.io.IOException
import java.math.BigInteger

/** One account as Solana RPC returns it. [data] may be a slice (see [ChainReader.accountHeads]). */
class AccountState(val lamports: Long, val owner: String, val data: ByteArray) {
    /** RPC reports a missing account as null, and simulation as an empty system account. */
    val exists: Boolean get() = lamports > 0
}

/** What `simulateTransaction` said: the error (null on success) and the requested accounts afterwards. */
class SimulationResult(val err: String?, val accounts: List<AccountState?>)

/** One entry of `getSignatureStatuses`. */
data class SignatureStatus(
    /** "processed", "confirmed" or "finalized"; null when the node doesn't say. */
    val confirmationStatus: String?,
    /** The transaction error, null when it succeeded. */
    val err: String?,
) {
    val isConfirmed: Boolean get() = confirmationStatus == "confirmed" || confirmationStatus == "finalized"
}

/** The Solana RPC calls the pre-sign check needs. A seam for tests; [SolanaRpc] is the real one. */
interface ChainReader {
    /** Full account data (for address lookup tables). Missing accounts are null. Throws [IOException]. */
    suspend fun accounts(addresses: List<String>): List<AccountState?>

    /** The first [HEAD_BYTES] bytes of each account: enough for token accounts and mints. Throws [IOException]. */
    suspend fun accountHeads(addresses: List<String>): List<AccountState?>

    /**
     * `simulateTransaction` with sigVerify off and a fresh blockhash, returning [addresses] as they
     * would be afterwards. Throws [IOException] when the node can't simulate.
     */
    suspend fun simulate(transactionBase64: String, addresses: List<String>): SimulationResult

    companion object {
        /** A token account's base layout is 165 bytes; one more tells Token-2022 accounts from mints. */
        const val HEAD_BYTES = 166
    }
}

/** Status of a sent transaction. A seam for tests. */
fun interface SignatureStatusSource {
    /** Null when the node doesn't know the signature (yet). Throws [IOException]. */
    suspend fun signatureStatus(signature: String): SignatureStatus?
}

/** Address lookup table account layout: a 56-byte header, then 32-byte addresses. */
object AddressLookupTable {
    private const val HEADER = 56
    private const val LOOKUP_TABLE_TYPE = 1

    /** Throws [IllegalArgumentException] when [account] isn't an initialized lookup table. */
    fun parse(account: AccountState): List<ByteArray> {
        require(account.owner == Programs.ADDRESS_LOOKUP_TABLE) { "Not a lookup table" }
        val data = account.data
        require(data.size >= HEADER && (data.size - HEADER) % SolanaMessage.KEY_LEN == 0) { "Bad lookup table size" }
        require(u32(data, 0) == LOOKUP_TABLE_TYPE.toLong()) { "Lookup table not initialized" }
        return List((data.size - HEADER) / SolanaMessage.KEY_LEN) { i ->
            data.copyOfRange(HEADER + i * SolanaMessage.KEY_LEN, HEADER + (i + 1) * SolanaMessage.KEY_LEN)
        }
    }
}

/** The parts of an SPL token account (Token or Token-2022) the checks need. */
class TokenAccount(
    val mint: String,
    val owner: String,
    val amount: BigInteger,
    val delegate: String?,
    val closeAuthority: String?,
) {
    companion object {
        private const val SIZE = 165
        private const val ACCOUNT_TYPE_ACCOUNT: Byte = 2

        /**
         * Null unless [account] is a token account: owned by a token program and either exactly 165
         * bytes (Token) or longer with the Token-2022 account-type byte. Mints (82 bytes) are not.
         */
        fun parse(account: AccountState?): TokenAccount? {
            if (account == null || !account.exists || account.owner !in Programs.TOKEN_PROGRAMS) return null
            val d = account.data
            val isAccount = d.size == SIZE || (account.owner == Programs.TOKEN_2022 && d.size > SIZE && d[SIZE] == ACCOUNT_TYPE_ACCOUNT)
            if (!isAccount) return null
            return TokenAccount(
                mint = d.copyOfRange(0, 32).toBase58(),
                owner = d.copyOfRange(32, 64).toBase58(),
                amount = BigInteger(1, d.copyOfRange(64, 72).reversedArray()),
                delegate = if (u32(d, 72) != 0L) d.copyOfRange(76, 108).toBase58() else null,
                closeAuthority = if (u32(d, 129) != 0L) d.copyOfRange(133, 165).toBase58() else null,
            )
        }

        /** Decimals of an SPL mint account (Token or Token-2022), or null when [account] is not one. */
        fun mintDecimals(account: AccountState?): Int? {
            if (account == null || !account.exists || account.owner !in Programs.TOKEN_PROGRAMS) return null
            val d = account.data
            val isMint = d.size == 82 || (account.owner == Programs.TOKEN_2022 && d.size > SIZE && d[SIZE] == 1.toByte())
            return if (isMint) d[44].toInt() and 0xff else null
        }
    }
}

internal fun u32(data: ByteArray, offset: Int): Long =
    (0 until 4).fold(0L) { acc, i -> acc or ((data[offset + i].toLong() and 0xff) shl (8 * i)) }

internal fun u64(data: ByteArray, offset: Int): BigInteger = BigInteger(1, data.copyOfRange(offset, offset + 8).reversedArray())

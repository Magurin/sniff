package app.sniff.trade

import com.funkatronics.encoders.Base58
import java.io.ByteArrayOutputStream

/** Builds serialized legacy / v0 transactions shaped like Jupiter's, for the pre-sign check tests. */
object TestTx {
    val WALLET_KEY: ByteArray = Base58.decode(WALLET)
    val OTHER_KEY = ByteArray(32) { 5 }
    val ATTACKER_KEY = ByteArray(32) { 6 }

    /** The default instruction's program: Jupiter v6 (allowed, opaque). */
    val PROGRAM_KEY: ByteArray = Base58.decode(Programs.JUPITER_V6)
    val SYSTEM_KEY: ByteArray = Base58.decode(Programs.SYSTEM)
    val TOKEN_KEY: ByteArray = Base58.decode(Programs.TOKEN)
    val ATA_KEY: ByteArray = Base58.decode(Programs.ASSOCIATED_TOKEN)
    val COMPUTE_KEY: ByteArray = Base58.decode(Programs.COMPUTE_BUDGET)
    val BONK_KEY: ByteArray = Base58.decode(BONK)
    val WSOL_KEY: ByteArray = Base58.decode(PreSignCheck.WSOL_MINT)

    /** The wallet's wrapped-SOL associated token account. */
    val WALLET_WSOL_ATA: ByteArray = Pda.associatedTokenAccount(WALLET_KEY, WSOL_KEY)

    /** Address of lookup table [t] and its entries: [writable entry, read-only entry] by default. */
    fun tableKey(t: Int) = ByteArray(32) { (40 + t).toByte() }
    fun defaultEntries(t: Int) = listOf(ByteArray(32) { (60 + t).toByte() }, ByteArray(32) { (70 + t).toByte() })

    /** An instruction: [program] must be one of the transaction's programs; [accounts] index the full account list. */
    class Ix(val program: ByteArray, val accounts: List<Int>, val data: ByteArray)

    /**
     * @param signers Required signers; the first pays the fee.
     * @param accounts Writable non-signer accounts (e.g. the mint).
     * @param programs Read-only program keys, after [accounts].
     * @param instructions Defaults to one call of the first program over every non-program account.
     * @param lookupTables Number of address lookup tables (v0 only); each loads entry 0 writable, entry 1 read-only.
     * @param slots Signature slots to write; defaults to one per signer.
     */
    fun build(
        signers: List<ByteArray> = listOf(WALLET_KEY),
        accounts: List<ByteArray> = listOf(BONK_KEY),
        programs: List<ByteArray> = listOf(PROGRAM_KEY),
        instructions: List<Ix>? = null,
        lookupTables: Int = 1,
        versioned: Boolean = true,
        slots: Int = signers.size,
        filled: Set<Int> = emptySet(),
    ): ByteArray {
        val keys = signers + accounts + programs
        val tables = if (versioned) lookupTables else 0
        val ixs = instructions ?: listOf(
            Ix(
                programs.first(),
                (0 until signers.size + accounts.size).toList() + (0 until tables).map { keys.size + it },
                byteArrayOf(1, 2, 3),
            ),
        )
        val message = ByteArrayOutputStream().apply {
            if (versioned) write(0x80)
            write(signers.size)
            write(0) // read-only signed
            write(programs.size) // read-only unsigned: the programs
            shortVec(keys.size)
            keys.forEach { write(it) }
            write(ByteArray(32) { 1 }) // blockhash
            shortVec(ixs.size)
            ixs.forEach { ix ->
                write(keys.indexOfFirst { it.contentEquals(ix.program) }.also { require(it >= 0) })
                shortVec(ix.accounts.size)
                ix.accounts.forEach { write(it) }
                shortVec(ix.data.size)
                write(ix.data)
            }
            if (versioned) {
                shortVec(tables)
                repeat(tables) { t ->
                    write(tableKey(t))
                    shortVec(1); write(0)
                    shortVec(1); write(1)
                }
            }
        }.toByteArray()
        return ByteArrayOutputStream().apply {
            shortVec(slots)
            repeat(slots) { i -> write(ByteArray(64) { if (i in filled) 3 else 0 }) }
            write(message)
        }.toByteArray()
    }

    /** Lookup tables as the guard resolves them: table t → [entries]. */
    fun tables(count: Int = 1, entries: (Int) -> List<ByteArray> = ::defaultEntries): Map<String, List<ByteArray>> =
        (0 until count).associate { Base58.encodeToString(tableKey(it)) to entries(it) }

    /** A lookup table account as RPC returns it. */
    fun lookupTableAccount(entries: List<ByteArray>): AccountState {
        val data = ByteArray(56).also { it[0] = 1 } + entries.fold(ByteArray(0)) { acc, e -> acc + e }
        return AccountState(1_000_000, Programs.ADDRESS_LOOKUP_TABLE, data)
    }

    /** A classic SPL token account. */
    fun tokenAccount(
        mint: ByteArray,
        owner: ByteArray,
        amount: Long,
        lamports: Long = SimulationCheck.ATA_RENT_LAMPORTS,
        delegate: ByteArray? = null,
        closeAuthority: ByteArray? = null,
    ): AccountState {
        val d = ByteArray(165)
        mint.copyInto(d, 0)
        owner.copyInto(d, 32)
        for (i in 0 until 8) d[64 + i] = (amount ushr (8 * i)).toByte()
        if (delegate != null) { d[72] = 1; delegate.copyInto(d, 76) }
        d[108] = 1 // initialized
        if (closeAuthority != null) { d[129] = 1; closeAuthority.copyInto(d, 133) }
        return AccountState(lamports, Programs.TOKEN, d)
    }

    fun systemAccount(lamports: Long) = AccountState(lamports, Programs.SYSTEM, ByteArray(0))

    fun u32le(v: Int) = ByteArray(4) { (v ushr (8 * it)).toByte() }
    fun u64le(v: Long) = ByteArray(8) { (v ushr (8 * it)).toByte() }

    /** What a wallet does: fills [slot] and nothing else. */
    fun sign(tx: ByteArray, slot: Int = 0): ByteArray = tx.copyOf().also { for (i in 1 + slot * 64 until 1 + (slot + 1) * 64) it[i] = 9 }

    private fun ByteArrayOutputStream.shortVec(value: Int) {
        var v = value
        while (true) {
            val b = v and 0x7f
            v = v shr 7
            if (v == 0) {
                write(b)
                return
            }
            write(b or 0x80)
        }
    }
}

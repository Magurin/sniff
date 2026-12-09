package app.sniff.trade

import com.funkatronics.encoders.Base58
import java.io.ByteArrayOutputStream

/** Builds serialized legacy / v0 transactions shaped like Jupiter's, for the pre-sign check tests. */
object TestTx {
    val WALLET_KEY = ByteArray(32) { 7 }
    val OTHER_KEY = ByteArray(32) { 5 }
    val PROGRAM_KEY = ByteArray(32) { 11 }
    val BONK_KEY: ByteArray = Base58.decode(BONK)
    val WSOL_KEY: ByteArray = Base58.decode(PreSignCheck.WSOL_MINT)

    /**
     * @param signers Required signers; the first pays the fee.
     * @param accounts Writable non-signer accounts (e.g. the mint).
     * @param lookupTables Number of address lookup tables (v0 only); each loads two accounts.
     * @param slots Signature slots to write; defaults to one per signer.
     */
    fun build(
        signers: List<ByteArray> = listOf(WALLET_KEY),
        accounts: List<ByteArray> = listOf(BONK_KEY),
        lookupTables: Int = 1,
        versioned: Boolean = true,
        slots: Int = signers.size,
        filled: Set<Int> = emptySet(),
    ): ByteArray {
        val keys = signers + accounts + listOf(PROGRAM_KEY)
        val message = ByteArrayOutputStream().apply {
            if (versioned) write(0x80)
            write(signers.size)
            write(0) // read-only signed
            write(1) // read-only unsigned: the program
            shortVec(keys.size)
            keys.forEach { write(it) }
            write(ByteArray(32) { 1 }) // blockhash
            shortVec(1)
            write(keys.lastIndex) // program id
            val ixAccounts = (0 until keys.size - 1).toList() + if (versioned && lookupTables > 0) listOf(keys.size) else emptyList()
            shortVec(ixAccounts.size)
            ixAccounts.forEach { write(it) }
            shortVec(3)
            write(byteArrayOf(1, 2, 3))
            if (versioned) {
                shortVec(lookupTables)
                repeat(lookupTables) { t ->
                    write(ByteArray(32) { (40 + t).toByte() })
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

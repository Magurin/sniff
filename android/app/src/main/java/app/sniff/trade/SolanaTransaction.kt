package app.sniff.trade

/** Read-only helpers for serialized Solana transactions (legacy and v0). We never re-serialize one. */
object SolanaTransaction {
    const val SIGNATURE_LEN = 64

    /** Number of signature slots and the offset where they start (after the compact-u16 count). */
    fun signatureCount(tx: ByteArray): Pair<Int, Int> {
        var value = 0
        var shift = 0
        var i = 0
        while (true) {
            require(i < tx.size && i < 3) { "Truncated transaction" }
            val b = tx[i].toInt() and 0xff
            value = value or ((b and 0x7f) shl shift)
            i++
            if (b and 0x80 == 0) break
            shift += 7
        }
        return value to i
    }

    /** The message bytes the signatures cover: everything after the signature section. */
    fun messageOf(tx: ByteArray): ByteArray {
        val (count, offset) = signatureCount(tx)
        val start = offset + count * SIGNATURE_LEN
        require(start <= tx.size) { "Truncated transaction" }
        return tx.copyOfRange(start, tx.size)
    }

    /** Signature in slot [index] (the fee payer / taker is slot 0). */
    fun signatureAt(tx: ByteArray, index: Int): ByteArray {
        val (count, offset) = signatureCount(tx)
        require(index in 0 until count) { "No signature slot $index" }
        val start = offset + index * SIGNATURE_LEN
        return tx.copyOfRange(start, start + SIGNATURE_LEN)
    }
}

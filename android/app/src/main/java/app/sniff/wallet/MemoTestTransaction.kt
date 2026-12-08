package app.sniff.wallet

import com.funkatronics.encoders.Base58
import java.io.ByteArrayOutputStream

/**
 * Builds an unsigned legacy transaction with one Memo instruction, for wallet checks only.
 * With a dummy blockhash it can be signed but never lands on chain.
 */
object MemoTestTransaction {
    private const val MEMO_PROGRAM = "MemoSq4gqABAXKb96qnH8TysNcWxMyWCqXgDLGmfcHr"

    fun build(feePayer: ByteArray, memo: String, recentBlockhash: ByteArray = ByteArray(32) { 1 }): ByteArray {
        require(feePayer.size == 32 && recentBlockhash.size == 32)
        val message = ByteArrayOutputStream().apply {
            // Header: 1 required signature, 0 read-only signed, 1 read-only unsigned (the program).
            write(byteArrayOf(1, 0, 1))
            writeCompactU16(2)
            write(feePayer)
            write(Base58.decode(MEMO_PROGRAM))
            write(recentBlockhash)
            writeCompactU16(1) // instructions
            write(1) // program id index
            writeCompactU16(1)
            write(0) // fee payer as signer account
            val data = memo.encodeToByteArray()
            writeCompactU16(data.size)
            write(data)
        }.toByteArray()
        return ByteArrayOutputStream().apply {
            writeCompactU16(1)
            write(ByteArray(64)) // empty signature slot
            write(message)
        }.toByteArray()
    }

    /** The message bytes a signature covers: everything after the signature section. */
    fun messageOf(transaction: ByteArray): ByteArray {
        val count = transaction[0].toInt() // < 128, so one byte
        return transaction.copyOfRange(1 + count * 64, transaction.size)
    }

    private fun ByteArrayOutputStream.writeCompactU16(value: Int) {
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

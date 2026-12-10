package app.sniff.trade

/**
 * A decoded Solana transaction message, legacy or v0. Read-only: we inspect what Jupiter built
 * and never re-serialize it.
 *
 * In a v0 message some accounts come from address lookup tables ([lookups]); their addresses are
 * not in the message, only the table address and indices. [resolveKeys] fills them in from the
 * tables' contents (see [AddressLookupTable]).
 */
class SolanaMessage(
    /** Null for a legacy message, 0 for v0. */
    val version: Int?,
    val numRequiredSignatures: Int,
    val numReadonlySigned: Int,
    val numReadonlyUnsigned: Int,
    /** 32-byte account keys written in the message. The first [numRequiredSignatures] are the signers. */
    val staticKeys: List<ByteArray>,
    val recentBlockhash: ByteArray,
    val instructions: List<Instruction>,
    val lookups: List<LookupTable>,
) {
    class Instruction(val programIdIndex: Int, val accounts: IntArray, val data: ByteArray)

    class LookupTable(val account: ByteArray, val writable: IntArray, val readonly: IntArray)

    /** The account that pays the network fee: always the first signer. */
    val feePayer: ByteArray get() = staticKeys[0]

    val signers: List<ByteArray> get() = staticKeys.subList(0, numRequiredSignatures)

    /** Accounts loaded from lookup tables; their addresses are not visible in the message. */
    val lookupAccountCount: Int get() = lookups.sumOf { it.writable.size + it.readonly.size }

    fun hasStaticKey(key: ByteArray): Boolean = staticKeys.any { it.contentEquals(key) }

    /** Index of [key] among the signers, or -1. */
    fun signerIndex(key: ByteArray): Int = signers.indexOfFirst { it.contentEquals(key) }

    /** Total accounts the message loads: static keys, then every table's writable, then read-only entries. */
    val accountCount: Int get() = staticKeys.size + lookupAccountCount

    /** Whether account [index] (in the full static + lookup order) is loaded writable. */
    fun isWritable(index: Int): Boolean {
        val keyCount = staticKeys.size
        return when {
            index < numRequiredSignatures -> index < numRequiredSignatures - numReadonlySigned
            index < keyCount -> index < keyCount - numReadonlyUnsigned
            else -> index - keyCount < lookups.sumOf { it.writable.size }
        }
    }

    /**
     * Every account address in runtime order: static keys, then the writable entries of each table, then
     * the read-only ones. [tables] maps a table's base58 address to its addresses. Throws
     * [IllegalArgumentException] when a table is missing or an index is past its end.
     */
    fun resolveKeys(tables: Map<String, List<ByteArray>>): List<ByteArray> {
        val writable = mutableListOf<ByteArray>()
        val readonly = mutableListOf<ByteArray>()
        lookups.forEach { t ->
            val name = t.account.toBase58()
            val entries = requireNotNull(tables[name]) { "Lookup table $name not loaded" }
            t.writable.forEach { i -> require(i < entries.size) { "Lookup index out of range" }; writable += entries[i] }
            t.readonly.forEach { i -> require(i < entries.size) { "Lookup index out of range" }; readonly += entries[i] }
        }
        return staticKeys + writable + readonly
    }

    companion object {
        const val KEY_LEN = 32
        private const val VERSION_PREFIX = 0x80

        /**
         * Parses [message] (the bytes after the signature section). Throws [IllegalArgumentException]
         * when the bytes are not one well-formed legacy or v0 message, including trailing bytes.
         */
        fun decode(message: ByteArray): SolanaMessage {
            val r = Reader(message)
            val first = r.u8()
            val version: Int?
            val numRequired: Int
            if (first and VERSION_PREFIX != 0) {
                version = first and 0x7f
                require(version == 0) { "Unsupported message version $version" }
                numRequired = r.u8()
            } else {
                version = null
                numRequired = first
            }
            val numReadonlySigned = r.u8()
            val numReadonlyUnsigned = r.u8()

            val keyCount = r.compactU16()
            val keys = List(keyCount) { r.bytes(KEY_LEN) }
            require(numRequired in 1..keyCount) { "Bad signer count" }
            require(numReadonlySigned < numRequired) { "Fee payer must be writable" }
            require(numReadonlyUnsigned <= keyCount - numRequired) { "Bad read-only count" }
            val blockhash = r.bytes(KEY_LEN)

            val instructions = List(r.compactU16()) {
                val program = r.u8()
                val accounts = IntArray(r.compactU16()) { r.u8() }
                val data = r.bytes(r.compactU16())
                Instruction(program, accounts, data)
            }

            val lookups = if (version == null) {
                emptyList()
            } else {
                List(r.compactU16()) {
                    val account = r.bytes(KEY_LEN)
                    val writable = IntArray(r.compactU16()) { r.u8() }
                    val readonly = IntArray(r.compactU16()) { r.u8() }
                    LookupTable(account, writable, readonly)
                }
            }
            require(r.done) { "Trailing bytes after the message" }

            val total = keyCount + lookups.sumOf { it.writable.size + it.readonly.size }
            require(total <= 256) { "Too many accounts" }
            instructions.forEach { ix ->
                require(ix.programIdIndex < keyCount) { "Program id must be a static key" }
                require(ix.accounts.all { it < total }) { "Account index out of range" }
            }
            return SolanaMessage(version, numRequired, numReadonlySigned, numReadonlyUnsigned, keys, blockhash, instructions, lookups)
        }
    }

    private class Reader(private val bytes: ByteArray) {
        private var pos = 0
        val done: Boolean get() = pos == bytes.size

        fun u8(): Int {
            require(pos < bytes.size) { "Truncated message" }
            return bytes[pos++].toInt() and 0xff
        }

        fun bytes(n: Int): ByteArray {
            require(n >= 0 && pos + n <= bytes.size) { "Truncated message" }
            return bytes.copyOfRange(pos, pos + n).also { pos += n }
        }

        /** Solana's compact-u16 ("shortvec"): 1–3 bytes, 7 bits each, little-endian. */
        fun compactU16(): Int {
            var value = 0
            for (i in 0 until 3) {
                val b = u8()
                value = value or ((b and 0x7f) shl (7 * i))
                if (b and 0x80 == 0) {
                    require(value <= 0xffff) { "compact-u16 overflow" }
                    return value
                }
            }
            throw IllegalArgumentException("compact-u16 too long")
        }
    }
}

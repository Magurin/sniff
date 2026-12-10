package app.sniff.trade

import com.funkatronics.encoders.Base58
import java.math.BigInteger
import java.security.MessageDigest

/** Program ids the pre-sign check knows, with where each was verified. */
object Programs {
    const val SYSTEM = "11111111111111111111111111111111"
    const val COMPUTE_BUDGET = "ComputeBudget111111111111111111111111111111"
    const val TOKEN = "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
    const val TOKEN_2022 = "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb"
    const val ASSOCIATED_TOKEN = "ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL"
    const val MEMO_V1 = "Memo1UhkJRfHyvLMcVucJwxXeuD728EqVDDwQDxFMNo"
    const val MEMO = "MemoSq4gqABAXKb96qnH8TysNcWxMyWCqXgDLGmfcHr"
    const val ADDRESS_LOOKUP_TABLE = "AddressLookupTab1e1111111111111111111111111"

    /** Jupiter aggregator v6: Swap API v2 router `metis` (seen in recorded orders). */
    const val JUPITER_V6 = "JUP6LkbZbjS1jKKwapdHNy74zcZ3tLUZoi5QNyVTaV4"

    /** Jupiter Z (RFQ) order engine: router `jupiterz` (recorded orders; developers.jup.ag RFQ docs). */
    const val JUPITER_ORDER_ENGINE = "61DFfeTKM7trxYcPQCM78bJ794ddZprZpAwAnLiwTpYH"

    /** DFlow aggregator v4: router `dflow` (seen in recorded orders). */
    const val DFLOW = "DF1ow4tspfHX9JwWJsAb9epbkA8hmpSEAtxXy1V27QBH"

    /** OKX DEX router: router `okx` (seen in recorded orders). */
    const val OKX_ROUTER = "proVF4pMXVaYqmy4NjniPh4pqKNfMmsihgd4wdkCX3u"

    /** The swap programs Jupiter's routers call. Their instructions are opaque to us: simulation checks them. */
    val ROUTERS: Map<String, String> = mapOf(
        JUPITER_V6 to "Jupiter",
        JUPITER_ORDER_ENGINE to "Jupiter Z",
        DFLOW to "DFlow",
        OKX_ROUTER to "OKX",
    )

    /** Every program a swap transaction may call at the top level. Anything else is refused. */
    val ALLOWED: Set<String> =
        setOf(SYSTEM, COMPUTE_BUDGET, TOKEN, TOKEN_2022, ASSOCIATED_TOKEN, MEMO_V1, MEMO) + ROUTERS.keys

    val TOKEN_PROGRAMS: Set<String> = setOf(TOKEN, TOKEN_2022)
}

fun ByteArray.toBase58(): String = Base58.encodeToString(this)

/** Program-derived addresses and associated token accounts, as the runtime derives them. */
object Pda {
    private const val MARKER = "ProgramDerivedAddress"

    /** `find_program_address`: the first bump from 255 down whose hash is off the ed25519 curve. */
    fun find(seeds: List<ByteArray>, program: ByteArray): Pair<ByteArray, Int> {
        for (bump in 255 downTo 0) {
            val sha = MessageDigest.getInstance("SHA-256")
            seeds.forEach(sha::update)
            sha.update(bump.toByte())
            sha.update(program)
            sha.update(MARKER.toByteArray())
            val hash = sha.digest()
            if (!Ed25519.isOnCurve(hash)) return hash to bump
        }
        throw IllegalStateException("No program address")
    }

    /** The associated token account of [owner] for [mint] under [tokenProgram]. */
    fun associatedTokenAccount(owner: ByteArray, mint: ByteArray, tokenProgram: ByteArray = Base58.decode(Programs.TOKEN)): ByteArray =
        find(listOf(owner, tokenProgram, mint), Base58.decode(Programs.ASSOCIATED_TOKEN)).first
}

/** Just enough curve25519 to tell whether 32 bytes decompress to a point (what `is_on_curve` does). */
internal object Ed25519 {
    private val P: BigInteger = BigInteger.valueOf(2).pow(255).subtract(BigInteger.valueOf(19))
    private val D: BigInteger = BigInteger.valueOf(-121665).multiply(BigInteger.valueOf(121666).modInverse(P)).mod(P)
    private val LEGENDRE: BigInteger = P.subtract(BigInteger.ONE).shiftRight(1)

    fun isOnCurve(bytes: ByteArray): Boolean {
        require(bytes.size == 32)
        val le = bytes.reversedArray()
        le[0] = (le[0].toInt() and 0x7f).toByte() // clear the x sign bit
        val y = BigInteger(1, le).mod(P)
        val y2 = y.multiply(y).mod(P)
        val u = y2.subtract(BigInteger.ONE).mod(P)
        val v = D.multiply(y2).add(BigInteger.ONE).mod(P)
        val x2 = u.multiply(v.modInverse(P)).mod(P)
        return x2.signum() == 0 || x2.modPow(LEGENDRE, P) == BigInteger.ONE
    }
}

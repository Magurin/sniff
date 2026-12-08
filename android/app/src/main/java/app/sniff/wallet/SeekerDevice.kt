package app.sniff.wallet

import android.os.Build

/**
 * "Running on a Solana Seeker" — for display only (a badge in the wallet card). Whether a vote counts
 * as verified is decided by the backend from the Seeker Genesis Token, never by this flag.
 */
object SeekerDevice {
    val isSeeker: Boolean by lazy { matches(Build.MANUFACTURER, Build.MODEL) }

    fun matches(manufacturer: String?, model: String?): Boolean {
        val m = model.orEmpty().lowercase()
        val maker = manufacturer.orEmpty().lowercase()
        return "seeker" in m || ("solana" in maker && "saga" !in m)
    }
}

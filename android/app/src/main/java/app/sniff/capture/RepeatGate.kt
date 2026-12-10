package app.sniff.capture

/**
 * Lets an address through at most once per pause. Thread-safe.
 * Messengers re-post a notification on every new message, with the old ones still in it;
 * without this the same token would alert again and again.
 *
 * Each key carries its own pause end, so a caller can hold a key briefly while it is being
 * checked ([tryPass] with a short pause) and then set the real pause from the outcome ([mark]):
 * [cooldownMs] after an answer, a short retry pause after a failure.
 */
class RepeatGate(
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxEntries: Int = 500,
) {
    /** Key → time its pause ends. Insertion order = order of the last mark, for eviction. */
    private val pausedUntil = LinkedHashMap<String, Long>()

    /** True if [key] is not paused; then pauses it for [pauseMs] from now. */
    @Synchronized
    fun tryPass(key: String, pauseMs: Long = cooldownMs): Boolean {
        if (isCoolingDown(key)) return false
        put(key, clock() + pauseMs)
        return true
    }

    /** True if [key] is paused, without marking it. */
    @Synchronized
    fun isCoolingDown(key: String): Boolean {
        val until = pausedUntil[key] ?: return false
        return clock() < until
    }

    /** Pauses [key] for [pauseMs] from now, replacing any earlier pause. */
    @Synchronized
    fun mark(key: String, pauseMs: Long = cooldownMs) {
        put(key, clock() + pauseMs)
    }

    private fun put(key: String, until: Long) {
        pausedUntil.remove(key)
        pausedUntil[key] = until
        if (pausedUntil.size > maxEntries) {
            val iterator = pausedUntil.entries.iterator()
            while (pausedUntil.size > maxEntries && iterator.hasNext()) {
                iterator.next()
                iterator.remove()
            }
        }
    }

    companion object {
        const val DEFAULT_COOLDOWN_MS: Long = 10 * 60 * 1000L
    }
}

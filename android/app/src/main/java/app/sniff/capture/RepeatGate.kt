package app.sniff.capture

/**
 * Lets an address through at most once per [cooldownMs]. Thread-safe.
 * Messengers re-post a notification on every new message, with the old ones still in it;
 * without this the same token would alert again and again.
 */
class RepeatGate(
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxEntries: Int = 500,
) {
    private val lastSeen = LinkedHashMap<String, Long>()

    /** True if [key] was not let through in the last [cooldownMs]; marks it as seen now. */
    @Synchronized
    fun tryPass(key: String): Boolean {
        val now = clock()
        val previous = lastSeen[key]
        if (previous != null && now - previous < cooldownMs) return false
        lastSeen.remove(key)
        lastSeen[key] = now
        if (lastSeen.size > maxEntries) {
            val iterator = lastSeen.entries.iterator()
            while (lastSeen.size > maxEntries && iterator.hasNext()) {
                iterator.next()
                iterator.remove()
            }
        }
        return true
    }

    /** True if [key] passed within the cooldown, without marking it. */
    @Synchronized
    fun isCoolingDown(key: String): Boolean {
        val previous = lastSeen[key] ?: return false
        return clock() - previous < cooldownMs
    }

    @Synchronized
    fun mark(key: String) {
        lastSeen.remove(key)
        lastSeen[key] = clock()
    }

    companion object {
        const val DEFAULT_COOLDOWN_MS: Long = 10 * 60 * 1000L
    }
}

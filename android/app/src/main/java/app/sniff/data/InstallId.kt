package app.sniff.data

import android.content.Context
import okhttp3.Interceptor
import okhttp3.Response
import java.util.UUID

/**
 * A random UUID generated once per install, sent as `X-Sniff-Install` (contracts/api.md v1.2) so
 * the Worker can rate-limit per install as well as per IP. It identifies nothing else: it is not
 * derived from the device, the wallet or any account, and it is excluded from backups, so a
 * restored or transferred install gets a new one.
 *
 * [read] and [write] are the storage (SharedPreferences in the app); kept abstract for tests.
 */
class InstallId(
    private val read: () -> String?,
    private val write: (String) -> Unit,
    private val generate: () -> String = { UUID.randomUUID().toString() },
) {
    @Volatile
    private var cached: String? = null

    /** The install id, created and stored on first use. Never throws: storage errors fall back to a per-process id. */
    val value: String
        get() = cached ?: synchronized(this) {
            cached ?: load().also { cached = it }
        }

    private fun load(): String {
        val stored = try {
            read()
        } catch (_: RuntimeException) {
            null
        }
        if (stored != null && isValid(stored)) return stored
        val fresh = generate()
        try {
            write(fresh)
        } catch (_: RuntimeException) {
            // Not persisted: this process still sends a stable id.
        }
        return fresh
    }

    companion object {
        const val HEADER = "X-Sniff-Install"
        private const val PREFS = "sniff_install"
        private const val KEY = "install_id"

        private val UUID_RE = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

        fun isValid(id: String): Boolean = UUID_RE.matches(id)

        /** Backed by a private SharedPreferences file (read lazily, off the main thread by OkHttp). */
        fun of(context: Context): InstallId {
            val app = context.applicationContext
            val prefs by lazy { app.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
            return InstallId(
                read = { prefs.getString(KEY, null) },
                write = { prefs.edit().putString(KEY, it).apply() },
            )
        }
    }
}

/**
 * Adds [InstallId.HEADER] to requests for the Sniff backend only ([apiHost]); the same OkHttp
 * client also talks to Solana RPC and image hosts, which must never see the id.
 */
class InstallIdInterceptor(
    private val apiHost: String,
    private val installId: () -> String?,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!request.url.host.equals(apiHost, ignoreCase = true) || request.header(InstallId.HEADER) != null) {
            return chain.proceed(request)
        }
        val id = try {
            installId()
        } catch (_: RuntimeException) {
            null
        }
        if (id == null) return chain.proceed(request)
        return chain.proceed(request.newBuilder().header(InstallId.HEADER, id).build())
    }
}

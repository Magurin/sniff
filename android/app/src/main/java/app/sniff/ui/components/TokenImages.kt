package app.sniff.ui.components

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateMapOf
import app.sniff.BuildConfig
import app.sniff.SniffApp
import coil3.util.DebugLogger
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/**
 * The image loader for token logos.
 *
 * Coil 3 finds its network fetcher through `ServiceLoader`, which R8 may strip from a minified
 * release build (logos then silently fall back to initials). Registering the OkHttp fetcher by
 * class keeps it in every build type.
 */
object TokenImages {
    @Volatile
    private var loader: ImageLoader? = null

    fun loader(context: Context): ImageLoader =
        loader ?: synchronized(this) { loader ?: build(context.applicationContext).also { loader = it } }

    private fun build(app: Context): ImageLoader {
        // The OkHttp client is built on the first image fetch (on Coil's background threads),
        // not here: the first logo on screen asks for this loader on the main thread.
        val client by lazy {
            val base = (app as? SniffApp)?.let { runCatching { it.container.okHttp }.getOrNull() } ?: OkHttpClient()
            base.newBuilder().build()
        }
        val built = ImageLoader.Builder(app)
            .components {
                add(LogoProxyInterceptor(BuildConfig.API_BASE_URL))
                add(OkHttpNetworkFetcherFactory(callFactory = { client }))
            }
            .crossfade(true)
            .apply { if (BuildConfig.DEBUG) logger(DebugLogger()) }
            .build()
        // Plain AsyncImage calls elsewhere get the same loader.
        SingletonImageLoader.setSafe { built }
        return built
    }
}

/**
 * Loads CoinGecko-hosted logos through the backend's `/img` proxy: the image CDN is unreachable
 * from some networks while the API is not. Other URLs load directly.
 */
internal class LogoProxyInterceptor(private val apiBaseUrl: String) : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val url = chain.request.data as? String ?: return chain.proceed()
        val proxied = proxiedLogoUrl(apiBaseUrl, url) ?: return chain.proceed()
        return chain.withRequest(chain.request.newBuilder().data(proxied).build()).proceed()
    }
}

private val PROXIED_LOGO_HOSTS = setOf("coin-images.coingecko.com", "assets.coingecko.com", "assets.geckoterminal.com")

/** `<api>/img?u=<url>` for CoinGecko image hosts, else null. */
internal fun proxiedLogoUrl(apiBaseUrl: String, url: String): String? {
    val host = runCatching { java.net.URI(url) }.getOrNull()?.takeIf { it.scheme == "https" }?.host ?: return null
    if (host !in PROXIED_LOGO_HOSTS) return null
    return apiBaseUrl.trimEnd('/') + "/img?u=" + java.net.URLEncoder.encode(url, "UTF-8") // the Charset overload needs API 33
}

/**
 * Logo URLs by mint, remembered across launches. History entries carry no image URL, so the
 * home screen fills this from discover and search results and from verdicts it sees.
 * Reads are snapshot state: rows recompose when a logo becomes known.
 *
 * The stored URLs are read and written on a background thread (one disk operation at a time, in
 * call order); stored ones join [known] on the main thread once read.
 */
object TokenLogos {
    private const val PREFS = "token_logos"
    private const val MAX_ENTRIES = 300

    private val known = mutableStateMapOf<String, String>()

    @Volatile
    private var app: Context? = null

    private val disk = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    private fun prefs(app: Context): SharedPreferences = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Starts loading the stored URLs, once; never blocks, safe to call from every composition. */
    fun init(context: Context) {
        if (app != null) return
        val appContext = synchronized(this) {
            if (app != null) return
            context.applicationContext.also { app = it }
        }
        disk.launch {
            val stored = runCatching { prefs(appContext).all }.getOrNull() ?: return@launch
            withContext(Dispatchers.Main.immediate) {
                stored.forEach { (mint, url) -> if (url is String && mint !in known) known[mint] = url }
            }
        }
    }

    fun get(mint: String?): String? = mint?.let { known[it] }

    fun put(mint: String?, url: String?) {
        if (mint.isNullOrBlank() || url.isNullOrBlank() || known[mint] == url) return
        known[mint] = url
        val appContext = app ?: return
        // No order in prefs: past the cap, start over rather than grow without bound.
        val startOver = known.size > MAX_ENTRIES
        disk.launch {
            runCatching {
                val edit = prefs(appContext).edit()
                if (startOver) edit.clear()
                edit.putString(mint, url).apply()
            }
        }
    }
}

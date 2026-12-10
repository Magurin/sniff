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
        val base = (app as? SniffApp)?.let { runCatching { it.container.okHttp }.getOrNull() } ?: OkHttpClient()
        val client = base.newBuilder().build()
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
    return apiBaseUrl.trimEnd('/') + "/img?u=" + java.net.URLEncoder.encode(url, Charsets.UTF_8)
}

/**
 * Logo URLs by mint, remembered across launches. History entries carry no image URL, so the
 * home screen fills this from discover and search results and from verdicts it sees.
 * Reads are snapshot state: rows recompose when a logo becomes known.
 */
object TokenLogos {
    private const val PREFS = "token_logos"
    private const val MAX_ENTRIES = 300

    private val known = mutableStateMapOf<String, String>()

    @Volatile
    private var prefs: SharedPreferences? = null

    /** Loads the stored URLs once; safe to call from every composition. */
    fun init(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs != null) return
            val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            p.all.forEach { (mint, url) -> if (url is String && mint !in known) known[mint] = url }
            prefs = p
        }
    }

    fun get(mint: String?): String? = mint?.let { known[it] }

    fun put(mint: String?, url: String?) {
        if (mint.isNullOrBlank() || url.isNullOrBlank() || known[mint] == url) return
        known[mint] = url
        val p = prefs ?: return
        if (known.size > MAX_ENTRIES) {
            // No order in prefs: start over rather than grow without bound.
            p.edit().clear().putString(mint, url).apply()
        } else {
            p.edit().putString(mint, url).apply()
        }
    }
}

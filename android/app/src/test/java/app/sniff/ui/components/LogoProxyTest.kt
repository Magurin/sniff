package app.sniff.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LogoProxyTest {
    private val api = "https://sniff-worker.sniff-worker.workers.dev"

    @Test fun coinGeckoLogosGoThroughTheProxy() {
        assertEquals(
            "$api/img?u=https%3A%2F%2Fcoin-images.coingecko.com%2Fcoins%2Fimages%2F1%2Flarge%2Fa.png%3F1",
            proxiedLogoUrl("$api/", "https://coin-images.coingecko.com/coins/images/1/large/a.png?1"),
        )
    }

    @Test fun otherHostsAndPlainHttpLoadDirectly() {
        assertNull(proxiedLogoUrl(api, "https://arweave.net/abc"))
        assertNull(proxiedLogoUrl(api, "http://coin-images.coingecko.com/a.png"))
        assertNull(proxiedLogoUrl(api, "not a url"))
    }
}

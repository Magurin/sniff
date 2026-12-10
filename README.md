# Sniff

**TL;DR**
- **What:** a native Android app that turns any Solana token address on your phone into a plain-English verdict (Danger, Caution, No red flags) with the facts behind it.
- **Who:** memecoin traders who get token addresses in Telegram, X and Discord all day and paste each one into a bot or a website to check it.
- **Phone-only:** it catches the address where it lands (a chat notification, the share sheet, a screenshot, selected text, a QR code) and shows the verdict as a heads-up alert or a sheet over the app you are in.
- **CoinGecko depth:** 18 CoinGecko API endpoints (16 on-chain, 2 main-API) feed the verdicts, chart, holders, activity, discover, search, wallet and watchlist.
- **Backtest:** 104 of 110 labelled Solana tokens graded right at both depths; all 42 dead or rugged tokens flagged, no established token called Danger ([details](docs/backtest.md)).

**Check any Solana token address the moment it hits your phone.**

Sniff is a native Android app for the Solana Seeker. A token address that reaches your phone (a chat notification, a shared link or text, a shared screenshot, a text selection, the clipboard, a QR code) becomes an explainable verdict built on CoinGecko on-chain data. From the verdict you can warn your chat with a shareable card, vote on the token by signing a message with your wallet, buy or sell it through Jupiter, or put it on a watchlist that re-checks it in the background.

Built for the Long Tail hackathon, track **Seeker Mobile Apps with CoinGecko Data**.

| Heads-up Danger alert | Verdict sheet: red flags and Warn your chat | Vote: sign a message in your wallet (MWA) | Search ranks the real token first and flags look-alikes |
|---|---|---|---|
| ![Heads-up Danger alert](docs/screenshots/notification-heads-up.png) | ![Verdict sheet: red flags and Warn your chat](docs/screenshots/sheet-danger-actions.png) | ![Vote: the wallet shows the message to sign](docs/screenshots/vote-sign.png) | ![Search ranks the real token first and flags look-alikes](docs/screenshots/search-lookalike.png) |

<sub>Screenshots of the v0.5.2 release APK on the Android emulator, 10 Dec 2026 (UTC), on live data: the alert and sheet are the live demo's pick at that moment, a real token rated Danger; the vote was signed with Solana Mobile's mock MWA wallet.</sub>

**Judge quick test (60 seconds)** — no crypto chats, account or funds needed:

1. Install the APK from the [latest release](https://github.com/Magurin/sniff/releases/latest) and open Sniff.
2. Go through onboarding (four steps, no wallet) and tap **Show me a live check** on the last one.
3. Within seconds a heads-up **Danger · $SYM** alert pops up for a real risky new Solana token (Caution when it finds less; verdicts follow the market), with **Full report** and **Vote**. If the first alert is a quiet "No red flags · $WIF" (the new-token list did not load within 8 seconds, or holds no risky token right now), tap **Next token**: the risky token comes next as soon as one is known.
4. Tap **See why**: the verdict sheet shows the top red flags with their values, why the first one matters, and a link to the rest; on Danger the actions are **Vote scam**, **Warn your chat** and **Buy anyway**.
5. Type `bonk` in the home field: the real Bonk comes first; copies that reuse its ticker or name are labelled **Look-alike of $Bonk**, or **Not the real $Bonk** when their own quick check found no red flags (both in the warning colour).
6. Optional: tap **Vote scam** (on a Caution token or on the alert the button is **Vote**: pick **Scam** in the panel), tap **Connect wallet** and approve (Seeker wallet, Phantom or Solflare; on an emulator, Solana Mobile's mock wallet), then tap the red **Vote scam** and approve the message. A vote is a signed message: no transaction, no SOL needed.

More: [vote counted](docs/screenshots/vote-counted.png) · [shareable verdict card](docs/screenshots/share-card.png) · [token screen, verdict first](docs/screenshots/token-verdict-first.png) · [holders (CoinGecko top holders and 7-day trend)](docs/screenshots/token-holders.png) · [activity: liquidity pulled](docs/screenshots/token-activity.png) · [live demo](docs/screenshots/live-demo.png) · [watchlist](docs/screenshots/watchlist.png) · [home-screen widget](docs/screenshots/widget.png). Sharing a screenshot to Sniff works too: text recognition runs on the phone and an address split over two lines is rejoined. <!-- owner: add a current capture of the shared-screenshot flow here; the old one is in docs/screenshots/archive/ -->

- **APK:** [`sniff-v0.5.3.apk`](https://github.com/Magurin/sniff/releases/download/v0.5.3/sniff-v0.5.3.apk) from the [v0.5.3 GitHub Release](https://github.com/Magurin/sniff/releases/tag/v0.5.3)
- **Demo video:** coming soon (the link will be added here) <!-- owner: replace with the video URL after recording; script in docs/demo-script.md -->
- **Website:** https://magurin.github.io/sniff/ · [Privacy Policy](https://magurin.github.io/sniff/privacy.html) · [Terms of Use](https://magurin.github.io/sniff/terms.html)
- **Backend:** https://sniff-worker.sniff-worker.workers.dev (Cloudflare Worker, used by the release APK)

## Who it is for

Memecoin traders who receive token addresses in Telegram, X and Discord all day and today copy each one into a bot or a website to check it. Sniff checks the address where it arrives, without leaving the chat.

## What it does

**Capture an address from anywhere**

| Path | How |
|---|---|
| Chat notification | `NotificationListenerService` reads notifications only from apps on an allow-list (Telegram, X, Discord, WhatsApp, Signal and common browsers by default; editable in Settings). Work is queued and bounded, and an address that was just checked is paused so a re-posted chat does not alert twice |
| Share text or a link | `ACTION_SEND` `text/plain` → verdict sheet on top of the current app |
| Share a screenshot | `ACTION_SEND` `image/*` → ML Kit text recognition on the device; an address wrapped over two lines is rejoined |
| Select text | `ACTION_PROCESS_TEXT` ("Sniff it" in the text-selection menu) |
| Clipboard | Quick Settings tile "Sniff clipboard", and a chip on the home screen when text was copied in the last 30 minutes |
| Type or paste | Home field: an address is checked, a ticker or name opens search |
| QR code | Scan button on the home screen (CameraX + ML Kit barcode scanning) |

Addresses are extracted on the device ([`TokenExtractor.kt`](android/app/src/main/java/app/sniff/core/extract/TokenExtractor.kt)) from plain base58 mints and pool addresses, and from links of pump.fun, dexscreener.com, birdeye.so, geckoterminal.com, solscan.io, jup.ag, gmgn.ai, photon-sol.tinyastro.io and raydium.io. A link carried inside another link (percent-encoded, as a wallet's in-app browser or a "share to" link writes it) is decoded first. Wallet and transaction links, wSOL/USDC/USDT, system programs and your own wallet are ignored.

**Explainable verdict.** One of `DANGER`, `CAUTION`, `NO_RED_FLAGS`, `UNKNOWN`, with a one-line headline and the facts (signals) behind it; each signal says why it matters to a buyer and names the CoinGecko endpoint it came from. Sniff never calls a token "safe". The verdict comes first on every surface: the hero shows the number of red flags (or, without any, how many checks ran) instead of a score, unless the headline already says it. It is shown as a notification, as a bottom sheet over the current app, and on a token screen that continues with the red flags, passed checks, cost to sell, community votes, price chart, market data, holders and large-trade / liquidity activity. When the full check on the token screen finds more than the quick one, a "Full check found more" pill says so (e.g. "Caution → Danger"); a partial verdict (some checks could not run) never shows it. When the full check does not load, the screen keeps the quick check and says so in a row under the verdict ("Full check didn't load (Can't reach Sniff). Tap to retry"); a tap retries. A token that borrows the name or ticker of a famous Solana token (BONK, JUP, WIF, …) on another mint is called out as **Borrows a famous name** at every depth, also when it swaps in look-alike letters (a Cyrillic О in "BОNK") or digits: a warning while it is new or its pool is thin (main pool under 30 days old or under $50k), a note once it has an old, deep pool. Tokens established in their own right and issuer-backed ones are not flagged.

**Backtest.** 110 labelled Solana tokens in two batches (27 established, 25 young-healthy as a control group, 16 copycats of famous tokens, 34 dead, 8 rugged), graded on recorded CoinGecko data: 104/110 hits at both depths. Five misses are young tokens rated `DANGER`: three for top-10 concentration (82–99 %), one for a 20 % creator stake and one for an FDV 7,033 times its pool liquidity; the sixth is Jupiter USD, an issuer-backed stablecoin that the `borrowed_name` rule deliberately leaves alone. All of it was recorded on 9–10 Dec 2026: see [`docs/backtest.md`](docs/backtest.md) for the method and limitations.

**Alerts you can act on.** `DANGER` and `CAUTION` alerts are heads-up notifications (high-importance channels, one long buzz for Danger, two short for Caution) titled like "Danger · $SYM" and grouped in the shade. Tapping one opens the verdict sheet over the chat; the actions are **Full report** (token screen), **Vote** (vote panel over the chat) and **Mute <app>**. `NO_RED_FLAGS` and `UNKNOWN` stay quiet, and Settings can limit alerts to `DANGER` and `CAUTION`; every check still lands in history. The home screen shows whether chat alerts are on and for which apps.

**Try it without crypto chats.** Onboarding ends with a live check, and "Try a live demo" on the home screen does the same: Sniff makes up a chat message with a real token address (a risky one from "New on Solana" when it can find one) and runs it through the same pipeline as a real notification. The alert arrives in seconds. The risky token leads whenever it is known (a run waits up to 8 seconds for the list), then WIF and BONK take turns. When a check fails for a reason that is not the token's (no connection, rate limit, CoinGecko not answering), **Try again** checks the same token once more.

**Discover and search.** The home screen lists trending tokens and "New on Solana" (pools 1–24 hours old) with verdict badges. Search finds tokens by ticker, name or address and ranks them by what their verdicts find: the CoinGecko-listed token that matches the query exactly comes first, tokens are compared by the liquidity their verdict counts, and copies whose reserve is fake go last. Results that got no verdict of their own show the liquidity a verdict would count (one batched pool-composition call for all of them), so a fake-reserve copy no longer shows the millions its pool claims. A search answers within about 9 seconds even when CoinGecko's pool search is slow (`sol`, `pump`): what is not graded by then shows no badge; that answer is kept for 30 seconds, and the next request after that completes it. A result is labelled "Look-alike of $SYM" when it shares the ticker or name of a CoinGecko-listed token or a much deeper, older one in the same results, or when its verdict finds it borrowing a famous token's name (a copy with no red flags of its own reads "Not the real $SYM" instead, in the same warning colour); a token flagged as a copy never counts as the original.

**Watchlist.** Watch any token from its screen; bought tokens are added automatically. A background job re-checks the whole list about once an hour with one batch request and alerts only when a token gets worse (e.g. "Caution → Danger", or a new red flag such as removed liquidity).

**My wallet.** Tokens in the connected wallet with their value, verdicts for the most valuable ones, risky ones first, the wallet's `.skr` name, and "Watch all risky". Seeker owners see a **Seeker verified** badge (the wallet holds a Seeker Genesis Token) and their **SKR** balance.

**Home-screen widget.** "Sniff watch" shows the watched tokens (or the latest checks), Danger first, then Caution, with their levels and a "worse" marker, straight on the home screen; a row opens the token, **Paste** checks the address in the clipboard. It only reads local data and refreshes after every check and background re-check. ([screenshot](docs/screenshots/widget.png))

**Act from the verdict.**
- **On `DANGER`** the primary action is **Warn your chat** (shares the verdict card), then **Vote scam**, then **Buy anyway**.
- **Vote** "scam" or "legit" by signing a message with your wallet. Free; works with an empty wallet. Votes from Seeker Genesis Token holders are shown first.
- **Buy** with SOL or **SKR** through Jupiter: 0.01 / 0.05 / 0.1 SOL (or 100 / 500 / 1,000 SKR) presets or a custom amount. The quote shows "you get ≈ X, at least Y" (Jupiter's slippage limit), price impact and fee. The app checks the SOL balance first.
- **Sell** 25 / 50 / 100 % or a custom amount of a token the wallet holds, back to SOL, with the same quote and checks.
- **Check before signing.** Before the wallet opens, Sniff decodes Jupiter's transaction, checks every instruction against an allowlist and dry-runs it on Solana (see [How Solana Mobile is used](#how-solana-mobile-is-used)); after signing it checks that the wallet changed nothing but its own signature.
- **Share** the verdict as an image card: level, headline, red-flag count (left out when the headline already states it), top signals, liquidity / sell cost / pool age, when it was checked, the full mint, "Checked with Sniff" and the CoinGecko attribution.

## Install the APK

1. On a Solana Seeker or any Android 8.0+ phone (`minSdk 26`, `arm64-v8a`; the APK also includes `x86_64` for emulators), download [`sniff-v0.5.3.apk`](https://github.com/Magurin/sniff/releases/download/v0.5.3/sniff-v0.5.3.apk).
2. Open it and allow installs from this source when Android asks ("Install unknown apps").
3. Launch Sniff and go through the four onboarding steps:
   - **Welcome** and **what chat alerts do** (what leaves the phone and what does not).
   - **Turn on chat alerts:** "Open settings" to give Sniff notification access, and "Allow notifications" so verdicts can pop up. Share, text selection, the clipboard and paste work without them.
     - On Android 13 or later an APK installed from a browser or file manager cannot get notification access straight away: the "Sniff token alerts" switch is greyed out. Tap it once (Android says "Restricted setting"), then open Settings > Apps > Sniff > three-dot menu (top right) > Allow restricted settings, confirm, go back and turn the switch on. Not needed after `adb install`. The live check, share, paste and search work without it.
   - **Live check:** "Show me a live check" runs the demo; "Skip, go to home" skips it.
4. The wallet is connected when you first vote, buy, sell or open My wallet (Mobile Wallet Adapter: Seeker's built-in wallet, Phantom, Solflare, …). Reading verdicts needs no wallet.

Sniff runs on **Solana mainnet** only. Voting needs no SOL; buying needs SOL for the amount plus network fees.

## How Coingecko API is used

All CoinGecko calls are made by the Sniff backend, a Cloudflare Worker ([`worker/`](worker/)); the API key never ships in the APK. On-chain calls go to `https://pro-api.coingecko.com/api/v3/onchain` ([`worker/src/coingecko/client.ts`](worker/src/coingecko/client.ts)), `/coins/{id}` and `/search` to the main API `https://pro-api.coingecko.com/api/v3` ([`worker/src/verdict/coins.ts`](worker/src/verdict/coins.ts)). One phone request → one Worker request → several parallel CoinGecko calls → one answer.

- **`depth=fast`** (notifications, the bottom sheet, list badges, the watchlist) uses the token and token-info calls, run in parallel, plus the coin record when the verdict needs it. Target: about 1.5 s.
- **`depth=full`** (token screen) grades the same cached snapshot and adds the full-depth facts below. Because both depths read one snapshot, the full level is never below the fast one; full responses carry the fast level as `verdict.fastLevel` (left out when the full level was raised only because a full-depth call failed).
- On the token screen, the Holders section uses `top_holders` + `holders_chart` and the Activity section uses `trades` + `liquidity_events` (Analyst endpoints, on in production).
- An address that is not a token is tried as a pool and resolved to the pool's base token.
- Each on-chain call has a 4 s timeout and one retry on 5xx; main-API calls have a 4 s timeout. CoinGecko's pool search, the one slow endpoint, gets 8 s in all, and a search answers within 9 s of the request with what it has by then. If the token call fails the request fails (or a stale copy is served, see caching). If token info or the coin record fails, the verdict is marked `verdict.partial`, is never `NO_RED_FLAGS` and is cached for 10 s only. If a full-depth call fails, its signals are skipped and the full verdict is marked partial too. Lists and the watchlist show no level for a verdict that is `CAUTION` only because of such a failure.
- Short-lived responses are cached with the Workers Cache API (no KV write quota) plus an in-isolate memory layer ([`worker/src/lib/cache.ts`](worker/src/lib/cache.ts)): verdict 60 s (30 s without pools), chart and holders 300 s, activity 60 s, discover 120 s, search 300 s (30 s for an answer that was cut short), wallet tokens 60 s, coin records and coin searches one day. KV holds only `.skr` names and token decimals, written once. When CoinGecko fails, a cached answer up to one hour past its TTL is served with `"stale": true`. Community vote counts are always read fresh.
- Every CoinGecko call the Worker makes, whatever the route (verdicts, chart, holders, activity, discover, search, wallet tokens, the watchlist batch, Seeker status, swap decimals), counts against one daily budget (`CG_DAILY_BUDGET`, default 15,000 a UTC day, shared per data center through the Cache API); once it is used up those calls are refused and the route answers `UPSTREAM`, a stale copy, or degrades (list badges and UI amounts left empty).
- The Worker rate-limits clients per route class: 60 requests a minute by default; 20 for search, wallet tokens, the watchlist batch, Seeker status (`/v1/seeker/{wallet}`) and full verdicts; 10 for swap quotes; 5 for swap execution; 5 for vote nonces; 300 for logos. The key is the client IP (IPv6 by its /64) plus the optional `X-Sniff-Install` id the app sends, with per-IP ceilings for clients that send one ([`worker/src/lib/ratelimit.ts`](worker/src/lib/ratelimit.ts)).
- The bottom sheet, token screen, lists, watchlist, My wallet and Settings show "Data provided by CoinGecko" with a link; verdict notifications carry "Data: CoinGecko" on the last line of their expanded text, and the home-screen widget in its footer.

Endpoint paths are relative to `/api/v3/onchain`, except the two main-API ones (`/api/v3`). Code paths are relative to the repo root.

| CoinGecko endpoint | When | What Sniff reads | Signals / feature | Code |
|---|---|---|---|---|
| `/networks/solana/tokens/{mint}?include=top_pools&include_composition=true` | every verdict | price, FDV, total reserve, 24 h volume, top pools with reserves, composition, transactions, price changes, creation time | `liquidity`, `fake_liquidity`, `pool_age`, `price_spike`, `price_crash`, `few_sellers`, `sell_pressure`, `fdv_liquidity`, `exit_cost` (price impact of selling $100 / $1,000 against the pool's SOL/USDC side; a pool whose two sides hold under 10 % of its listed reserve is treated as drained), `unique_buyers`; `borrowed_name` (v1.4: name or ticker of a famous Solana token on another mint, from the built-in list in `worker/src/verdict/famous.ts`, no extra call); supply held by the token's own pools (taken out of `top10_share` / `top40_share`); main-pool choice; market block | [`worker/src/verdict/service.ts`](worker/src/verdict/service.ts), [`worker/src/verdict/pools.ts`](worker/src/verdict/pools.ts), [`worker/src/verdict/signals.ts`](worker/src/verdict/signals.ts) |
| `/networks/solana/tokens/{mint}/info` | every verdict; Holders section | `gt_score`, `gt_verified`, `coingecko_coin_id`, holder count and distribution, `mint_authority`, `freeze_authority`, `is_honeypot`, `developer_holding_percentage`, `launchpad_details`, X handle | `mint_authority`, `freeze_authority`, `honeypot`, `top10_share`, `top40_share`, `dev_share`, `gt_score`, `bonding_curve`; Holders section | [`worker/src/verdict/signals.ts`](worker/src/verdict/signals.ts), [`worker/src/routes/token.ts`](worker/src/routes/token.ts) |
| `/coins/{id}` (main API) | a listed token whose main pool is younger than 30 days or that has an active mint or freeze authority; the coin a token may imitate | market-cap rank, categories, X handle, Solana contract | "established" (rank ≤ 1000), issuer-backed categories, `impersonation` details | [`worker/src/verdict/coins.ts`](worker/src/verdict/coins.ts), [`worker/src/verdict/signals.ts`](worker/src/verdict/signals.ts) |
| `/search?query={ticker}` (main API) | full depth, tokens that are not established (fast depth reuses a cached answer) | coins with the same ticker or name and their rank | `impersonation` (same ticker or name as a coin ranked ≤ 500; `danger` when it also uses that coin's X account) | [`worker/src/verdict/service.ts`](worker/src/verdict/service.ts), [`worker/src/verdict/coins.ts`](worker/src/verdict/coins.ts) |
| `/networks/solana/pools/{pool}?include=base_token,quote_token,dex&include_volume_breakdown=true&include_composition=true` | an address that is a pool; full depth when the main pool is a constant-product pool younger than 7 days not created by a launchpad | base token, locked liquidity, 1 h buy/sell volume | resolving a pool address to its token; `lp_unlocked`; volume context in `sell_pressure` | [`worker/src/verdict/service.ts`](worker/src/verdict/service.ts), [`worker/src/verdict/signals.ts`](worker/src/verdict/signals.ts) |
| `/networks/solana/tokens/{mint}/ohlcv/hour?limit=168` | full depth, tokens that are not established (skipped when the hourly chart is cached) | hourly closes of the last 7 days | `drawdown` (fall from the 7-day peak) | [`worker/src/verdict/service.ts`](worker/src/verdict/service.ts) |
| `/networks/solana/pools/{pool}/ohlcv/{minute\|hour\|day}?limit=200&token={mint}` | token screen | OHLCV candles of the main pool, in the token's own price (the deepest listed pool when none is sane) | price chart (`/v1/token/{mint}/chart`) | [`worker/src/routes/token.ts`](worker/src/routes/token.ts) |
| `/networks/solana/pools/{pool}/trades` | Activity section with `CG_ANALYST` off | large trades in the main pool | Activity section | [`worker/src/routes/token.ts`](worker/src/routes/token.ts) |
| `/networks/solana/tokens/{mint}/top_holders?holders=40&include_pnl_details=true` | full depth and Holders section, `CG_ANALYST=1` | holder shares, labels, unrealized PnL | `top_holders_labeled` (context only), `insider_pnl`; Holders section | [`worker/src/verdict/signals.ts`](worker/src/verdict/signals.ts), [`worker/src/routes/token.ts`](worker/src/routes/token.ts) |
| `/networks/solana/tokens/{mint}/holders_chart?days=7` | full depth and Holders section, `CG_ANALYST=1` | holder count over time | `holders_trend`; Holders section | [`worker/src/verdict/signals.ts`](worker/src/verdict/signals.ts), [`worker/src/routes/token.ts`](worker/src/routes/token.ts) |
| `/networks/solana/tokens/{mint}/top_traders?traders=10` | full depth, `CG_ANALYST=1`, tokens that are not established | top traders' balances and buy/sell amounts | `early_traders_exited` | [`worker/src/verdict/signals.ts`](worker/src/verdict/signals.ts) |
| `/networks/solana/tokens/{mint}/trades?trading_period=1d` | full depth and Activity section, `CG_ANALYST=1` | large trades of the last 24 h across pools | `large_sells`; Activity section | [`worker/src/verdict/signals.ts`](worker/src/verdict/signals.ts), [`worker/src/routes/token.ts`](worker/src/routes/token.ts) |
| `/networks/solana/pools/{pool}/liquidity_events` | full depth and Activity section, `CG_ANALYST=1`, PumpSwap and Meteora DAMM v2 pools only | liquidity adds/removes | `liquidity_removed`; Activity section | [`worker/src/verdict/signals.ts`](worker/src/verdict/signals.ts), [`worker/src/routes/token.ts`](worker/src/routes/token.ts) |
| `/networks/solana/trending_pools?include=base_token` | Discover | trending pools and their base tokens | "Trending" (`/v1/discover?list=trending`) | [`worker/src/routes/lists.ts`](worker/src/routes/lists.ts), [`worker/src/lists/items.ts`](worker/src/lists/items.ts) |
| `/pools/megafilter?networks=solana&pool_created_hour_min=1&pool_created_hour_max=24&reserve_in_usd_min=10000&sort=h24_tx_count_desc` | Discover; the live demo's risky token | Solana pools 1–24 h old holding at least $10k, most transactions first | "New on Solana" (`/v1/discover?list=new`); bonding-curve and fake-reserve pools are dropped | [`worker/src/lists/discover.ts`](worker/src/lists/discover.ts) |
| `/networks/solana/new_pools?include=base_token` | when megafilter fails or leaves nothing | newest pools | "New on Solana" fallback | [`worker/src/lists/discover.ts`](worker/src/lists/discover.ts) |
| `/search/pools?query=&network=solana` | Search | pools matching a ticker, name or address | Search ranked by what the verdicts find (the listed exact match first, then the liquidity the verdicts count, fake reserves last); `lookalikeOf` marks (`/v1/search`) | [`worker/src/routes/lists.ts`](worker/src/routes/lists.ts), [`worker/src/lists/search.ts`](worker/src/lists/search.ts) |
| `/networks/solana/tokens/multi/{addresses}?include=top_pools&include_composition=true` | My wallet; watchlist batch; Discover; Search | prices, reserves, pool composition, names and logos of up to 30 tokens per call | My wallet values (`/v1/wallet/{address}/tokens`); watchlist pre-screen (`POST /v1/watch/check`); Discover liquidity (pool lists carry no composition) and the "new" list's fake/emptied-reserve filter; Search liquidity and fake-reserve ranking for results without a verdict | [`worker/src/lists/wallet.ts`](worker/src/lists/wallet.ts), [`worker/src/lists/watch.ts`](worker/src/lists/watch.ts), [`worker/src/lists/items.ts`](worker/src/lists/items.ts), [`worker/src/lists/search.ts`](worker/src/lists/search.ts) |

List items (discover, search, wallet) carry a `fast` verdict level for the top entries, computed with bounded concurrency and the shared verdict cache, within the Workers Free plan's 50 subrequests per request; a graded item shows its verdict's liquidity, so the tile and the token screen agree, and a search result without a verdict shows what a pool-composition pre-screen counts for it. The "new" list leaves out tokens whose reserve is fake or whose pool was emptied. The watchlist batch pre-screens every mint with `tokens/multi` and recomputes a `fast` verdict only for tokens whose reserve or price moved notably, whose last verdict is older than an hour, or that have none (at most 10 per request; the others keep their last known level). Token logos load through the Worker's `/img` proxy (CoinGecko image hosts only, cached a day), because the image CDN is unreachable from some networks.

**How signals become a verdict** ([`worker/src/verdict/engine.ts`](worker/src/verdict/engine.ts); thresholds in `T` in [`worker/src/verdict/signals.ts`](worker/src/verdict/signals.ts)):
- no trading pools → `UNKNOWN`; any `danger` signal → `DANGER`; two or more `warn` → `CAUTION`; otherwise `NO_RED_FLAGS`. An address that is neither a token nor a pool returns `NOT_FOUND`. A full verdict takes the higher of its own level and the fast level; a partial verdict is never `NO_RED_FLAGS`;
- **established** means CoinGecko-listed or GeckoTerminal-verified with a main pool at least 30 days old or a CoinGecko rank within the top 1,000, or a main pool older than 180 days holding at least $1M; wrapped SOL, USDC and USDT, which other tokens are quoted in, always are. For established tokens holder concentration (`top10_share`, `top40_share`), FDV/liquidity, unique buyers, few sellers and the GeckoTerminal score become `info`; `sell_pressure` is only `info` unless the price is falling (≥ 10 % in an hour or ≥ 20 % in six); `exit_cost` is priced across their listed SOL/USD pools and is at most `warn` when liquidity is spread over many pools; price spike, price crash, fake liquidity, impersonation, drawdown and early-trader exits are not graded;
- **liquidity** (`market.liquidityUsd`, the `liquidity` grade, list tiles, FDV/liquidity) is what sellers can draw on: a pool counts at most twice its SOL/USDC side when its composition is known, so stale, drained, lopsided and fake reserves do not count; the main pool is the deepest by that figure; an established token whose pools together hold at least twice its main pool is graded and shown on that total, without fake or stale claims;
- mint and freeze authority become `info` only for issuer-backed tokens: GeckoTerminal-verified, CoinGecko-listed and in a stablecoin, liquid-staking, wrapped or bridged category. Other established, listed and verified tokens with a live mint authority get a `warn`. While CoinGecko's coin record cannot be read for a listed and verified token, its category is unknown, so both authorities are an `info` saying so and the verdict is partial until the record is back. Honeypot, liquidity, liquidity removal, dev share, large sells and pool age are never softened;
- a token that is not established and whose main pool is younger than 24 hours, or whose 24 h rise triggers `price_spike` (a rise of 300 % or more, a warning on tokens that are not established), is at least `CAUTION`;
- the headline is the most severe signal in one sentence, or for `NO_RED_FLAGS` a summary such as "No red flags in 15 checks"; the API's 0–100 score stays inside the band of the level, and the app shows the red-flag count instead.

## How Solana Mobile is used

- **Official template.** The app was started from the Solana Mobile Kotlin Compose Minimal template, created with the Solana Mobile CLI (`npx solana-mobile@latest create`; [`android/package.json`](android/package.json) keeps the template's metadata), and is native Kotlin + Jetpack Compose.
- **Seeker Connect / Mobile Wallet Adapter.** Connect, session restore after a restart and disconnect use `com.solanamobile:seeker-connect` 0.2.0 (MWA under the hood), chain `solana:mainnet` ([`SeekerConnectWalletGateway.kt`](android/app/src/main/java/app/sniff/wallet/SeekerConnectWalletGateway.kt)).
- **Signed votes.** A vote is a message signed with `signMessages`:
  ```
  Sniff vote
  mint: <mint>
  vote: scam|legit
  nonce: <nonce>
  issued: <ISO-8601>
  ```
  The Worker issues a stateless nonce (an HMAC with `NONCE_SECRET`, valid 5 minutes), verifies it and the ed25519 signature, and only then records the nonce as used in D1, so each nonce counts once. One vote per wallet per token ([`worker/src/routes/flags.ts`](worker/src/routes/flags.ts), [`worker/src/flags/nonce.ts`](worker/src/flags/nonce.ts)).
- **Seeker Genesis Token.** The Worker checks whether the voting wallet holds a Seeker Genesis Token (`@solana-mobile/skr-genesis-token` over `SOLANA_RPC_URL`). Such votes are keyed by the Genesis Token mint and counted separately as verified: one device, one vote. The app shows Seeker-verified votes first. If the RPC is unreachable, the vote is stored as unverified.
- **Buying and selling with the wallet.** The Worker requests an order from Jupiter (`/swap/v2/order`; SOL → token to buy, at most 100 SOL; token → SOL to sell). It signs the order's `requestId` with an HMAC bound to the taker wallet and valid for 3 minutes, so `/v1/swap/execute` relays only orders it issued, for the wallet that signs them. Sniff checks the transaction on the phone, the wallet signs it with `signTransactions`, and the Worker submits it to Jupiter `/swap/v2/execute`, waiting up to 55 s ([`worker/src/routes/swap.ts`](worker/src/routes/swap.ts), [`TradeService.kt`](android/app/src/main/java/app/sniff/trade/TradeService.kt)). Token balances for selling come from Solana RPC `getTokenAccountsByOwner`.
- **Trade safety before the wallet opens** ([`TxGuard.kt`](android/app/src/main/java/app/sniff/trade/TxGuard.kt), [`PreSignCheck.kt`](android/app/src/main/java/app/sniff/trade/PreSignCheck.kt), [`SimulationCheck.kt`](android/app/src/main/java/app/sniff/trade/SimulationCheck.kt)):
  - the transaction's address lookup tables are read over RPC (`getMultipleAccounts`); without them it is refused;
  - the wallet must be a signer exactly once, and the order's mints and input amount must be the ones the user picked;
  - every top-level instruction must call an allowlisted program: System, Compute Budget, Token, Token-2022, Associated Token, Memo, Jupiter v6, the Jupiter Z order engine, DFlow v4 or the OKX router;
  - Token instructions may not Approve or SetAuthority, CloseAccount must pay the wallet, and the wallet may not transfer or burn tokens directly; System transfers from the wallet may only fund its own wrapped-SOL account; the network fee is capped at 0.01 SOL;
  - `simulateTransaction` dry-runs it and compares the wallet's balances before and after: a buy may not spend more than the amount plus fees and must deliver at least Jupiter's minimum; a sell may not spend more of the token than chosen and must return at least the minimum SOL; no other balance of the wallet may drop and no token account may change owner, delegate or close authority. When the RPC cannot simulate, the confirm screen says "Basic checks passed; simulation unavailable";
  - after signing, the message must be byte-identical and only the wallet's signature slot may have changed.
- **Lost answers and wallets without `signTransactions`.** If `/execute`'s answer is lost, the app watches the signature with `getSignatureStatuses` until it lands, fails or its blockhash expires ([`Landing.kt`](android/app/src/main/java/app/sniff/trade/Landing.kt)). A wallet that can only sign and send gets the transaction to broadcast itself, for single-signer routes where it pays the fee; Jupiter Z (RFQ) and gasless routes need Jupiter's co-signature at `/execute` and are refused for such wallets.
- **SKR.** Buys can be paid in SKR (`inputMint` = SKR on `/v1/swap/order`); the pre-sign check and the dry run then treat SKR as the input asset (SKR may drop by at most the chosen amount, SOL only by fees and rent). `GET /v1/seeker/{wallet}` returns the wallet's SKR balance priced with CoinGecko ([`worker/src/routes/seeker.ts`](worker/src/routes/seeker.ts)), and SKR is pinned in "Try one" on the home screen.
- **Seeker perks.** Genesis Token holders get the "Seeker verified" badge on My wallet, a "Your vote counts as Seeker-verified" note when voting, and watchlist re-checks every 30 minutes instead of 60.
- **`.skr` names.** My wallet shows the wallet's `.skr` domain via `@solana-mobile/skr-domain` ([`worker/src/solana/names.ts`](worker/src/solana/names.ts)); holdings come from `getTokenAccountsByOwner` for both token programs ([`worker/src/lists/wallet.ts`](worker/src/lists/wallet.ts)).
- **dApp identity.** The wallet's connect dialog shows Sniff's name and icon from [the project site](https://magurin.github.io/sniff/).
- **Phone-only by design.** Capturing addresses from notifications, the share sheet and text selection, the verdict sheet drawn over the app you are in, heads-up alerts with actions, a home-screen widget, background re-checks of a watchlist, on-device text recognition and signing in the phone's wallet only make sense on the phone.
- **dApp Store readiness.** Release APK for `arm64-v8a` (plus `x86_64`), 512×512 icon and 1200×600 banner in [`docs/brand/`](docs/brand/), public [privacy](https://magurin.github.io/sniff/privacy.html) and [terms](https://magurin.github.io/sniff/terms.html) pages, app backups disabled. The listing (texts, reviewer notes, 9:16 screenshots) is in [`publishing/`](publishing/), and [`docs/dapp-store.md`](docs/dapp-store.md) has the submission steps, costs, permission justifications and the manifest review.

## Status / known limitations

Everything below was built and tested without a Seeker or a funded wallet, so it is split three ways: what was run end to end, what is covered by tests only, and what still needs real hardware or real money.

**Verified on the Android emulator** against the production backend (v0.3.0–v0.5.2):
- onboarding ending in a live check; the live demo's heads-up **Danger · $SYM** alert and its Full report / Vote actions;
- the verdict sheet over another app with Warn your chat / Vote scam / Buy anyway; the verdict-first token screen; the shared verdict card;
- search with look-alike labels, a ticker typed on home opening search, the clipboard chip, discover, the watchlist;
- My wallet with a connected (empty) wallet; the home-screen widget, placed from the launcher and refreshing after a live check;
- on the v0.5.2 release APK: connecting Solana Mobile's mock MWA wallet from the verdict sheet, signing the vote message ([wallet prompt](docs/screenshots/vote-sign.png)) and the vote counted by the production backend ([result](docs/screenshots/vote-counted.png)); declining in the wallet shows "Declined in wallet. Nothing was signed.";
- on the v0.1.0–v0.2.0 builds (captures in [`docs/screenshots/archive/`](docs/screenshots/archive/)): a shared screenshot read by on-device OCR and the "Not enough SOL" pre-check before a buy.

**Covered by unit tests on recorded data**, not yet by a run on a device: the trade checks (pre-sign rules, simulation judgement, landing resolution, sign-and-send routing), the watchlist's "got worse" rules, the clipboard Quick Settings tile, and the Seeker badge, SKR row and SKR-paid buy. The verdict engine, which every emulator run above goes through, is also unit-tested and graded by the [110-token backtest](docs/backtest.md). The Worker's 0.5.3 changes (the search deadline and composition pre-screen, the 1-hour crash, graduated pools, settlement assets and the coin-record cap) are covered by unit tests on recorded and hand-built data, the verdict changes also by the backtest re-graded on the recorded answers; the emulator runs above were made before them. What v0.5.3 changed in the app has not been run on an emulator or a device yet: the live demo's rotation and **Try again**, the retry row on the token screen, percent grouping, percent-encoded links, the alert's bullets and the wallet and trade button states are covered by unit tests, and the back-arrow fix and the onboarding hint about restricted settings only by reading the code.

**Not yet verified on a real device or with real funds:**
- **Real Seeker hardware.** All runs so far were on an emulator.
- **A completed Jupiter swap or sell.** The flows up to signing work and are tested against Jupiter's transaction format, but no swap has been sent from a funded wallet, and the sign-and-send fallback has not met a real wallet that lacks `signTransactions`.
- **A vote from a Genesis Token holder.** The Genesis Token check runs in production, and the Seeker status endpoint was checked against a real Genesis-holding wallet, but no vote has been signed by such a wallet, and no wallet holding SKR has paid for a buy.
- **A background watchlist alert on a real deterioration.** No watched token happened to get worse during testing, so the alert has not fired on live data.
- **Scanning a real QR code.** The scanner ([`QrScanActivity.kt`](android/app/src/main/java/app/sniff/capture/QrScanActivity.kt)) opens from the home screen; scanning a real code was not tested on a device.

**Other limitations:**
- Solana mainnet only.
- A verdict summarizes observable data; `NO_RED_FLAGS` is not a guarantee, and it is not investment advice. The backtest covers two days of one market regime, with a 25-young-token control group.
- Notification capture needs notification text: muted chats or hidden previews give Sniff nothing to read. Share, text selection and paste always work.
- Analyst-plan signals need a CoinGecko Analyst key and `CG_ANALYST=1`; without them the app runs on the other signals and the Holders section has no top-holder list or trend.
- Copycats of famous Solana tokens (BONK, JUP, WIF, TRUMP, USDC, SKR, …) are named at every depth by `borrowed_name`, which matches the name or ticker against a built-in list ([`worker/src/verdict/famous.ts`](worker/src/verdict/famous.ts)) with no network call; tokens established by their own standing and issuer-backed ones are left alone. The wider check against all CoinGecko coins ranked ≤ 500 (`impersonation`) runs at full depth; a fast verdict includes it only when a full check of a token with that ticker has already cached the search. Logos are not compared, so a copycat that reuses only a famous token's logo is not caught by name.
- Liquidity-removal events exist only for PumpSwap and Meteora DAMM v2 pools.
- The pre-sign simulation and balance checks use the public Solana RPC, which may rate-limit; then only the static checks run and the confirm screen says so.
- Data may be up to a minute old because of caching (charts and holders up to five minutes), and up to an hour old when served `stale` during a CoinGecko outage.

## Architecture

```
Android app (Kotlin, Compose)                   Cloudflare Worker (TypeScript, Hono)
 capture: notification / share / OCR /            /v1/token/{address}/verdict  ── CoinGecko on-chain + main API
   text selection / tile / clipboard / QR         /v1/token/{mint}/chart|holders|activity
 on-device address extraction       ── address ─▶ /v1/discover, /v1/search, /v1/watch/check
 heads-up alert, sheet, token screen              /v1/wallet/{a}/tokens, /v1/name/{a}  ── Solana RPC
 watchlist + hourly WorkManager re-check          /v1/auth/nonce, /v1/flags  ── Solana RPC (Genesis Token)
 pre-sign check: allowlist, lookup tables,        /v1/swap/order|sell|execute  ── Jupiter Swap API v2
   simulation, landing  ── public Solana RPC      /img logo proxy
 wallet: Seeker Connect (MWA)       ◀─ verdict ── Cache API + memory cache, KV (names, decimals),
                                                  D1 (votes, used nonces), rate-limit buckets
```

The full app ↔ backend contract is in [`contracts/api.md`](contracts/api.md).

## Build from source

### Configuration

[`.env.example`](.env.example) and [`worker/.dev.vars.example`](worker/.dev.vars.example) list the variables, without values; the Worker's non-secret defaults are in [`worker/wrangler.jsonc`](worker/wrangler.jsonc).

| Variable | Where | Purpose |
|---|---|---|
| `COINGECKO_API_KEY` | Worker secret | CoinGecko API key (without it the Worker falls back to the public GeckoTerminal API, for local development only, and skips the main-API lookups) |
| `CG_PLAN` | Worker var | `pro` (default, `pro-api.coingecko.com`) or `demo` (`api.coingecko.com`) |
| `CG_ANALYST` | Worker var | `1` enables Analyst-plan endpoints |
| `CG_DAILY_BUDGET` | Worker var | CoinGecko calls per UTC day before the breaker refuses new ones (default 15000) |
| `SUBREQUEST_LIMIT` | Worker var | subrequests per invocation: 50 on Workers Free (default), 1000 on Paid |
| `NONCE_SECRET` | Worker secret, optional | HMAC key for vote nonces and swap order ids; derived from the CoinGecko key when unset |
| `JUPITER_API_KEY` | Worker secret, optional | Jupiter Swap API key |
| `SOLANA_RPC_URL` | Worker secret, recommended | mainnet RPC for the Genesis Token check, My wallet holdings and Seeker status; public RPCs refuse Workers or block `getTokenAccountsByOwner`, so without it votes are unverified and `/wallet` and `/seeker` return `502` (`UPSTREAM`) |
| `API_BASE_URL` | Android build | URL of the Worker; defaults to the deployed one (see below) |

Secrets go only to `wrangler secret put` and the git-ignored `worker/.dev.vars`. Never commit them.

### Worker

Requirements: Node.js, pnpm, a Cloudflare account. [`worker/wrangler.jsonc`](worker/wrangler.jsonc) holds the KV, D1 and rate-limit bindings of the deployed Worker; for your own account create them (`pnpm exec wrangler kv namespace create CACHE`, `pnpm exec wrangler d1 create sniff-votes`) and replace the ids.

```bash
cd worker
pnpm install
cp .dev.vars.example .dev.vars    # fill in values locally
pnpm test && pnpm typecheck
pnpm db:migrate:local
pnpm dev                          # wrangler dev, http://127.0.0.1:8787

# deploy
pnpm exec wrangler secret put COINGECKO_API_KEY
pnpm exec wrangler secret put NONCE_SECRET      # optional
pnpm exec wrangler secret put SOLANA_RPC_URL    # recommended: My wallet and Seeker status need it
pnpm exec wrangler secret put JUPITER_API_KEY   # optional
pnpm db:migrate:remote
pnpm run deploy
```

`pnpm backtest` re-grades the labelled set in [`docs/backtest.md`](docs/backtest.md) on fresh CoinGecko data.

### Android app

Requirements: JDK 17 or newer, Android SDK with platform 37.

```bash
cd android
./gradlew :app:testDebugUnitTest :app:assembleDebug
# APK: app/build/outputs/apk/debug/
```

Both debug and release builds use the deployed Worker by default. `API_BASE_URL` is a `BuildConfig` field set from Gradle properties: pass `-Psniff.releaseApiBaseUrl=...` or `-Psniff.debugApiBaseUrl=...` (or set them in `gradle.properties`). For a local `wrangler dev`, use `-Psniff.debugApiBaseUrl=http://127.0.0.1:8787` and run `adb reverse tcp:8787 tcp:8787`.

## Privacy

Only the extracted token address leaves the phone when you check a token, together with a random per-install id used only for rate limiting. Notification text and screenshots are processed on the device and are never uploaded or logged. When you vote, your public wallet address, the signed message and the signature are sent to the Sniff backend. With a wallet connected, the app reads your balance of the viewed token from a public Solana RPC; when you buy or sell it also sends it the unsigned transaction to check and simulate; your wallet address and the signed transaction go to the Sniff backend and Jupiter. App data is excluded from Android backups. Details: [Privacy Policy](https://magurin.github.io/sniff/privacy.html).

## Data attribution

Market and on-chain data provided by [CoinGecko](https://www.coingecko.com). Swaps by Jupiter. Sniff is an independent project and is not affiliated with or endorsed by CoinGecko, Solana Mobile or Jupiter.

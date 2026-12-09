# Sniff

**Check any Solana token address the moment it hits your phone.**

Sniff is a native Android app for the Solana Seeker. A token address that reaches your phone (a chat notification, a shared link or text, a shared screenshot, a text selection, a paste, a QR code) becomes an explainable verdict built on CoinGecko on-chain data. From the verdict you can vote on the token by signing a message with your wallet, or buy it with SOL through Jupiter.

Built for the Long Tail hackathon, track **Seeker Mobile Apps with CoinGecko Data**.

| Notification alert | Shared screenshot (OCR) | Token screen | Signed vote |
|---|---|---|---|
| ![Verdict notification from a chat message](docs/screenshots/notification-alert.png) | ![Verdict sheet from a shared screenshot](docs/screenshots/share-screenshot-ocr.png) | ![Token screen with chart](docs/screenshots/token-live-jup.png) | ![Signed vote counted](docs/screenshots/signed-vote.png) |

- **APK:** [`sniff-v0.1.0.apk`](https://github.com/Magurin/sniff/releases/download/v0.1.0/sniff-v0.1.0.apk) from the [latest GitHub Release](https://github.com/Magurin/sniff/releases/latest)
- **Demo video:** coming soon
- **Website:** https://magurin.github.io/sniff/ · [Privacy Policy](https://magurin.github.io/sniff/privacy.html) · [Terms of Use](https://magurin.github.io/sniff/terms.html)
- **Backend:** https://sniff-worker.sniff-worker.workers.dev (Cloudflare Worker, used by the release APK)

## Who it is for

Memecoin traders who receive token addresses in Telegram, X and Discord all day and today copy each one into a bot or a website to check it. Sniff checks the address where it arrives, without leaving the chat.

## What it does

**Capture an address from anywhere**

| Path | How |
|---|---|
| Chat notification | `NotificationListenerService` scans notifications only from apps on an allow-list (Telegram, X, Discord, WhatsApp, Signal and common browsers by default; editable in Settings) and posts a verdict notification |
| Share text or a link | `ACTION_SEND` `text/plain` → verdict sheet on top of the current app |
| Share a screenshot | `ACTION_SEND` `image/*` → ML Kit text recognition on the device; an address wrapped over two lines is rejoined |
| Select text | `ACTION_PROCESS_TEXT` ("Sniff it" in the text-selection menu) |
| Clipboard tile | Quick Settings tile "Sniff clipboard" |
| Paste | Address field on the home screen |
| QR code | Scan button on the home screen (CameraX + ML Kit barcode scanning) |

Addresses are extracted on the device ([`TokenExtractor.kt`](android/app/src/main/java/app/sniff/core/extract/TokenExtractor.kt)) from plain base58 mints and pool addresses, and from links of pump.fun, dexscreener.com, birdeye.so, geckoterminal.com, solscan.io, jup.ag, gmgn.ai, photon-sol.tinyastro.io and raydium.io. Wallet and transaction links, wSOL/USDC/USDT, system programs and your own wallet are ignored.

**Explainable verdict.** One of `DANGER`, `CAUTION`, `NO_RED_FLAGS`, `UNKNOWN`, with a one-line headline and the list of facts (signals) behind it; each signal names the CoinGecko endpoint it came from. Sniff never calls a token "safe". The verdict is shown as a notification, as a bottom sheet over the current app, and on a full token screen with price chart, holders and large-trade / liquidity activity.

**Act from the verdict.**
- **Vote** "scam" or "legit" by signing a message with your wallet. Free; works with an empty wallet.
- **Buy** with SOL through Jupiter: 0.01 / 0.05 / 0.1 SOL presets or a custom amount. The app checks the SOL balance first and reports "Not enough SOL" before asking the wallet to sign.

## Install the APK

1. On a Solana Seeker or any Android 8.0+ phone (`minSdk 26`, `arm64-v8a`; the APK also includes `x86_64` for emulators), download [`sniff-v0.1.0.apk`](https://github.com/Magurin/sniff/releases/download/v0.1.0/sniff-v0.1.0.apk).
2. Open it and allow installs from this source when Android asks ("Install unknown apps").
3. Launch Sniff and go through onboarding:
   - **Notification access:** tap "Open settings" and enable Sniff, otherwise chat notifications are not checked. Share, text selection, the clipboard tile and paste work without it.
   - **Wallet (optional):** connect a Mobile Wallet Adapter wallet (Seeker's built-in wallet, Phantom, Solflare, …). Reading verdicts needs no wallet; voting and buying do.

Sniff runs on **Solana mainnet** only. Voting needs no SOL; buying needs SOL for the amount plus network fees.

## How Coingecko API is used

All CoinGecko calls are made by the Sniff backend, a Cloudflare Worker ([`worker/`](worker/)); the API key never ships in the APK. Base URL `https://pro-api.coingecko.com/api/v3/onchain`, network `solana` ([`worker/src/coingecko/client.ts`](worker/src/coingecko/client.ts)). One phone request → one Worker request → several parallel CoinGecko calls → one verdict.

- **`depth=fast`** (notifications and the bottom sheet) uses only the token and token-info calls, run in parallel. Target: about 1.5 s end to end.
- **`depth=full`** (token screen) adds the main pool's details and, with `CG_ANALYST=1`, the Analyst-plan endpoints. Without the flag, `full` runs on the any-plan endpoints only.
- An address that is not a token is tried as a pool and resolved to the pool's base token.
- Each call has a 4 s timeout and one retry on 5xx. If one endpoint fails, its signals are skipped and the verdict is still returned.
- Responses are cached in Workers KV (plus an in-isolate memory layer): verdict 60 s (30 s when no pools), chart and holders 300 s, activity 60 s, not-found 30 s ([`worker/src/lib/cache.ts`](worker/src/lib/cache.ts)). Community vote counts are always read fresh.
- The Worker rate-limits clients to 60 requests per minute per IP.
- The bottom sheet, token screen and Settings show "Data provided by CoinGecko" with a link; verdict notifications carry "Data: CoinGecko".

Paths below are relative to `/onchain/networks/solana`. Code paths are relative to the repo root.

| CoinGecko endpoint | Plan | What Sniff reads | Signals / feature | Code |
|---|---|---|---|---|
| `/tokens/{mint}?include=top_pools&include_composition=true` | any | price, FDV, total reserve, 24 h volume, top pools with reserves, composition, creation time, transactions | `liquidity`, `pool_age`, `fdv_liquidity`, `sell_pressure`, `exit_cost` (price impact of selling $100 / $1,000), `unique_buyers`; market block; main-pool choice | [`worker/src/verdict/service.ts`](worker/src/verdict/service.ts), [`worker/src/verdict/pools.ts`](worker/src/verdict/pools.ts), [`worker/src/verdict/signals.ts`](worker/src/verdict/signals.ts) |
| `/tokens/{mint}/info` | any | `gt_score`, `gt_verified`, `coingecko_coin_id`, holder count and distribution, `mint_authority`, `freeze_authority`, `is_honeypot`, `developer_holding_percentage`, `launchpad_details` | `mint_authority`, `freeze_authority`, `honeypot`, `top10_share`, `dev_share`, `gt_score`, `launchpad`; holders tab | [`worker/src/verdict/signals.ts`](worker/src/verdict/signals.ts), [`worker/src/routes/token.ts`](worker/src/routes/token.ts) |
| `/pools/{pool}?include=base_token,quote_token,dex&include_volume_breakdown=true&include_composition=true` | any | base token, 1 h buy/sell volume, transactions and buyers | resolving a pool address to its token; `sell_pressure` and `unique_buyers` at full depth | [`worker/src/verdict/service.ts`](worker/src/verdict/service.ts) |
| `/pools/{pool}/ohlcv/{minute\|hour\|day}?limit=200` | any | OHLCV candles of the main pool | price chart (`/v1/token/{mint}/chart`) | [`worker/src/routes/token.ts`](worker/src/routes/token.ts) |
| `/pools/{pool}/trades` | any | large trades in the main pool | activity tab when the Analyst plan is off | [`worker/src/routes/token.ts`](worker/src/routes/token.ts) |
| `/tokens/{mint}/top_holders?holders=40&include_pnl_details=true` | Analyst | holder shares, labels, unrealized PnL | `top_holders_labeled`, `insider_pnl`, re-grading `top10_share` without pools and exchanges; holders tab | [`worker/src/verdict/signals.ts`](worker/src/verdict/signals.ts), [`worker/src/routes/token.ts`](worker/src/routes/token.ts) |
| `/tokens/{mint}/holders_chart?days=7` | Analyst | holder count over time | `holders_trend`; holders tab | [`worker/src/verdict/signals.ts`](worker/src/verdict/signals.ts), [`worker/src/routes/token.ts`](worker/src/routes/token.ts) |
| `/tokens/{mint}/top_traders?traders=10` | Analyst | top traders' balances and buy/sell amounts | `early_traders_exited` | [`worker/src/verdict/signals.ts`](worker/src/verdict/signals.ts) |
| `/tokens/{mint}/trades?trading_period=1d` | Analyst | large trades of the last 24 h across pools | `large_sells`; activity tab | [`worker/src/verdict/signals.ts`](worker/src/verdict/signals.ts), [`worker/src/routes/token.ts`](worker/src/routes/token.ts) |
| `/pools/{pool}/liquidity_events` | Analyst | liquidity adds/removes (PumpSwap and Meteora DAMM v2 pools only) | `liquidity_removed`; activity tab | [`worker/src/verdict/signals.ts`](worker/src/verdict/signals.ts), [`worker/src/routes/token.ts`](worker/src/routes/token.ts) |

All requests go through [`worker/src/coingecko/client.ts`](worker/src/coingecko/client.ts).

**How signals become a verdict** ([`worker/src/verdict/engine.ts`](worker/src/verdict/engine.ts); thresholds in `T` in [`worker/src/verdict/signals.ts`](worker/src/verdict/signals.ts)):
- no trading pools → `UNKNOWN`; any `danger` signal → `DANGER`; two or more `warn` → `CAUTION`; otherwise `NO_RED_FLAGS`. An address that is neither a token nor a pool returns `NOT_FOUND`;
- for tokens with `gt_verified` or a CoinGecko coin id, authority, FDV/liquidity and unique-buyer signals are capped at `info` and top-10 concentration at `warn` (USDC legitimately keeps its authorities);
- the headline is the most severe signal in one sentence; a 0–100 score stays inside the band of the level.

## How Solana Mobile is used

- **Official template.** The app started from the Solana Mobile Kotlin Compose Minimal template and is native Kotlin + Jetpack Compose.
- **Seeker Connect / Mobile Wallet Adapter.** Connect, session restore after a restart and disconnect use `com.solanamobile:seeker-connect` 0.2.0 (MWA under the hood), chain `solana:mainnet` ([`SeekerConnectWalletGateway.kt`](android/app/src/main/java/app/sniff/wallet/SeekerConnectWalletGateway.kt)).
- **Signed votes.** A vote is a message signed with `signMessages`:
  ```
  Sniff vote
  mint: <mint>
  vote: scam|legit
  nonce: <nonce>
  issued: <ISO-8601>
  ```
  The Worker issues a single-use nonce (5 min, stored in D1), verifies the ed25519 signature and stores one vote per wallet per token ([`worker/src/routes/flags.ts`](worker/src/routes/flags.ts)).
- **Seeker Genesis Token.** The Worker checks whether the voting wallet holds a Seeker Genesis Token (`@solana-mobile/skr-genesis-token` over `SOLANA_RPC_URL`). Such votes are keyed by the Genesis Token mint and counted separately as verified: one device, one vote. If the RPC is unreachable, the vote is stored as unverified.
- **Buying with the wallet.** The Worker requests an order from Jupiter (`/swap/v2/order`, input SOL), the wallet signs it with `signTransactions` (not sign-and-send), and the Worker submits it to Jupiter `/swap/v2/execute` ([`worker/src/routes/swap.ts`](worker/src/routes/swap.ts), [`TradeService.kt`](android/app/src/main/java/app/sniff/trade/TradeService.kt)).
- **Phone-only by design.** Capturing addresses from notifications, the share sheet and text selection, the verdict sheet drawn over the app you are in, on-device text recognition and signing in the phone's wallet only make sense on the phone.
- **dApp Store readiness.** Release APK for `arm64-v8a` (plus `x86_64`), 512×512 icon and 1200×600 banner in [`docs/brand/`](docs/brand/), public [privacy](https://magurin.github.io/sniff/privacy.html) and [terms](https://magurin.github.io/sniff/terms.html) pages.

## Status / known limitations

Verified end to end on an Android emulator against the production backend: notification alert from a chat message, shared screenshot → OCR → verdict sheet, shared dexscreener link → verdict sheet with Details / Flag / Buy, signed vote counted, token screen with chart, and the "Not enough SOL" pre-check for an empty wallet.

Not verified yet:
- **A completed Jupiter swap.** The flow up to signing is built and tested, but no swap has been executed from a funded wallet.
- **A vote from a real Seeker.** The Genesis Token check runs in production against a Solana RPC and recognises real holders, but no vote has been signed by a wallet that actually holds a Genesis Token.
- **Clipboard tile** is covered by unit tests only, not exercised on a device.
- **QR scanner** ([`QrScanActivity.kt`](android/app/src/main/java/app/sniff/capture/QrScanActivity.kt)) opens from the home screen; scanning a real code was not tested on a device.
- **Real Seeker hardware.** All testing so far was on an emulator.

Other limitations:
- Solana mainnet only.
- A verdict summarizes observable data; `NO_RED_FLAGS` is not a guarantee, and it is not investment advice.
- Notification capture needs notification text: muted chats or hidden previews give Sniff nothing to read. Share, text selection and paste always work.
- Analyst-plan signals need a CoinGecko Analyst key and `CG_ANALYST=1`; without them the app runs on the any-plan signals and the holders tab has no top-holder list or trend.
- Liquidity-removal events exist only for PumpSwap and Meteora DAMM v2 pools.
- Data may be up to a minute old because of caching (charts and holders up to five minutes).

## Architecture

```
Android app (Kotlin, Compose)                  Cloudflare Worker (TypeScript, Hono)
 capture: notification / share / OCR /           /v1/token/{address}/verdict  ── CoinGecko on-chain API
   text selection / tile / paste                 /v1/token/{mint}/chart|holders|activity
 on-device address extraction      ── address ──▶ /v1/auth/nonce, /v1/flags     ── Solana RPC (Genesis Token)
 verdict notification, sheet, token screen       /v1/swap/order|execute        ── Jupiter Swap API v2
 wallet: Seeker Connect (MWA)      ◀─ verdict ── KV cache, D1 votes + nonces, per-IP rate limit
```

The full app ↔ backend contract is in [`contracts/api.md`](contracts/api.md).

## Build from source

### Configuration

[`.env.example`](.env.example) lists every variable, without values:

| Variable | Where | Purpose |
|---|---|---|
| `COINGECKO_API_KEY` | Worker secret | CoinGecko API key (without it the Worker falls back to the public GeckoTerminal API, for local development only) |
| `CG_PLAN` | Worker var | `pro` (default, `pro-api.coingecko.com`) or `demo` (`api.coingecko.com`) |
| `CG_ANALYST` | Worker var | `1` enables Analyst-plan endpoints |
| `JUPITER_API_KEY` | Worker secret, optional | Jupiter Swap API key |
| `SOLANA_RPC_URL` | Worker secret, optional | mainnet RPC for the Genesis Token check; without it votes are unverified |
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
pnpm exec wrangler secret put SOLANA_RPC_URL    # optional
pnpm exec wrangler secret put JUPITER_API_KEY   # optional
pnpm db:migrate:remote
pnpm run deploy
```

### Android app

Requirements: JDK 17 or newer, Android SDK with platform 37.

```bash
cd android
./gradlew :app:testDebugUnitTest :app:assembleDebug
# APK: app/build/outputs/apk/debug/
```

Both debug and release builds use the deployed Worker by default. `API_BASE_URL` is a `BuildConfig` field set from Gradle properties: pass `-Psniff.releaseApiBaseUrl=...` or `-Psniff.debugApiBaseUrl=...` (or set them in `gradle.properties`). For a local `wrangler dev`, use `-Psniff.debugApiBaseUrl=http://127.0.0.1:8787` and run `adb reverse tcp:8787 tcp:8787`.

## Privacy

Only the extracted token address leaves the phone when you check a token. Notification text and screenshots are processed on the device and are never uploaded or logged. When you vote, your public wallet address, the signed message and the signature are sent to the Sniff backend. When you buy, the app reads your SOL balance from a public Solana RPC, and your wallet address and the signed transaction go to the Sniff backend and Jupiter. Details: [Privacy Policy](https://magurin.github.io/sniff/privacy.html).

## Data attribution

Market and on-chain data provided by [CoinGecko](https://www.coingecko.com). Swaps by Jupiter. Sniff is an independent project and is not affiliated with or endorsed by CoinGecko, Solana Mobile or Jupiter.

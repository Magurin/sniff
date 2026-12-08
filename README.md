<!--
  Submission README skeleton (stream S).
  Every statement marked `TODO: verify` must be checked against the code before submission:
  keep it only if it is in the code and works; otherwise rewrite or delete it.
  Do not add claims that are not in the code (hackathon rule: declared integrations must exist).
-->

# Sniff

**Check any Solana token address the moment it hits your phone.**

Sniff is a native Android app for the Solana Seeker. A token address that lands on your phone (a Telegram notification, a share from another app, a screenshot, a paste) turns into an explainable verdict built on CoinGecko on-chain data in a second or two. From the verdict you can vote on the token with a wallet signature (Seeker Genesis Token holders are counted separately) or buy it with SOL through Jupiter.

Built for the Long Tail hackathon, track **Seeker Mobile Apps with CoinGecko Data**.

<!-- TODO: verify — add 2–4 screenshots from docs/screenshots/ (verdict sheet over a chat, token screen, notification, vote/buy) -->
| Verdict over a chat | Token screen | Notification | Wallet |
|---|---|---|---|
| ![Verdict sheet](docs/screenshots/TODO-sheet.png) | ![Token screen](docs/screenshots/TODO-token.png) | ![Notification](docs/screenshots/TODO-notification.png) | ![Vote or buy](docs/screenshots/TODO-wallet.png) |

- **Demo video (≤ 3 min):** TODO-video-url
- **APK:** TODO-release-url (GitHub Release)
- **Website:** TODO-pages-url · [Privacy Policy](docs/privacy.html) · [Terms of Use](docs/terms.html)

## Who it is for

Memecoin traders who receive token addresses in Telegram, X and Discord all day and today copy each one into a bot or a website to check it. Sniff checks the address where it arrives, without leaving the chat.

## What it does

**Capture an address from anywhere** <!-- TODO: verify each path against the shipped code -->

| Path | How |
|---|---|
| Incoming messenger notification | `NotificationListenerService`, only for apps you pick, optional |
| Share menu (text or link) | `ACTION_SEND` `text/plain` → verdict sheet on top of the current app |
| Paste | Clipboard / input field in the app |
| Screenshot <!-- TODO: verify (P1) --> | `ACTION_SEND` `image/*` → ML Kit text recognition on the device |

Addresses are extracted on the device from plain base58 mints and from links (pump.fun, DEX screeners, explorers, jup.ag and others). <!-- TODO: verify the final list of supported link hosts -->

**Explainable verdict.** One of `DANGER`, `CAUTION`, `NO_RED_FLAGS`, `UNKNOWN`, with a one-line headline and the list of facts (signals) behind it, each tied to the CoinGecko endpoint it came from. Sniff never calls a token "safe". Shown as a notification, a bottom sheet over the current app, and a full token screen with chart, holders and activity. <!-- TODO: verify -->

**Act from the verdict.**
- **Vote** "scam" or "legit" by signing a message with your wallet: free, works with an empty wallet. <!-- TODO: verify -->
- **Buy** with SOL through Jupiter (0.01 / 0.05 / 0.1 SOL or custom). <!-- TODO: verify -->

## Install the APK

<!-- TODO: verify after the GitHub Release exists -->
1. On a Solana Seeker or any Android 8.0+ phone (`minSdk 26`) with a Mobile Wallet Adapter wallet, download `TODO-apk-name.apk` from the [latest release](TODO-release-url).
2. Open it and allow installs from this source when Android asks.
3. Launch Sniff, connect your wallet, and optionally grant notification access.

Sniff runs on **Solana mainnet** only: CoinGecko on-chain data and Jupiter swaps exist there. Voting needs no SOL; buying needs a small SOL balance.

## How Coingecko API is used

All CoinGecko calls are made by the Sniff backend (a Cloudflare Worker); the API key never ships in the APK. Base URL `https://pro-api.coingecko.com/api/v3`, network `solana`. One phone request → one Worker request → several parallel CoinGecko calls → one verdict.

- **`depth=fast`** (notifications and the bottom sheet) uses the token and token-info calls only, targeting ≤ 1.5 s. <!-- TODO: verify measured latency -->
- **`depth=full`** (token screen) adds the Analyst-plan endpoints, switched on with `CG_ANALYST=1`. Without it, `full` falls back to the base signals.
- If one endpoint fails, its signals are skipped; the verdict is still returned.
- Responses are cached in Workers KV: verdict 60 s, chart / holders 300 s, activity 60 s, not-found 30 s. <!-- TODO: verify -->
- Every screen and notification that shows this data carries "Data provided by CoinGecko". <!-- TODO: verify -->

Paths below are relative to `/onchain/networks/solana` unless shown in full.

<!-- TODO: verify — fill the "Code" column with real file paths, and delete rows that are not implemented -->
| CoinGecko endpoint | Plan | What Sniff reads | Signals / feature | Code |
|---|---|---|---|---|
| `/tokens/{mint}?include=top_pools&include_composition=true` | any | price, FDV, total liquidity, top pools with reserves, composition and trades by window | `liquidity`, `pool_age`, `fdv_liquidity`, `sell_pressure`, `exit_cost` (cost to sell $100 / $1000), `unique_buyers`; market block | TODO |
| `/tokens/{mint}/info` | any | `gt_score`, `gt_verified`, holder count and distribution, `mint_authority`, `freeze_authority`, `is_honeypot`, `developer_holding_percentage`, `launchpad_details` | `mint_authority`, `freeze_authority`, `honeypot`, `top10_share`, `dev_share`, `gt_score`, `launchpad` | TODO |
| `/pools/{pool}?include_volume_breakdown=true` | any | reserve, pool creation time, transactions, buy/sell volume, locked liquidity | resolving a pool address to its base token; pool details | TODO |
| `/pools/{pool}/ohlcv/{timeframe}` | any | OHLCV candles | price chart (`/v1/token/{mint}/chart`) | TODO |
| `/tokens/{mint}/top_holders?holders=40` | Analyst | holder shares, labels, unrealized PnL | `top_holders_labeled`, `insider_pnl`; holders tab | TODO |
| `/tokens/{mint}/holders_chart?days=7` | Analyst | holder count over time | `holders_trend`; holders tab | TODO |
| `/tokens/{mint}/top_traders` | Analyst | early traders' positions | `early_traders_exited` | TODO |
| `/tokens/{mint}/trades` | Analyst | trades of the last 24 h | `large_sells`; activity tab | TODO |
| `/pools/{pool}/liquidity_events` | Analyst | liquidity adds/removes (PumpSwap and Meteora DAMM v2 only) | `liquidity_removed`; activity tab | TODO |
| `/api/v3/onchain/search/pools?query=&network=solana` | any | pool search | address turned out to be a pool; ticker search <!-- TODO: verify, ticker search is P2 --> | TODO |

**How signals become a verdict** (starting thresholds; final values in TODO-code-path): <!-- TODO: verify thresholds after calibration -->
- any `danger` signal → `DANGER`; two or more `warn` → `CAUTION`; otherwise `NO_RED_FLAGS`; no pools or unknown token → `UNKNOWN`;
- for tokens with `gt_verified` or a CoinGecko coin id, authority signals are downgraded to `info` (USDC legitimately keeps its authorities);
- the headline is the most severe signal in one sentence.

## How Solana Mobile is used

<!-- TODO: verify every bullet against the code -->
- **Official template.** The app started from the Solana Mobile `kotlin-compose-minimal` template (`npx solana-mobile@latest create`) and is native Kotlin + Jetpack Compose.
- **Seeker Connect / Mobile Wallet Adapter.** Connect, session restore after restart, and disconnect use `com.solanamobile:seeker-connect`. <!-- TODO: verify whether a classic MWA (`mobile-wallet-adapter-clientlib-ktx`) path also ships -->
- **Signed votes.** A vote is a message signed with `signMessages`:
  ```
  Sniff vote
  mint: <mint>
  vote: scam|legit
  nonce: <nonce>
  issued: <ISO-8601>
  ```
  The Worker issues a single-use nonce (5 min), verifies the ed25519 signature and stores one vote per wallet per token.
- **Seeker Genesis Token.** The Worker checks whether the voting wallet holds a Seeker Genesis Token (`@solana-mobile/skr-genesis-token`). Such votes are keyed by the Genesis Token mint and counted separately as verified: one device, one vote.
- **Buying with the wallet.** The Worker requests an order from Jupiter (`/swap/v2/order`), the wallet signs the transaction with `signTransactions` (not sign-and-send), and the Worker submits it to Jupiter `/swap/v2/execute`.
- **Phone-only by design.** Capturing addresses from notifications and the share sheet, the verdict sheet drawn over the chat you are in, on-device text recognition, and signing in Seed Vault only make sense on the phone.
- **dApp Store readiness.** Release APK for `arm64-v8a`, 512×512 icon and 1200×600 banner in [`docs/brand/`](docs/brand/), public [privacy](docs/privacy.html) and [terms](docs/terms.html) pages.

## Architecture

```
Android app (Kotlin, Compose)                  Cloudflare Worker (TypeScript, Hono)
 capture: notification / share / paste           /v1/token/{address}/verdict  ── CoinGecko on-chain API
 on-device address extraction      ── address ──▶ /v1/token/{mint}/chart|holders|activity
 verdict sheet, token screen                     /v1/auth/nonce, /v1/flags     ── Solana RPC (Genesis Token)
 wallet: Seeker Connect / MWA      ◀─ verdict ── /v1/swap/order|execute        ── Jupiter Swap API
                                                 KV cache + nonces, D1 votes
```

The full app ↔ backend contract is in [`contracts/api.md`](contracts/api.md).

## Build from source

### Configuration

[`.env.example`](.env.example) lists every variable, without values:

| Variable | Where | Purpose |
|---|---|---|
| `COINGECKO_API_KEY` | Worker secret | CoinGecko API key |
| `CG_ANALYST` | Worker var | `1` enables Analyst-plan endpoints |
| `JUPITER_API_KEY` | Worker secret, optional | Jupiter Swap API key |
| `SOLANA_RPC_URL` | Worker secret | mainnet RPC for the Genesis Token check |
| `API_BASE_URL` | Android build | URL of the deployed Worker |

Secrets go only to `wrangler secret put` and the git-ignored `worker/.dev.vars`. Never commit them.

### Worker

<!-- TODO: verify commands, script names and KV/D1 setup against worker/package.json and wrangler.jsonc -->
Requirements: Node.js, pnpm, a Cloudflare account.

```bash
cd worker
pnpm install
cp .dev.vars.example .dev.vars   # fill in values locally
pnpm test && pnpm typecheck
pnpm wrangler dev                 # http://localhost:8787 (http://10.0.2.2:8787 from the emulator)

# deploy
pnpm wrangler secret put COINGECKO_API_KEY
pnpm wrangler secret put SOLANA_RPC_URL
pnpm wrangler secret put JUPITER_API_KEY   # optional
pnpm wrangler deploy
```

### Android app

<!-- TODO: verify how API_BASE_URL is passed to the build (gradle property, local.properties, BuildConfig) -->
Requirements: JDK 21, Android SDK with platform 37.

```bash
cd android
./gradlew :app:testDebugUnitTest :app:assembleDebug
# APK: app/build/outputs/apk/debug/
```

## Privacy

Only the extracted token address leaves the phone when you check a token. Notification text and screenshots are processed on the device and are never uploaded or logged. Your public wallet address and signature are sent when you vote; your wallet address and signed transaction are sent when you buy. Details: [Privacy Policy](docs/privacy.html).

## Limitations

<!-- TODO: verify and update with what actually shipped -->
- Solana mainnet only.
- A verdict summarizes observable data; `NO_RED_FLAGS` is not a guarantee, and it is not investment advice.
- Notification capture needs notification text: muted chats or hidden previews give Sniff nothing to read. Share and paste always work.
- Analyst-plan signals need a CoinGecko Analyst key; without `CG_ANALYST=1` the app runs on the base signals.
- Liquidity-removal events are available only for PumpSwap and Meteora DAMM v2 pools.
- Data may be up to a minute old because of caching.
- Buying needs a funded wallet; with an empty wallet the app reports insufficient SOL.

## Data attribution

Market and on-chain data provided by [CoinGecko](https://www.coingecko.com). Swaps by Jupiter. Sniff is an independent project and is not affiliated with or endorsed by CoinGecko, Solana Mobile or Jupiter.

## License

<!-- TODO: choose a license -->
TODO-license

# Sniff API contract v1.4

Changes are additive; clients must tolerate unknown fields, signal ids and enum values.

Base URL: `https://<worker>.workers.dev` (dev: `http://127.0.0.1:8787` from the Android emulator after `adb reverse tcp:8787 tcp:8787`).
All responses are JSON, UTF-8. All numeric money/percent values are **strings** (decimal), to avoid float loss. Timestamps are ISO-8601 UTC.
Network: Solana mainnet only.

## Errors

Any non-2xx response has this body:

```json
{ "error": { "code": "NOT_FOUND", "message": "human readable, English" } }
```

| code | HTTP | meaning |
|---|---|---|
| `BAD_REQUEST` | 400 | malformed address or params |
| `NOT_FOUND` | 404 | address is neither a known token nor a pool |
| `RATE_LIMITED` | 429 | client exceeded per-IP limit; header `Retry-After` (seconds) |
| `UPSTREAM` | 502 | CoinGecko or Jupiter failed |
| `INVALID_SIGNATURE` | 401 | vote signature or nonce check failed |
| `INSUFFICIENT_SOL` | 409 | swap: taker lacks SOL for amount + fees |
| `SWAP_FAILED` | 502 | Jupiter `/execute` returned `Failed` |

## GET /v1/health

`200 { "ok": true, "version": "0.5.3", "analyst": true }` — `version` is the Worker release; `analyst` mirrors env flag `CG_ANALYST`.

## GET /v1/token/{address}/verdict?depth=fast|full

`address`: base58, 32–44 chars. May be a token mint or a pool address (resolved to the pool's base token).
`depth` default `fast`. `fast` = token + info calls, plus the coin record when the verdict needs it and a cached `/search` answer (target ≤ 1.5 s). `full` = all signals.

```json
{
  "mint": "string",
  "resolvedFrom": "token | pool",
  "token": {
    "name": "string", "symbol": "string", "decimals": 6,
    "imageUrl": "string|null", "coingeckoCoinId": "string|null", "gtVerified": false
  },
  "market": {
    "priceUsd": "string|null", "fdvUsd": "string|null",
    "liquidityUsd": "string|null", "volume24hUsd": "string|null",
    "priceChange": { "m5": "string|null", "h1": "string|null", "h24": "string|null" },
    "mainPool": { "address": "string", "dex": "string", "name": "string", "createdAt": "ISO|null" } | null
  },
  "verdict": {
    "level": "DANGER | CAUTION | NO_RED_FLAGS | UNKNOWN",
    "score": 0,
    "headline": "string",
    "depth": "fast | full"
  },
  "signals": [
    {
      "id": "string (see ids below)",
      "severity": "danger | warn | ok | info",
      "title": "short English title",
      "detail": "one sentence explaining the fact",
      "value": "string|null",
      "source": "CoinGecko endpoint path template, e.g. tokens/{mint}/info",
      "why": "string|null — v1.1: one plain-English line on why this fact matters to a buyer"
    }
  ],
  "exit": { "impactPct100": "string|null", "impactPct1000": "string|null" },
  "community": { "scam": 0, "legit": 0, "verifiedScam": 0, "verifiedLegit": 0 },
  "attribution": { "text": "Data provided by CoinGecko", "url": "https://www.coingecko.com" },
  "asOf": "ISO",
  "cacheTtlSec": 60,
  "stale": true
}
```

- `stale` (v1.2, top level, optional): present and `true` only when the response is a cached copy served past its TTL (up to 1 h) because CoinGecko is unavailable; fresh responses have no `stale` field. The same flag can appear on chart, holders, activity, discover, search, wallet tokens and Seeker status responses (see Caching (v1.2)).
- `market.liquidityUsd`: USD that sellers can draw on, not the listed reserve: the main pool's reserve, at most twice its SOL/USDC side when pool composition is known (stale, drained, lopsided and fake reserves do not count); for an established token whose pools together hold at least twice its main pool, that total (less fake or stale claims). The main pool is the deepest pool by this figure.

- `score`: 0–100, higher = fewer red flags. Informational; `level` is authoritative.
- `signals` sorted by severity (danger, warn, info, ok), then by id.
- Signal ids: `mint_authority`, `freeze_authority`, `honeypot`, `liquidity`, `pool_age`, `top10_share`, `dev_share`, `sell_pressure`, `fdv_liquidity`, `gt_score`, `launchpad`, `exit_cost`, `unique_buyers`, `holders_trend`, `top_holders_labeled`, `insider_pnl`, `early_traders_exited`, `large_sells`, `liquidity_removed`, `price_spike` (v1.1). Clients must tolerate unknown ids. v1.2 no longer emits `launchpad`: the same fact is now `bonding_curve` (see v1.2 additions). v1.4 adds `borrowed_name` (see v1.4 additions).
- Words "safe"/"guaranteed" never appear in any string.

## GET /v1/token/{mint}/chart?tf=minute|hour|day

`tf` default `hour`. Uses the main pool; candles are in the token's own USD price whichever side of the pool it is on. When none of the token's pools is sane (e.g. USDC, whose top pools are fake-reserve pools), the deepest listed pool is used; a token without pools gets `pool: null` and no candles. A known token is never `NOT_FOUND` here (nor on `/activity`).
`200 { "mint": "", "pool": "string|null", "tf": "hour", "candles": [[unixSec, "o", "h", "l", "c", "vUsd"], ...], "attribution": {...} }` (oldest first, ≤ 200 candles).

## GET /v1/token/{mint}/holders

`200 { "mint": "", "count": 0|null, "distribution": { "top10": "", "11_20": "", "21_40": "", "rest": "" } | null, "top": [ { "rank": 1, "address": "", "label": "string|null", "percentage": "", "valueUsd": "string|null", "unrealizedPnlUsd": "string|null" } ], "trend7d": [[unixSec, count], ...], "attribution": {...} }`
`top` and `trend7d` are empty arrays when the Analyst plan is off.

## GET /v1/token/{mint}/activity

`200 { "mint": "", "largeTrades": [ { "txHash": "", "kind": "buy|sell", "volumeUsd": "", "wallet": "", "at": "ISO" } ], "liquidityEvents": [ { "txHash": "", "kind": "add|remove", "volumeUsd": "", "at": "ISO" } ], "liquidityEventsSupported": true, "attribution": {...} }`

## POST /v1/auth/nonce

Body `{ "wallet": "base58" }` → `200 { "nonce": "hex32", "issuedAt": "ISO", "expiresAt": "ISO" }`. Single use, 5 min TTL.

## POST /v1/flags

Body:
```json
{ "mint": "", "vote": "scam|legit", "wallet": "base58", "message": "exact signed text", "signature": "base58 ed25519 signature" }
```
Signed message, exact format (LF line endings, no trailing newline):
```
Sniff vote
mint: <mint>
vote: <scam|legit>
nonce: <nonce>
issued: <issuedAt from /auth/nonce>
```
Server checks: signature valid for `wallet`; message fields equal body fields; nonce exists, unexpired, unused (then consumed). One vote per (wallet, mint) — a new vote replaces the old one. If the wallet holds a Seeker Genesis Token (mainnet), the vote is keyed by the SGT mint and counted in `verified*`; one SGT = one verified vote per token mint.
`200 { "community": { "scam": 0, "legit": 0, "verifiedScam": 0, "verifiedLegit": 0 }, "verified": true }`

## GET /v1/swap/order?mint=&lamports=&taker=

Buys `mint` with `lamports` of SOL for wallet `taker`. Proxies Jupiter `GET /swap/v2/order` (inputMint = wSOL).
`200 { "requestId": "", "transaction": "base64 unsigned v0 tx", "lastValidBlockHeight": "string", "inLamports": "", "outAmount": "raw units string", "outAmountUi": "decimal string|null", "priceImpactPct": "string|null", "feeBps": 0, "router": "string", "inputMint": "string", "outputMint": "string", "inAmount": "raw units string", "minOutAmount": "raw units string|null", "minOutAmountUi": "decimal string|null", "slippageBps": 0|null }`

v1.1 adds `inputMint`, `outputMint`, `inAmount`, `minOutAmount`, `minOutAmountUi`, `slippageBps` (Jupiter `otherAmountThreshold` / `slippageBps`). Clients treat them as optional.
`outAmountUi` and `minOutAmountUi` are `null` when the output token's decimals are unknown (0.4.1; never the raw amount): clients format `outAmount` themselves or show no UI amount.
Errors: `INSUFFICIENT_SOL` (Jupiter errorCode 1/2), `UPSTREAM`.

## POST /v1/swap/execute

Body `{ "requestId": "", "signedTransaction": "base64" }` → proxies Jupiter `POST /swap/v2/execute`.
`200 { "status": "Success", "signature": "base58", "outAmount": "string|null" }`; `502 SWAP_FAILED` with Jupiter's error in `message`.
The order is accepted when one of the transaction's required signers is the `taker` it was built for (on gasless and Jupiter Z / RFQ routes the fee payer is Jupiter or the market maker, not the taker); otherwise `400 BAD_REQUEST`. The client signs with `signTransactions` (NOT sign-and-send); Jupiter broadcasts. Fallback (v1.2): a wallet without `signTransactions` may sign-and-send single-signer orders itself (not Jupiter Z / RFQ or gasless routes, which need `/execute`); the app then watches the signature on-chain.

## v1.1 additions

All additive. Every response that shows CoinGecko data carries `"attribution": {...}` as above.

### Verdict wording (v1.1)

- `NO_RED_FLAGS` headlines are positive summaries of what was checked (e.g. "No red flags in 9 checks"), never a warning; the most notable caveat goes into a signal instead.
- Each signal may carry `why` (see verdict schema).
- Established tokens are not penalised for holder concentration and FDV/liquidity ratio: those signals become `info` with a `why` explaining exchanges/treasuries. Current rule (since v1.2): CoinGecko-listed (`coingeckoCoinId != null`) or `gtVerified`, **and** a main pool at least 30 days old or a CoinGecko rank ≤ 1000; or a main pool older than 180 days holding ≥ $1M. (v1.1 counted any listing or checkmark; young tokens get those within days.) Wrapped SOL, USDC and USDT (the settlement assets) always count as established.
- A token that is not established and whose main pool is younger than 24 hours, or (since v1.4) whose 24 h rise triggers `price_spike`, is at least `CAUTION`, never `NO_RED_FLAGS`: a day-old pool has no track record yet, and a pump that steep on a young token usually reverses.
- `price_spike` (`warn`): not-established token whose main-pool price rose ≥ 300% in 24 hours.

### Token list item (shared shape)

```json
{
  "mint": "string", "name": "string", "symbol": "string", "imageUrl": "string|null",
  "poolAddress": "string|null", "dex": "string|null", "poolCreatedAt": "ISO|null",
  "priceUsd": "string|null", "priceChangeH24": "string|null",
  "liquidityUsd": "string|null", "volume24hUsd": "string|null",
  "level": "DANGER|CAUTION|NO_RED_FLAGS|UNKNOWN|null",
  "headline": "string|null"
}
```
`level`/`headline` come from a `fast` verdict when available (server may leave them `null` to stay within rate limits, or when the item's verdict was partial only because a call failed; the client then shows no badge).
Since v1.4, an item with a `fast` verdict also takes its market from it, so the tile matches the token screen: `priceUsd`, `liquidityUsd` (each kept from the list when the verdict has none), `priceChangeH24` (`market.priceChange.h24`, `null` when the verdict has none) and `poolAddress`/`dex`/`poolCreatedAt` (`market.mainPool`, kept from the list when it is `null`). `dex` is `null` when CoinGecko does not name the pool's DEX (never `"unknown"`).
Search items' `lookalikeOf` (see Search items (v1.2)) also comes from that verdict's name check since v1.4: a `borrowed_name` or `impersonation` signal (any severity but `ok`) marks the item as a look-alike of the token it names.

### GET /v1/discover?list=trending|new

Solana trending pools (`networks/solana/trending_pools`) or new pools (`networks/solana/new_pools`; since v1.2 `pools/megafilter`), de-duplicated by base token, ≤ 20 items, top 10 with `fast` verdict levels. `liquidityUsd` is read the way the verdict reads it (pool composition, then the item's `fast` verdict when it has one), not the pool list's raw reserve; `list=new` leaves out tokens whose reserve is fake or whose pool was emptied.
v1.4: items past the top 10 are graded lazily and shown only once they have a level: each list build grades up to 4 more while its subrequest budget allows, and their badges are kept for 5 minutes, so the list grows towards 20 over rebuilds; the top 10 are always shown (a failed verdict, or one the build had no subrequests left for, leaves its `level` `null` until a later build). A build always keeps room to save the list and its badges.
A kept badge brings back the verdict's level, liquidity and pool, not a stale price: `priceUsd` and `priceChangeH24` come from the list whenever the list's pool is the verdict's main pool. When they differ, the verdict's price and change are shown while the verdict is younger than the list cache (120 s), and after that the list's price with `priceChangeH24: null`.
`200 { "list": "trending|new", "items": [TokenListItem], "attribution": {...}, "asOf": "ISO" }`. Cache 120 s.

### GET /v1/search?q=

`q`: 2–64 chars (ticker, name, or address). Uses `search/pools?network=solana`, de-duplicated by base token, ≤ 20 items; levels for up to 10 items that match the query (at least the top 5).
`200 { "q": "", "items": [TokenListItem], "attribution": {...} }`. Cache 300 s (30 s when the request ran out of subrequests before every match was graded, or when CoinGecko's pool search was slow and only the first matches were graded). `BAD_REQUEST` if `q` is out of range.
An item's `liquidityUsd` is the liquidity its verdict would count (the main pool, or the real reserves), not the pool list's raw reserve (the list's reserve only for an item without a verdict when the composition pre-screen failed or did not cover the token). Copies whose pool reserve is fake are listed last and are never a `lookalikeOf` target, whether or not they were graded. An unlisted item without a verdict is never a `lookalikeOf` target.

### GET /v1/wallet/{address}/tokens

Fungible SPL / Token-2022 balances of a wallet (Solana RPC `getTokenAccountsByOwner`), priced with CoinGecko `networks/solana/tokens/multi/{addresses}`, sorted by USD value desc, dust (< $0.01 or unpriced and zero) dropped, ≤ 50 items, `fast` verdict levels for the 15 most valuable priced tokens.
`200 { "wallet": "", "items": [ TokenListItem + { "amountUi": "decimal string", "amountRaw": "string", "decimals": 6, "valueUsd": "string|null" } ], "truncated": false, "attribution": {...} }`. Cache 60 s.

### GET /v1/name/{address}

`.skr` domain of a wallet (via `@solana-mobile/skr-domain` reverse lookup). `200 { "address": "", "skr": "name.skr|null" }`. Cache 1 day.

### GET /v1/swap/sell?mint=&amount=&taker=

Sells `amount` raw units of `mint` for SOL. Proxies Jupiter `/swap/v2/order` (outputMint = wSOL). Same response shape as `/swap/order`, with `inLamports: "0"`, `inputMint = mint`, `outputMint = wSOL`, `inAmount = amount`, `outAmount`/`outAmountUi` in lamports / SOL. Execute with `POST /v1/swap/execute`.
Errors: `BAD_REQUEST`, `UPSTREAM`; Jupiter "insufficient balance" maps to `INSUFFICIENT_SOL` (message says which asset).

## Caching (server side)

verdict 60 s, chart 300 s, holders 300 s, activity 60 s, NOT_FOUND 30 s, discover 120 s, search 300 s, wallet tokens 60 s, name 1 day.
Since v1.2 a response served from cache past its TTL because CoinGecko is unavailable carries a top-level `"stale": true` (see Caching (v1.2)); fresh responses have no `stale` field.

## v1.2 additions

All additive.

### Request header `X-Sniff-Install`

Optional random id (UUID v4) generated once per app install. The Worker uses it together with the client IP (IPv6 by /64) for rate limiting; it is never stored or logged with other data.

### Verdict (v1.2)

- `verdict.partial`: `true` when a core CoinGecko call (token info) failed and some checks were skipped, or (since v1.4, `depth=full`) when a full-depth input failed transiently (429/5xx/timeout: holders, trades, liquidity events, OHLCV, pool detail, or the look-alike check's coin search or coin record); a full-depth input that does not apply (400/404) does not count. When only the matched coin's record fails, the look-alike the search found is kept as a plain look-alike (`impersonation` `warn`: its X account could not be compared), and the verdict is partial. While the CoinGecko coin record is unavailable for a verified, CoinGecko-listed token, `mint_authority` and `freeze_authority` are reported as `info` with a "could not confirm" `why`; the verdict is partial. A partial verdict is never `NO_RED_FLAGS`; it is cached for 10 s. A `fast` verdict is not made partial by a full-depth input.
- `verdict.fastLevel`: present on `depth=full` responses: the level the `fast` check gives on the same data. A full verdict never has a lower level than its `fastLevel`; when it is higher, clients may say "the full check found more". Absent when the level was raised only because the verdict is partial.
- New signal ids: `few_sellers` (almost nobody can sell: sellers/buyers ratio in 24 h), `price_crash` (24 h / 6 h / 1 h fall), `drawdown` (fall from 7-day peak, full depth), `fake_liquidity` (pool reserve that cannot be real), `impersonation` (same name/ticker as a well-known coin), `lp_unlocked` (young pool whose liquidity is not locked, full depth), `top40_share` (top 40 wallets excluding pools), `bonding_curve` (still on a launchpad curve; info). `bonding_curve` replaces `launchpad`, which is no longer emitted. `bonding_curve` is not emitted when the main pool is on a regular DEX (PumpSwap, Raydium, Orca, Meteora), even if the launchpad flag says the curve is unfinished.

### Search items (v1.2)

`lookalikeOf`: `{ "symbol": "", "mint": "" } | null` — set when the item shares the ticker or name of a better-established token in the same result set (or a CoinGecko-listed coin); clients label it "look-alike".
v1.4: "better established" never means an unlisted token over a CoinGecko-listed one, nor a token whose `fast` verdict finds its reserve unreal (`fake_liquidity` `danger`, or liquidity under 10% of the reserve its matched pool lists when that pool is the verdict's main pool: a deep spam pair of the real token does not count), nor a token whose `fast` verdict has a `borrowed_name` or `impersonation` signal (any severity but `ok`); graded items are compared by their verdict's liquidity. Marks never point at each other. `lookalikeOf` is also set from the item's `fast` verdict name check: a `borrowed_name` or `impersonation` signal (`info`, `warn` or `danger`) names the famous token (`mint` = its mint; `symbol` as the results show it, else its ticker), or for a coin outside the famous list a CoinGecko-listed token with that ticker in the same results that is better established than the item (so its reserve is real and its own verdict flags no borrowed name) ("Bonk Level Saviour" and "BONK2.0" → Bonk). Famous tokens themselves are never marked. Same shape `{ symbol, mint }`.
Order (v1.4): after grading, CoinGecko-listed items that match the query exactly (ticker, name or address), are not look-alikes and whose verdict flags no borrowed name come first, then the other graded items, then ungraded ones, then items whose verdict finds their reserve unreal (as above); by liquidity within each group (the verdict's for graded items).

### POST /v1/watch/check

Batch re-check for a watchlist. Body `{ "mints": ["base58", ...] }` (1–50 unique mints).
`200 { "items": [ { "mint": "", "level": "DANGER|CAUTION|NO_RED_FLAGS|UNKNOWN|null", "headline": "string|null", "signalIds": ["ids of danger and warn signals"], "depth": "fast", "asOf": "ISO" } ], "attribution": {...} }`
The server pre-screens all mints with `tokens/multi` (30 per call) and recomputes a `fast` verdict only for tokens whose reserve or price moved notably, whose cached verdict is older than 1 h (0.4.1; was 6 h), or which have none, at most 10 per request and only while the request has subrequests left (about 5 cold verdicts on the Free plan); the others return their last known verdict. `level` is `null` for a mint not computed yet, including mints whose part of the list was just edited, for a verdict that was partial only because a call failed, and for a mint CoinGecko does not know (`headline` is then `null` and `signalIds` empty). Always `fast` depth so consecutive checks are comparable. Clients should call it at most every 60 minutes in the background.

### Caching (v1.2)

Short-lived responses are cached with the Workers Cache API (no write quota) and may be served up to 1 h stale, flagged `"stale": true` at the top level, when CoinGecko is unavailable. Long-lived data (decimals, names) stays in KV.

## v1.3 additions

### GET /v1/seeker/{wallet}

Seeker status of a wallet, for the wallet screen badge and perks.
`200 { "wallet": "", "genesis": { "holder": true, "mint": "string|null" }, "skr": { "amountUi": "decimal string", "amountRaw": "string", "valueUsd": "string|null" } | null, "skrName": "name.skr|null", "attribution": {...} }`
- `genesis.holder`: the wallet holds a Seeker Genesis Token (`@solana-mobile/skr-genesis-token`, same check as verified votes).
- `skr`: balance of SKR (`SKRbvo6Gf7GondiT3BbTfuRDPqLWei4j2Qy2NPGZhW3`), priced with CoinGecko; `null` when the wallet holds none.
- Cache 10 min per wallet. Rate bucket: expensive.

### GET /v1/swap/order — `inputMint` (v1.3)

Optional query `inputMint` = `SKR` mint to pay with SKR instead of SOL; then `amount` (raw SKR units) replaces `lamports`. Allowed values: wSOL (default) or the SKR mint; anything else is `BAD_REQUEST`. Response shape unchanged (`inputMint`, `inAmount` reflect SKR; `inLamports` is `"0"`). The signed order binding and the pre-sign checks apply as for SOL.

### Seeker perks (client behaviour)

Genesis Token holders: votes count as Seeker-verified (server), a "Seeker verified" badge on My wallet and on their votes, and watchlist background checks every 30 minutes instead of 60.

## v1.4 additions

All additive; clients must already tolerate unknown signal ids (see Verdict).

### Verdict (v1.4)

- New signal id `borrowed_name` (fast depth, no extra CoinGecko call): the token's name or ticker uses the name or ticker of a famous Solana token (BONK, JUP, WIF, PENGU, TRUMP, MELANIA, POPCAT, FARTCOIN, MEW, PNUT, MOODENG, GOAT, AI16Z, GIGA, CHILLGUY, JTO, PYTH, RAY, USDC, USDT, SKR) as whole words ("Bonk Level Saviour", "BONK2.0", "Kitten Wif Hat"), or equals it once spaces and punctuation are dropped ("Dog Wif Hat"), and its mint is not that token's. Look-alike Cyrillic and Greek letters, zero-width and combining characters, and 0/1/3/4/5/7 digit swaps are normalised before matching ("BОNK" with a Cyrillic О, "B0NK", "W1F"), next to the name as written. `value` is the famous token's ticker, `source` is `tokens/{mint}`. Severity: `warn` when the main pool is younger than 30 days or liquidity is under $50k, or either is unknown (e.g. no usable pool); `info` otherwise. Not emitted for the famous tokens themselves, for tokens with a CoinGecko rank ≤ 1000 (known when the verdict already reads the coin record) or a main pool older than 180 days holding ≥ $1M, for issuer-backed tokens (e.g. Jupiter Staked SOL, Jupiter USD), or for an issuer's own products named with its prefix ("Jupiter Lend …", "Jupiter Staked …", "Jupiter Perps …", "Jito Staked …") when they are `gtVerified`, CoinGecko-listed and established. Compound names are not matches ("BonkEarn", "Bonkey").
- `impersonation` is no longer emitted next to a `borrowed_name` warning about the same coin (one warning per fact), unless the token also uses that coin's X account (`danger`).
- `exit` and `exit_cost`: for an established token whose liquidity is spread over pools (the same rule as `market.liquidityUsd`), the price impact is computed across its listed pools that pay out SOL, USDC or USDT (not fake, lopsided, drained or bonding-curve pools) as parallel liquidity, never above the main pool alone; `exit_cost` stays at most `warn` there. Other tokens: the main pool, as before.
- `holders_trend` is `danger` (holder count down ≥ 10% in 24 h) only while the main pool's price is also down ≥ 20% over 24 h or 6 h, or its change is unknown, or the pool barely traded in those 24 h (fewer than 20 trades and under $1k of volume, where a flat 0% says nothing); otherwise `warn`.

### Verdict wording and holder rule (v1.4, review fixes)

Same shapes and ids; these change what some signals say and, for holder shares without a holder distribution, the number they are graded on.

- **Holder concentration: one number, one story.** `top10_share` and `top40_share` are the share of the 10 (40) largest holders outside the token's pools.
  - Graded at both depths on CoinGecko's holder distribution less the live share of the supply in the token's pools (pool composition; pools under 1% are not subtracted), as before, so a full verdict holds `top10_share` at its fast severity, value and headline (a full verdict contains every fast signal with the same severity). Only when the distribution is missing are they graded on the labelled top-holder list below (`source` `tokens/{mint}/top_holders`).
  - Full depth with CoinGecko's labelled top-holder list: the list, leaving out holders labelled as pools (LP, pool authorities, AMM, DEX and launchpad names) or programs (burn, lock, vault, bridge addresses, matched as whole words: "Blockchain.com" is not a lock). Exchanges, treasuries and team multisigs ("Squads", "multisig") stay in. The list can be hours old, so whenever live pool composition is known (or the token has a fake-reserve pool, so its creator's pool stays counted) DEX pool labels are left out only up to the live pool share, which may be 0: a stale label's excess has left the pool and counts as held outside it. Launchpad pool labels (bonding curves, "Pool Authority") are not DEX pools and are left out as labelled. An unlabelled holder whose share is within 1 point or 10% of a live pool's is taken for that pool, and live pool share found nowhere in the list is taken off the sum. When composition is unknown (or a pool holds more than CoinGecko's supply figure), the labels alone decide.
  - When the list grades the n largest wallets differently from the distribution, the detail adds what it says: "The 10 largest wallets hold 70% of the supply. By CoinGecko's labelled holder list, 60% of the supply sits in burn, lock, vault or bridge addresses (largest: "Streamflow Token Lock", 60%); the 10 largest wallets outside them hold 9%." The grade stays the distribution's.
  - Shares are never shown above 100%. When the reported shares add up to more than 100.5% (the top-40 distribution, or the list when it grades), `top10_share` is `info` with title "Holder data inconsistent", `value: null`, and nothing is graded on them; `top40_share` and `top_holders_labeled` are then not emitted. An inconsistent list next to a consistent distribution adds nothing: no note in the detail and no `top_holders_labeled`.
  - `top_holders_labeled` (full depth) is the 10 largest wallets by the list with exchanges, treasuries and team multisigs left out too. It is emitted only when it adds to `top10_share`: when it grades higher than `top10_share` (`warn` above 30%, `danger` above 50%, headline "Top 10 private wallets hold X of supply"; capped at `info` for established tokens), or else when an exchange or treasury is among the 10 largest wallets the list counts (`info` above 30%, else `ok`). A list that only lowers the figure is said in `top10_share`'s detail.
- **Headline choice.** A `liquidity` danger under $1k (not a bonding curve) has title "Almost no liquidity" and headline "Almost no liquidity: $X left to sell into" (the amount rounded down, so it never reads "$1000"; `value` is the same amount), or title and headline "No liquidity left to sell into" when that amount is $0, and is chosen ahead of `few_sellers` (just before it in the order; `HEADLINE_PRIORITY` is unchanged). `liquidity_removed` with less than $1k withdrawn in 24 h is `info` ("Small liquidity withdrawal", above 10% of the pool) or `ok`, never a warning or the headline; `liquidity` grades what is left.
- **Wording.** `gt_score` titles follow the shown score: ≥ 75 "High trust score", 50–74 "Fair trust score" (`ok`), under 50 "Low trust score" (`info` for an established token between 40 and 49; under 40 `warn`/`danger` as before). `fdv_liquidity` up to 20× is "Valuation in line with liquidity" (`ok`), above 20× up to 100× "Valuation well above liquidity" (`info`), above that as before. `sell_pressure` `value` is the ratio its detail names: sells per buy ("2.5x") or buys per sell ("34x" for "Buys outnumbered sells 34 to 1"), "even", "no buys" or "no sells". Count values are written as counts, never as bare ratios: `few_sellers` sellers/buyers in 24 h ("25/1,970"), `unique_buyers` buys per wallet ("24/wallet"; `null` when no wallet is reported), `early_traders_exited` traders of the top 5 that the title counts ("3/5" cashed out, or still holding for "Top traders still holding"). `drawdown` at the 7-day peak is "At its 7-day peak", `value` "0%". `exit_cost` below 0.01% says "under 0.01%" (`value` "<0.01%"). `unique_buyers` on an established or issuer-backed token says "aggregators and bots route many trades" instead of "bot or wash trading" (`info` for both). `price_spike` text carries one sign ("rose 2,826%"; `value` "+2,826%"), and its headline quotes the value as it is ("Price +2,826% in 24 hours").
- **`borrowed_name`** is not emitted for an issuer's tokenized asset: `gtVerified`, CoinGecko-listed, and filed by CoinGecko under a tokenized-assets or real-world-assets category (known when the verdict reads the coin record: a main pool under 30 days, or an active mint or freeze authority). Its warning names a known fact: the pool is under 30 days old, or liquidity is under $50k, or (when neither is known to be true) which of pool age and liquidity cannot be checked; it never says "new" when the pool's age is unknown.

### Verdict wording (v1.4, pass titles; Worker 0.5.2)

Titles only: severities, values and scores are unchanged. A pass (`ok`) title never claims more than its band. Title bands are read on the value as shown, so a title never contradicts its own `value` and detail: a pool shown as "7d" is "a few weeks old" and one shown as "30d" is "Established pool" (`pool_age` on the whole days shown; from 48 hours `value` is in days), $249.6k shown as "$250k" is "Deep liquidity", and the percent bands use the rounded percent. Severities, and the 30-day age in "established token", are still read on the actual numbers.

- `pool_age` `ok` (24 hours or older): under 7 days "Pool under a week old", 7 to 30 days "Pool a few weeks old", 30 days or more "Established pool".
- `liquidity` `ok` ($50k or more): under $250k "Fair liquidity", from $250k "Deep liquidity".
- `exit_cost` `ok` (both the main-pool and the spread-pools estimate): $1,000 price impact under 1% "Cheap to exit", from 1% up to the 5% warning line "Moderate exit cost".
- `top40_share` `ok` (up to 80%): 50% or less "Supply spread beyond the top 40", above 50% "Top 40 hold most of the supply".
- `drawdown` `ok` (below the 75% warning line; not emitted for established tokens): a fall under 20% "Near its 7-day peak", 20–50% "Below its 7-day peak", 50% or more "Well below its 7-day peak" (was "Holding up vs its peak"). It is shown next to `price_crash` as before.
- `holders_trend` `ok` (Worker builds after 0.5.2), on the change over the shown span: +1% or more "Holders growing", between −2% and +1% "Holders stable", −2% or lower "Holders slowly declining".

# Sniff worker

Cloudflare Worker behind the Sniff Android app. It turns a Solana token or pool address into an
explainable verdict built on CoinGecko onchain data, lists trending, new, searched and held tokens with
their verdict level, records signed community votes, resolves `.skr` names and a wallet's Seeker status
(Genesis Token, SKR), and proxies Jupiter buys (paid in SOL or SKR) and sells. The CoinGecko key lives only in Worker secrets.

Stack: Hono, TypeScript, vitest. The Workers Cache API caches short-lived responses, KV keeps
long-lived data (decimals, `.skr` names), D1 stores votes and used vote nonces, the Workers Rate
Limiting API limits each client. Network: Solana mainnet. Sized for the Workers Free plan.

The app ↔ backend contract is frozen in [`../contracts/api.md`](../contracts/api.md).

## Run locally

```sh
pnpm install
cp .dev.vars.example .dev.vars      # put your keys here; the file is git-ignored
pnpm db:migrate:local               # create the local D1 tables
pnpm dev                            # http://127.0.0.1:8787 (emulator: adb reverse tcp:8787 tcp:8787)
pnpm test                           # vitest on recorded CoinGecko and Solana RPC fixtures
pnpm typecheck
pnpm backtest                       # verdict backtest on live data, see "Backtest" below
```

Without `COINGECKO_API_KEY` the worker falls back to the public GeckoTerminal API (same response
shapes, about 30 requests per minute). That fallback is for development only.

### Configuration

| Name | Kind | Meaning |
|---|---|---|
| `COINGECKO_API_KEY` | secret | CoinGecko key. Required in production. |
| `CG_PLAN` | var | `pro` (default): `pro-api.coingecko.com` with `x-cg-pro-api-key`. `demo`: `api.coingecko.com` with `x-cg-demo-api-key`. |
| `CG_ANALYST` | var | `1` turns on the Analyst-only endpoints (top holders, holders chart, top traders, token trades, liquidity events). Off by default: `full` depth then runs on the base signals. |
| `JUPITER_API_KEY` | secret, optional | Sent as `x-api-key`. Raises Jupiter's limit from 0.5 to 1 request per second. |
| `SOLANA_RPC_URL` | secret, recommended | Mainnet RPC (e.g. Helius) for wallet balances, `.skr` names and the Seeker Genesis Token check. Without it, votes count as unverified, `.skr` names fall back to public endpoints, `/seeker/{wallet}` reports no Genesis Token, and `/wallet/{address}/tokens` and `/seeker/{wallet}` return `502`: `api.mainnet-beta.solana.com` refuses requests from Workers (it blocks the `CF-Worker` header, under `wrangler dev` too) and PublicNode, the second fallback, blocks `getTokenAccountsByOwner`. |
| `RATE_LIMIT_PER_MIN` | var | Default-bucket limit used only when the `RATE_LIMITER` binding is missing. |
| `CG_DAILY_BUDGET` | var | CoinGecko calls per UTC day before the breaker refuses new ones (default 15000; Analyst gives 500k credits a month). |
| `SUBREQUEST_LIMIT` | var | Subrequests (fetch + Cache API calls) one request may make: 50 on Workers Free (default), 1000 on Paid. Cache API reads and writes are skipped near the limit. |
| `NONCE_SECRET` | secret, recommended | HMAC key for vote nonces and swap order ids. Without it the key is derived from `COINGECKO_API_KEY`; without both, a fixed dev key is used. Changing it invalidates outstanding nonces and orders (5 and 3 minutes). |

### Caching and quotas (Workers Free)

`src/lib/cache.ts` keeps the `get`/`put` interface and routes each key by prefix:

- Verdicts, chart, holders, activity, discover, search, wallet lists and Seeker status go to the Cache API
  (`caches.default`, synthetic `https://cache.sniff.internal/<key>` URLs): no write quota. Entries are
  kept 1 h past their TTL; when the producer fails with `UPSTREAM` or `RATE_LIMITED` the last copy is
  served with top-level `"stale": true` (contract v1.2). The Cache API is per data center.
- `nf:` (not found) and `mainpool:` stay in isolate memory; chart and activity take the main pool from a
  cached verdict first.
- `name:` goes to KV, written only if absent. `dec:` is read from KV but written there only by the
  swap route after it had to ask CoinGecko (a verdict miss writes nothing to KV).
- Writes run in `ctx.waitUntil`. On Free, Cache API calls share the 50-subrequest limit with `fetch()`,
  so each request counts both and stops using the Cache API 12 (reads) / 6 (writes) short of the limit.
- The CoinGecko client counts calls per UTC day (per isolate, merged in the Cache API every 25 calls or
  minute) and throws `CgBudgetExceeded` (an `UPSTREAM` `ApiError`) past `CG_DAILY_BUDGET`.

### Rate limits

Key: client IP (IPv6 by its /64) plus the `X-Sniff-Install` id when sent. Buckets, per minute
(`BUCKETS` in `src/lib/ratelimit.ts`, one Rate Limiting binding each in `wrangler.jsonc`): default 60;
expensive on a cache miss (`/wallet/{address}/tokens`, `/seeker/{wallet}`, `/search`, `/verdict?depth=full`, `/watch/check`)
20; `/swap/order` and `/swap/sell` 10; `/swap/execute` 5; `/auth/nonce` 5; `/img` 300. With an install
id, the IP also has ceilings of 240 (all routes) and 60 (the costly buckets), so rotating ids does not
multiply the quota. A failing binding lets the request through and logs a warning.

## Deploy

Production: `https://sniff-worker.sniff-worker.workers.dev` (KV, D1 and the `COINGECKO_API_KEY` secret are set up;
`CG_ANALYST=1`). From scratch:

```sh
pnpm exec wrangler login
pnpm exec wrangler kv namespace create CACHE          # paste the id into wrangler.jsonc
pnpm exec wrangler d1 create sniff-votes              # paste database_id into wrangler.jsonc
pnpm db:migrate:remote
pnpm exec wrangler secret put COINGECKO_API_KEY
pnpm exec wrangler secret put SOLANA_RPC_URL          # optional
pnpm exec wrangler secret put JUPITER_API_KEY         # optional
pnpm exec wrangler secret put NONCE_SECRET            # recommended, any long random string
pnpm deploy
```

Upgrading an existing deployment to 0.3.0: `pnpm db:migrate:remote` (adds `used_nonces`, drops `nonces`),
then `pnpm deploy`; the new rate-limit bindings are created on deploy.

Set `CG_ANALYST` to `"1"` in `wrangler.jsonc` when the key is on the Analyst plan.

## Endpoints

| Method | Path | Cache |
|---|---|---|
| GET | `/v1/health` | none |
| GET | `/v1/token/{address}/verdict?depth=fast\|full` | 60 s (no pools: 30 s, not found: 30 s) |
| GET | `/v1/token/{mint}/chart?tf=minute\|hour\|day` | 300 s |
| GET | `/v1/token/{mint}/holders` | 300 s |
| GET | `/v1/token/{mint}/activity` | 60 s |
| POST | `/v1/auth/nonce` | none |
| POST | `/v1/flags` | none |
| GET | `/v1/discover?list=trending\|new` | 120 s |
| GET | `/v1/search?q=` | 300 s (30 s for an answer that was cut short; the pool search itself 300 s on `searchpools:{q}`) |
| GET | `/v1/wallet/{address}/tokens` | 60 s |
| POST | `/v1/watch/check` | per mint (stored per shard of the list): last verdict kept 7 days, recomputed on a move or after 1 h |
| GET | `/v1/name/{address}` | 1 day |
| GET | `/v1/seeker/{wallet}` | 10 min (30 s when the SKR price or the name lookup failed) |
| GET | `/v1/swap/order?mint&lamports&taker` | none |
| GET | `/v1/swap/order?mint&inputMint=SKR…&amount&taker` | none |
| GET | `/v1/swap/sell?mint&amount&taker` | none |
| POST | `/v1/swap/execute` | none |

Errors always come back as `{ "error": { "code", "message" } }`, with the codes listed in the contract.

Votes: `/auth/nonce` is stateless (8 random bytes + a 64-bit HMAC of them, the wallet and `issuedAt`),
so it writes nothing. `/flags` checks the MAC and age, then the signature, and only then inserts the
nonce into `used_nonces` (insert-if-absent, so it stays single use); expired rows are deleted in
`waitUntil` after a vote. The signed message format is unchanged.

Swaps: `requestId` returned by `/swap/order` and `/swap/sell` is Jupiter's id wrapped as
`<id>.<expiry>.<HMAC(id|taker|expiry)>` (opaque to clients, valid 3 minutes). `/swap/execute` accepts
the order when one of the signed transaction's required signers (its first `numRequiredSignatures`
account keys) is the taker it was built for: on gasless and Jupiter Z (RFQ) routes the fee payer is
Jupiter or the market maker and the taker signs second. Anything else gets
`400 BAD_REQUEST "Unknown or expired order."`, without calling Jupiter. `outAmountUi` and
`minOutAmountUi` are `null` when the output token's decimals are unknown (never the raw amount). Buys are capped at 100 SOL, or 1,000,000 SKR when paid with
SKR; `/execute` waits up to 55 s.

`fast` makes 2 CoinGecko calls (token with top pools, token info), plus one `/coins/{id}` call
(cached a day) for a CoinGecko-listed token whose main pool is younger than 30 days or which keeps a
mint or freeze authority. Both depths are graded on one snapshot of these facts, cached 60 s: a full
check right after a fast one sees the same numbers, its level is never below the fast level
(`verdict.fastLevel`; left out when the full level was raised from `NO_RED_FLAGS` only because a
full-depth call failed), and it rewrites the cached fast verdict from the same facts. `full` adds, in
parallel and with `CG_ANALYST=1`, the Analyst endpoints, the token's hourly OHLCV (or the cached hour
chart), the coin search for look-alikes, and the main pool's detail when the LP-lock check applies.
A failed call drops only the signals that depend on it. A failed token call returns `502 UPSTREAM`;
a failed info or coin call makes the verdict `partial` (never `NO_RED_FLAGS`, cached 10 s).

### Lists (contract v1.1, v1.2)

All list endpoints return contract "token list items". `level`/`headline` come from `fast` verdicts,
computed 5 at a time and shared with `/verdict` through the same cache; a verdict that fails leaves
`level: null` and never fails the list, and so does one that is partial only because a call failed
(`failedOnlyBadge`: its `CAUTION` and "Some checks could not run right now" say nothing about the token). Every list request counts its outbound calls and refuses any
past 45 (`src/lists/budget.ts`), so it stays under the Free plan's 50 subrequests even when CoinGecko
calls are retried; a refused call degrades like a failed one.

- `/discover?list=trending` takes CoinGecko's trending Solana pools; `list=new` takes
  `pools/megafilter` with `networks=solana`, `pool_created_hour_min=1`, `pool_created_hour_max=24`,
  `reserve_in_usd_min=10000`, `sort=h24_tx_count_desc`, then drops bonding-curve pools and fake
  reserves (a concentrated-liquidity pool holding more than 2× its 24 h volume, or any pool of $1M+
  holding more than 20× it). Sorting by transactions rather than volume keeps wash-traded CLMM pools
  with fictional reserves off the top. If megafilter fails or leaves nothing, `new_pools` is used,
  filtered the same way when anything remains. One item per base token (≤ 20); the top 10 are always
  shown and judged first. Pool lists carry raw `reserve_in_usd` (fake and stale reserves included) and
  no composition, so one `tokens/multi?include=top_pools&include_composition=true` call reads every
  item's pool the way the verdict does (`poolView`: at most twice its SOL/USDC side), and a judged item
  then shows its verdict's liquidity, price, 24 h change and main pool (`dex: null` when CoinGecko does
  not name it). `list=new` leaves out tokens with a fake-reserve pool or whose pool was emptied (by
  composition, or by a verdict with `fake_liquidity` or liquidity under 10% of what the list showed);
  the next item is judged in its place when the request has subrequests to spare.
  Items past the top 10 are hidden until they have a badge: each build judges up to 4 of them while
  the request has subrequests to spare, so the list grows towards 20 over rebuilds.
  Levels, pool checks and the verdict's pool are kept with the list for 300 s (`badges:discover:{list}`,
  one entry), so a rebuild after the 120 s list cache only looks up tokens new to the list or whose
  badge aged out. A kept badge never brings back a stale price: price and 24 h change come from the
  list when its pool is the verdict's main pool, else from the badge only while it is under 120 s old
  (then the list's price, no change). On the Free plan a build stops its fetches where cache writes
  stop (`withBudget(..., { cacheWrites: true })`) and holds its two writes back while it judges
  (`holdBack`), so the list and its badges are always saved: a cold verdict costs ~6 subrequests with
  its cache reads and writes, so a cold build in a fresh isolate judges about 7 of the top 10 and the
  next rebuild the rest. Cold: 1 list call + 1 `tokens/multi` + 2 calls per verdict, about 1.7 s; a
  rebuild within 300 s: 1 call plus the badges that aged out.
- `/search` takes `search/pools` for Solana and groups pools by base token. Each token is first
  shown with its deepest matching pool and ordered by the liquidity of its matched pools. Before any
  verdict, one `tokens/multi?include=top_pools&include_composition=true` call reads every result's
  pools the way the verdict does (`screenSearch`, `searchScreenOf`): an unjudged tile then shows the
  liquidity its verdict would count, not the pool list's raw reserve (a copy whose only pool claims
  $211M against $15 of SOL shows $30; an established token spread over many pools shows their
  total), and a token that is not established and has a fake-reserve pool counts as unreal without
  a verdict. A token the call does not cover keeps the list's reserve. Every token
  whose ticker or name matches the query is judged, up to 10: exact ticker/name matches and
  look-alikes first, then whole-word matches, then substrings (the top results fill up to 5 when
  fewer match). The token asked for goes first: a CoinGecko-listed exact ticker or name match that
  is no look-alike is judged alone for up to 0.7 s (`HEAD_START_MS`; only with at least 3 s of the
  deadline left, `HEAD_START_MIN_LEFT_MS`) before the other matches start, so the copies cannot use
  up the request's subrequests before its token, info and coin-record calls are made.
  A judged tile then shows its verdict's liquidity, price, 24 h change and main pool.
  `lookalikeOf` (v1.2) names the better established token in the same results that shares the item's
  ticker or name (compared without case, spaces or punctuation, so "$WIF" = "WIF" and "Dog wif hat" =
  "dogwifhat"). Better established: CoinGecko-listed while the item is not (never an unlisted token
  over a listed one), or ≥ 10× its liquidity (the verdict's when judged) with its oldest pool at
  least 24 h old; never a token whose verdict finds its reserve unreal (`fake_liquidity` danger, or
  under 10% of its matched pool's reserve when that pool is its main pool, so a deep spam pair of the
  real token does not count) or flags it with `borrowed_name`/`impersonation`, nor an unlisted token
  without a verdict (nothing has checked the reserve its pool claims), nor an unjudged one the
  pre-screen found fake. A judged item with a
  `borrowed_name`/`impersonation` signal is also marked as a look-alike of the token it names: the
  famous token, or a better established CoinGecko-listed token with that ticker in the results.
  Famous tokens are never marked. Order once judged (`settleSearch`): listed exact matches that are
  neither look-alikes nor name borrowers, then the other judged tokens, then the unjudged ones, then
  those whose reserve is unreal (the judged ones first, so a fake with a `DANGER` badge is never
  below one without a badge); by liquidity within each (the verdict's when judged, else the
  pre-screen's), so the real BONK, POPCAT or RENDER leads and a fake-reserve copy goes last.
  Timing: an answer that is not cached leaves within 9 s of the request (`SEARCH_ANSWER_MS`; the
  app's read timeout is 10 s), judged as far as it got. CoinGecko's pool search, 6 to 7 s cold for
  "sol" or "pump", gets 8 s for the call as a whole, a retry after a 5xx included
  (`SEARCH_POOLS_TIMEOUT_MS`; every other call has 4 s per attempt), so a `502` comes no later than
  that; its answer, reduced to the fields the search reads (`slimPoolList`, about 14 KB of 35), is
  written to `searchpools:{q}` for 300 s before anything is judged. The pre-screen gets what is
  left (at most 4 s with its retry, skipped with under 0.5 s left). Judging starts only with at
  least 1 s left (`GRADE_MIN_MS`, checked once; verdicts run 5 at a time, so the later ones start
  as slots free up, until the deadline), and a verdict that comes back after the deadline is not
  applied. After a pool search slower
  than 4 s only the first 5 matches are judged. An answer cut short by the deadline, by the
  subrequest limit (a cold search on the Free plan judges about 8 of 10), by a slow pool search or
  by a pre-screen that failed, or one where no verdict came back at all, is kept 30 s instead of 300 s and served as it is meanwhile; the next
  request after that skips the pool search and finds the verdicts that did come back still cached.
  Cold: 1 search call + 1 `tokens/multi` + 2 calls per verdict (3 for a listed token that needs
  its coin record), up to 30.
- `/wallet/{address}/tokens` reads the wallet's SPL Token and Token-2022 accounts
  (`getTokenAccountsByOwner`, `jsonParsed`), sums them per mint and prices them with
  `tokens/multi` (30 addresses per call, `include=top_pools`, at most 3 calls: mints past 90 are left
  out and `truncated` is set). Unpriced 0-decimal tokens (NFTs), zero balances and priced balances
  under $0.01 are dropped; unpriced fungible balances stay with `valueUsd: null`. Sorted by value,
  ≤ 50 items, the 15 most valuable priced ones judged: 2 RPC calls + ≤ 3 + ≤ 30 CoinGecko calls.
- `POST /v1/watch/check` (v1.2) re-checks a watchlist of 1–50 unique mints (duplicates are merged).
  It prices every mint with `tokens/multi` (one call per 30) and compares with the snapshot (price,
  total reserve) stored with the mint's last watch verdict. The entries are kept 7 days in up to 4
  shards of the list (`watchset:{shard}:{hash of the shard's mints}`, `watchSetKeys` in
  `src/lists/watch.ts`; a mint's shard follows from its hash), read once and written once per shard,
  so adding or removing a token resets only its own shard, about a quarter of the list. A `fast`
  verdict (token + info, 2 calls) is recomputed only when the reserve moved ≥ 20% or the price ≥ 30%
  since then, the verdict is older than 1 h (authority, honeypot and LP changes need not move the price)
  or was partial, or there is none; at most 10 per request and only while the request has
  subrequests left (about 5 cold verdicts on the Free plan), biggest moves first, then new mints,
  then the oldest; the rest return their last known level and are picked up by the next check. A
  check costs ⌈n/30⌉ + 2 × recomputed calls: 1–2 for an unchanged watchlist. Items: `level`,
  `headline`, `signalIds` (ids of the danger and warn signals), always `depth: "fast"`, `asOf` =
  time of that verdict. `level` is `null`, with `headline: null` and `signalIds: []`, for a mint not
  computed yet, including mints whose shard of the list was just edited, for a verdict that was
  partial only because a call failed (`itemOf`; the entry stays partial and the next check
  recomputes it), and for mints CoinGecko does not know (`NOT_FOUND` is remembered and looked up
  again once CoinGecko prices the mint, or after 1 h). A token without pools is `UNKNOWN`.
- `/name/{address}` returns the wallet's primary `.skr` name (`@solana-mobile/skr-domain`
  `getPrimarySkrDomain`, two `getAccountInfo` calls), else the first name it owns
  (`getSkrDomains`, best effort: `getProgramAccounts` is blocked by public endpoints). The library
  runs on a kit transport over the worker's own `fetch`.
- `/swap/sell` proxies Jupiter `/order` with the token as input and wSOL as output. `/swap/order` and
  `/swap/sell` also return `inputMint`, `outputMint`, `inAmount`, `minOutAmount`/`minOutAmountUi`
  (Jupiter `otherAmountThreshold`) and `slippageBps`. On a sell, Jupiter's balance errors name the
  missing asset (the token, or SOL for fees) and map to `INSUFFICIENT_SOL`.

### Seeker (contract v1.3)

- `/seeker/{wallet}` (`src/routes/seeker.ts`): `genesis` is the Genesis Token check used for verified
  votes (`@solana-mobile/skr-genesis-token`, needs `SOLANA_RPC_URL`; without it `holder` is `false`).
  `skr` is the SKR balance (`SKRbvo6Gf7GondiT3BbTfuRDPqLWei4j2Qy2NPGZhW3`, 6 decimals) from one
  `getTokenAccountsByOwner` call with a `mint` filter (`jsonParsed`; the filter covers whichever token
  program owns the mint), summed over accounts, `null` when zero. It is priced with CoinGecko
  `/tokens/{SKR}` (price cached 5 min for all wallets; `valueUsd: null` if CoinGecko fails). `skrName`
  reuses `/name/{address}` and its 1-day cache; a failed name lookup gives `null`. A failed Genesis
  Token or balance call is `502 UPSTREAM` (a wrong badge would mislead); a stale copy is then served
  with `"stale": true` when there is one. Example:

  ```json
  { "wallet": "2c43Cag8oYcLKdSDKde9dj632LpejDAXB6DF32z9Ef7P",
    "genesis": { "holder": true, "mint": "Bb3NXZzakWbXeC1Jf2R4GZeYQ3C6EhT7zYg5oQbHbJ4n" },
    "skr": { "amountUi": "6.756479", "amountRaw": "6756479", "valueUsd": "0.06" },
    "skrName": "beeman.skr",
    "attribution": { "text": "Data provided by CoinGecko", "url": "https://www.coingecko.com" } }
  ```
- `/swap/order?inputMint=SKRbvo6Gf7GondiT3BbTfuRDPqLWei4j2Qy2NPGZhW3&amount=<raw SKR>&mint&taker` buys
  `mint` with SKR. `inputMint` accepts only wSOL (the default, with `lamports`) and the SKR mint (with
  `amount`; `lamports` is then rejected, as is buying SKR itself). The response has the same shape:
  `inputMint` and `inAmount` are SKR, `inLamports` is `"0"`. The order is bound to the taker like a
  SOL buy. Jupiter's balance errors map to `INSUFFICIENT_SOL` with "Not enough SKR in the wallet for
  this amount." (code 1) or "Not enough SOL to pay network fees." (code 2).

## How the CoinGecko API is used

All paths are under `/onchain/networks/solana`.

| Endpoint | Plan | Signals / fields | Code |
|---|---|---|---|
| `/tokens/{mint}?include=top_pools&include_composition=true` | any | market block, main pool, `liquidity`, `fake_liquidity`, `pool_age`, `price_spike`, `price_crash`, `fdv_liquidity`, `exit_cost`, `sell_pressure`, `few_sellers`, `unique_buyers`, `borrowed_name` (name and ticker; list in `src/verdict/famous.ts`); pools' share of supply for `top10_share` | `src/verdict/pools.ts`, `src/verdict/signals.ts` |
| `/tokens/{mint}/info` | any | `mint_authority`, `freeze_authority`, `honeypot`, `top10_share`, `top40_share`, `dev_share`, `gt_score`, `bonding_curve`; holders count and distribution | `src/verdict/signals.ts`, `src/routes/token.ts` |
| `/pools/{pool}?include=base_token,quote_token,dex&include_volume_breakdown=true` | any | pool → mint resolution; `lp_unlocked` and sell-volume context (full) | `src/verdict/service.ts` |
| `/tokens/{mint}/ohlcv/hour?limit=168` | paid | `drawdown` (full; the cached `/chart?tf=hour` is used when present) | `src/verdict/service.ts` |
| main API `/coins/{id}` (cached 1 day) | any key | rank and categories for "established" and "issuer-backed"; X handle and Solana mint of look-alike coins | `src/verdict/coins.ts` |
| main API `/search?query={symbol}` (cached 1 day) | any key | `impersonation` (full; fast only from cache) | `src/verdict/coins.ts` |
| `/pools/{pool}/ohlcv/{timeframe}?token={mint}` | any | `/chart`, in the token's own price; the deepest listed pool when none is sane (USDC), an empty chart for a token without pools | `src/routes/token.ts` |
| `/pools/{pool}/trades` | any | `/activity` large trades without Analyst | `src/routes/token.ts` |
| `/tokens/{mint}/top_holders?holders=40&include_pnl_details=true` | Analyst | what the labelled list says in the detail of `top10_share` and `top40_share` (graded on it only when the distribution is missing), `top_holders_labeled`, `insider_pnl`, `/holders` top list | `src/verdict/signals.ts`, `src/verdict/engine.ts` |
| `/tokens/{mint}/holders_chart?days=7` | Analyst | `holders_trend`, `/holders` trend | same |
| `/tokens/{mint}/top_traders` | Analyst | `early_traders_exited` (not fetched for established tokens) | same |
| `/tokens/{mint}/trades?trading_period=1d` | Analyst | `large_sells`, `/activity` | same |
| `/pools/{pool}/liquidity_events?per_page=50` | Analyst, PumpSwap and Meteora DAMM v2 only | `liquidity_removed`, `/activity` | same |
| `/trending_pools?include=base_token`, `/new_pools?include=base_token` | any | `/discover` (new_pools only as the fallback of `list=new`) | `src/lists/items.ts`, `src/lists/discover.ts` |
| `/onchain/pools/megafilter?networks=solana&...` | paid | `/discover?list=new`; backtest candidate search | `src/lists/discover.ts`, `scripts/backtest.ts` |
| `/onchain/search/pools?network=solana&include=base_token` | any | `/search` (8 s for the call, a retry included; cached 300 s on `searchpools:{q}`) | `src/routes/lists.ts`, `src/lists/search.ts` |
| `/tokens/multi/{addresses}?include=top_pools&include_composition=true` | any | `/wallet/{address}/tokens` pricing, `/watch/check` pre-screen, `/discover` item liquidity and the `list=new` fake/emptied-reserve filter, `/search` pre-screen (liquidity and fake reserves of results without a verdict) | `src/lists/wallet.ts`, `src/lists/watch.ts`, `src/lists/items.ts`, `src/lists/search.ts` |

## Verdict rules

Thresholds live in `T` in `src/verdict/signals.ts`.

| Signal | warn | danger |
|---|---|---|
| `mint_authority` active | — | yes |
| `freeze_authority` active | yes | — |
| `honeypot` | — | `is_honeypot = yes` |
| `liquidity` (main pool's `liquidityUsd`: reserve, at most 2× its SOL/USDC side; spread total for established tokens; under $1k, not a bonding curve: "Almost no liquidity: $X left to sell into" with the amount rounded down, or "No liquidity left to sell into" at $0, headline ahead of `few_sellers`) | < $50k | < $10k |
| `pool_age` (main pool) | < 24 h | < 1 h |
| `top10_share` (distribution minus the token's pools' live share of supply, at both depths, so full grades it as fast; the labelled top-holder list grades it only when the distribution is missing, and otherwise adds what it says to the detail when it grades differently; shares adding up to > 100.5%: `info` "Holder data inconsistent") | > 30% | > 50% |
| `top40_share` (top 40 outside pools, same rule; full) | > 80% | — |
| `dev_share` | > 10% | > 20% |
| `sell_pressure`, last hour, at least 20 trades (counts at both depths) | sells > 2× buys | > 4× and price −30% |
| `few_sellers` (24 h sellers ÷ buyers, ≥ 100 buyers, pool with most buyers, no bonding curve; the warn band is a plain count, "Fewer sellers than buyers", "260 sellers for 1,000 buyers in 24h", the danger band "Few sellers", "1,970 buyers but only 25 sellers in 24h") | < 0.35 | < 0.2 |
| `price_crash` (main pool, the worst of 24 h, 6 h and 1 h, the shortest window named on a tie; not established; headline "Price -76% in 1 hour" as a warning, quoting the value, "Price down 88% in 1 hour" as a danger) | ≤ −50% | ≤ −80% |
| `price_spike` (main pool, 24 h rise; not established; headline quotes the value, "Price +2,826% in 24 hours") | ≥ +300% | — |
| `fake_liquidity` (token side ≥ $100k with the other side < 2% of it, or ≥ $100M reserve ≥ 90% token trading < 1% a day; not established) | — | yes |
| `impersonation` (same ticker or name as a CoinGecko top-500 coin, other contract; not established; left out when `borrowed_name` already warns about that coin) | yes | same X account |
| `borrowed_name` (v1.4, fast, no call: name or ticker uses a famous Solana token's name or ticker as whole words, or equals it without spaces, with another mint; list in `src/verdict/famous.ts`; look-alike letters, zero-width or combining characters and 0/1/3/4/5/7 digit swaps are folded first; silent for a CoinGecko rank ≤ 1000, a main pool > 180 days holding ≥ $1M, issuer-backed tokens, issuers' tokenized assets (gt-verified, listed, CoinGecko category tokenized or real-world assets), or an issuer's own product named with its prefix, e.g. "Jupiter Lend …", when gt-verified, listed and established) | main pool < 30 days or liquidity < $50k, or either unknown (`info` otherwise) | — |
| `fdv_liquidity` (FDV / liquidity across pools that can be real: total reserve less fake, drained and lopsided claims; ≤ 20 "in line", 20–100 `info` "well above liquidity") | > 100 | > 500 |
| `gt_score` (other scores are shown only for established tokens: 40–49 `info` "Low", 50–74 "Fair", ≥ 75 "High") | < 40 | < 15 |
| `bonding_curve` (still on a launchpad curve: the main pool is one, or the launchpad says the curve is not completed; that flag does not count once the main pool is on a regular DEX, dex ids `pumpswap`, `raydium`, `raydium-clmm`, `raydium-cp-swap`, `orca`, `meteora` (DLMM), since it can outlive a graduation; replaces `launchpad`) | info | — |
| `exit_cost` (price impact of a $1,000 sell; v1.4: across pools for spread established tokens, see below) | > 5% | > 20% |
| `unique_buyers` (24 h buyers ÷ buys, at least 50 buys; title "Many buys per wallet", and "only N wallets" in the text just while fewer than 1,000 wallets bought) | < 0.2 | — |
| `holders_trend` (24 h change; v1.4: a fall ≥ 10% is a danger only while the main-pool price is also down ≥ 20% over 24 h or 6 h, or unknown, or the pool barely traded (< 20 trades and < $1k in 24 h), else a warn; a pass is titled by the change over the whole chart as shown: "Holders growing" from +1%, "Holders stable", "Holders slowly declining" from −2%, "Holders declining" from −20%) | ≤ −2% | ≤ −10% and price falling |
| `top_holders_labeled` (full: the 10 largest wallets by the labelled list, pools and programs left out, exchanges, treasuries and team multisigs too; only when the list grades higher than `top10_share`, or one of those is among them, then `info` above 30% or `ok`) | > 30% | > 50% |
| `insider_pnl` (top-5 wallet up 20×) | yes | — |
| `early_traders_exited` (3 of top 5 sold out) | info | — |
| `large_sells` (one sell > 5% of the token's liquidity, 24 h) | yes | — |
| `liquidity_removed` (24 h, share of pool; under $1k withdrawn: `info`/`ok`, never the headline) | > 10% | > 30% |
| `lp_unlocked` (constant-product main pool < 7 days, not launchpad-made; full) | < 50% locked | — |
| `drawdown` (last hourly close vs 7-day peak, on the closes of the last 7 days only, at least 6 of them; full; not established) | ≥ 75% | ≥ 90% |

Combining the signals into a level:

- Any `danger` gives `DANGER`. Two or more `warn` give `CAUTION`. Anything else gives `NO_RED_FLAGS`, except that a token that is not established is at least `CAUTION` while its main pool is younger than 24 hours or its 24 h rise triggers `price_spike` (`youngPoolFloor`). A token with no pools gives `UNKNOWN`. An unknown address returns 404.
- Every signal carries `why`: one plain line on why the fact matters to a buyer (`WHY` in `src/verdict/signals.ts`).
- **Established** tokens (v1.2: a CoinGecko coin id or `gt_verified` **and** a main pool ≥ 30 days old or a CoinGecko rank ≤ 1000; or a main pool older than 180 days holding ≥ $1M; wrapped SOL, USDC and USDT, the settlement assets other tokens are quoted in, always: the pools listed for them are other tokens' pools):
  `top10_share`, `top40_share`, `top_holders_labeled`, `fdv_liquidity`, `unique_buyers`, `few_sellers` and `gt_score` become `info`, with a `why` about exchanges, treasuries and centralized-exchange trading; `early_traders_exited` is dropped; `price_crash`, `price_spike`, `drawdown`, `fake_liquidity` and `impersonation` are not computed.
  When their liquidity is spread over many pools (sane total ≥ 2× the main pool's liquidity), `liquidity` is graded on, and `market.liquidityUsd` shows, that total (CoinGecko's total reserve less what the listed pools claim beyond what they can pay out), and `exit_cost` (and `exit`) is priced across the listed pools (v1.4, see Exit cost below) and capped at `warn`
  (backtest: DRIFT's main pool holds $7k of $117k, the estimate said 37%, a real $1,000 Jupiter sell cost 6.7%).
- **Issuer-backed** tokens (a coin id **and** `gt_verified` **and** a CoinGecko category for stablecoins, liquid staking, wrapped or bridged assets: USDC, mSOL) have `mint_authority`, `freeze_authority` and `unique_buyers` at `info` (`unique_buyers` then says aggregators and bots route many trades, as for established tokens). Other established tokens with both listings (e.g. SKR) get `mint_authority` as a `warn` explained by the team's control of supply. A coin id alone does not excuse a live mint authority. While the coin record cannot be read (429, 5xx, timeout) for an established token with both listings, nobody knows whether it is issuer-backed: `mint_authority` and `freeze_authority` are then at most `info` with a "Could not confirm right now…" `why` (`COIN_MISSING_CAP`, ahead of the project rule), and the verdict is partial until the record is back (USDC and USDT used to read "Mint authority is still active" whenever the record was lost). Without a CoinGecko key the main API never answers, so in local development that cap holds for good.
- Never capped, for any token: `honeypot`, `liquidity_removed`, `dev_share`, `holders_trend`, `large_sells`, `pool_age`, and `liquidity` measured on a single pool. `sell_pressure` of an established token stays a warning only while the main-pool price is falling (−10% or lower in 1 h, or −20% or lower in 6 h; `priceFalling`); otherwise it is `info` (`ESTABLISHED_SELL_CAP`: arbitrage bots sell long-listed tokens all day). For other tokens it is never capped.
- `partial` (an info or coin call failed; at full depth also a full-depth input that failed for now): never `NO_RED_FLAGS` (at least `CAUTION`, "Some checks could not run right now"), cached 10 s. A fast verdict raised that way alone shows no level in lists and in the watch check. A full verdict raised that way only by a failed full-depth call carries no `fastLevel`; when the info or coin call failed, the fast verdict is itself raised to `CAUTION`, the full verdict is held at that level and carries `fastLevel: "CAUTION"`.
- `headline`: for `DANGER` and `CAUTION`, the heaviest signal, ties broken by a fixed priority (`HEADLINE_PRIORITY`: fake liquidity, honeypot, liquidity removal, almost no liquidity (under $1k), few sellers, impersonation, borrowed name, mint authority, price crash, liquidity, exit cost, drawdown, concentration, and so on). A `price_crash` warning also speaks just before few sellers (`headlineBefore`): ahead of the few-sellers, impersonation, borrowed-name and mint-authority warnings, behind a liquidity-removal warning; its headline quotes the value ("Price -76% in 1 hour"), so a client with its own copy of the order still finds the signal. On a bonding curve the thin-liquidity headline reads "Still on a bonding curve"; a token whose main pool is on a regular DEX is off the curve and reads "Thin liquidity: only $X in the main pool". For `NO_RED_FLAGS`, a positive count of what was checked: "No red flags in 13 checks", or "No major red flags in 12 checks" when one `warn` is present (that caveat stays in its signal).
- `score` is informational and always stays inside its level's band: DANGER 1–30, CAUTION 31–69, NO_RED_FLAGS 70–100.

Pool liquidity (`PoolView.liquidityUsd`, `realReserveUsd`): with composition known and outside a bonding curve, the reserve but at most twice the SOL/USDC side, since that side is what pays a seller; a lopsided pool counts twice its smaller side. A pool whose SOL was pulled but still lists $24k of reserve (mostly token) therefore counts ~$0, not $24k.

Main pool: the deepest pool by that liquidity whose two sides are not wildly lopsided. A pool with a side ≥ $10k and the other side under 2% of it counts as a fake reserve and is skipped, as with USDC's top pools. Bonding-curve venues are exempt. The previous verdict's main pool is kept unless another pool is at least 1.5× deeper (it only settles near-ties). `market.liquidityUsd` never includes a fake reserve. Chart and activity fall back to the deepest listed pool when none is sane, so a known token is never `NOT_FOUND` there.

Exit cost: `impact = x / (Q + x)` for a sell worth `x`, where `Q` is the main pool's SOL/USDC side (v1.4: for an established token whose liquidity is spread, the sum of `Q` over its listed pools that pay out SOL, USDC or USDT and are neither fake, lopsided, drained nor a bonding curve, the main pool always included; constant-product pools in parallel with a sell split in proportion to their `Q` each take `x / (ΣQ + x)`, which is the best split for small sells. Never above the main pool alone. Pools CoinGecko does not list are left out: counted at half their reserve they read DRIFT's $1,000 sell at 1.6% when Jupiter charged 6.7%. BONK on 2026-12-10: 1.76% on its main pool, 0.77% across its three listed SOL/USDC pools). In a constant-product pool both sides are worth the same, so this is the exact constant-product impact; in the concentrated-liquidity pools common on Solana the sides differ, and only the quote side at and below the price absorbs a sell, so `Q` is what bounds it (the token side misread lopsided pools both ways). Bonding curves price over virtual reserves and keep the token side. Without composition data, half the reserve.

Drained pools: when a pool's two sides together hold under 10% of `reserve_in_usd`, the reserve figure is out of date (seen on PumpSwap pools after the liquidity was withdrawn: $13k–90k listed, a few thousand lamports in the vaults on chain), and the pool counts what its sides hold; `liquidity` says the listed reserve is out of date.

## Backtest

`pnpm backtest` runs the production engine (`computeVerdicts`: `fast` and `full` on one snapshot) on live CoinGecko
data for a labelled set of Solana tokens and writes [`../docs/backtest.md`](../docs/backtest.md):
method, labelled set with the reason for each label, level per token, confusion tables and misses.
`pnpm backtest -- --label` draws a new set: it verifies the established mints against their CoinGecko
coin ids, finds unlisted pools 1–14 days old with `/pools/megafilter`, and labels a token *rugged*
(liquidity events show ≥ 50% and ≥ $5k withdrawn) or *dead* (last hourly close ≥ 90% below its peak),
from history only. `pnpm backtest -- --label-young` adds the young-healthy control group (3–14-day-old
tokens still trading both ways near their peak). `pnpm backtest -- --label-v2` adds the v2 batch
(entries marked `"batch": "v2"`): fresh launches 1–7 days old that died or were pulled, young tokens up
to 30 days old still trading, copycats found with `/search/pools` by the `borrowed_name` rule, and more
established tokens. The set is frozen in `scripts/backtest-set.json`;
analysis notes in `scripts/backtest-notes.md` are copied into the report. Requests are spaced 160 ms
apart (≤ 375/min); with `BACKTEST_CACHE=<dir>` raw answers are kept on disk and replayed, so
re-grading after an engine change costs no credits. `BACKTEST_NOW` fixes the engine clock at the time
the answers were recorded, per batch: `BACKTEST_NOW="2026-12-10T01:43:06Z;v2=2026-12-10T04:45:56Z"`.
`BACKTEST_ONLY=v2` grades one batch without writing the report (to record a new batch's answers).
`BACKTEST_NO_PRICE=1` grades with the price-derived signals (`drawdown`, `price_crash`, `price_spike`)
switched off and prints the confusion tables and `DANGER` rates instead of writing the report: the
*dead* label is drawn from the same price history, so this shows what the rest of the engine sees
(see "Reading these numbers honestly" in the report).
`scripts/record.ts` records new fixtures.

## Fixtures

- `test/fixtures/cg/`: real CoinGecko Pro responses, Analyst endpoints included, recorded 2026-12-08 at about 20:42 UTC. Tokens: BONK, JUP, USDC, a pump.fun token minutes old (`pump_fresh`), a PumpSwap token whose pool was drained (`rug_pumpswap`), a PumpSwap token six hours old with a partial liquidity pull (`pumpswap_new`), BONK's main pool address (`pool_bonk`) and a random address (`missing`). Files named `*.404.json` and `*.400.json` keep the error bodies.
- `test/fixtures/cg/lists/`: trending and new pools, `search/pools?query=bonk`, `tokens/multi` and, under `tokens/`, token and info responses of every list item judged, recorded 2026-12-09 at about 23:35 UTC (`RECORDED_AT`). List tests run on that clock (`LISTS_NOW`).
- `test/fixtures/cg/pump_new/`: a pump.fun token minutes old, recorded 2026-12-10 at about 01:05 UTC from `new_pools`: `top_holders` answers `{"data": []}` and the holder stats are null (the shape that made `/holders` fail with 502).
- `test/fixtures/cg/v12/` and `cg/coins/`: v1.2 cases recorded 2026-12-10 at about 01:05 UTC (`v12/RECORDED_AT`, `V12_NOW`): STRN (stale LP label), JOSE, two MONERO copies, ETCHY, UBF, STELLAR, HYPE, Starknet, mSOL, 20 trending pools, and CoinGecko `/coins/{id}` and `/search` answers.
- `test/fixtures/rpc/recorded.json`: Solana mainnet JSON-RPC responses (token accounts of a public wallet, `.skr` name accounts), keyed by method and params, recorded at the same time.
- `test/fixtures/gt-public/`: the same kinds of tokens taken from the public GeckoTerminal API (plus a dumped bonding-curve token, `rug`). They are kept to compare response shapes.

None of the fixtures are synthetic. Tests pin the clock to the recording time (`NOW` in `test/helpers.ts`).

# Sniff worker

Cloudflare Worker behind the Sniff Android app. It turns a Solana token or pool address into an
explainable verdict built on CoinGecko onchain data, lists trending, new, searched and held tokens with
their verdict level, records signed community votes, resolves `.skr` names, and proxies Jupiter buys and
sells. The CoinGecko key lives only in Worker secrets.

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
| `SOLANA_RPC_URL` | secret, recommended | Mainnet RPC (e.g. Helius) for wallet balances, `.skr` names and the Seeker Genesis Token check. Without it, votes count as unverified, `.skr` names fall back to public endpoints, and `/wallet/{address}/tokens` returns `502`: `api.mainnet-beta.solana.com` refuses requests from Workers (it blocks the `CF-Worker` header, under `wrangler dev` too) and PublicNode, the second fallback, blocks `getTokenAccountsByOwner`. |
| `RATE_LIMIT_PER_MIN` | var | Default-bucket limit used only when the `RATE_LIMITER` binding is missing. |
| `CG_DAILY_BUDGET` | var | CoinGecko calls per UTC day before the breaker refuses new ones (default 15000; Analyst gives 500k credits a month). |
| `SUBREQUEST_LIMIT` | var | Subrequests (fetch + Cache API calls) one request may make: 50 on Workers Free (default), 1000 on Paid. Cache API reads and writes are skipped near the limit. |
| `NONCE_SECRET` | secret, recommended | HMAC key for vote nonces and swap order ids. Without it the key is derived from `COINGECKO_API_KEY`; without both, a fixed dev key is used. Changing it invalidates outstanding nonces and orders (5 and 3 minutes). |

### Caching and quotas (Workers Free)

`src/lib/cache.ts` keeps the `get`/`put` interface and routes each key by prefix:

- Verdicts, chart, holders, activity, discover, search and wallet lists go to the Cache API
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
expensive on a cache miss (`/wallet/{address}/tokens`, `/search`, `/verdict?depth=full`, `/watch/check`)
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
| GET | `/v1/search?q=` | 300 s |
| GET | `/v1/wallet/{address}/tokens` | 60 s |
| GET | `/v1/name/{address}` | 1 day |
| GET | `/v1/swap/order?mint&lamports&taker` | none |
| GET | `/v1/swap/sell?mint&amount&taker` | none |
| POST | `/v1/swap/execute` | none |

Errors always come back as `{ "error": { "code", "message" } }`, with the codes listed in the contract.

Votes: `/auth/nonce` is stateless (8 random bytes + a 64-bit HMAC of them, the wallet and `issuedAt`),
so it writes nothing. `/flags` checks the MAC and age, then the signature, and only then inserts the
nonce into `used_nonces` (insert-if-absent, so it stays single use); expired rows are deleted in
`waitUntil` after a vote. The signed message format is unchanged.

Swaps: `requestId` returned by `/swap/order` and `/swap/sell` is Jupiter's id wrapped as
`<id>.<expiry>.<HMAC(id|taker|expiry)>` (opaque to clients, valid 3 minutes). `/swap/execute` reads the
taker from the signed transaction's fee payer and answers `400 BAD_REQUEST "Unknown or expired order."`
for anything else, without calling Jupiter. Buys are capped at 100 SOL; `/execute` waits up to 55 s.

`fast` makes 2 CoinGecko calls (token with top pools, token info). `full` adds the main pool with
volume breakdown and, with `CG_ANALYST=1`, the five Analyst endpoints, all in parallel. A failed
call drops only the signals that depend on it. A failed token call returns `502 UPSTREAM`.

### Lists (contract v1.1)

All list endpoints return contract "token list items". `level`/`headline` come from `fast` verdicts,
computed 5 at a time and shared with `/verdict` through the same cache; a verdict that fails leaves
`level: null` and never fails the list.

- `/discover` takes CoinGecko's trending or new Solana pools, keeps one item per base token (≤ 20) and
  judges the first 10. Cold: 1 list call + up to 20 verdict calls, about 2.5 s.
- `/search` takes `search/pools` for Solana and groups pools by base token. Each token is shown with
  its deepest matching pool, and tokens are ordered by the liquidity of their matched pools, so the
  real BONK ranks above look-alikes named "bonk". The first 5 are judged.
- `/wallet/{address}/tokens` reads the wallet's SPL Token and Token-2022 accounts
  (`getTokenAccountsByOwner`, `jsonParsed`), sums them per mint and prices them with
  `tokens/multi` (30 addresses per call, `include=top_pools`). Unpriced 0-decimal tokens (NFTs), zero
  balances and priced balances under $0.01 are dropped; unpriced fungible balances stay with
  `valueUsd: null`. Sorted by value, ≤ 50 items, the first 20 priced ones judged.
- `/name/{address}` returns the wallet's primary `.skr` name (`@solana-mobile/skr-domain`
  `getPrimarySkrDomain`, two `getAccountInfo` calls), else the first name it owns
  (`getSkrDomains`, best effort: `getProgramAccounts` is blocked by public endpoints). The library
  runs on a kit transport over the worker's own `fetch`.
- `/swap/sell` proxies Jupiter `/order` with the token as input and wSOL as output. `/swap/order` and
  `/swap/sell` also return `inputMint`, `outputMint`, `inAmount`, `minOutAmount`/`minOutAmountUi`
  (Jupiter `otherAmountThreshold`) and `slippageBps`. On a sell, Jupiter's balance errors name the
  missing asset (the token, or SOL for fees) and map to `INSUFFICIENT_SOL`.

## How the CoinGecko API is used

All paths are under `/onchain/networks/solana`.

| Endpoint | Plan | Signals / fields | Code |
|---|---|---|---|
| `/tokens/{mint}?include=top_pools&include_composition=true` | any | market block, main pool, `liquidity`, `pool_age`, `fdv_liquidity`, `exit_cost`, `sell_pressure` (fast), `unique_buyers` | `src/verdict/pools.ts`, `src/verdict/signals.ts` |
| `/tokens/{mint}/info` | any | `mint_authority`, `freeze_authority`, `honeypot`, `top10_share`, `dev_share`, `gt_score`, `launchpad`; holders count and distribution | `src/verdict/signals.ts`, `src/routes/token.ts` |
| `/pools/{pool}?include=base_token,quote_token,dex&include_volume_breakdown=true` | any | pool → mint resolution; `sell_pressure` by buy/sell volume (full) | `src/verdict/service.ts` |
| `/pools/{pool}/ohlcv/{timeframe}` | any | `/chart` | `src/routes/token.ts` |
| `/pools/{pool}/trades` | any | `/activity` large trades without Analyst | `src/routes/token.ts` |
| `/tokens/{mint}/top_holders?holders=40&include_pnl_details=true` | Analyst | `top_holders_labeled` (re-grades `top10_share` without pools and exchanges), `insider_pnl`, `/holders` top list | `src/verdict/signals.ts`, `src/verdict/engine.ts` |
| `/tokens/{mint}/holders_chart?days=7` | Analyst | `holders_trend`, `/holders` trend | same |
| `/tokens/{mint}/top_traders` | Analyst | `early_traders_exited` | same |
| `/tokens/{mint}/trades?trading_period=1d` | Analyst | `large_sells`, `/activity` | same |
| `/pools/{pool}/liquidity_events?per_page=50` | Analyst, PumpSwap and Meteora DAMM v2 only | `liquidity_removed`, `/activity` | same |
| `/trending_pools?include=base_token`, `/new_pools?include=base_token` | any | `/discover` | `src/lists/items.ts` |
| `/onchain/search/pools?network=solana&include=base_token` | any | `/search` | same |
| `/tokens/multi/{addresses}?include=top_pools` | any | `/wallet/{address}/tokens` pricing | `src/lists/wallet.ts` |
| `/pools/megafilter` | paid | backtest candidate search only | `scripts/backtest.ts` |

## Verdict rules

Thresholds live in `T` in `src/verdict/signals.ts`.

| Signal | warn | danger |
|---|---|---|
| `mint_authority` active | — | yes |
| `freeze_authority` active | yes | — |
| `honeypot` | — | `is_honeypot = yes` |
| `liquidity` (main pool reserve) | < $50k | < $10k |
| `pool_age` (main pool) | < 24 h | < 1 h |
| `top10_share` | > 30% | > 50% |
| `dev_share` | > 10% | > 20% |
| `sell_pressure`, last hour, at least 20 trades or $1k volume | sells > 2× buys | > 4× and price −30% |
| `fdv_liquidity` (FDV / token-side reserve across pools) | > 100 | > 500 |
| `gt_score` | < 40 | < 15 |
| `launchpad` (still on bonding curve) | info | — |
| `exit_cost` (price impact of a $1,000 sell) | > 5% | > 20% |
| `unique_buyers` (24 h buyers ÷ buys, at least 50 buys) | < 0.2 | — |
| `holders_trend` (24 h change) | ≤ −2% | ≤ −10% |
| `top_holders_labeled` | info; re-grades `top10_share` | — |
| `insider_pnl` (top-5 wallet up 20×) | yes | — |
| `early_traders_exited` (3 of top 5 sold out) | info | — |
| `large_sells` (one sell > 5% of the token's liquidity, 24 h) | yes | — |
| `liquidity_removed` (24 h, share of pool) | > 10% | > 30% |

Combining the signals into a level:

- Any `danger` gives `DANGER`. Two or more `warn` give `CAUTION`. Anything else gives `NO_RED_FLAGS`. A token with no pools gives `UNKNOWN`. An unknown address returns 404.
- Every signal carries `why`: one plain line on why the fact matters to a buyer (`WHY` in `src/verdict/signals.ts`).
- **Established** tokens (contract v1.1: a CoinGecko coin id, or `gt_verified`, or a main pool older than 180 days holding ≥ $1M):
  `top10_share`, `fdv_liquidity` and `unique_buyers` become `info`, with a `why` about exchanges, treasuries and centralized-exchange trading; `early_traders_exited` is dropped.
  When their liquidity is spread over many pools (total reserve ≥ 2× the main pool's), `liquidity` is graded on the total and the single-pool `exit_cost` estimate is capped at `warn`
  (backtest: DRIFT's main pool holds $7k of $117k, the estimate said 37%, a real $1,000 Jupiter sell cost 6.7%).
- **Issuer-backed** tokens (a coin id **and** `gt_verified`, e.g. USDC) have `mint_authority` and `freeze_authority` at `info`. A coin id alone does not excuse a live mint authority.
- Never capped, for any token: `honeypot`, `liquidity_removed`, `dev_share`, `sell_pressure`, `holders_trend`, `large_sells`, `pool_age`, and `liquidity` measured on a single pool.
- `headline`: for `DANGER` and `CAUTION`, the heaviest signal, ties broken by a fixed priority (honeypot, liquidity removal, mint authority, liquidity, exit cost, concentration, and so on). For `NO_RED_FLAGS`, a positive count of what was checked: "No red flags in 13 checks", or "No major red flags in 12 checks" when one `warn` is present (that caveat stays in its signal).
- `score` is informational and always stays inside its level's band: DANGER 1–30, CAUTION 31–69, NO_RED_FLAGS 70–100.

Main pool: the deepest pool by `reserve_in_usd` whose two sides are not wildly lopsided. A pool with a side ≥ $10k and the other side under 2% of it counts as a fake reserve and is skipped, as with USDC's top pools. Bonding-curve venues are exempt.

Exit cost: the constant-product estimate `impact = x / (pool token side + x)` on the main pool. For concentrated-liquidity pools this is an approximation.

## Backtest

`pnpm backtest` runs the production engine (`computeVerdict`, `fast` and `full`) on live CoinGecko
data for a labelled set of Solana tokens and writes [`../docs/backtest.md`](../docs/backtest.md):
method, labelled set with the reason for each label, level per token, confusion tables and misses.
`pnpm backtest -- --label` draws a new set: it verifies the established mints against their CoinGecko
coin ids, finds unlisted pools 1–14 days old with `/pools/megafilter`, and labels a token *rugged*
(liquidity events show ≥ 50% and ≥ $5k withdrawn) or *dead* (last hourly close ≥ 90% below its peak),
from history only. The set is frozen in `scripts/backtest-set.json`; analysis notes in
`scripts/backtest-notes.md` are copied into the report. Requests are spaced 160 ms apart (≤ 375/min).

## Fixtures

- `test/fixtures/cg/`: real CoinGecko Pro responses, Analyst endpoints included, recorded 2026-12-08 at about 20:42 UTC. Tokens: BONK, JUP, USDC, a pump.fun token minutes old (`pump_fresh`), a PumpSwap token whose pool was drained (`rug_pumpswap`), a PumpSwap token six hours old with a partial liquidity pull (`pumpswap_new`), BONK's main pool address (`pool_bonk`) and a random address (`missing`). Files named `*.404.json` and `*.400.json` keep the error bodies.
- `test/fixtures/cg/lists/`: trending and new pools, `search/pools?query=bonk`, `tokens/multi` and, under `tokens/`, token and info responses of every list item judged, recorded 2026-12-09 at about 23:35 UTC (`RECORDED_AT`). List tests run on that clock (`LISTS_NOW`).
- `test/fixtures/cg/pump_new/`: a pump.fun token minutes old, recorded 2026-12-10 at about 01:05 UTC from `new_pools`: `top_holders` answers `{"data": []}` and the holder stats are null (the shape that made `/holders` fail with 502).
- `test/fixtures/rpc/recorded.json`: Solana mainnet JSON-RPC responses (token accounts of a public wallet, `.skr` name accounts), keyed by method and params, recorded at the same time.
- `test/fixtures/gt-public/`: the same kinds of tokens taken from the public GeckoTerminal API (plus a dumped bonding-curve token, `rug`). They are kept to compare response shapes.

None of the fixtures are synthetic. Tests pin the clock to the recording time (`NOW` in `test/helpers.ts`).

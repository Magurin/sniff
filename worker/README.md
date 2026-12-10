# Sniff worker

Cloudflare Worker behind the Sniff Android app. It turns a Solana token or pool address into an
explainable verdict built on CoinGecko onchain data, lists trending, new, searched and held tokens with
their verdict level, records signed community votes, resolves `.skr` names, and proxies Jupiter buys and
sells. The CoinGecko key lives only in Worker secrets.

Stack: Hono, TypeScript, vitest. KV caches responses, D1 stores votes and single-use nonces,
the Workers Rate Limiting API limits each client IP. Network: Solana mainnet.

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
| `RATE_LIMIT_PER_MIN` | var | Per-IP limit used only when the `RATE_LIMITER` binding is missing. |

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
pnpm deploy
```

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

`fast` makes 2 CoinGecko calls (token with top pools, token info), plus one `/coins/{id}` call
(cached a day) for a CoinGecko-listed token whose main pool is younger than 30 days or which keeps a
mint or freeze authority. Both depths are graded on one snapshot of these facts, cached 60 s: a full
check right after a fast one sees the same numbers, its level is never below the fast level
(`verdict.fastLevel`), and it rewrites the cached fast verdict from the same facts. `full` adds, in
parallel and with `CG_ANALYST=1`, the Analyst endpoints, the token's hourly OHLCV (or the cached hour
chart), the coin search for look-alikes, and the main pool's detail when the LP-lock check applies.
A failed call drops only the signals that depend on it. A failed token call returns `502 UPSTREAM`;
a failed info or coin call makes the verdict `partial` (never `NO_RED_FLAGS`, cached 10 s).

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
| `/tokens/{mint}?include=top_pools&include_composition=true` | any | market block, main pool, `liquidity`, `fake_liquidity`, `pool_age`, `price_spike`, `price_crash`, `fdv_liquidity`, `exit_cost`, `sell_pressure`, `few_sellers`, `unique_buyers`; pools' share of supply for `top10_share` | `src/verdict/pools.ts`, `src/verdict/signals.ts` |
| `/tokens/{mint}/info` | any | `mint_authority`, `freeze_authority`, `honeypot`, `top10_share`, `top40_share`, `dev_share`, `gt_score`, `bonding_curve`; holders count and distribution | `src/verdict/signals.ts`, `src/routes/token.ts` |
| `/pools/{pool}?include=base_token,quote_token,dex&include_volume_breakdown=true` | any | pool → mint resolution; `lp_unlocked` and sell-volume context (full) | `src/verdict/service.ts` |
| `/tokens/{mint}/ohlcv/hour?limit=168` | paid | `drawdown` (full; the cached `/chart?tf=hour` is used when present) | `src/verdict/service.ts` |
| main API `/coins/{id}` (cached 1 day) | any key | rank and categories for "established" and "issuer-backed"; X handle and Solana mint of look-alike coins | `src/verdict/coins.ts` |
| main API `/search?query={symbol}` (cached 1 day) | any key | `impersonation` (full; fast only from cache) | `src/verdict/coins.ts` |
| `/pools/{pool}/ohlcv/{timeframe}` | any | `/chart` | `src/routes/token.ts` |
| `/pools/{pool}/trades` | any | `/activity` large trades without Analyst | `src/routes/token.ts` |
| `/tokens/{mint}/top_holders?holders=40&include_pnl_details=true` | Analyst | `top_holders_labeled` (context only), `insider_pnl`, `/holders` top list | `src/verdict/signals.ts`, `src/verdict/engine.ts` |
| `/tokens/{mint}/holders_chart?days=7` | Analyst | `holders_trend`, `/holders` trend | same |
| `/tokens/{mint}/top_traders` | Analyst | `early_traders_exited` (not fetched for established tokens) | same |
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
| `top10_share` (minus the token's pools' live share of supply) | > 30% | > 50% |
| `top40_share` (top 40 minus pools; full) | > 80% | — |
| `dev_share` | > 10% | > 20% |
| `sell_pressure`, last hour, at least 20 trades (counts at both depths) | sells > 2× buys | > 4× and price −30% |
| `few_sellers` (24 h sellers ÷ buyers, ≥ 100 buyers, pool with most buyers, no bonding curve) | < 0.35 | < 0.2 |
| `price_crash` (main pool, 24 h or 6 h, not established) | ≤ −50% | ≤ −80% |
| `fake_liquidity` (token side ≥ $100k with the other side < 2% of it, or ≥ $100M reserve ≥ 90% token trading < 1% a day; not established) | — | yes |
| `impersonation` (same ticker or name as a CoinGecko top-500 coin, other contract; not established) | yes | same X account |
| `fdv_liquidity` (FDV / token-side reserve across pools) | > 100 | > 500 |
| `gt_score` (a fair score is shown only for established tokens) | < 40 | < 15 |
| `bonding_curve` (still on a launchpad curve; replaces `launchpad`) | info | — |
| `exit_cost` (price impact of a $1,000 sell) | > 5% | > 20% |
| `unique_buyers` (24 h buyers ÷ buys, at least 50 buys) | < 0.2 | — |
| `holders_trend` (24 h change) | ≤ −2% | ≤ −10% |
| `top_holders_labeled` | info (context; never re-grades) | — |
| `insider_pnl` (top-5 wallet up 20×) | yes | — |
| `early_traders_exited` (3 of top 5 sold out) | info | — |
| `large_sells` (one sell > 5% of the token's liquidity, 24 h) | yes | — |
| `liquidity_removed` (24 h, share of pool) | > 10% | > 30% |
| `lp_unlocked` (constant-product main pool < 7 days, not launchpad-made; full) | < 50% locked | — |
| `drawdown` (last hourly close vs 7-day peak; full; not established) | ≥ 75% | ≥ 90% |

Combining the signals into a level:

- Any `danger` gives `DANGER`. Two or more `warn` give `CAUTION`. Anything else gives `NO_RED_FLAGS`. A token with no pools gives `UNKNOWN`. An unknown address returns 404.
- Every signal carries `why`: one plain line on why the fact matters to a buyer (`WHY` in `src/verdict/signals.ts`).
- **Established** tokens (v1.2: a CoinGecko coin id or `gt_verified` **and** a main pool ≥ 30 days old or a CoinGecko rank ≤ 1000; or a main pool older than 180 days holding ≥ $1M):
  `top10_share`, `top40_share`, `fdv_liquidity`, `unique_buyers`, `few_sellers` and `gt_score` become `info`, with a `why` about exchanges, treasuries and centralized-exchange trading; `early_traders_exited` is dropped; `price_crash`, `drawdown`, `fake_liquidity` and `impersonation` are not computed.
  When their liquidity is spread over many pools (total reserve ≥ 2× the main pool's), `liquidity` is graded on the total and the single-pool `exit_cost` estimate is capped at `warn`
  (backtest: DRIFT's main pool holds $7k of $117k, the estimate said 37%, a real $1,000 Jupiter sell cost 6.7%).
- **Issuer-backed** tokens (a coin id **and** `gt_verified` **and** a CoinGecko category for stablecoins, liquid staking, wrapped or bridged assets: USDC, mSOL) have `mint_authority` and `freeze_authority` at `info`. Other established tokens with both listings (e.g. SKR) get `mint_authority` as a `warn` explained by the team's control of supply. A coin id alone does not excuse a live mint authority.
- Never capped, for any token: `honeypot`, `liquidity_removed`, `dev_share`, `sell_pressure`, `holders_trend`, `large_sells`, `pool_age`, and `liquidity` measured on a single pool.
- `partial` (an info or coin call failed): never `NO_RED_FLAGS` (at least `CAUTION`, "Some checks could not run right now"), cached 10 s.
- `headline`: for `DANGER` and `CAUTION`, the heaviest signal, ties broken by a fixed priority (`HEADLINE_PRIORITY`: fake liquidity, honeypot, liquidity removal, few sellers, impersonation, mint authority, price crash, liquidity, exit cost, drawdown, concentration, and so on). On a bonding curve the thin-liquidity headline reads "Still on a bonding curve". For `NO_RED_FLAGS`, a positive count of what was checked: "No red flags in 13 checks", or "No major red flags in 12 checks" when one `warn` is present (that caveat stays in its signal).
- `score` is informational and always stays inside its level's band: DANGER 1–30, CAUTION 31–69, NO_RED_FLAGS 70–100.

Main pool: the deepest pool by `reserve_in_usd` whose two sides are not wildly lopsided. A pool with a side ≥ $10k and the other side under 2% of it counts as a fake reserve and is skipped, as with USDC's top pools. Bonding-curve venues are exempt. The previous verdict's main pool is kept unless another pool is at least 1.5× deeper. `market.liquidityUsd` never includes a fake reserve.

Exit cost: the constant-product estimate `impact = x / (pool token side + x)` on the main pool. For concentrated-liquidity pools this is an approximation.

## Backtest

`pnpm backtest` runs the production engine (`computeVerdicts`: `fast` and `full` on one snapshot) on live CoinGecko
data for a labelled set of Solana tokens and writes [`../docs/backtest.md`](../docs/backtest.md):
method, labelled set with the reason for each label, level per token, confusion tables and misses.
`pnpm backtest -- --label` draws a new set: it verifies the established mints against their CoinGecko
coin ids, finds unlisted pools 1–14 days old with `/pools/megafilter`, and labels a token *rugged*
(liquidity events show ≥ 50% and ≥ $5k withdrawn) or *dead* (last hourly close ≥ 90% below its peak),
from history only. `pnpm backtest -- --label-young` adds the young-healthy control group (3–14-day-old
tokens still trading both ways near their peak). The set is frozen in `scripts/backtest-set.json`;
analysis notes in `scripts/backtest-notes.md` are copied into the report. Requests are spaced 160 ms
apart (≤ 375/min); with `BACKTEST_CACHE=<dir>` raw answers are kept on disk and replayed, so
re-grading after an engine change costs no credits. `scripts/record.ts` records new fixtures.

## Fixtures

- `test/fixtures/cg/`: real CoinGecko Pro responses, Analyst endpoints included, recorded 2026-12-08 at about 20:42 UTC. Tokens: BONK, JUP, USDC, a pump.fun token minutes old (`pump_fresh`), a PumpSwap token whose pool was drained (`rug_pumpswap`), a PumpSwap token six hours old with a partial liquidity pull (`pumpswap_new`), BONK's main pool address (`pool_bonk`) and a random address (`missing`). Files named `*.404.json` and `*.400.json` keep the error bodies.
- `test/fixtures/cg/lists/`: trending and new pools, `search/pools?query=bonk`, `tokens/multi` and, under `tokens/`, token and info responses of every list item judged, recorded 2026-12-09 at about 23:35 UTC (`RECORDED_AT`). List tests run on that clock (`LISTS_NOW`).
- `test/fixtures/cg/v12/` and `cg/coins/`: v1.2 cases recorded 2026-12-10 at about 01:05 UTC (`v12/RECORDED_AT`, `V12_NOW`): STRN (stale LP label), JOSE, two MONERO copies, ETCHY, UBF, STELLAR, HYPE, Starknet, mSOL, 20 trending pools, and CoinGecko `/coins/{id}` and `/search` answers.
- `test/fixtures/rpc/recorded.json`: Solana mainnet JSON-RPC responses (token accounts of a public wallet, `.skr` name accounts), keyed by method and params, recorded at the same time.
- `test/fixtures/gt-public/`: the same kinds of tokens taken from the public GeckoTerminal API (plus a dumped bonding-curve token, `rug`). They are kept to compare response shapes.

None of the fixtures are synthetic. Tests pin the clock to the recording time (`NOW` in `test/helpers.ts`).

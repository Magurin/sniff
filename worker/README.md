# Sniff worker

Cloudflare Worker behind the Sniff Android app. It turns a Solana token or pool address into an
explainable verdict built on CoinGecko onchain data, records signed community votes, and proxies
Jupiter swaps. The CoinGecko key lives only in Worker secrets.

Stack: Hono, TypeScript, vitest. KV caches responses, D1 stores votes and single-use nonces,
the Workers Rate Limiting API limits each client IP. Network: Solana mainnet.

The app ↔ backend contract is frozen in [`../contracts/api.md`](../contracts/api.md).

## Run locally

```sh
pnpm install
cp .dev.vars.example .dev.vars      # put your keys here; the file is git-ignored
pnpm db:migrate:local               # create the local D1 tables
pnpm dev                            # http://127.0.0.1:8787 (emulator: adb reverse tcp:8787 tcp:8787)
pnpm test                           # vitest on recorded CoinGecko fixtures
pnpm typecheck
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
| `SOLANA_RPC_URL` | secret, optional | Mainnet RPC for the Seeker Genesis Token check. Without it, every vote counts as unverified. |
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
| GET | `/v1/swap/order?mint&lamports&taker` | none |
| POST | `/v1/swap/execute` | none |

Errors always come back as `{ "error": { "code", "message" } }`, with the codes listed in the contract.

`fast` makes 2 CoinGecko calls (token with top pools, token info). `full` adds the main pool with
volume breakdown and, with `CG_ANALYST=1`, the five Analyst endpoints, all in parallel. A failed
call drops only the signals that depend on it. A failed token call returns `502 UPSTREAM`.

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
- Established tokens (`gt_verified` or a CoinGecko coin id) have these signals capped: authorities and `fdv_liquidity`, `unique_buyers` at `info`, `top10_share` at `warn`. `early_traders_exited` is dropped for them.
- `headline` is the heaviest signal, ties broken by a fixed priority (honeypot, liquidity removal, mint authority, liquidity, exit cost, concentration, and so on).
- `score` is informational and always stays inside its level's band: DANGER 1–30, CAUTION 31–69, NO_RED_FLAGS 70–100.

Main pool: the deepest pool by `reserve_in_usd` whose two sides are not wildly lopsided. A pool with a side ≥ $10k and the other side under 2% of it counts as a fake reserve and is skipped, as with USDC's top pools. Bonding-curve venues are exempt.

Exit cost: the constant-product estimate `impact = x / (pool token side + x)` on the main pool. For concentrated-liquidity pools this is an approximation.

## Fixtures

- `test/fixtures/cg/`: real CoinGecko Pro responses, Analyst endpoints included, recorded 2026-12-08 at about 20:42 UTC. Tokens: BONK, JUP, USDC, a pump.fun token minutes old (`pump_fresh`), a PumpSwap token whose pool was drained (`rug_pumpswap`), a PumpSwap token six hours old with a partial liquidity pull (`pumpswap_new`), BONK's main pool address (`pool_bonk`) and a random address (`missing`). Files named `*.404.json` and `*.400.json` keep the error bodies.
- `test/fixtures/gt-public/`: the same kinds of tokens taken from the public GeckoTerminal API (plus a dumped bonding-curve token, `rug`). They are kept to compare response shapes.

None of the fixtures are synthetic. Tests pin the clock to the recording time (`NOW` in `test/helpers.ts`).

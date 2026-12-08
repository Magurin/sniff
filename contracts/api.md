# Sniff API contract v1 (frozen)

Owner: lead. Streams must not change this file; request changes in your report.

Base URL: `https://<worker>.workers.dev` (dev: `http://10.0.2.2:8787` from the Android emulator).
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

`200 { "ok": true, "version": "0.1.0", "analyst": true }` — `analyst` mirrors env flag `CG_ANALYST`.

## GET /v1/token/{address}/verdict?depth=fast|full

`address`: base58, 32–44 chars. May be a token mint or a pool address (resolved to the pool's base token).
`depth` default `fast`. `fast` = token + info calls only (target ≤ 1.5 s). `full` = all signals.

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
      "source": "CoinGecko endpoint path template, e.g. tokens/{mint}/info"
    }
  ],
  "exit": { "impactPct100": "string|null", "impactPct1000": "string|null" },
  "community": { "scam": 0, "legit": 0, "verifiedScam": 0, "verifiedLegit": 0 },
  "attribution": { "text": "Data provided by CoinGecko", "url": "https://www.coingecko.com" },
  "asOf": "ISO",
  "cacheTtlSec": 60
}
```

- `score`: 0–100, higher = fewer red flags. Informational; `level` is authoritative.
- `signals` sorted by severity (danger, warn, info, ok), then by id.
- Signal ids: `mint_authority`, `freeze_authority`, `honeypot`, `liquidity`, `pool_age`, `top10_share`, `dev_share`, `sell_pressure`, `fdv_liquidity`, `gt_score`, `launchpad`, `exit_cost`, `unique_buyers`, `holders_trend`, `top_holders_labeled`, `insider_pnl`, `early_traders_exited`, `large_sells`, `liquidity_removed`. Clients must tolerate unknown ids.
- Words "safe"/"guaranteed" never appear in any string.

## GET /v1/token/{mint}/chart?tf=minute|hour|day

`tf` default `hour`. Uses the main pool.
`200 { "mint": "", "pool": "", "tf": "hour", "candles": [[unixSec, "o", "h", "l", "c", "vUsd"], ...], "attribution": {...} }` (oldest first, ≤ 200 candles).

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
`200 { "requestId": "", "transaction": "base64 unsigned v0 tx", "lastValidBlockHeight": "string", "inLamports": "", "outAmount": "raw units string", "outAmountUi": "decimal string", "priceImpactPct": "string|null", "feeBps": 0, "router": "string" }`
Errors: `INSUFFICIENT_SOL` (Jupiter errorCode 1/2), `UPSTREAM`.

## POST /v1/swap/execute

Body `{ "requestId": "", "signedTransaction": "base64" }` → proxies Jupiter `POST /swap/v2/execute`.
`200 { "status": "Success", "signature": "base58", "outAmount": "string|null" }`; `502 SWAP_FAILED` with Jupiter's error in `message`.
The client signs with `signTransactions` (NOT sign-and-send); Jupiter broadcasts.

## Caching (server side)

verdict 60 s, chart 300 s, holders 300 s, activity 60 s, NOT_FOUND 30 s.

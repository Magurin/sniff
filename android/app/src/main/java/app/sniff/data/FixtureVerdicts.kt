package app.sniff.data

// Generated from contracts/fixtures/verdict-*.json (FixturesInSyncTest keeps them equal).
// Used by Compose previews and by the debug-only demo addresses in FixtureSniffApi.

internal object FixtureVerdictJson {
    const val DANGER = """
{
  "mint": "FixtureDanger1111111111111111111111111111pump",
  "resolvedFrom": "token",
  "token": { "name": "Moon Frog", "symbol": "MFROG", "decimals": 6, "imageUrl": null, "coingeckoCoinId": null, "gtVerified": false },
  "market": {
    "priceUsd": "0.0000412", "fdvUsd": "41200", "liquidityUsd": "6150", "volume24hUsd": "88400",
    "priceChange": { "m5": "-12.4", "h1": "-38.9", "h24": "210.5" },
    "mainPool": { "address": "FixturePooLDanger11111111111111111111111111", "dex": "pumpswap", "name": "MFROG / SOL", "createdAt": "2026-12-09T10:41:00Z" }
  },
  "verdict": { "level": "DANGER", "score": 12, "headline": "Top 10 wallets hold 82% of supply", "depth": "full" },
  "signals": [
    { "id": "top10_share", "severity": "danger", "title": "Concentrated supply", "detail": "The 10 largest wallets hold 82% of the supply.", "value": "82%", "source": "tokens/{mint}/info" },
    { "id": "liquidity", "severity": "danger", "title": "Thin liquidity", "detail": "The main pool holds $6.2k; a $1,000 sell would move the price by about 28%.", "value": "$6.2k", "source": "tokens/{mint}?include=top_pools" },
    { "id": "pool_age", "severity": "danger", "title": "Brand-new pool", "detail": "The main pool was created 47 minutes ago.", "value": "47m", "source": "tokens/{mint}/pools" },
    { "id": "sell_pressure", "severity": "warn", "title": "Heavy selling", "detail": "Sells outnumbered buys 3.1 to 1 in the last hour.", "value": "3.1x", "source": "pools/{pool}" },
    { "id": "early_traders_exited", "severity": "info", "title": "Early traders cashed out", "detail": "4 of the 5 most profitable traders have sold their whole position.", "value": "4/5", "source": "tokens/{mint}/top_traders" },
    { "id": "mint_authority", "severity": "ok", "title": "Mint authority revoked", "detail": "No one can create new tokens.", "value": null, "source": "tokens/{mint}/info" }
  ],
  "exit": { "impactPct100": "3.1", "impactPct1000": "28.4" },
  "community": { "scam": 14, "legit": 1, "verifiedScam": 6, "verifiedLegit": 0 },
  "attribution": { "text": "Data provided by CoinGecko", "url": "https://www.coingecko.com" },
  "asOf": "2026-12-09T11:28:00Z",
  "cacheTtlSec": 60
}
"""

    const val CAUTION = """
{
  "mint": "FixtureCaution111111111111111111111111111111",
  "resolvedFrom": "pool",
  "token": { "name": "Seeker Cat", "symbol": "SCAT", "decimals": 6, "imageUrl": null, "coingeckoCoinId": null, "gtVerified": false },
  "market": {
    "priceUsd": "0.00318", "fdvUsd": "3180000", "liquidityUsd": "41200", "volume24hUsd": "512000",
    "priceChange": { "m5": "0.8", "h1": "-4.2", "h24": "18.1" },
    "mainPool": { "address": "FixturePooLCaution1111111111111111111111111", "dex": "raydium", "name": "SCAT / SOL", "createdAt": "2026-12-07T08:00:00Z" }
  },
  "verdict": { "level": "CAUTION", "score": 54, "headline": "FDV is 77x the pool liquidity", "depth": "fast" },
  "signals": [
    { "id": "fdv_liquidity", "severity": "warn", "title": "Valuation far above liquidity", "detail": "Fully diluted value is 77 times the liquidity in its pools.", "value": "77x", "source": "tokens/{mint}" },
    { "id": "liquidity", "severity": "warn", "title": "Modest liquidity", "detail": "The main pool holds $41k.", "value": "$41k", "source": "tokens/{mint}?include=top_pools" },
    { "id": "top10_share", "severity": "ok", "title": "Spread-out supply", "detail": "The 10 largest wallets hold 24% of the supply.", "value": "24%", "source": "tokens/{mint}/info" },
    { "id": "mint_authority", "severity": "ok", "title": "Mint authority revoked", "detail": "No one can create new tokens.", "value": null, "source": "tokens/{mint}/info" },
    { "id": "freeze_authority", "severity": "ok", "title": "Freeze authority revoked", "detail": "No one can freeze your tokens.", "value": null, "source": "tokens/{mint}/info" }
  ],
  "exit": { "impactPct100": "0.5", "impactPct1000": "4.8" },
  "community": { "scam": 2, "legit": 3, "verifiedScam": 0, "verifiedLegit": 1 },
  "attribution": { "text": "Data provided by CoinGecko", "url": "https://www.coingecko.com" },
  "asOf": "2026-12-09T11:28:00Z",
  "cacheTtlSec": 60
}
"""

    const val NO_RED_FLAGS = """
{
  "mint": "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263",
  "resolvedFrom": "token",
  "token": { "name": "Bonk", "symbol": "BONK", "decimals": 5, "imageUrl": null, "coingeckoCoinId": "bonk", "gtVerified": true },
  "market": {
    "priceUsd": "0.0000214", "fdvUsd": "1890000000", "liquidityUsd": "18400000", "volume24hUsd": "61200000",
    "priceChange": { "m5": "0.1", "h1": "-0.6", "h24": "2.3" },
    "mainPool": { "address": "FixturePooLBonk11111111111111111111111111111", "dex": "orca", "name": "BONK / SOL", "createdAt": "2023-01-05T00:00:00Z" }
  },
  "verdict": { "level": "NO_RED_FLAGS", "score": 91, "headline": "No red flags in liquidity, holders or authorities", "depth": "full" },
  "signals": [
    { "id": "liquidity", "severity": "ok", "title": "Deep liquidity", "detail": "The main pool holds $18.4M.", "value": "$18.4M", "source": "tokens/{mint}?include=top_pools" },
    { "id": "top10_share", "severity": "ok", "title": "Spread-out supply", "detail": "The 10 largest wallets hold 21% of the supply.", "value": "21%", "source": "tokens/{mint}/info" },
    { "id": "mint_authority", "severity": "ok", "title": "Mint authority revoked", "detail": "No one can create new tokens.", "value": null, "source": "tokens/{mint}/info" },
    { "id": "holders_trend", "severity": "ok", "title": "Holders growing", "detail": "Holder count rose 0.4% over 7 days.", "value": "+0.4%", "source": "tokens/{mint}/holders_chart" }
  ],
  "exit": { "impactPct100": "0.01", "impactPct1000": "0.05" },
  "community": { "scam": 0, "legit": 22, "verifiedScam": 0, "verifiedLegit": 9 },
  "attribution": { "text": "Data provided by CoinGecko", "url": "https://www.coingecko.com" },
  "asOf": "2026-12-09T11:28:00Z",
  "cacheTtlSec": 60
}
"""

    const val UNKNOWN = """
{
  "mint": "FixtureUnknown11111111111111111111111111111",
  "resolvedFrom": "token",
  "token": { "name": "Unknown token", "symbol": "?", "decimals": 0, "imageUrl": null, "coingeckoCoinId": null, "gtVerified": false },
  "market": {
    "priceUsd": null, "fdvUsd": null, "liquidityUsd": null, "volume24hUsd": null,
    "priceChange": { "m5": null, "h1": null, "h24": null },
    "mainPool": null
  },
  "verdict": { "level": "UNKNOWN", "score": 0, "headline": "No trading pools found for this token", "depth": "fast" },
  "signals": [
    { "id": "liquidity", "severity": "info", "title": "No pools", "detail": "CoinGecko has no trading pools for this address yet.", "value": null, "source": "tokens/{mint}/pools" }
  ],
  "exit": { "impactPct100": null, "impactPct1000": null },
  "community": { "scam": 0, "legit": 0, "verifiedScam": 0, "verifiedLegit": 0 },
  "attribution": { "text": "Data provided by CoinGecko", "url": "https://www.coingecko.com" },
  "asOf": "2026-12-09T11:28:00Z",
  "cacheTtlSec": 30
}
"""

}

import { fixed, num, sig as sigDigits } from "../lib/num";
import { coinIdOf, exitImpact, FAST_SIGNALS, FULL_SIGNALS, isEstablished, isIssuerBacked, realLiquidityUsd, type Facts } from "./signals";

export { ESTABLISHED_POOL, isEstablished, isIssuerBacked, isListed } from "./signals";
import type { Depth, Level, RichSignal, Severity, Signal, SignalId, VerdictResponse } from "./types";
import { ATTRIBUTION, EMPTY_COMMUNITY } from "./types";

const RANK: Record<Severity, number> = { danger: 3, warn: 2, info: 1, ok: 0 };
const SORT_ORDER: Record<Severity, number> = { danger: 0, warn: 1, info: 2, ok: 3 };
const LEVEL_RANK: Record<Level, number> = { UNKNOWN: 0, NO_RED_FLAGS: 1, CAUTION: 2, DANGER: 3 };

/** The higher of two levels (UNKNOWN < NO_RED_FLAGS < CAUTION < DANGER). */
export function maxLevel(a: Level, b: Level): Level {
  return LEVEL_RANK[b] > LEVEL_RANK[a] ? b : a;
}

/** Which signal speaks first in the headline when several share the top severity. */
export const HEADLINE_PRIORITY: SignalId[] = [
  "fake_liquidity",
  "honeypot",
  "liquidity_removed",
  "few_sellers",
  "impersonation",
  "borrowed_name",
  "mint_authority",
  "price_crash",
  "liquidity",
  "exit_cost",
  "drawdown",
  "top10_share",
  "top_holders_labeled",
  "dev_share",
  "pool_age",
  "price_spike",
  "sell_pressure",
  "holders_trend",
  "large_sells",
  "lp_unlocked",
  "top40_share",
  "fdv_liquidity",
  "insider_pnl",
  "freeze_authority",
  "gt_score",
  "unique_buyers",
  "early_traders_exited",
  "bonding_curve",
  "launchpad",
];

/**
 * Established tokens (contract v1.1) are not penalised for holder concentration or valuation vs onchain
 * liquidity: their largest wallets are exchanges, treasuries and vesting contracts, and much of their
 * trading happens on centralized exchanges. These signals become `info` with an explanatory `why`.
 * Scam patterns (honeypot, liquidity, liquidity removal, creator stake, sell pressure...) are never capped.
 */
export const ESTABLISHED_CAP: Partial<Record<SignalId, { max: Severity; why: string }>> = {
  top10_share: {
    max: "info",
    why: "For long-listed tokens the largest wallets are mostly exchanges, treasuries and vesting contracts, not single traders.",
  },
  top40_share: {
    max: "info",
    why: "For long-listed tokens the largest wallets are mostly exchanges, treasuries and vesting contracts, not single traders.",
  },
  top_holders_labeled: {
    max: "info",
    why: "For long-listed tokens the largest wallets are mostly exchanges, treasuries and vesting contracts, not single traders.",
  },
  fdv_liquidity: {
    max: "info",
    why: "Long-listed tokens also trade on centralized exchanges, so onchain pools show only part of the real liquidity.",
  },
  unique_buyers: {
    max: "info",
    why: "Arbitrage bots trade long-listed tokens heavily, so few buyers per buy is normal here.",
  },
  few_sellers: {
    max: "info",
    why: "Long-listed tokens trade mostly through aggregators, exchanges and bots, so one pool's count of distinct sellers says little about whether you can sell.",
  },
  gt_score: {
    max: "info",
    why: "GeckoTerminal's score weighs onchain pools and holders; for long-listed tokens much of the trading and holding happens elsewhere, so a low score says little.",
  },
};

/**
 * Issuer-backed tokens (stablecoins, wrapped and liquid-staking assets: CoinGecko category plus GeckoTerminal
 * verification) keep mint and freeze authority on purpose. These signals become `info`.
 */
export const ISSUER_CAP: Partial<Record<SignalId, { max: Severity; why: string }>> = {
  mint_authority: {
    max: "info",
    why: "Issuer-backed tokens (stablecoins, wrapped and liquid-staking assets) keep mint authority to issue and redeem supply; you rely on the issuer.",
  },
  freeze_authority: {
    max: "info",
    why: "Issuer-backed tokens (stablecoins, wrapped and liquid-staking assets) keep freeze authority for compliance; you rely on the issuer.",
  },
  unique_buyers: {
    max: "info",
    why: "Aggregators and arbitrage bots route most trades of issuer-backed tokens, so few buyers per buy is normal here.",
  },
};

/**
 * v1.2: an established token that CoinGecko lists and GeckoTerminal verifies, not issuer-backed (e.g. SKR), with mint authority:
 * a real power over holders, but one exercised in the open by a known team, so a warning rather than a danger.
 */
export const PROJECT_CAP: Partial<Record<SignalId, { max: Severity; why: string }>> = {
  mint_authority: {
    max: "warn",
    why: "The project's team still holds mint authority, often to pay out emissions or rewards, so new supply depends on the team's own policy.",
  },
};

const COIN_MISSING_WHY = "Could not confirm right now whether this is an issuer-backed token (stablecoin, wrapped or staked asset); check again in a moment.";

/**
 * The CoinGecko coin record (categories) could not be read just now for a token GeckoTerminal verifies and CoinGecko
 * lists (`Facts.coinMissing`): it may be issuer-backed (USDC and USDT read "Mint authority is still active" whenever
 * the record was lost), so its authorities are notes until the record is back. The verdict is partial meanwhile.
 */
export const COIN_MISSING_CAP: Partial<Record<SignalId, { max: Severity; why: string }>> = {
  mint_authority: { max: "info", why: COIN_MISSING_WHY },
  freeze_authority: { max: "info", why: COIN_MISSING_WHY },
};

const ESTABLISHED_SELL_CAP = {
  max: "info" as Severity,
  why: "Arbitrage bots trade long-listed tokens all day, so a run of small sells is normal unless the price is also falling.",
};

/** Main-pool price down at least 10% over the last hour (or 20% over 6 h). */
export function priceFalling(f: Facts): boolean {
  const pc = f.mainPool?.attrs.price_change_percentage;
  const h1 = Number(pc?.h1);
  const h6 = Number(pc?.h6);
  return (Number.isFinite(h1) && h1 <= -10) || (Number.isFinite(h6) && h6 <= -20);
}

function cap(s: RichSignal, rule: { max: Severity; why: string } | undefined): RichSignal {
  if (!rule || RANK[s.severity] <= RANK[rule.max]) return s;
  return { ...s, severity: rule.max, why: rule.why };
}

export function computeSignals(f: Facts, depth: Depth): RichSignal[] {
  const fns = depth === "full" ? [...FAST_SIGNALS, ...FULL_SIGNALS] : FAST_SIGNALS;
  let out: RichSignal[] = [];
  for (const fn of fns) {
    try {
      const s = fn(f);
      if (s) out.push(s);
    } catch (e) {
      // A malformed field must cost one signal, never the verdict.
      console.warn("signal failed", fn.name, String(e));
    }
  }

  if (isEstablished(f)) {
    out = out
      // Top traders of long-listed tokens include airdrop recipients and market makers: not informative.
      .filter((s) => s.id !== "early_traders_exited")
      .map((s) => cap(s, ESTABLISHED_CAP[s.id]))
      // Trade counts of long-listed tokens are dominated by arbitrage bots: many small sells alone are
      // noise. Heavy selling stays a warning only while the price is actually falling.
      .map((s) => (s.id === "sell_pressure" && !priceFalling(f) ? cap(s, ESTABLISHED_SELL_CAP) : s));
  }
  const listedAndVerified = f.info?.gt_verified === true && !!coinIdOf(f);
  if (isIssuerBacked(f)) out = out.map((s) => cap(s, ISSUER_CAP[s.id]));
  // Not known to be issuer-backed only because its coin record is missing: not graded as if it were known not to be.
  // Only for an established token (issuer-backed assets are: deep, long-running pools): a young verified token with
  // a live mint authority keeps its red flag while CoinGecko is slow.
  else if (f.coinMissing && listedAndVerified && isEstablished(f)) out = out.map((s) => cap(s, COIN_MISSING_CAP[s.id]));
  else if (listedAndVerified && isEstablished(f)) out = out.map((s) => cap(s, PROJECT_CAP[s.id]));
  return out;
}

export function sortSignals<S extends Signal>(signals: S[]): S[] {
  return [...signals].sort((a, b) => SORT_ORDER[a.severity] - SORT_ORDER[b.severity] || (a.id < b.id ? -1 : a.id > b.id ? 1 : 0));
}

export function levelOf(signals: Signal[], hasPools: boolean): Level {
  if (!hasPools) return "UNKNOWN";
  if (signals.some((s) => s.severity === "danger")) return "DANGER";
  if (signals.filter((s) => s.severity === "warn").length >= 2) return "CAUTION";
  return "NO_RED_FLAGS";
}

/**
 * v1.1: a token that is not established and whose main pool is younger than a day has no track
 * record, so it never gets NO_RED_FLAGS even when only one warning (the pool age) fired.
 * v1.4: nor does one whose 24 h rise triggers `price_spike` (a day-old +500% pump read "no red flags").
 */
export function youngPoolFloor(level: Level, signals: Signal[], f: Facts): Level {
  if (level !== "NO_RED_FLAGS" || isEstablished(f)) return level;
  const young = signals.some((s) => s.id === "pool_age" && (s.severity === "warn" || s.severity === "danger"));
  const spiked = signals.some((s) => s.id === "price_spike" && s.severity === "warn");
  return young || spiked ? "CAUTION" : level;
}

/** 0–100, higher = fewer red flags; kept inside the band of the level so it never contradicts it. */
export function scoreOf(signals: Signal[], level: Level): number {
  if (level === "UNKNOWN") return 0;
  const d = signals.filter((s) => s.severity === "danger").length;
  const w = signals.filter((s) => s.severity === "warn").length;
  const i = signals.filter((s) => s.severity === "info").length;
  const raw = 100 - 25 * d - 12 * w - 2 * i;
  const [lo, hi] = level === "DANGER" ? [1, 30] : level === "CAUTION" ? [31, 69] : [70, 100];
  return Math.round(Math.min(hi, Math.max(lo, raw)));
}

export function headlineOf(signals: RichSignal[], level: Level): string {
  if (level === "UNKNOWN") return "No trading pools found for this token";
  const worst = (sev: Severity) =>
    signals
      .filter((s) => s.severity === sev)
      .sort((a, b) => headlineRank(a) - headlineRank(b))[0];
  // The level may sit above the signals (a partial verdict, or a full verdict held at its fast level): fall back.
  if (level === "DANGER") return (worst("danger") ?? worst("warn"))?.headline ?? PARTIAL_HEADLINE;
  if (level === "CAUTION") return worst("warn")?.headline ?? PARTIAL_HEADLINE;
  return noRedFlagsHeadline(signals);
}

/**
 * Place of a signal in the headline choice: its id's place in `HEADLINE_PRIORITY`, or just before `headlineBefore`
 * when the signal asks for it (a pool with almost nothing left to sell into speaks before `few_sellers`).
 */
export function headlineRank(s: RichSignal): number {
  return s.headlineBefore ? HEADLINE_PRIORITY.indexOf(s.headlineBefore) - 0.5 : HEADLINE_PRIORITY.indexOf(s.id);
}

/** Headline of a partial verdict that would otherwise have been NO_RED_FLAGS (contract v1.2). */
export const PARTIAL_HEADLINE = "Some checks could not run right now";
/** Cache TTL (s) of a partial verdict (contract v1.2). */
export const PARTIAL_TTL_SEC = 10;

/**
 * Contract v1.1: a NO_RED_FLAGS headline is a positive summary of what was checked, never a warning.
 * A single `warn` (allowed at this level) stays in its signal; the headline only says "major".
 */
export function noRedFlagsHeadline(signals: Signal[]): string {
  const n = signals.length;
  if (n === 0) return "No red flags in the available data";
  const checks = `${n} check${n === 1 ? "" : "s"}`;
  return signals.some((s) => s.severity === "warn") ? `No major red flags in ${checks}` : `No red flags in ${checks}`;
}

export interface BuildInput {
  facts: Facts;
  depth: Depth;
  resolvedFrom: "token" | "pool";
  asOf: string;
  /** v1.2: a core call (token info, coin record) failed: never NO_RED_FLAGS, short cache. */
  partial?: boolean;
  /** v1.2, full depth: the fast verdict on the same facts; the full level is never below it. */
  fast?: { level: Level; headline: string };
}

function imageUrl(u: string | null | undefined): string | null {
  if (!u || /missing/i.test(u)) return null;
  return u;
}

export function buildVerdict({ facts: f, depth, resolvedFrom, asOf, partial = false, fast }: BuildInput): VerdictResponse {
  const hasPools = f.pools.length > 0;
  const rich = computeSignals(f, depth);
  if (!hasPools) {
    rich.push({
      id: "liquidity",
      severity: "info",
      title: "No pools",
      detail: "CoinGecko has no trading pools for this address yet.",
      value: null,
      source: "tokens/{mint}?include=top_pools",
      why: "Without a pool there is no market to buy or sell in, and nothing to judge yet.",
      headline: "No trading pools found for this token",
    });
  }
  let level = youngPoolFloor(levelOf(rich, hasPools), rich, f);
  let headline = headlineOf(rich, level);
  // v1.2: a full verdict is never below the fast one on the same facts.
  if (fast && maxLevel(level, fast.level) !== level) {
    level = fast.level;
    headline = headlineOf(rich, level);
    if (headline === PARTIAL_HEADLINE) headline = fast.headline;
  }
  // v1.2: with a core call missing, "no red flags" would only mean "not checked".
  // Raised by that rule alone, the level says nothing the fast check did not: no `fastLevel` then, so a client does
  // not read "the full check found more" into a call that failed.
  const raisedByPartial = partial && level === "NO_RED_FLAGS";
  if (raisedByPartial) {
    level = "CAUTION";
    headline = PARTIAL_HEADLINE;
  }
  const sorted = sortSignals(rich);
  const p = f.mainPool;
  // A pool's price change is its base token's; for a token quoted against something else it says nothing.
  const pc = p?.tokenSide === "base" ? p.attrs.price_change_percentage : undefined;
  const info = f.info;
  const t = f.token;
  // v1.2: fake reserves are left out.
  const liquidityUsd = realLiquidityUsd(f);

  return {
    mint: f.mint,
    resolvedFrom,
    token: {
      name: t.name ?? info?.name ?? "Unknown token",
      symbol: t.symbol ?? info?.symbol ?? "?",
      decimals: t.decimals ?? info?.decimals ?? 0,
      imageUrl: imageUrl(t.image_url ?? info?.image_url),
      coingeckoCoinId: info?.coingecko_coin_id ?? t.coingecko_coin_id ?? null,
      gtVerified: info?.gt_verified === true,
    },
    market: {
      priceUsd: sigDigits(num(t.price_usd)),
      fdvUsd: fixed(num(t.fdv_usd), 0),
      liquidityUsd: fixed(liquidityUsd, 0),
      volume24hUsd: fixed(num(t.volume_usd?.h24), 0),
      priceChange: { m5: fixed(num(pc?.m5)), h1: fixed(num(pc?.h1)), h24: fixed(num(pc?.h24)) },
      mainPool: p ? { address: p.address, dex: p.dex, name: p.name, createdAt: p.createdAt } : null,
    },
    verdict: {
      level,
      score: scoreOf(rich, level),
      headline,
      depth,
      partial,
      ...(depth === "full" && fast && !raisedByPartial ? { fastLevel: fast.level } : {}),
    },
    signals: sorted.map(({ headline: _h, headlineBefore: _b, ...s }) => s),
    exit: {
      // Across its SOL/USD pools for an established token whose liquidity is spread (see `exitImpact`).
      impactPct100: fixed(exitImpact(f, 100)),
      impactPct1000: fixed(exitImpact(f, 1000)),
    },
    community: { ...EMPTY_COMMUNITY },
    attribution: { ...ATTRIBUTION },
    asOf,
    cacheTtlSec: partial ? PARTIAL_TTL_SEC : hasPools ? 60 : 30,
  };
}

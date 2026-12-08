import { fixed, num, pctShort, sig as sigDigits } from "../lib/num";
import { sellImpactPct } from "./pools";
import { adjustedTop10, FAST_SIGNALS, FULL_SIGNALS, T, type Facts } from "./signals";
import type { Depth, Level, RichSignal, Severity, Signal, SignalId, VerdictResponse } from "./types";
import { ATTRIBUTION, EMPTY_COMMUNITY } from "./types";

const RANK: Record<Severity, number> = { danger: 3, warn: 2, info: 1, ok: 0 };
const SORT_ORDER: Record<Severity, number> = { danger: 0, warn: 1, info: 2, ok: 3 };

/** Which signal speaks first in the headline when several share the top severity. */
const HEADLINE_PRIORITY: SignalId[] = [
  "honeypot",
  "liquidity_removed",
  "mint_authority",
  "liquidity",
  "exit_cost",
  "top10_share",
  "top_holders_labeled",
  "dev_share",
  "pool_age",
  "sell_pressure",
  "holders_trend",
  "large_sells",
  "fdv_liquidity",
  "insider_pnl",
  "freeze_authority",
  "gt_score",
  "unique_buyers",
  "early_traders_exited",
  "launchpad",
];

/**
 * Tokens with `gt_verified` or a CoinGecko coin id are established: authorities are often legitimately
 * active (USDC), much liquidity sits on centralized exchanges, and the largest wallets are exchanges,
 * treasuries and vesting contracts. Their signals are capped at these severities.
 */
export const ESTABLISHED_CAP: Partial<Record<SignalId, Severity>> = {
  mint_authority: "info",
  freeze_authority: "info",
  fdv_liquidity: "info",
  unique_buyers: "info",
  top10_share: "warn",
};

const ESTABLISHED_NOTE: Partial<Record<SignalId, string>> = {
  mint_authority: " This is common for issuer-backed tokens such as stablecoins.",
  freeze_authority: " This is common for issuer-backed tokens such as stablecoins.",
  fdv_liquidity: " Listed tokens also trade on centralized exchanges, so onchain liquidity understates depth.",
  unique_buyers: " Arbitrage bots trade listed tokens heavily.",
  top10_share: " For listed tokens, large wallets are often exchanges, treasuries or vesting contracts.",
};

export function isEstablished(f: Facts): boolean {
  return f.info?.gt_verified === true || !!(f.info?.coingecko_coin_id ?? f.token.coingecko_coin_id);
}

function cap(s: RichSignal, max: Severity, note: string): RichSignal {
  if (RANK[s.severity] <= RANK[max]) return s;
  return { ...s, severity: max, detail: s.detail + note };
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

  // With Analyst top holders, re-grade top-10 concentration without pools, exchanges and programs
  // (e.g. a PumpSwap pool labeled "LP" holding half the supply). Only ever lowers the severity.
  const adj = adjustedTop10(f);
  if (adj && adj.infraInTop10 > 0) {
    const regraded: Severity = adj.pct > T.top10Pct.danger ? "danger" : adj.pct > T.top10Pct.warn ? "warn" : "ok";
    out = out.map((s) =>
      s.id === "top10_share" && RANK[regraded] < RANK[s.severity]
        ? {
            ...s,
            severity: regraded,
            title: regraded === "danger" ? "Concentrated supply" : regraded === "warn" ? "Top-heavy supply" : "Spread-out supply",
            detail: `${s.detail} Excluding pools, exchanges and programs, the 10 largest wallets hold ${pctShort(adj.pct)}.`,
            headline: `Top 10 private wallets hold ${pctShort(adj.pct)} of supply`,
          }
        : s,
    );
  }

  if (isEstablished(f)) {
    out = out
      // Top traders of long-listed tokens include airdrop recipients and market makers: not informative.
      .filter((s) => s.id !== "early_traders_exited")
      .map((s) => {
        const max = ESTABLISHED_CAP[s.id];
        return max ? cap(s, max, ESTABLISHED_NOTE[s.id] ?? "") : s;
      });
  }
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
      .sort((a, b) => HEADLINE_PRIORITY.indexOf(a.id) - HEADLINE_PRIORITY.indexOf(b.id))[0];
  if (level === "DANGER") return worst("danger")!.headline;
  if (level === "CAUTION") return worst("warn")!.headline;
  const warn = worst("warn");
  if (warn) return warn.headline;
  const ids = new Set(signals.map((s) => s.id));
  return ids.has("liquidity") && ids.has("top10_share") && ids.has("mint_authority")
    ? "No red flags in liquidity, holders or authorities"
    : "No red flags in the available data";
}

export interface BuildInput {
  facts: Facts;
  depth: Depth;
  resolvedFrom: "token" | "pool";
  asOf: string;
}

function imageUrl(u: string | null | undefined): string | null {
  if (!u || /missing/i.test(u)) return null;
  return u;
}

export function buildVerdict({ facts: f, depth, resolvedFrom, asOf }: BuildInput): VerdictResponse {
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
      headline: "No trading pools found for this token",
    });
  }
  const level = levelOf(rich, hasPools);
  const sorted = sortSignals(rich);
  const p = f.mainPool;
  const pc = p?.attrs.price_change_percentage;
  const info = f.info;
  const t = f.token;
  const liquidityUsd = p ? p.reserveUsd : hasPools ? num(t.total_reserve_in_usd) : null;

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
    verdict: { level, score: scoreOf(rich, level), headline: headlineOf(rich, level), depth },
    signals: sorted.map(({ headline: _h, ...s }) => s),
    exit: {
      impactPct100: fixed(p ? sellImpactPct(p.tokenLiqUsd, 100) : null),
      impactPct1000: fixed(p ? sellImpactPct(p.tokenLiqUsd, 1000) : null),
    },
    community: { ...EMPTY_COMMUNITY },
    attribution: { ...ATTRIBUTION },
    asOf,
    cacheTtlSec: hasPools ? 60 : 30,
  };
}

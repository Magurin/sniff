export type Severity = "danger" | "warn" | "ok" | "info";
export type Level = "DANGER" | "CAUTION" | "NO_RED_FLAGS" | "UNKNOWN";
export type Depth = "fast" | "full";

export type SignalId =
  | "mint_authority"
  | "freeze_authority"
  | "honeypot"
  | "liquidity"
  | "pool_age"
  | "top10_share"
  | "dev_share"
  | "sell_pressure"
  | "fdv_liquidity"
  | "gt_score"
  | "launchpad"
  | "exit_cost"
  | "unique_buyers"
  | "holders_trend"
  | "top_holders_labeled"
  | "insider_pnl"
  | "early_traders_exited"
  | "large_sells"
  | "liquidity_removed"
  | "price_spike"
  // v1.2
  | "few_sellers"
  | "price_crash"
  | "drawdown"
  | "fake_liquidity"
  | "impersonation"
  | "lp_unlocked"
  | "top40_share"
  | "bonding_curve"
  // v1.4
  | "borrowed_name";

export interface Signal {
  id: SignalId;
  severity: Severity;
  title: string;
  detail: string;
  value: string | null;
  source: string;
  /** v1.1: one plain-English line on why this fact matters to a buyer. */
  why: string | null;
}

/** Signal plus the one-line headline used when it is the heaviest signal. Not serialized. */
export interface RichSignal extends Signal {
  headline: string;
  /** In the headline choice, rank this signal just before that id instead of at its own place (not serialized). */
  headlineBefore?: SignalId;
}

export interface Community {
  scam: number;
  legit: number;
  verifiedScam: number;
  verifiedLegit: number;
}

export interface VerdictResponse {
  mint: string;
  resolvedFrom: "token" | "pool";
  token: {
    name: string;
    symbol: string;
    decimals: number;
    imageUrl: string | null;
    coingeckoCoinId: string | null;
    gtVerified: boolean;
  };
  market: {
    priceUsd: string | null;
    fdvUsd: string | null;
    liquidityUsd: string | null;
    volume24hUsd: string | null;
    priceChange: { m5: string | null; h1: string | null; h24: string | null };
    mainPool: { address: string; dex: string; name: string; createdAt: string | null } | null;
  };
  verdict: {
    level: Level;
    score: number;
    headline: string;
    depth: Depth;
    /** v1.2: a core CoinGecko call (token info, coin listing) failed and some checks were skipped. */
    partial: boolean;
    /**
     * v1.2, full depth only: the level the fast check gives on the same data (never above `level`). Absent when
     * `level` was raised from NO_RED_FLAGS only because the verdict is partial.
     */
    fastLevel?: Level;
  };
  signals: Signal[];
  exit: { impactPct100: string | null; impactPct1000: string | null };
  community: Community;
  attribution: { text: string; url: string };
  asOf: string;
  cacheTtlSec: number;
}

export const ATTRIBUTION = { text: "Data provided by CoinGecko", url: "https://www.coingecko.com" } as const;

export const EMPTY_COMMUNITY: Community = { scam: 0, legit: 0, verifiedScam: 0, verifiedLegit: 0 };

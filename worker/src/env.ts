export interface RateLimitBinding {
  limit(options: { key: string }): Promise<{ success: boolean }>;
}

export interface Env {
  CACHE?: KVNamespace;
  DB?: D1Database;

  /** Default bucket, 60/min. Other buckets: see `BUCKETS` in src/lib/ratelimit.ts. */
  RATE_LIMITER?: RateLimitBinding;
  RL_EXPENSIVE?: RateLimitBinding;
  RL_SWAP_ORDER?: RateLimitBinding;
  RL_SWAP_EXECUTE?: RateLimitBinding;
  RL_NONCE?: RateLimitBinding;
  RL_IMG?: RateLimitBinding;
  /** Per-IP ceilings applied when the client sends X-Sniff-Install (bounds install-id rotation). */
  RL_IP?: RateLimitBinding;
  RL_IP_COSTLY?: RateLimitBinding;

  COINGECKO_API_KEY?: string;
  /** "pro" (default) or "demo". */
  CG_PLAN?: string;
  /** "1" enables Analyst-only endpoints. */
  CG_ANALYST?: string;
  /** CoinGecko calls per UTC day before the client refuses new calls (default 15000). */
  CG_DAILY_BUDGET?: string;
  JUPITER_API_KEY?: string;
  SOLANA_RPC_URL?: string;
  /** Default-bucket limit per minute when the RATE_LIMITER binding is unavailable. */
  RATE_LIMIT_PER_MIN?: string;
  /** Subrequests (fetch + Cache API) one invocation may make: 50 on Workers Free (default), 1000 on Paid. */
  SUBREQUEST_LIMIT?: string;
  /** HMAC key for stateless vote nonces and swap order ids (secret, optional; see src/lib/secret.ts). */
  NONCE_SECRET?: string;
}

/** Worker release, reported by /v1/health; keep package.json "version" equal. */
export const VERSION = "0.5.2";

export function analystEnabled(env: Env): boolean {
  const v = (env.CG_ANALYST ?? "").trim().toLowerCase();
  return v === "1" || v === "true" || v === "yes";
}

/** Positive integer from an env string, else `fallback`. */
export function envInt(v: string | undefined, fallback: number): number {
  const n = Number((v ?? "").trim());
  return Number.isFinite(n) && n > 0 ? Math.floor(n) : fallback;
}

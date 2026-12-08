export interface RateLimitBinding {
  limit(options: { key: string }): Promise<{ success: boolean }>;
}

export interface Env {
  CACHE?: KVNamespace;
  DB?: D1Database;
  RATE_LIMITER?: RateLimitBinding;

  COINGECKO_API_KEY?: string;
  /** "pro" (default) or "demo". */
  CG_PLAN?: string;
  /** "1" enables Analyst-only endpoints. */
  CG_ANALYST?: string;
  JUPITER_API_KEY?: string;
  SOLANA_RPC_URL?: string;
  RATE_LIMIT_PER_MIN?: string;
}

export const VERSION = "0.1.0";

export function analystEnabled(env: Env): boolean {
  const v = (env.CG_ANALYST ?? "").trim().toLowerCase();
  return v === "1" || v === "true" || v === "yes";
}

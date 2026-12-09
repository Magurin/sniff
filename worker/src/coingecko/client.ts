import type { Env } from "../env";
import type {
  HoldersChartResponse,
  LiquidityEventsResponse,
  OhlcvResponse,
  PoolListResponse,
  PoolResponse,
  TokenInfoResponse,
  TokenResponse,
  TokensMultiResponse,
  TopHoldersResponse,
  TopTradersResponse,
  TradesResponse,
} from "./types";

export type CgMode = "pro" | "demo" | "public";

export type CgResult<T> =
  | { ok: true; data: T }
  | { ok: false; status: number; message: string };

export interface CgClientOptions {
  fetch?: typeof fetch;
  timeoutMs?: number;
}

const HOSTS: Record<CgMode, string> = {
  pro: "https://pro-api.coingecko.com/api/v3/onchain",
  demo: "https://api.coingecko.com/api/v3/onchain",
  // Public GeckoTerminal API (owned by CoinGecko, same response shapes). Dev fallback when no key is set.
  public: "https://api.geckoterminal.com/api/v2",
};

const NET = "/networks/solana";

/** Status used for timeouts and network failures. */
export const STATUS_TIMEOUT = 504;
export const STATUS_NETWORK = 599;

export function cgMode(env: Env): CgMode {
  if (!env.COINGECKO_API_KEY) return "public";
  return (env.CG_PLAN ?? "pro").trim().toLowerCase() === "demo" ? "demo" : "pro";
}

export class CoinGeckoClient {
  readonly mode: CgMode;
  private readonly base: string;
  private readonly fetchFn: typeof fetch;
  private readonly timeoutMs: number;
  private readonly key: string | undefined;

  constructor(env: Env, opts: CgClientOptions = {}) {
    this.mode = cgMode(env);
    this.base = HOSTS[this.mode];
    this.key = env.COINGECKO_API_KEY || undefined;
    this.fetchFn = opts.fetch ?? ((input, init) => fetch(input, init));
    this.timeoutMs = opts.timeoutMs ?? 4000;
  }

  private headers(): Record<string, string> {
    const h: Record<string, string> = { accept: "application/json" };
    if (this.key && this.mode === "pro") h["x-cg-pro-api-key"] = this.key;
    // Demo accepts the key as header `x-cg-demo-api-key` or query `x_cg_demo_api_key`;
    // the header keeps the key out of URLs and logs.
    if (this.key && this.mode === "demo") h["x-cg-demo-api-key"] = this.key;
    return h;
  }

  /** GET with timeout and a single retry on 5xx. Never throws. */
  async get<T>(path: string, query: Record<string, string | number | boolean | undefined> = {}): Promise<CgResult<T>> {
    const qs = Object.entries(query)
      .filter(([, v]) => v !== undefined)
      .map(([k, v]) => `${encodeURIComponent(k)}=${encodeURIComponent(String(v))}`)
      .join("&");
    const url = `${this.base}${path}${qs ? `?${qs}` : ""}`;
    let last: CgResult<T> = { ok: false, status: STATUS_NETWORK, message: "not attempted" };
    for (let attempt = 0; attempt < 2; attempt++) {
      last = await this.once<T>(url);
      if (last.ok || last.status < 500 || last.status === STATUS_TIMEOUT) return last;
    }
    return last;
  }

  private async once<T>(url: string): Promise<CgResult<T>> {
    let res: Response;
    try {
      res = await this.fetchFn(url, { headers: this.headers(), signal: AbortSignal.timeout(this.timeoutMs) });
    } catch (e) {
      const name = (e as { name?: string })?.name;
      const timeout = name === "TimeoutError" || name === "AbortError";
      return { ok: false, status: timeout ? STATUS_TIMEOUT : STATUS_NETWORK, message: timeout ? "timeout" : String(e) };
    }
    if (!res.ok) {
      let message = `HTTP ${res.status}`;
      try {
        const body = (await res.json()) as {
          status?: { error_message?: string };
          errors?: Array<{ title?: string }>;
          error?: string;
        };
        message = body?.status?.error_message ?? body?.errors?.[0]?.title ?? body?.error ?? message;
      } catch {
        /* non-JSON body */
      }
      return { ok: false, status: res.status, message };
    }
    try {
      return { ok: true, data: (await res.json()) as T };
    } catch (e) {
      return { ok: false, status: 502, message: `invalid JSON: ${String(e)}` };
    }
  }

  // ---- any plan ----

  token(mint: string) {
    return this.get<TokenResponse>(`${NET}/tokens/${mint}`, { include: "top_pools", include_composition: true });
  }

  tokenInfo(mint: string) {
    return this.get<TokenInfoResponse>(`${NET}/tokens/${mint}/info`);
  }

  pool(address: string) {
    return this.get<PoolResponse>(`${NET}/pools/${address}`, {
      include: "base_token,quote_token,dex",
      include_volume_breakdown: true,
      include_composition: true,
    });
  }

  ohlcv(pool: string, timeframe: "minute" | "hour" | "day", limit = 200) {
    return this.get<OhlcvResponse>(`${NET}/pools/${pool}/ohlcv/${timeframe}`, { limit, currency: "usd" });
  }

  poolTrades(pool: string, minUsd: number) {
    return this.get<TradesResponse>(`${NET}/pools/${pool}/trades`, {
      trade_volume_in_usd_greater_than: Math.floor(minUsd),
    });
  }

  trendingPools() {
    return this.get<PoolListResponse>(`${NET}/trending_pools`, { include: "base_token", page: 1 });
  }

  newPools() {
    return this.get<PoolListResponse>(`${NET}/new_pools`, { include: "base_token", page: 1 });
  }

  /** `/onchain/search/pools` is not under /networks; the network goes in the query. */
  searchPools(query: string) {
    return this.get<PoolListResponse>(`/search/pools`, { query, network: "solana", include: "base_token", page: 1 });
  }

  /** Up to 30 addresses per call. Unknown addresses are simply absent from `data`. */
  tokensMulti(addresses: string[]) {
    if (addresses.length > MULTI_MAX) throw new Error(`tokensMulti takes at most ${MULTI_MAX} addresses`);
    return this.get<TokensMultiResponse>(`${NET}/tokens/multi/${addresses.join(",")}`, { include: "top_pools", include_composition: true });
  }

  // ---- Analyst plan ----

  topHolders(mint: string) {
    return this.get<TopHoldersResponse>(`${NET}/tokens/${mint}/top_holders`, { holders: 40, include_pnl_details: true });
  }

  holdersChart(mint: string, days: "7" | "30" = "7") {
    return this.get<HoldersChartResponse>(`${NET}/tokens/${mint}/holders_chart`, { days });
  }

  topTraders(mint: string) {
    return this.get<TopTradersResponse>(`${NET}/tokens/${mint}/top_traders`, { traders: 10 });
  }

  tokenTrades(mint: string, minUsd: number) {
    return this.get<TradesResponse>(`${NET}/tokens/${mint}/trades`, {
      trade_volume_in_usd_greater_than: Math.floor(minUsd),
      trading_period: "1d",
    });
  }

  liquidityEvents(pool: string) {
    return this.get<LiquidityEventsResponse>(`${NET}/pools/${pool}/liquidity_events`, { per_page: 50 });
  }
}

/** CoinGecko's limit for /tokens/multi. */
export const MULTI_MAX = 30;

/** DEXes for which CoinGecko serves /liquidity_events (others return 400). */
export const LIQUIDITY_EVENT_DEXES = new Set(["pumpswap", "meteora-damm-v2"]);

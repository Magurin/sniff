import { envInt, type Env } from "../env";
import type { EdgeStore } from "../lib/cache";
import { ApiError } from "../lib/errors";
import { decodeEntities } from "../lib/text";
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
  /** Daily call budget shared by the clients of this isolate; none = unlimited. */
  budget?: CgDailyBudget;
}

/** Default for env CG_DAILY_BUDGET: Analyst gives 500k credits a month, about 16k a day. */
export const DEFAULT_CG_DAILY_BUDGET = 15_000;

/**
 * Thrown by CoinGeckoClient.get once the daily budget is used up. It is an `ApiError` with code
 * UPSTREAM, so a route that lets it through answers 502 (or serves a stale cached copy, see app.ts).
 * Callers that can do without the data may catch it (`err instanceof CgBudgetExceeded`) and degrade,
 * e.g. skip optional signals or leave list levels empty.
 */
export class CgBudgetExceeded extends ApiError {
  constructor(readonly budget: number) {
    super("UPSTREAM", "CoinGecko daily request budget is used up; try again later.");
    this.name = "CgBudgetExceeded";
  }
}

/**
 * Approximate CoinGecko calls per UTC day. Each isolate counts its own calls and, every 25 calls or
 * minute, adds them to a shared counter in the Cache API (per data center, read-modify-write: good
 * enough for a breaker, not for billing).
 */
export class CgDailyBudget {
  private day = "";
  /** calls of this isolate not yet added to the shared counter */
  private local = 0;
  /** shared counter as last read (includes our synced calls) */
  private shared = 0;
  private lastSync = 0;
  private syncing = false;

  constructor(
    readonly limit: number,
    private readonly now: () => number = Date.now,
  ) {}

  private roll(): void {
    const d = new Date(this.now()).toISOString().slice(0, 10);
    if (d !== this.day) {
      this.day = d;
      this.local = 0;
      this.shared = 0;
      this.lastSync = 0;
    }
  }

  used(): number {
    this.roll();
    return this.shared + this.local;
  }

  /** Counts one call, or throws CgBudgetExceeded. */
  take(): void {
    if (this.used() >= this.limit) throw new CgBudgetExceeded(this.limit);
    this.local++;
  }

  shouldSync(): boolean {
    this.roll();
    if (this.syncing) return false;
    const age = this.now() - this.lastSync;
    return this.local >= 25 || (this.local > 0 && age >= 60_000) || age >= 5 * 60_000;
  }

  /** Adds this isolate's calls to the shared counter and reads the total back (two Cache API calls). */
  async sync(edge: EdgeStore | null): Promise<void> {
    this.roll();
    if (!edge || this.syncing) return;
    this.syncing = true;
    const day = this.day;
    const delta = this.local;
    try {
      const key = `cgbudget:${day}`;
      const current = Number((await edge.match(key)) ?? "0") || 0;
      const total = current + delta;
      if (delta > 0) await edge.put(key, String(total), 2 * 86_400);
      if (this.day === day) {
        this.local -= delta;
        this.shared = total;
        this.lastSync = this.now();
      }
    } catch (e) {
      console.warn("CoinGecko budget sync failed", String(e));
    } finally {
      this.syncing = false;
    }
  }
}

export function cgDailyBudget(env: Env, now?: () => number): CgDailyBudget {
  return new CgDailyBudget(envInt(env.CG_DAILY_BUDGET, DEFAULT_CG_DAILY_BUDGET), now);
}

const HOSTS: Record<CgMode, string> = {
  pro: "https://pro-api.coingecko.com/api/v3/onchain",
  demo: "https://api.coingecko.com/api/v3/onchain",
  // Public GeckoTerminal API (owned by CoinGecko, same response shapes). Dev fallback when no key is set.
  public: "https://api.geckoterminal.com/api/v2",
};

const NET = "/networks/solana";

/** Timeout of `searchPools` (every other call: the client's `timeoutMs`, 4 s). The app waits 10 s for an answer. */
export const SEARCH_POOLS_TIMEOUT_MS = 8000;
/** A call with its own time limit (`get`'s `opts.timeoutMs`) retries a 5xx only with at least this much of it left. */
export const RETRY_MIN_MS = 1000;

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
  readonly budget: CgDailyBudget | undefined;

  constructor(
    private readonly env: Env,
    opts: CgClientOptions = {},
  ) {
    this.mode = cgMode(env);
    this.base = HOSTS[this.mode];
    this.key = env.COINGECKO_API_KEY || undefined;
    this.fetchFn = opts.fetch ?? ((input, init) => fetch(input, init));
    this.timeoutMs = opts.timeoutMs ?? 4000;
    this.budget = opts.budget;
  }

  /** The same client (and budget) over another fetch, e.g. one counting a request's subrequests. */
  withFetch(fetchFn: typeof fetch): CoinGeckoClient {
    return new CoinGeckoClient(this.env, { fetch: fetchFn, timeoutMs: this.timeoutMs, budget: this.budget });
  }

  private headers(): Record<string, string> {
    const h: Record<string, string> = { accept: "application/json" };
    if (this.key && this.mode === "pro") h["x-cg-pro-api-key"] = this.key;
    // Demo accepts the key as header `x-cg-demo-api-key` or query `x_cg_demo_api_key`;
    // the header keeps the key out of URLs and logs.
    if (this.key && this.mode === "demo") h["x-cg-demo-api-key"] = this.key;
    return h;
  }

  /**
   * GET with timeout and a single retry on 5xx (never on a timeout). Upstream failures come back as `{ ok: false }`;
   * the only throw is CgBudgetExceeded once the daily budget is used up. Each attempt gets the client's timeout.
   * `opts.timeoutMs` instead limits the call as a whole, for callers that have only so long to answer: the retry gets
   * what the first attempt left of it, and there is none with less than RETRY_MIN_MS left (a pool search answering 500
   * after 6 s is retried for 2 s, not for another 8).
   */
  async get<T>(
    path: string,
    query: Record<string, string | number | boolean | undefined> = {},
    opts: { timeoutMs?: number } = {},
  ): Promise<CgResult<T>> {
    const qs = Object.entries(query)
      .filter(([, v]) => v !== undefined)
      .map(([k, v]) => `${encodeURIComponent(k)}=${encodeURIComponent(String(v))}`)
      .join("&");
    const url = `${this.base}${path}${qs ? `?${qs}` : ""}`;
    let last: CgResult<T> = { ok: false, status: STATUS_NETWORK, message: "not attempted" };
    // Wall clock: how long the caller has been waiting.
    const started = Date.now();
    for (let attempt = 0; attempt < 2; attempt++) {
      const left = opts.timeoutMs === undefined ? this.timeoutMs : opts.timeoutMs - (Date.now() - started);
      if (attempt > 0 && opts.timeoutMs !== undefined && left < RETRY_MIN_MS) break;
      last = await this.once<T>(url, left);
      if (last.ok || last.status < 500 || last.status === STATUS_TIMEOUT) return last;
    }
    return last;
  }

  private async once<T>(url: string, timeoutMs: number): Promise<CgResult<T>> {
    this.budget?.take();
    let res: Response;
    try {
      res = await this.fetchFn(url, { headers: this.headers(), signal: AbortSignal.timeout(timeoutMs) });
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
      return { ok: true, data: decodeTextFields(await res.json()) as T };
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

  /** `token`: the mint whose price the candles show (default: the pool's base token). */
  ohlcv(pool: string, timeframe: "minute" | "hour" | "day", limit = 200, token?: string) {
    return this.get<OhlcvResponse>(`${NET}/pools/${pool}/ohlcv/${timeframe}`, { limit, currency: "usd", token });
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

  /**
   * `/onchain/search/pools` is not under /networks; the network goes in the query. It is the one slow endpoint: a
   * cold short query ("pump", "sol") takes 6 to 7 s, so it gets SEARCH_POOLS_TIMEOUT_MS instead of the client's 4 s,
   * for the call as a whole (a retry after a 5xx included).
   */
  searchPools(query: string) {
    return this.get<PoolListResponse>(`/search/pools`, { query, network: "solana", include: "base_token", page: 1 }, { timeoutMs: SEARCH_POOLS_TIMEOUT_MS });
  }

  /** Up to 30 addresses per call. Unknown addresses are simply absent from `data`. `opts.timeoutMs`: see `get`. */
  tokensMulti(addresses: string[], opts: { timeoutMs?: number } = {}) {
    if (addresses.length > MULTI_MAX) throw new Error(`tokensMulti takes at most ${MULTI_MAX} addresses`);
    return this.get<TokensMultiResponse>(`${NET}/tokens/multi/${addresses.join(",")}`, { include: "top_pools", include_composition: true }, opts);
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

/** Response fields holding display text (token, pool and holder names), where CoinGecko leaves HTML entities. */
const TEXT_FIELDS = new Set(["name", "symbol", "label"]);

/**
 * Decodes HTML entities ("Trump Media &amp; Technology") in the text fields of a parsed response, in place and at
 * any depth, so verdicts and lists read clean names. Other strings (addresses, decimal strings) are left alone.
 */
export function decodeTextFields<T>(data: T): T {
  const walk = (x: unknown, depth: number): void => {
    if (depth > 8 || x === null || typeof x !== "object") return;
    if (Array.isArray(x)) {
      for (const v of x) if (v !== null && typeof v === "object") walk(v, depth + 1);
      return;
    }
    const o = x as Record<string, unknown>;
    for (const k of Object.keys(o)) {
      const v = o[k];
      if (typeof v === "string") {
        if (TEXT_FIELDS.has(k)) o[k] = decodeEntities(v);
      } else if (v !== null && typeof v === "object") walk(v, depth + 1);
    }
  };
  walk(data, 0);
  return data;
}

/** CoinGecko's limit for /tokens/multi. */
export const MULTI_MAX = 30;

/** DEXes for which CoinGecko serves /liquidity_events (others return 400). */
export const LIQUIDITY_EVENT_DEXES = new Set(["pumpswap", "meteora-damm-v2"]);

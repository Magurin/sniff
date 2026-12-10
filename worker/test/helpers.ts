import { existsSync, readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { DatabaseSync } from "node:sqlite";
import { createApp } from "../src/app";
import type { Env } from "../src/env";
import { MemoryEdgeStore } from "../src/lib/cache";
import type { ServiceOverrides } from "../src/services";

export const FIXTURES = join(import.meta.dirname, "fixtures", "cg");
export const RPC_FIXTURES = join(import.meta.dirname, "fixtures", "rpc", "recorded.json");
/** Moment the CoinGecko fixtures were recorded (2026-12-08 ~20:42 UTC). */
export const NOW = Date.parse("2026-12-08T20:45:00Z");
/** Moment the v1.1 list fixtures (cg/lists, rpc) were recorded. */
export const LISTS_NOW = Date.parse(readFileSync(join(FIXTURES, "lists", "RECORDED_AT"), "utf8").trim());
/** Moment the v1.2 verdict fixtures (cg/v12, cg/coins) were recorded. */
export const V12_NOW = Date.parse(readFileSync(join(FIXTURES, "v12", "RECORDED_AT"), "utf8").trim());
/** Public wallet used in the .skr package README; holds a handful of tokens. */
export const WALLET = "2c43Cag8oYcLKdSDKde9dj632LpejDAXB6DF32z9Ef7P";
export const TEST_RPC = "https://rpc.test/?api-key=secret-test-key";

export const MINTS = {
  bonk: "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263",
  jup: "JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN",
  usdc: "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v",
  pump_fresh: "AtTKL6Wu46tbyuDrCboP3vi4MzeUMVy3tWpcMkgUpump",
  rug_pumpswap: "BuLztT62r5ybuJYoSe42s2afhmAtNnK9DMxSdTPtakN9",
  pumpswap_new: "6itiiRbJ2tDdDjSdFeu1pM3wdBX4se7YSrTc7gVBskug",
  missing: "4taoBSYUNJsknWXguHz6jfGWr6YGeWDCadrGizW96CHK",
} as const;
export const BONK_POOL = "31p1hptjhFo6ZD8oBqkfutNXQKGGPyi7YcEAfsyKW777";

export function fixture<T = any>(label: string, name: string): T {
  return JSON.parse(readFileSync(join(FIXTURES, label, `${name}.json`), "utf8")) as T;
}

/** address -> fixture label, for both token mints and pool addresses. */
function buildIndex(): { tokens: Map<string, string>; pools: Map<string, string[]> } {
  const tokens = new Map<string, string>();
  const pools = new Map<string, string[]>();
  const addPool = (addr: string, label: string) => pools.set(addr, [...(pools.get(addr) ?? []), label]);
  const labels = [
    ...readdirSync(FIXTURES),
    // Tokens recorded for list verdicts (discover, search, wallet).
    ...readdirSync(join(FIXTURES, "lists", "tokens")).map((m) => join("lists", "tokens", m)),
    // v1.2 verdict cases (few sellers, fake liquidity, impersonation, ...).
    ...readdirSync(join(FIXTURES, "v12")).filter((m) => m !== "RECORDED_AT").map((m) => join("v12", m)),
  ];
  for (const label of labels) {
    const dir = join(FIXTURES, label);
    if (existsSync(join(dir, "token.json"))) {
      tokens.set(JSON.parse(readFileSync(join(dir, "token.json"), "utf8")).data.attributes.address, label);
    }
    if (existsSync(join(dir, "pool.json"))) {
      addPool(JSON.parse(readFileSync(join(dir, "pool.json"), "utf8")).data.attributes.address, label);
    }
  }
  addPool(MINTS.missing, "missing");
  return { tokens, pools };
}
const INDEX = buildIndex();

export type Failure = number | "timeout";

export interface FakeCg {
  fetch: typeof fetch;
  calls: string[];
  /** endpoint name -> forced failure, e.g. { info: 500, top_holders: "timeout" } */
  fail: Record<string, Failure>;
  /** endpoint name -> number of times to fail before succeeding */
  failTimes: Record<string, number>;
  /**
   * endpoint name -> ms before the call is answered, e.g. { search_pools_wif: 5000 }. The wait is a `setTimeout`, so
   * fake timers drive it, and it ends early (as a timeout) when the call's signal aborts. A list gives the wait of each
   * call in turn, e.g. { search_pools_wif: [6000, 500] }; calls past its end are answered at once.
   */
  delay: Record<string, number | number[]>;
}

/**
 * `AbortSignal.timeout` built on `setTimeout`, for tests on fake timers (the native one keeps real time):
 * `vi.spyOn(AbortSignal, "timeout").mockImplementation(timeoutSignal)`.
 */
export function timeoutSignal(ms: number): AbortSignal {
  const c = new AbortController();
  setTimeout(() => c.abort(new DOMException("The operation was aborted due to timeout", "TimeoutError")), ms);
  return c.signal;
}

/** Resolves after `ms`, or rejects with the signal's reason as soon as it aborts. */
function wait(ms: number, signal: AbortSignal | null | undefined): Promise<void> {
  return new Promise<void>((resolve, reject) => {
    const abort = () => reject(signal?.reason ?? Object.assign(new Error("timed out"), { name: "TimeoutError" }));
    if (signal?.aborted) return abort();
    signal?.addEventListener("abort", abort);
    setTimeout(resolve, ms);
  });
}

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } });
}

function fileResponse(label: string, name: string): Response {
  const dir = join(FIXTURES, label);
  const ok = join(dir, `${name}.json`);
  if (existsSync(ok)) return new Response(readFileSync(ok, "utf8"), { status: 200 });
  for (const status of [404, 400]) {
    const f = join(dir, `${name}.${status}.json`);
    if (existsSync(f)) return new Response(readFileSync(f, "utf8"), { status });
  }
  return json({ errors: [{ status: "404", title: "Not Found" }] }, 404);
}

/** Classifies a CoinGecko URL into (endpoint name, fixture label). */
export function route(url: string): { name: string; label: string | null } {
  const u = new URL(url);
  // CoinGecko main API (v1.2 verdict: coin rank/categories, coin search), recorded under cg/coins.
  let c: RegExpMatchArray | null;
  if ((c = u.pathname.match(/^\/api\/v3\/coins\/([^/]+)$/))) return { name: `coin_${c[1]}`, label: "coins" };
  if (u.pathname === "/api/v3/search") return { name: `search_${u.searchParams.get("query")}`, label: "coins" };
  if (/\/search\/pools$/.test(u.pathname)) return { name: `search_pools_${u.searchParams.get("query")}`, label: "lists" };
  if (/\/onchain\/pools\/megafilter$/.test(u.pathname)) return { name: "megafilter", label: "lists" };
  const path = u.pathname.replace(/^\/api\/v[23](\/onchain)?\/networks\/solana/, "");
  let m: RegExpMatchArray | null;
  if (path === "/trending_pools" || path === "/new_pools") return { name: path.slice(1), label: "lists" };
  if (path.startsWith("/tokens/multi/")) return { name: "tokens_multi", label: "lists" };
  if ((m = path.match(/^\/tokens\/([^/]+)\/(info|top_holders|holders_chart|top_traders|trades)$/)))
    return { name: m[2]!, label: INDEX.tokens.get(m[1]!) ?? labelForMissingToken(m[1]!) };
  if ((m = path.match(/^\/tokens\/([^/]+)$/))) return { name: "token", label: INDEX.tokens.get(m[1]!) ?? labelForMissingToken(m[1]!) };
  if ((m = path.match(/^\/tokens\/([^/]+)\/ohlcv\/(\w+)$/))) return { name: `token_ohlcv_${m[2]}`, label: INDEX.tokens.get(m[1]!) ?? null };
  if ((m = path.match(/^\/pools\/([^/]+)\/ohlcv\/(\w+)$/))) return poolRoute(m[1]!, `ohlcv_${m[2]}`);
  if ((m = path.match(/^\/pools\/([^/]+)\/(trades|liquidity_events)$/)))
    return poolRoute(m[1]!, m[2] === "trades" ? "pool_trades" : "liquidity_events");
  if ((m = path.match(/^\/pools\/([^/]+)$/))) return poolRoute(m[1]!, "pool");
  return { name: "unknown", label: null };
}

function hasFile(label: string, name: string): boolean {
  return [".json", ".404.json", ".400.json"].some((ext) => existsSync(join(FIXTURES, label, name + ext)));
}

function poolRoute(addr: string, name: string): { name: string; label: string | null } {
  const labels = INDEX.pools.get(addr) ?? [];
  return { name, label: labels.find((l) => hasFile(l, name)) ?? null };
}

function labelForMissingToken(addr: string): string | null {
  if (addr === BONK_POOL) return "pool_bonk";
  if (addr === MINTS.missing) return "missing";
  return null;
}

export function fakeCoinGecko(): FakeCg {
  const fake: FakeCg = {
    calls: [],
    fail: {},
    failTimes: {},
    delay: {},
    fetch: (async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input instanceof Request ? input.url : input);
      fake.calls.push(url);
      const { name, label } = route(url);
      const delay = fake.delay[name];
      const ms = Array.isArray(delay) ? delay.shift() : delay;
      if (ms) await wait(ms, init?.signal);
      let failure = fake.fail[name];
      if (failure === undefined && (fake.failTimes[name] ?? 0) > 0) {
        fake.failTimes[name]!--;
        failure = 503;
      }
      if (failure === "timeout") {
        // Mimic AbortSignal.timeout firing.
        await new Promise<void>((_, reject) => {
          const sig = init?.signal;
          const err = Object.assign(new Error("timed out"), { name: "TimeoutError" });
          if (sig?.aborted) reject(err);
          sig?.addEventListener("abort", () => reject(err));
        });
      }
      if (typeof failure === "number") return json({ status: { error_code: failure, error_message: "injected" } }, failure);
      if (!label) return json({ errors: [{ status: "404", title: "Not Found" }] }, 404);
      if (name === "tokens_multi") {
        // One recording serves every chunk: answer with the requested addresses only, as CoinGecko does.
        const want = new Set(new URL(url).pathname.split("/").pop()!.split(","));
        const all = JSON.parse(readFileSync(join(FIXTURES, "lists", "tokens_multi.json"), "utf8"));
        return json({ data: all.data.filter((t: any) => want.has(t.attributes.address)), included: all.included });
      }
      return fileResponse(label, name);
    }) as typeof fetch,
  };
  return fake;
}

// ---------------------------------------------------------------- Solana RPC fake

export interface FakeRpc {
  fetch: typeof fetch;
  calls: Array<{ url: string; method: string; params: unknown }>;
  /** URL prefixes answered with HTTP 403 (as the public endpoint answers Workers). */
  refuse: string[];
  /** method -> forced HTTP status */
  fail: Record<string, number>;
  /** Synthetic answers, tried before the recordings: return a JSON-RPC `result`, or undefined to fall through. */
  answer?: (method: string, params: any) => unknown;
}

/** Replays test/fixtures/rpc/recorded.json, keyed by method and exact params. */
export function fakeRpc(): FakeRpc {
  const recorded = JSON.parse(readFileSync(RPC_FIXTURES, "utf8")) as Record<string, { result?: unknown; error?: unknown }>;
  const fake: FakeRpc = {
    calls: [],
    refuse: [],
    fail: {},
    fetch: (async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input instanceof Request ? input.url : input);
      const p = JSON.parse(String(init?.body)) as { id: unknown; method: string; params: unknown };
      fake.calls.push({ url, method: p.method, params: p.params });
      if (fake.refuse.some((r) => url.startsWith(r)))
        return json({ jsonrpc: "2.0", error: { code: 403, message: "Your IP or provider is blocked from this endpoint" }, id: p.id }, 403);
      if (fake.fail[p.method]) return json({ error: "injected" }, fake.fail[p.method]);
      const made = fake.answer?.(p.method, p.params);
      if (made !== undefined) return json({ jsonrpc: "2.0", result: made, id: p.id });
      const hit = recorded[`${p.method} ${JSON.stringify(p.params)}`];
      if (!hit) return json({ jsonrpc: "2.0", error: { code: -32601, message: `not recorded: ${p.method}` }, id: p.id });
      return json({ ...hit, id: p.id });
    }) as typeof fetch,
  };
  return fake;
}

// ---------------------------------------------------------------- KV and D1 fakes

export class MemoryKV {
  store = new Map<string, string>();
  puts = 0;
  async get(key: string, type?: "json" | "text") {
    const v = this.store.get(key);
    if (v === undefined) return null;
    return type === "json" ? JSON.parse(v) : v;
  }
  async put(key: string, value: string, opts?: { expirationTtl?: number }) {
    if (opts?.expirationTtl !== undefined && opts.expirationTtl < 60) throw new Error("KV expirationTtl must be >= 60");
    this.puts++;
    this.store.set(key, value);
  }
}

/** Minimal D1Database on node:sqlite, enough for VoteStore. */
export function sqliteD1(): D1Database {
  const db = new DatabaseSync(":memory:");
  const migrations = join(import.meta.dirname, "..", "migrations");
  for (const f of readdirSync(migrations).filter((n) => n.endsWith(".sql")).sort()) db.exec(readFileSync(join(migrations, f), "utf8"));
  class Stmt {
    constructor(
      readonly sql: string,
      readonly params: unknown[] = [],
    ) {}
    bind(...params: unknown[]) {
      return new Stmt(this.sql, params);
    }
    async first<T>() {
      return (db.prepare(this.sql).get(...(this.params as never[])) ?? null) as T | null;
    }
    async all<T>() {
      return { results: db.prepare(this.sql).all(...(this.params as never[])) as T[], success: true, meta: {} };
    }
    async run() {
      db.prepare(this.sql).run(...(this.params as never[]));
      return { success: true, meta: {} };
    }
  }
  return {
    prepare: (sql: string) => new Stmt(sql),
    batch: async (stmts: Stmt[]) => {
      db.exec("BEGIN");
      try {
        const out = [];
        for (const s of stmts) out.push(await s.run());
        db.exec("COMMIT");
        return out;
      } catch (e) {
        db.exec("ROLLBACK");
        throw e;
      }
    },
  } as unknown as D1Database;
}

// ---------------------------------------------------------------- app harness

export interface Harness {
  app: ReturnType<typeof createApp>;
  env: Env;
  cg: FakeCg;
  rpc: FakeRpc;
  kv: MemoryKV;
  /** Stand-in for the Workers Cache API (`caches.default`). */
  edge: MemoryEdgeStore;
  clock: { now: number };
  get: (path: string, headers?: Record<string, string>) => Promise<Response>;
  post: (path: string, body: unknown) => Promise<Response>;
}

export function harness(opts: { env?: Partial<Env>; overrides?: ServiceOverrides; jupiter?: typeof fetch } = {}): Harness {
  const cg = fakeCoinGecko();
  const rpc = fakeRpc();
  const kv = new MemoryKV();
  const clock = { now: NOW };
  const fetchFn: typeof fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input instanceof Request ? input.url : input);
    if (url.startsWith("https://api.jup.ag/")) {
      if (!opts.jupiter) throw new Error("unexpected Jupiter call");
      return opts.jupiter(input, init);
    }
    if (!/coingecko\.com|geckoterminal\.com/.test(new URL(url).hostname)) return rpc.fetch(input, init);
    return cg.fetch(input, init);
  }) as typeof fetch;
  const env: Env = {
    COINGECKO_API_KEY: "test-key",
    CG_PLAN: "pro",
    CG_ANALYST: "1",
    RATE_LIMIT_PER_MIN: "10000",
    CACHE: kv as unknown as KVNamespace,
    DB: sqliteD1(),
    ...opts.env,
  };
  const edge = new MemoryEdgeStore(() => clock.now);
  const app = createApp({ fetch: fetchFn, now: () => clock.now, sgt: null, edge, ...opts.overrides });
  return {
    app,
    env,
    cg,
    rpc,
    kv,
    edge,
    clock,
    get: (path, headers = {}) => Promise.resolve(app.request(path, { headers: { "cf-connecting-ip": "1.2.3.4", ...headers } }, env)),
    post: (path, body) =>
      Promise.resolve(
        app.request(path, { method: "POST", headers: { "content-type": "application/json", "cf-connecting-ip": "1.2.3.4" }, body: JSON.stringify(body) }, env),
      ),
  };
}

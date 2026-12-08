import { existsSync, readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { DatabaseSync } from "node:sqlite";
import { createApp } from "../src/app";
import type { Env } from "../src/env";
import type { ServiceOverrides } from "../src/services";

export const FIXTURES = join(import.meta.dirname, "fixtures", "cg");
/** Moment the CoinGecko fixtures were recorded (2026-12-08 ~20:42 UTC). */
export const NOW = Date.parse("2026-12-08T20:45:00Z");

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
  for (const label of readdirSync(FIXTURES)) {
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
  const path = u.pathname.replace(/^\/api\/v[23](\/onchain)?\/networks\/solana/, "");
  let m: RegExpMatchArray | null;
  if ((m = path.match(/^\/tokens\/([^/]+)\/(info|top_holders|holders_chart|top_traders|trades)$/)))
    return { name: m[2]!, label: INDEX.tokens.get(m[1]!) ?? labelForMissingToken(m[1]!) };
  if ((m = path.match(/^\/tokens\/([^/]+)$/))) return { name: "token", label: INDEX.tokens.get(m[1]!) ?? labelForMissingToken(m[1]!) };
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
    fetch: (async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input instanceof Request ? input.url : input);
      fake.calls.push(url);
      const { name, label } = route(url);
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
      return fileResponse(label, name);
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
  db.exec(readFileSync(join(import.meta.dirname, "..", "migrations", "0001_init.sql"), "utf8"));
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
  kv: MemoryKV;
  clock: { now: number };
  get: (path: string, headers?: Record<string, string>) => Promise<Response>;
  post: (path: string, body: unknown) => Promise<Response>;
}

export function harness(opts: { env?: Partial<Env>; overrides?: ServiceOverrides; jupiter?: typeof fetch } = {}): Harness {
  const cg = fakeCoinGecko();
  const kv = new MemoryKV();
  const clock = { now: NOW };
  const fetchFn: typeof fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input instanceof Request ? input.url : input);
    if (url.startsWith("https://api.jup.ag/")) {
      if (!opts.jupiter) throw new Error("unexpected Jupiter call");
      return opts.jupiter(input, init);
    }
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
  const app = createApp({ fetch: fetchFn, now: () => clock.now, sgt: null, ...opts.overrides });
  return {
    app,
    env,
    cg,
    kv,
    clock,
    get: (path, headers = {}) => Promise.resolve(app.request(path, { headers: { "cf-connecting-ip": "1.2.3.4", ...headers } }, env)),
    post: (path, body) =>
      Promise.resolve(
        app.request(path, { method: "POST", headers: { "content-type": "application/json", "cf-connecting-ip": "1.2.3.4" }, body: JSON.stringify(body) }, env),
      ),
  };
}

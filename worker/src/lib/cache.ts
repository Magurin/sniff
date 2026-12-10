/** Server-side TTLs from contracts/api.md (seconds). */
export const TTL = {
  verdict: 60,
  chart: 300,
  holders: 300,
  activity: 60,
  notFound: 30,
  mainPool: 300,
  decimals: 7 * 24 * 3600,
  discover: 120,
  search: 300,
  walletTokens: 60,
  name: 24 * 3600,
  /** v1.3 Seeker status (Genesis Token, SKR balance, .skr name) per wallet. */
  seeker: 600,
  /** SKR's USD price, shared by every wallet's Seeker status. */
  skrPrice: 300,
  /** Responses built from partial upstream data. */
  partial: 30,
} as const;

/** Short-lived entries stay readable this long past their TTL, for stale-on-error (contract v1.2). */
export const STALE_SEC = 3600;

/**
 * Free plan: 50 subrequests per invocation, and Cache API calls share that quota with fetch().
 * Override with env SUBREQUEST_LIMIT (Workers Paid: 1000).
 */
export const DEFAULT_SUBREQUEST_LIMIT = 50;
/** Cache API reads stop this many subrequests before the limit, writes a little later. */
const READ_RESERVE = 12;
export const WRITE_RESERVE = 6;

interface Envelope<T> {
  v: T;
  /** epoch ms after which the entry is stale */
  exp: number;
}

/**
 * Where a key lives, by its prefix (text before the first ":"):
 * - `edge`: memory + Workers Cache API (per data center, no write quota). Default for unknown prefixes.
 * - `mem`: this isolate only. For cheap derived data (`nf:`, `mainpool:`, the main pool also comes from a cached verdict).
 * - `kv`: memory + KV, written only if the key is absent (free plan: 1,000 KV writes a day).
 * - `kvOptIn`: read from KV, but written there only with `put(..., { persist: true })`. `dec:` is put by
 *   every verdict miss; only the swap route persists it, after paying for a CoinGecko call.
 */
type Tier = "edge" | "mem" | "kv" | "kvOptIn";

const TIERS: Record<string, Tier> = {
  nf: "mem",
  mainpool: "mem",
  name: "kv",
  dec: "kvOptIn",
};

export function tierOf(key: string): Tier {
  const i = key.indexOf(":");
  return (i > 0 ? TIERS[key.slice(0, i)] : undefined) ?? "edge";
}

/** Minimal Cache API surface, so tests can swap in a memory double (Node has no `caches`). */
export interface EdgeStore {
  match(key: string): Promise<string | null>;
  put(key: string, body: string, maxAgeSec: number): Promise<void>;
}

/** The part of the Workers `Cache` used here. */
interface CacheLike {
  match(url: string): Promise<Response | undefined>;
  put(url: string, response: Response): Promise<void>;
}

/** `caches.default` with synthetic URL keys. */
export class CachesEdgeStore implements EdgeStore {
  constructor(private readonly cache: CacheLike) {}

  private url(key: string): string {
    return `https://cache.sniff.internal/${encodeURIComponent(key)}`;
  }

  async match(key: string): Promise<string | null> {
    const r = await this.cache.match(this.url(key));
    return r ? await r.text() : null;
  }

  async put(key: string, body: string, maxAgeSec: number): Promise<void> {
    await this.cache.put(
      this.url(key),
      new Response(body, { headers: { "content-type": "application/json", "cache-control": `public, max-age=${Math.max(1, Math.round(maxAgeSec))}` } }),
    );
  }
}

/** The Workers Cache API when the runtime has it, else null (Node, tests). */
export function defaultEdgeStore(): EdgeStore | null {
  const c = (globalThis as { caches?: { default?: CacheLike } }).caches;
  return c?.default ? new CachesEdgeStore(c.default) : null;
}

/** In-memory EdgeStore for tests; honours max-age against an injectable clock. */
export class MemoryEdgeStore implements EdgeStore {
  readonly store = new Map<string, { body: string; until: number }>();
  matches = 0;
  puts = 0;

  constructor(private readonly now: () => number = Date.now) {}

  async match(key: string): Promise<string | null> {
    this.matches++;
    const e = this.store.get(key);
    return e && e.until > this.now() ? e.body : null;
  }

  async put(key: string, body: string, maxAgeSec: number): Promise<void> {
    this.puts++;
    this.store.set(key, { body, until: this.now() + maxAgeSec * 1000 });
  }
}

/** Per-request state: subrequest accounting, deferred writes, and the key used for stale-on-error. */
export interface RequestScope {
  /** fetch() and Cache API calls made so far by this request */
  used: number;
  limit: number;
  waitUntil?: (p: Promise<unknown>) => void;
  /** First edge-tier key this request looked up and missed: the route's own response key by convention. */
  firstMiss?: string;
}

export function newScope(limit = DEFAULT_SUBREQUEST_LIMIT, waitUntil?: (p: Promise<unknown>) => void): RequestScope {
  return { used: 0, limit, waitUntil };
}

export interface PutOptions {
  /** `kvOptIn` keys: also write to KV (if absent). */
  persist?: boolean;
}

const KV_MIN_TTL = 60;
const MEM_MAX = 500;

/**
 * Layered cache: isolate memory, then the Cache API (short-lived) or KV (long-lived), see `tierOf`.
 * Never throws: storage trouble only costs a miss. One instance per env holds the memory layer;
 * `scoped()` gives each request a view that counts subrequests and defers writes to `waitUntil`.
 */
export class Cache {
  private readonly mem: Map<string, Envelope<unknown>>;
  private readonly edge: EdgeStore | null;
  private readonly scope: RequestScope | null;

  constructor(
    private readonly kv: KVNamespace | undefined,
    private readonly now: () => number = Date.now,
    edge: EdgeStore | null = defaultEdgeStore(),
    shared?: { mem: Map<string, Envelope<unknown>>; scope: RequestScope },
  ) {
    this.edge = edge;
    this.mem = shared?.mem ?? new Map();
    this.scope = shared?.scope ?? null;
  }

  /** A view of this cache for one request. */
  scoped(scope: RequestScope): Cache {
    return new Cache(this.kv, this.now, this.edge, { mem: this.mem, scope });
  }

  /** Fresh value or null. */
  async get<T>(key: string): Promise<T | null> {
    const tier = tierOf(key);
    const hit = this.mem.get(key);
    if (hit && hit.exp > this.now()) return hit.v as T;
    if (tier === "mem") return null;
    if (tier === "edge") {
      const env = await this.edgeGet<T>(key);
      if (env && env.exp > this.now()) return env.v;
      if (this.scope && this.scope.firstMiss === undefined) this.scope.firstMiss = key;
      return null;
    }
    if (!this.kv) return null;
    try {
      const env = await this.kv.get<Envelope<T>>(key, "json");
      if (env && env.exp > this.now()) {
        this.remember(key, env);
        return env.v;
      }
    } catch (e) {
      console.warn("cache get failed", key, String(e));
    }
    return null;
  }

  /** Value up to STALE_SEC past its TTL (edge and memory tiers), or null. */
  async getStale<T>(key: string): Promise<T | null> {
    const limit = this.now() - STALE_SEC * 1000;
    const hit = this.mem.get(key);
    if (hit && hit.exp > limit) return hit.v as T;
    if (tierOf(key) !== "edge") return null;
    const env = await this.edgeGet<T>(key);
    return env && env.exp > limit ? env.v : null;
  }

  async put<T>(key: string, value: T, ttlSec: number, opts: PutOptions = {}): Promise<void> {
    const env: Envelope<T> = { v: value, exp: this.now() + ttlSec * 1000 };
    this.remember(key, env);
    const tier = tierOf(key);
    if (tier === "edge") {
      if (!this.edge || !this.spend(WRITE_RESERVE)) return;
      const edge = this.edge;
      return this.defer(edge.put(key, JSON.stringify(env), ttlSec + STALE_SEC), key);
    }
    if (tier === "kv" || (tier === "kvOptIn" && opts.persist)) {
      const kv = this.kv;
      if (!kv) return;
      return this.defer(
        (async () => {
          // Write only if absent: the free plan allows 1,000 KV writes a day, reads are cheap.
          if ((await kv.get(key)) !== null) return;
          await kv.put(key, JSON.stringify(env), { expirationTtl: Math.max(KV_MIN_TTL, ttlSec) });
        })(),
        key,
      );
    }
  }

  private async edgeGet<T>(key: string): Promise<Envelope<T> | null> {
    if (!this.edge || !this.spend(READ_RESERVE)) return null;
    try {
      const text = await this.edge.match(key);
      if (!text) return null;
      const env = JSON.parse(text) as Envelope<T>;
      if (!env || typeof env.exp !== "number") return null;
      this.remember(key, env);
      return env;
    } catch (e) {
      console.warn("edge cache get failed", key, String(e));
      return null;
    }
  }

  /** Counts one subrequest if the request still has `reserve` left for fetches. */
  private spend(reserve: number): boolean {
    const s = this.scope;
    if (!s) return true;
    if (s.used >= s.limit - reserve) return false;
    s.used++;
    return true;
  }

  private defer(p: Promise<unknown>, key: string): Promise<void> {
    const safe = p.then(
      () => undefined,
      (e) => console.warn("cache put failed", key, String(e)),
    );
    if (this.scope?.waitUntil) {
      this.scope.waitUntil(safe);
      return Promise.resolve();
    }
    return safe;
  }

  private remember(key: string, env: Envelope<unknown>): void {
    this.mem.delete(key);
    this.mem.set(key, env);
    if (this.mem.size > MEM_MAX) this.mem.delete(this.mem.keys().next().value as string);
  }
}

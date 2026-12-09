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
} as const;

interface Envelope<T> {
  v: T;
  /** epoch ms after which the entry is stale */
  exp: number;
}

/** KV minimum expirationTtl is 60 s, so the real TTL is kept inside the value. */
const KV_MIN_TTL = 60;

export class Cache {
  private readonly mem = new Map<string, Envelope<unknown>>();

  constructor(
    private readonly kv: KVNamespace | undefined,
    private readonly now: () => number = Date.now,
  ) {}

  async get<T>(key: string): Promise<T | null> {
    const hit = this.mem.get(key);
    if (hit && hit.exp > this.now()) return hit.v as T;
    if (!this.kv) return null;
    try {
      const env = await this.kv.get<Envelope<T>>(key, "json");
      if (env && env.exp > this.now()) {
        this.mem.set(key, env);
        return env.v;
      }
    } catch (e) {
      console.warn("cache get failed", key, String(e));
    }
    return null;
  }

  async put<T>(key: string, value: T, ttlSec: number): Promise<void> {
    const env: Envelope<T> = { v: value, exp: this.now() + ttlSec * 1000 };
    this.mem.set(key, env);
    if (this.mem.size > 500) this.mem.delete(this.mem.keys().next().value as string);
    if (!this.kv) return;
    try {
      await this.kv.put(key, JSON.stringify(env), { expirationTtl: Math.max(KV_MIN_TTL, ttlSec) });
    } catch (e) {
      // Free-plan KV write quota or transient errors must never fail a request.
      console.warn("cache put failed", key, String(e));
    }
  }
}

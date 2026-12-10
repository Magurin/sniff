import type { MiddlewareHandler } from "hono";
import type { Env, RateLimitBinding } from "../env";
import { ApiError } from "./errors";

/** Fallback fixed-window limiter, per isolate (used when a rate-limit binding is absent). */
export class MemoryLimiter {
  private windows = new Map<string, { start: number; count: number }>();

  constructor(
    private readonly limit: number,
    private readonly periodMs = 60_000,
    private readonly now: () => number = Date.now,
  ) {}

  check(key: string): { ok: boolean; retryAfterSec: number } {
    const t = this.now();
    let w = this.windows.get(key);
    if (!w || t - w.start >= this.periodMs) {
      w = { start: t, count: 0 };
      this.windows.set(key, w);
      if (this.windows.size > 10_000) this.windows.clear();
    }
    w.count++;
    const retryAfterSec = Math.max(1, Math.ceil((w.start + this.periodMs - t) / 1000));
    return { ok: w.count <= this.limit, retryAfterSec };
  }
}

export type Bucket = "default" | "expensive" | "swapOrder" | "swapExecute" | "nonce" | "img" | "ip" | "ipCostly";

type BindingName = "RATE_LIMITER" | "RL_EXPENSIVE" | "RL_SWAP_ORDER" | "RL_SWAP_EXECUTE" | "RL_NONCE" | "RL_IMG" | "RL_IP" | "RL_IP_COSTLY";

/**
 * Requests per minute. Each bucket has its own Workers rate-limit binding (wrangler.jsonc keeps the
 * same numbers); without a binding an in-memory limiter with the same limit is used.
 * `ip` and `ipCostly` are per-IP ceilings, checked only when the client sends X-Sniff-Install: the
 * install id gives each app its own bucket behind a shared (CGNAT) address, the ceilings stop a
 * client from multiplying its quota by rotating ids.
 */
export const BUCKETS: Record<Bucket, { limit: number; binding: BindingName }> = {
  default: { limit: 60, binding: "RATE_LIMITER" },
  expensive: { limit: 20, binding: "RL_EXPENSIVE" },
  swapOrder: { limit: 10, binding: "RL_SWAP_ORDER" },
  swapExecute: { limit: 5, binding: "RL_SWAP_EXECUTE" },
  nonce: { limit: 5, binding: "RL_NONCE" },
  img: { limit: 300, binding: "RL_IMG" },
  ip: { limit: 240, binding: "RL_IP" },
  ipCostly: { limit: 60, binding: "RL_IP_COSTLY" },
};

const COSTLY = new Set<Bucket>(["expensive", "swapOrder", "swapExecute", "nonce"]);

/** Bucket of a request, or null for unlimited (/v1/health). */
export function bucketOf(path: string, query: (k: string) => string | undefined): Bucket | null {
  const p = path.length > 1 ? path.replace(/\/+$/, "") : path;
  if (p === "/img") return "img";
  if (p === "/v1/health") return null;
  if (p === "/v1/auth/nonce") return "nonce";
  if (p === "/v1/swap/order" || p === "/v1/swap/sell") return "swapOrder";
  if (p === "/v1/swap/execute") return "swapExecute";
  if (p === "/v1/search" || p === "/v1/watch/check" || /^\/v1\/wallet\/[^/]+\/tokens$/.test(p) || /^\/v1\/seeker\/[^/]+$/.test(p)) return "expensive";
  if (/^\/v1\/token\/[^/]+\/verdict$/.test(p) && query("depth") === "full") return "expensive";
  return "default";
}

export function clientIp(req: Request): string {
  return (
    req.headers.get("cf-connecting-ip") ??
    req.headers.get("x-forwarded-for")?.split(",")[0]?.trim() ??
    "unknown"
  );
}

/** Expands an IPv6 address to 8 groups, or null. Handles "::" and an embedded IPv4 tail. */
function ipv6Groups(ip: string): number[] | null {
  let s = ip.trim().toLowerCase();
  const zone = s.indexOf("%");
  if (zone >= 0) s = s.slice(0, zone);
  if (s.startsWith("[") && s.endsWith("]")) s = s.slice(1, -1);
  let tail: number[] = [];
  const v4 = /(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/.exec(s);
  if (v4) {
    const b = v4.slice(1).map(Number);
    if (b.some((x) => x > 255)) return null;
    tail = [(b[0]! << 8) | b[1]!, (b[2]! << 8) | b[3]!];
    s = s.slice(0, v4.index);
    if (s.endsWith(":") && !s.endsWith("::")) s = s.slice(0, -1);
  }
  const parse = (part: string) => (part === "" ? [] : part.split(":").map((g) => (/^[0-9a-f]{1,4}$/.test(g) ? parseInt(g, 16) : NaN)));
  const halves = s.split("::");
  if (halves.length > 2) return null;
  const head = parse(halves[0]!);
  const rest = halves.length === 2 ? parse(halves[1]!) : [];
  const fixedLen = head.length + rest.length + tail.length;
  let groups: number[];
  if (halves.length === 2) {
    if (fixedLen > 7) return null;
    groups = [...head, ...new Array<number>(8 - fixedLen).fill(0), ...rest, ...tail];
  } else {
    groups = [...head, ...tail];
  }
  if (groups.length !== 8 || groups.some((g) => !Number.isInteger(g))) return null;
  return groups;
}

/**
 * Rate-limit key for a client address: IPv4 as is, IPv6 by its /64 (one subscriber usually owns a
 * whole /64), IPv4-mapped IPv6 as the IPv4 address.
 */
export function ipKey(ip: string): string {
  if (!ip.includes(":")) return ip;
  const g = ipv6Groups(ip);
  if (!g) return ip;
  if (g.slice(0, 5).every((x) => x === 0) && g[5] === 0xffff) return `${g[6]! >> 8}.${g[6]! & 255}.${g[7]! >> 8}.${g[7]! & 255}`;
  return `${g.slice(0, 4).map((x) => x.toString(16)).join(":")}::/64`;
}

/** X-Sniff-Install (contract v1.2): a UUID-like id, else null. Never stored or logged. */
export function installId(req: Request): string | null {
  const v = req.headers.get("x-sniff-install")?.trim().toLowerCase();
  return v && /^[0-9a-f-]{16,64}$/.test(v) ? v : null;
}

/** In-memory limiters per env object (one per isolate in production, one per test harness). */
let fallbacks = new WeakMap<object, Map<Bucket, MemoryLimiter>>();
/** Stands in for a missing env so the memory limiters still persist. */
const NO_ENV: Env = {};

function memoryLimiter(env: Env, bucket: Bucket): MemoryLimiter {
  let m = fallbacks.get(env);
  if (!m) fallbacks.set(env, (m = new Map()));
  let l = m.get(bucket);
  if (!l) {
    const limit = bucket === "default" ? Number(env.RATE_LIMIT_PER_MIN ?? "60") || 60 : BUCKETS[bucket].limit;
    m.set(bucket, (l = new MemoryLimiter(limit)));
  }
  return l;
}

async function allowed(env: Env, bucket: Bucket, key: string): Promise<{ ok: boolean; retryAfterSec: number }> {
  const binding = env[BUCKETS[bucket].binding] as RateLimitBinding | undefined;
  if (binding) {
    try {
      return { ok: (await binding.limit({ key })).success, retryAfterSec: 60 };
    } catch (e) {
      // Fail open: a broken limiter must not take the API down. Logged without the key.
      console.warn("rate limiter binding failed", bucket, String(e));
      return { ok: true, retryAfterSec: 60 };
    }
  }
  return memoryLimiter(env, bucket).check(key);
}

/**
 * Per-client rate limit. Key: client IP (IPv6 by /64), plus the X-Sniff-Install id when sent; the
 * bucket depends on the route (see `bucketOf`). /v1/health is exempt.
 */
export function rateLimit(): MiddlewareHandler<{ Bindings: Env }> {
  return async (c, next) => {
    const bucket = bucketOf(c.req.path, (k) => c.req.query(k));
    if (!bucket) return next();
    const env = (c.env ?? NO_ENV) as Env;
    const ip = ipKey(clientIp(c.req.raw));
    const install = installId(c.req.raw);
    const checks: Array<[Bucket, string]> = [[bucket, install ? `${ip}|${install}` : ip]];
    if (install && bucket !== "img") {
      checks.push(["ip", ip]);
      if (COSTLY.has(bucket)) checks.push(["ipCostly", ip]);
    }
    for (const [b, key] of checks) {
      const r = await allowed(env, b, key);
      if (!r.ok) {
        throw new ApiError("RATE_LIMITED", "Too many requests, slow down.", { "Retry-After": String(r.retryAfterSec) });
      }
    }
    return next();
  };
}

/** Drops the in-memory limiters (tests). */
export function resetFallbackLimiter(): void {
  fallbacks = new WeakMap();
}

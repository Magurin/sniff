import type { MiddlewareHandler } from "hono";
import type { Env } from "../env";
import { ApiError } from "./errors";

/** Fallback fixed-window limiter, per isolate (used when the RATE_LIMITER binding is absent). */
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

let fallback: MemoryLimiter | null = null;

export function clientIp(req: Request): string {
  return (
    req.headers.get("cf-connecting-ip") ??
    req.headers.get("x-forwarded-for")?.split(",")[0]?.trim() ??
    "unknown"
  );
}

/** Per-IP rate limit for every route except /v1/health. */
export function rateLimit(): MiddlewareHandler<{ Bindings: Env }> {
  return async (c, next) => {
    if (c.req.path === "/v1/health") return next();
    const ip = clientIp(c.req.raw);
    let ok = true;
    let retryAfterSec = 60;
    if (c.env.RATE_LIMITER) {
      try {
        ok = (await c.env.RATE_LIMITER.limit({ key: ip })).success;
      } catch (e) {
        console.warn("rate limiter binding failed", String(e));
      }
    } else {
      const limit = Number(c.env.RATE_LIMIT_PER_MIN ?? "60") || 60;
      fallback ??= new MemoryLimiter(limit);
      const r = fallback.check(ip);
      ok = r.ok;
      retryAfterSec = r.retryAfterSec;
    }
    if (!ok) {
      throw new ApiError("RATE_LIMITED", "Too many requests, slow down.", {
        "Retry-After": String(retryAfterSec),
      });
    }
    return next();
  };
}

export function resetFallbackLimiter(): void {
  fallback = null;
}

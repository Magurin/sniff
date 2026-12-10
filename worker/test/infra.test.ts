import { readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { VERSION } from "../src/env";
import { CoinGeckoClient } from "../src/coingecko/client";
import { MemoryLimiter, resetFallbackLimiter } from "../src/lib/ratelimit";
import { fixed, sig } from "../src/lib/num";
import { isAddress } from "../src/lib/base58";
import { harness, MINTS } from "./helpers";

function recorder(status = 200, body: unknown = { data: {} }) {
  const calls: Array<{ url: string; headers: Record<string, string> }> = [];
  const fetchFn = (async (input: RequestInfo | URL, init?: RequestInit) => {
    calls.push({ url: String(input), headers: (init?.headers ?? {}) as Record<string, string> });
    return new Response(JSON.stringify(body), { status });
  }) as typeof fetch;
  return { calls, fetchFn };
}

describe("CoinGecko client", () => {
  it("Pro key -> pro-api host with x-cg-pro-api-key", async () => {
    const r = recorder();
    const cg = new CoinGeckoClient({ COINGECKO_API_KEY: "k1" }, { fetch: r.fetchFn });
    await cg.tokenInfo(MINTS.bonk);
    expect(cg.mode).toBe("pro");
    expect(r.calls[0]!.url).toBe(`https://pro-api.coingecko.com/api/v3/onchain/networks/solana/tokens/${MINTS.bonk}/info`);
    expect(r.calls[0]!.headers["x-cg-pro-api-key"]).toBe("k1");
  });

  it("Demo key -> api.coingecko.com with the demo key header", async () => {
    const r = recorder();
    const cg = new CoinGeckoClient({ COINGECKO_API_KEY: "k2", CG_PLAN: "demo" }, { fetch: r.fetchFn });
    await cg.token(MINTS.bonk);
    expect(r.calls[0]!.url).toBe(`https://api.coingecko.com/api/v3/onchain/networks/solana/tokens/${MINTS.bonk}?include=top_pools&include_composition=true`);
    expect(r.calls[0]!.headers["x-cg-demo-api-key"]).toBe("k2");
    expect(r.calls[0]!.headers["x-cg-pro-api-key"]).toBeUndefined();
  });

  it("no key -> public GeckoTerminal API, no key header", async () => {
    const r = recorder();
    const cg = new CoinGeckoClient({}, { fetch: r.fetchFn });
    await cg.pool("P");
    expect(cg.mode).toBe("public");
    expect(r.calls[0]!.url.startsWith("https://api.geckoterminal.com/api/v2/networks/solana/pools/P?")).toBe(true);
    expect(Object.keys(r.calls[0]!.headers)).toEqual(["accept"]);
  });

  it("retries once on 5xx, not on 4xx", async () => {
    const r5 = recorder(503);
    const res = await new CoinGeckoClient({ COINGECKO_API_KEY: "k" }, { fetch: r5.fetchFn }).tokenInfo("x");
    expect(res.ok).toBe(false);
    expect(r5.calls).toHaveLength(2);
    const r4 = recorder(404, { errors: [{ status: "404", title: "Not Found" }] });
    const res4 = await new CoinGeckoClient({ COINGECKO_API_KEY: "k" }, { fetch: r4.fetchFn }).tokenInfo("x");
    expect(res4).toEqual({ ok: false, status: 404, message: "Not Found" });
    expect(r4.calls).toHaveLength(1);
  });

  it("times out without retrying and without throwing", async () => {
    let n = 0;
    const hang = ((_: unknown, init?: RequestInit) => {
      n++;
      return new Promise((_, reject) => init?.signal?.addEventListener("abort", () => reject(Object.assign(new Error("t"), { name: "TimeoutError" }))));
    }) as typeof fetch;
    const res = await new CoinGeckoClient({ COINGECKO_API_KEY: "k" }, { fetch: hang, timeoutMs: 50 }).token("x");
    expect(res).toMatchObject({ ok: false, status: 504 });
    expect(n).toBe(1);
  });

  it("liquidity_events asks for at most 50 per page (API rejects more)", async () => {
    const r = recorder();
    await new CoinGeckoClient({ COINGECKO_API_KEY: "k" }, { fetch: r.fetchFn }).liquidityEvents("P");
    expect(r.calls[0]!.url).toMatch(/per_page=50$/);
  });
});

describe("rate limit", () => {
  it("fixed window per key", () => {
    let t = 0;
    const l = new MemoryLimiter(2, 60_000, () => t);
    expect(l.check("a").ok).toBe(true);
    expect(l.check("a").ok).toBe(true);
    const third = l.check("a");
    expect(third.ok).toBe(false);
    expect(third.retryAfterSec).toBe(60);
    expect(l.check("b").ok).toBe(true);
    t = 60_000;
    expect(l.check("a").ok).toBe(true);
  });

  it("returns 429 RATE_LIMITED with Retry-After, per IP, health exempt", async () => {
    resetFallbackLimiter();
    const h = harness({ env: { RATE_LIMIT_PER_MIN: "3" } });
    for (let i = 0; i < 3; i++) expect((await h.get(`/v1/token/x/verdict`)).status).toBe(400);
    const r = await h.get(`/v1/token/x/verdict`);
    expect(r.status).toBe(429);
    expect(r.headers.get("Retry-After")).toMatch(/^\d+$/);
    expect(((await r.json()) as any).error.code).toBe("RATE_LIMITED");
    expect((await h.get(`/v1/token/x/verdict`, { "cf-connecting-ip": "5.6.7.8" })).status).toBe(400);
    expect((await h.get(`/v1/health`)).status).toBe(200);
    resetFallbackLimiter();
  });

  it("uses the Workers RATE_LIMITER binding when present", async () => {
    const keys: string[] = [];
    const h = harness({ env: { RATE_LIMITER: { limit: async ({ key }) => (keys.push(key), { success: false }) } } });
    const r = await h.get(`/v1/token/${MINTS.bonk}/verdict`);
    expect(r.status).toBe(429);
    expect(keys).toEqual(["1.2.3.4"]);
  });
});

describe("routes", () => {
  it("health mirrors CG_ANALYST", async () => {
    expect(await (await harness().get("/v1/health")).json()).toEqual({ ok: true, version: "0.4.1", analyst: true });
    // One version everywhere: the health constant is the package version.
    expect(JSON.parse(readFileSync(join(import.meta.dirname, "..", "package.json"), "utf8")).version).toBe(VERSION);
    expect(((await (await harness({ env: { CG_ANALYST: "0" } }).get("/v1/health")).json()) as any).analyst).toBe(false);
  });

  it("unknown route -> 404 in the error format", async () => {
    const r = await harness().get("/v2/nothing");
    expect(r.status).toBe(404);
    expect(((await r.json()) as any).error.code).toBe("NOT_FOUND");
  });

  it("chart: oldest-first candles from the main pool, cached", async () => {
    const h = harness();
    const r = await h.get(`/v1/token/${MINTS.bonk}/chart?tf=hour`);
    expect(r.status).toBe(200);
    const j = (await r.json()) as any;
    expect(j.pool).toBe("31p1hptjhFo6ZD8oBqkfutNXQKGGPyi7YcEAfsyKW777");
    expect(j.candles.length).toBeGreaterThan(10);
    expect(j.candles.length).toBeLessThanOrEqual(200);
    expect(j.candles[0][0]).toBeLessThan(j.candles.at(-1)[0]);
    expect(j.candles[0]).toEqual([expect.any(Number), expect.any(String), expect.any(String), expect.any(String), expect.any(String), expect.any(String)]);
    expect(j.attribution.text).toBe("Data provided by CoinGecko");
    const n = h.cg.calls.length;
    await h.get(`/v1/token/${MINTS.bonk}/chart?tf=hour`);
    expect(h.cg.calls.length).toBe(n);
    expect((await h.get(`/v1/token/${MINTS.bonk}/chart?tf=week`)).status).toBe(400);
  });

  it("chart and activity of a known token whose listed pools are all lopsided (USDC): deepest pool, never NOT_FOUND", async () => {
    // USDC's top pools are fake XLM/MONERO-style CLMM pools quoted in USDC: no main pool, but the token is known.
    const h = harness();
    const chart = await h.get(`/v1/token/${MINTS.usdc}/chart?tf=hour`);
    expect(chart.status).toBe(200);
    const j = (await chart.json()) as any;
    expect(j).toMatchObject({ mint: MINTS.usdc, pool: "B1YkMYdKL6gwBz6qUat5BKSYxKN7DqxgjixDnoQemLSS", tf: "hour", candles: [] });
    // Candles in the token's own price, whichever side of the pool it is on.
    const ohlcv = h.cg.calls.find((u) => u.includes("/ohlcv/hour"))!;
    expect(new URL(ohlcv).searchParams.get("token")).toBe(MINTS.usdc);
    const activity = await h.get(`/v1/token/${MINTS.usdc}/activity`);
    expect(activity.status).toBe(200);
    expect(((await activity.json()) as any).largeTrades.length).toBeGreaterThan(0);
    // Without Analyst, pool trades of that pool.
    const plain = harness({ env: { CG_ANALYST: "0" } });
    expect((await plain.get(`/v1/token/${MINTS.usdc}/activity`)).status).toBe(200);
    // An unknown address is still NOT_FOUND.
    expect((await h.get(`/v1/token/${MINTS.missing}/chart`)).status).toBe(404);
  });

  it("holders: distribution, Analyst top list and 7-day trend", async () => {
    const j = (await (await harness().get(`/v1/token/${MINTS.pumpswap_new}/holders`)).json()) as any;
    expect(j.count).toBeGreaterThan(0);
    expect(Object.keys(j.distribution)).toEqual(["top10", "11_20", "21_40", "rest"]);
    expect(j.top[0]).toMatchObject({ rank: 1, label: "LP" });
    expect(j.trend7d.length).toBeGreaterThan(1);
    expect(j.trend7d[0][0]).toBeLessThan(j.trend7d.at(-1)[0]);
  });

  it("holders without Analyst: empty top and trend", async () => {
    const j = (await (await harness({ env: { CG_ANALYST: "0" } }).get(`/v1/token/${MINTS.bonk}/holders`)).json()) as any;
    expect(j.top).toEqual([]);
    expect(j.trend7d).toEqual([]);
    expect(j.count).toBeGreaterThan(1_000_000);
  });

  it("activity: large trades and PumpSwap liquidity events", async () => {
    const j = (await (await harness().get(`/v1/token/${MINTS.pumpswap_new}/activity`)).json()) as any;
    expect(j.liquidityEventsSupported).toBe(true);
    expect(j.liquidityEvents.map((e: any) => e.kind)).toEqual(expect.arrayContaining(["remove"]));
    for (const t of j.largeTrades) expect(Number(t.volumeUsd)).toBeGreaterThanOrEqual(1000);
  });

  it("activity without Analyst uses pool trades and reports events unsupported", async () => {
    const h = harness({ env: { CG_ANALYST: "0" } });
    const j = (await (await h.get(`/v1/token/${MINTS.bonk}/activity`)).json()) as any;
    expect(j.liquidityEventsSupported).toBe(false);
    expect(j.liquidityEvents).toEqual([]);
    expect(h.cg.calls.some((u) => u.includes("/pools/") && u.includes("/trades"))).toBe(true);
  });
});

describe("helpers", () => {
  it("number formatting never uses exponents", () => {
    expect(sig(0.000001909840874)).toBe("0.00000190984");
    expect(sig(1.5e-12, 3)).toBe("0.0000000000015");
    expect(fixed(168055038.480998, 0)).toBe("168055038");
    expect(fixed(-0.001)).toBe("0");
  });

  it("address validation", () => {
    expect(isAddress(MINTS.bonk)).toBe(true);
    expect(isAddress("So11111111111111111111111111111111111111112")).toBe(true);
    expect(isAddress("0x1234")).toBe(false);
    expect(isAddress("1111111111111111111111111111111")).toBe(false);
  });
});

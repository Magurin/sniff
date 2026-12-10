import { describe, expect, it } from "vitest";
import { CgBudgetExceeded, CgDailyBudget, CoinGeckoClient } from "../src/coingecko/client";
import { Cache, MemoryEdgeStore, newScope, STALE_SEC, tierOf } from "../src/lib/cache";
import { harness, MemoryKV, MINTS, NOW } from "./helpers";

const PUMP_NEW = "CdwD4C9AJUXcaipbK6TsomL3s9RRLXJfzM1TsBT3pump";

function setup() {
  const clock = { now: NOW };
  const kv = new MemoryKV();
  const edge = new MemoryEdgeStore(() => clock.now);
  const cache = new Cache(kv as unknown as KVNamespace, () => clock.now, edge);
  return { clock, kv, edge, cache };
}

describe("cache tiers", () => {
  it("routes keys by prefix", () => {
    expect(tierOf("verdict:fast:x")).toBe("edge");
    expect(tierOf("discover:new")).toBe("edge");
    expect(tierOf("something-new:x")).toBe("edge");
    expect(tierOf("nf:x")).toBe("mem");
    expect(tierOf("mainpool:x")).toBe("mem");
    expect(tierOf("name:x")).toBe("kv");
    expect(tierOf("dec:x")).toBe("kvOptIn");
  });

  it("short-lived entries go to the Cache API with TTL + 1 h, never to KV", async () => {
    const { cache, kv, edge, clock } = setup();
    await cache.put("verdict:fast:a", { n: 1 }, 60);
    expect(kv.puts).toBe(0);
    expect(edge.puts).toBe(1);
    // Another isolate (fresh memory) reads it from the edge.
    const other = new Cache(kv as unknown as KVNamespace, () => clock.now, edge);
    expect(await other.get("verdict:fast:a")).toEqual({ n: 1 });
    clock.now += 61_000;
    expect(await other.get("verdict:fast:a")).toBeNull();
    expect(await other.getStale("verdict:fast:a")).toEqual({ n: 1 });
    clock.now += STALE_SEC * 1000;
    expect(await new Cache(undefined, () => clock.now, edge).getStale("verdict:fast:a")).toBeNull();
  });

  it("mem-tier keys stay in the isolate", async () => {
    const { cache, kv, edge } = setup();
    await cache.put("nf:a", true, 30);
    await cache.put("mainpool:a", { pool: "p" }, 300);
    expect(edge.puts + kv.puts).toBe(0);
    expect(await cache.get("nf:a")).toBe(true);
  });

  it("KV is written only if the key is absent; dec only on opt-in", async () => {
    const { cache, kv, clock } = setup();
    await cache.put("name:w", { skr: "a.skr" }, 86_400);
    await new Cache(kv as unknown as KVNamespace, () => clock.now, null).put("name:w", { skr: "b.skr" }, 86_400);
    expect(kv.puts).toBe(1);
    await cache.put("dec:m", 6, 7 * 86_400);
    expect(kv.puts).toBe(1);
    await cache.put("dec:m", 6, 7 * 86_400, { persist: true });
    expect(kv.puts).toBe(2);
    expect(await new Cache(kv as unknown as KVNamespace, () => clock.now, null).get("dec:m")).toBe(6);
  });

  it("defers writes to waitUntil and stops Cache API calls near the subrequest limit", async () => {
    const { cache, edge } = setup();
    const pending: Array<Promise<unknown>> = [];
    const scope = newScope(20, (p) => pending.push(p));
    const view = cache.scoped(scope);
    await view.put("verdict:fast:a", 1, 60);
    expect(pending).toHaveLength(1);
    await Promise.all(pending);
    expect(edge.puts).toBe(1);
    scope.used = 20 - 6; // only the fetch reserve is left
    await view.put("verdict:fast:b", 2, 60);
    expect(edge.puts).toBe(1);
    // Memory still has it.
    expect(await view.get("verdict:fast:b")).toBe(2);
    const matches = edge.matches;
    expect(await view.get("verdict:fast:zzz")).toBeNull();
    expect(edge.matches).toBe(matches);
    expect(scope.firstMiss).toBe("verdict:fast:zzz");
  });

  it("a full discover refresh stays inside 50 subrequests", async () => {
    const h = harness();
    let maxUsed = 0;
    const app = h.app;
    // Count fetch + Cache API calls of one cold /discover request.
    const before = h.cg.calls.length;
    const edgeBefore = h.edge.matches + h.edge.puts;
    const r = await app.request("/v1/discover?list=new", { headers: { "cf-connecting-ip": "1.2.3.4" } }, h.env);
    expect(r.status).toBe(200);
    maxUsed = h.cg.calls.length - before + h.edge.matches + h.edge.puts - edgeBefore;
    expect(maxUsed).toBeLessThanOrEqual(50);
    expect(h.kv.puts).toBe(0);
  });
});

describe("stale on error (contract v1.2)", () => {
  it("chart: serves the last copy flagged stale when CoinGecko fails", async () => {
    const h = harness();
    const fresh = (await (await h.get(`/v1/token/${MINTS.bonk}/chart`)).json()) as any;
    expect(fresh.stale).toBeUndefined();
    h.clock.now += 301_000;
    h.cg.fail.ohlcv_hour = 503;
    const r = await h.get(`/v1/token/${MINTS.bonk}/chart`);
    expect(r.status).toBe(200);
    const j = (await r.json()) as any;
    expect(j.stale).toBe(true);
    expect(j.candles).toEqual(fresh.candles);
    h.clock.now += STALE_SEC * 1000;
    expect((await h.get(`/v1/token/${MINTS.bonk}/chart`)).status).toBe(502);
  });

  it("verdict: stale copy with fresh community counts", async () => {
    const h = harness();
    await h.get(`/v1/token/${MINTS.bonk}/verdict`);
    h.clock.now += 120_000;
    h.cg.fail.token = 503;
    const r = await h.get(`/v1/token/${MINTS.bonk}/verdict`);
    expect(r.status).toBe(200);
    const j = (await r.json()) as any;
    expect(j.stale).toBe(true);
    expect(j.community).toEqual({ scam: 0, legit: 0, verifiedScam: 0, verifiedLegit: 0 });
  });

  it("lists: discover falls back to its stale copy", async () => {
    const h = harness();
    expect((await h.get(`/v1/discover?list=trending`)).status).toBe(200);
    h.clock.now += 121_000;
    h.cg.fail.trending_pools = 500;
    const j = (await (await h.get(`/v1/discover?list=trending`)).json()) as any;
    expect(j.stale).toBe(true);
    expect(j.items.length).toBeGreaterThan(0);
  });

  it("no stale copy -> the error as before; NOT_FOUND is never masked", async () => {
    const h = harness();
    h.cg.fail.ohlcv_hour = 503;
    expect((await h.get(`/v1/token/${MINTS.bonk}/chart`)).status).toBe(502);
    expect((await h.get(`/v1/token/${MINTS.missing}/verdict`)).status).toBe(404);
  });
});

describe("fresh pump.fun tokens (top_holders {data: []}, null holder stats)", () => {
  it("holders: 200 with partial data", async () => {
    const r = await harness().get(`/v1/token/${PUMP_NEW}/holders`);
    expect(r.status).toBe(200);
    const j = (await r.json()) as any;
    expect(j).toMatchObject({ mint: PUMP_NEW, count: null, distribution: null, top: [], trend7d: [] });
  });

  it("holders: info failing still returns what the Analyst calls gave", async () => {
    const h = harness();
    h.cg.fail.info = 500;
    const r = await h.get(`/v1/token/${MINTS.pumpswap_new}/holders`);
    expect(r.status).toBe(200);
    const j = (await r.json()) as any;
    expect(j.count).toBeNull();
    expect(j.top.length).toBeGreaterThan(0);
  });

  it("chart and activity: 200", async () => {
    const h = harness();
    const chart = (await (await h.get(`/v1/token/${PUMP_NEW}/chart`)).json()) as any;
    expect(chart.candles).toHaveLength(1);
    const act = await h.get(`/v1/token/${PUMP_NEW}/activity`);
    expect(act.status).toBe(200);
    expect(((await act.json()) as any).largeTrades).toEqual([]);
  });

  it("chart reuses the main pool of a cached verdict (no token lookup)", async () => {
    const h = harness();
    await h.get(`/v1/token/${MINTS.bonk}/verdict`);
    const n = h.cg.calls.length;
    await h.get(`/v1/token/${MINTS.bonk}/chart`);
    expect(h.cg.calls.slice(n).map((u) => new URL(u).pathname.split("/").slice(-2).join("/"))).toEqual(["ohlcv/hour"]);
  });
});

describe("CoinGecko daily budget", () => {
  it("throws CgBudgetExceeded past the limit and resets at UTC midnight", async () => {
    let t = Date.parse("2026-12-10T23:59:00Z");
    const budget = new CgDailyBudget(2, () => t);
    const ok = (async () => new Response("{}", { status: 200 })) as unknown as typeof fetch;
    const cg = new CoinGeckoClient({ COINGECKO_API_KEY: "k" }, { fetch: ok, budget });
    await cg.tokenInfo("a");
    await cg.tokenInfo("b");
    await expect(cg.tokenInfo("c")).rejects.toBeInstanceOf(CgBudgetExceeded);
    t += 120_000;
    await expect(cg.tokenInfo("d")).resolves.toMatchObject({ ok: true });
  });

  it("shares counts between isolates through the Cache API", async () => {
    const edge = new MemoryEdgeStore(() => NOW);
    const a = new CgDailyBudget(10, () => NOW);
    const b = new CgDailyBudget(10, () => NOW);
    for (let i = 0; i < 6; i++) a.take();
    await a.sync(edge);
    await b.sync(edge);
    expect(b.used()).toBe(6);
    for (let i = 0; i < 4; i++) b.take();
    expect(() => b.take()).toThrow(CgBudgetExceeded);
  });

  it("over budget the API degrades to 502 UPSTREAM (or a stale copy)", async () => {
    const h = harness({ env: { CG_DAILY_BUDGET: "1" } });
    const r = await h.get(`/v1/token/${MINTS.jup}/verdict`);
    expect(r.status).toBe(502);
    expect(((await r.json()) as any).error.code).toBe("UPSTREAM");
  });
});

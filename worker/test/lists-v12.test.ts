// Contract v1.2 list behaviour: discover "new" from megafilter, badge reuse, search grading and
// look-alikes, POST /v1/watch/check, and the wallet subrequest budget.
// Fixtures: test/fixtures/cg/lists/{megafilter,search_pools_wif,tokens_multi_watch}.json and lists/tokens/*.
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import type { PoolResource } from "../src/coingecko/types";
import { SUBREQUEST_BUDGET, withBudget } from "../src/lists/budget";
import { newPoolRejection } from "../src/lists/discover";
import { LAZY_LEVELS_MAX, type SearchGroup, type TokenListItem } from "../src/lists/items";
import { gradeTargets, markLookalikes, normName, type SearchItem } from "../src/lists/search";
import { moveScore, WATCH_RECOMPUTE_MAX, WATCH_STALE_SEC } from "../src/lists/watch";
import { WALLET_LEVELS } from "../src/lists/wallet";
import { makeServices } from "../src/services";
import { shapeErrors } from "./contract";
import { FIXTURES, fixture, harness, MINTS, route, TEST_RPC, WALLET } from "./helpers";

const V12_NOW = Date.parse(readFileSync(join(FIXTURES, "lists", "RECORDED_AT_V12"), "utf8").trim());
const WATCH_NOW = Date.parse(readFileSync(join(FIXTURES, "lists", "RECORDED_AT_WATCH"), "utf8").trim());
const WIF = "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm";
const WIF_WALLSTREET = "2D7gw5HGD22r28fYqff8xoiNsK3ZCDJB6tpVrYempump";
const DOG_WIF_HAT = "21AErpiB8uSb94oQKRcwuHqyHF93njAxBSbdUrpupump";
/** "cat wif sword", "Kitten Wif Hat", "cat wif helmet", "pepe wif cig": `borrowed_name` (WIF) in their fast verdicts. */
const WIF_BORROWERS = [
  "5tCju6YNxHq5zrA6tGndr6F7TK42mpUFmeE31cSFpump",
  "6Rwcmkz9yiYVM5EzyMcr4JsQPGEAWhcUvLvfBperYnUt",
  "2NffKvfZTcFj2tyoY1Ev84PkqxA7DZnstyv6EwELpump",
  "2qachMY68G2oPXt2SYPVSu3SyR1YgiiZFZ1pjJxnxKyi",
];
/** In the recorded "new" list: Kumar (its PumpSwap pool emptied, listed at $24.5k) and SATOSHI (no token recording). */
const KUMAR = "Dpo18Qq3CE1cqJ4hHc39cRQgEGaWzmVCUCV53xRaa5go";
const SATOSHI = "51zsXE3NGxnEyyTQFpARZ8EEPxpjQdKYKpibTLvk9Yhm";

type H = ReturnType<typeof harness>;

function at(now: number, opts: Parameters<typeof harness>[0] = {}): H {
  const h = harness(opts);
  h.clock.now = now;
  return h;
}

async function getJson(h: H, path: string) {
  const r = await h.get(path);
  return { status: r.status, body: (await r.json()) as any };
}

async function postJson(h: H, path: string, body: unknown) {
  const r = await h.post(path, body);
  return { status: r.status, body: (await r.json()) as any };
}

const tokenCalls = (h: H) => h.cg.calls.filter((u) => /\/tokens\/[^/]+\?/.test(u));
const infoCalls = (h: H) => h.cg.calls.filter((u) => /\/tokens\/[^/]+\/info$/.test(u));
const multiCalls = (h: H) => h.cg.calls.filter((u) => u.includes("/tokens/multi/"));

// ---------------------------------------------------------------- discover

describe("GET /v1/discover?list=new (megafilter)", () => {
  it("pools 1–24 h old with ≥ $10k, most traded first, without bonding curves or fake reserves", async () => {
    const h = at(V12_NOW);
    const { status, body } = await getJson(h, "/v1/discover?list=new");
    expect(status).toBe(200);
    expect(shapeErrors("discover", body)).toEqual([]);
    const url = new URL(h.cg.calls[0]!);
    expect(url.pathname).toBe("/api/v3/onchain/pools/megafilter");
    expect(Object.fromEntries(url.searchParams)).toMatchObject({
      networks: "solana",
      pool_created_hour_min: "1",
      pool_created_hour_max: "24",
      reserve_in_usd_min: "10000",
      sort: "h24_tx_count_desc",
    });
    expect(h.cg.calls.some((u) => u.includes("/new_pools"))).toBe(false);

    const raw = fixture("lists", "megafilter");
    const pools = new Map<string, PoolResource>(raw.data.map((p: PoolResource) => [p.attributes.address, p]));
    // The graded top 10 less Kumar (a cold build has no room to grade more).
    expect(body.items.length).toBe(9);
    for (const i of body.items) {
      const p = pools.get(i.poolAddress)!;
      expect(newPoolRejection(p), i.symbol).toBeNull();
      const ageH = (V12_NOW - Date.parse(i.poolCreatedAt)) / 3.6e6;
      expect(ageH).toBeGreaterThan(0.9);
      expect(ageH).toBeLessThan(24.5);
      expect(Number(i.liquidityUsd)).toBeGreaterThanOrEqual(10_000 * 0.9);
    }
    // Graded, and no longer a wall of DANGER. Kumar (its pool emptied, listed at $24.5k) is left out.
    expect(body.items.map((i: any) => i.mint)).not.toContain(KUMAR);
    const levels = body.items.slice(0, 10).filter((i: any) => i.mint !== SATOSHI).map((i: any) => i.level);
    expect(levels.every((l: string | null) => l !== null)).toBe(true);
    expect(levels.filter((l: string) => l !== "DANGER").length).toBeGreaterThanOrEqual(5);
    expect(tokenCalls(h)).toHaveLength(10);
    // One tokens/multi call (with composition) checks every item's pool.
    expect(multiCalls(h)).toHaveLength(1);
    expect(new URL(multiCalls(h)[0]!).searchParams.get("include_composition")).toBe("true");
  });

  it("an item left out is replaced by the next one when the request has subrequests to spare", async () => {
    const h = at(V12_NOW, { env: { SUBREQUEST_LIMIT: "1000" } });
    const { body } = await getJson(h, "/v1/discover?list=new");
    expect(body.items.map((i: any) => i.mint)).not.toContain(KUMAR);
    // Kumar's slot went to SATOSHI, the next item (not recorded, so its verdict fails and it has no level).
    expect(tokenCalls(h).filter((u) => u.includes(SATOSHI))).toHaveLength(1);
    expect(body.items.find((i: any) => i.mint === SATOSHI)).toMatchObject({ level: null });
    // 11 for the top 10 and the refill, then LAZY_LEVELS_MAX more past them.
    expect(tokenCalls(h)).toHaveLength(11 + LAZY_LEVELS_MAX);
  });

  it("past the top 10, items are graded a few per rebuild and shown only once they have a badge", async () => {
    const h = at(V12_NOW);
    // Only the top 10 trending tokens were recorded: the others answer with CLAUDIA's recording under their own mint.
    const DONOR = "2j5SaS7xy776qCBpyPQbZjyQSAtKiFgrwjfErthnW2ZM";
    const inner = h.cg.fetch;
    h.cg.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input instanceof Request ? input.url : input);
      const m = url.match(/\/networks\/solana\/tokens\/(\w+)(\?|\/info$)/);
      if (!m || m[1] === "multi" || route(url).label !== null) return inner(input, init);
      h.cg.calls.push(url);
      const res = await inner(url.replace(m[1]!, DONOR), init);
      h.cg.calls.pop();
      return new Response((await res.text()).split(DONOR).join(m[1]!), { status: res.status });
    }) as typeof fetch;
    const raw = fixture("lists", "trending_pools");
    const listed = new Set(raw.data.map((p: any) => p.relationships.base_token.data.id.replace("solana_", ""))).size;
    const sizes: number[] = [];
    for (let i = 0; i < 4; i++) {
      h.cg.calls.length = 0;
      const { body } = await getJson(h, "/v1/discover?list=trending");
      sizes.push(body.items.length);
      // Every item past the top 10 has a badge.
      for (const it of body.items.slice(10)) expect(it.level, it.symbol).not.toBeNull();
      // Within the Free plan's budget (≤ 45 outbound calls per request, see withBudget).
      expect(h.cg.calls.length).toBeLessThanOrEqual(SUBREQUEST_BUDGET);
      h.clock.now += 121_000;
    }
    // Cold: the top 10; then up to LAZY_LEVELS_MAX more per rebuild while their badges are kept (300 s).
    expect(sizes[0]).toBe(10);
    expect(sizes[1]).toBe(10 + LAZY_LEVELS_MAX);
    expect(sizes[2]).toBe(Math.min(20, listed, 10 + 2 * LAZY_LEVELS_MAX));
    expect(Math.max(...sizes)).toBeLessThanOrEqual(20);
  });

  it("liquidity is what the pool can pay out; fake or emptied reserves leave the new list", async () => {
    const h = at(V12_NOW);
    const raw = fixture("lists", "megafilter");
    const baseOf = (p: any) => p.relationships.base_token.data.id.replace("solana_", "");
    const [p0, p1, p2] = raw.data as any[];
    // tokens/multi with composition: p0's pool is now nearly all token (SOL pulled), p1's token has a fake
    // pool elsewhere, p2's pool is concentrated: $60k of its listed reserve is token, $20k SOL.
    const pool = (id: string, address: string, mint: string, reserve: string, base: string, quote: string) => ({
      id,
      type: "pool",
      attributes: { address, reserve_in_usd: reserve, base_token_liquidity_usd: base, quote_token_liquidity_usd: quote },
      relationships: { base_token: { data: { id: `solana_${mint}` } }, quote_token: { data: { id: "solana_So11111111111111111111111111111111111111112" } }, dex: { data: { id: "orca" } } },
    });
    const token = (mint: string, pools: string[]) => ({ id: `solana_${mint}`, type: "token", attributes: { address: mint, total_reserve_in_usd: "100000" }, relationships: { top_pools: { data: pools.map((id) => ({ id, type: "pool" })) } } });
    const multi = {
      data: [token(baseOf(p0), ["a"]), token(baseOf(p1), ["b", "c"]), token(baseOf(p2), ["d"])],
      included: [
        pool("a", p0.attributes.address, baseOf(p0), p0.attributes.reserve_in_usd, "5000", "0.5"),
        pool("b", p1.attributes.address, baseOf(p1), p1.attributes.reserve_in_usd, String(Number(p1.attributes.reserve_in_usd) / 2), String(Number(p1.attributes.reserve_in_usd) / 2)),
        pool("c", "FakePooL", baseOf(p1), "900000", "899990", "10"),
        pool("d", p2.attributes.address, baseOf(p2), "80000", "60000", "20000"),
      ],
    };
    const inner = h.cg.fetch;
    h.cg.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input instanceof Request ? input.url : input);
      if (!url.includes("/tokens/multi/")) return inner(input, init);
      h.cg.calls.push(url);
      return new Response(JSON.stringify(multi), { status: 200 });
    }) as typeof fetch;
    const { body } = await getJson(h, "/v1/discover?list=new");
    const mints = body.items.map((i: any) => i.mint);
    expect(mints).not.toContain(baseOf(p0));
    expect(mints).not.toContain(baseOf(p1));
    // p2's tile shows its verdict's liquidity when graded, else twice the SOL side: never the raw $80k.
    const i2 = body.items.find((i: any) => i.mint === baseOf(p2));
    expect(i2).toBeDefined();
    expect(Number(i2.liquidityUsd)).not.toBe(Number(p2.attributes.reserve_in_usd));
  });

  it("megafilter down -> falls back to new_pools", async () => {
    const h = at(V12_NOW);
    h.cg.fail.megafilter = 500;
    const { status, body } = await getJson(h, "/v1/discover?list=new");
    expect(status).toBe(200);
    expect(body.items.length).toBeGreaterThan(0);
    expect(h.cg.calls.some((u) => u.includes("/new_pools"))).toBe(true);
    // The fallback drops bonding-curve pools when others remain.
    const raw = fixture("lists", "new_pools");
    const dexOf = new Map<string, string>(raw.data.map((p: PoolResource) => [p.attributes.address, p.relationships?.dex?.data?.id ?? ""]));
    expect(body.items.every((i: any) => !/pump-fun|launchlab|dbc|boop|moonshot/.test(dexOf.get(i.poolAddress) ?? ""))).toBe(true);
  });

  it("megafilter and new_pools down -> 502", async () => {
    const h = at(V12_NOW);
    h.cg.fail.megafilter = 500;
    h.cg.fail.new_pools = 500;
    const r = await getJson(h, "/v1/discover?list=new");
    expect(r.status).toBe(502);
    expect(r.body.error.code).toBe("UPSTREAM");
  });

  it("rejects bonding curves and concentrated pools whose reserve dwarfs their volume", () => {
    const pool = (dex: string, reserve: number, volume: number, extra: object = {}): PoolResource => ({
      id: "solana_x",
      type: "pool",
      attributes: { address: "x", reserve_in_usd: String(reserve), volume_usd: { h24: String(volume) }, ...extra },
      relationships: { dex: { data: { id: dex, type: "dex" } } },
    });
    // Live 2026-12-10, sorted by volume: GOTF/USDC $81M reserve, $3.9M volume on Raydium CLMM.
    expect(newPoolRejection(pool("raydium-clmm", 81_413_424, 3_871_048))).toBe("fake_reserve");
    expect(newPoolRejection(pool("orca", 50_000, 10_000))).toBe("fake_reserve");
    expect(newPoolRejection(pool("raydium-clmm", 50_000, 400_000))).toBeNull();
    expect(newPoolRejection(pool("fluxbeam", 758_702, 5_500))).toBeNull();
    expect(newPoolRejection(pool("fluxbeam", 1_758_702, 5_500))).toBe("fake_reserve");
    expect(newPoolRejection(pool("pumpswap", 174_500, 44_264_939))).toBeNull();
    expect(newPoolRejection(pool("pump-fun", 20_000, 100_000))).toBe("bonding_curve");
    expect(newPoolRejection(pool("meteora-damm-v2", 20_000, 100_000, { launchpad_details: { completed: false } }))).toBe("bonding_curve");
  });
});

describe("discover badge reuse", () => {
  it("a list rebuild reuses badges up to 300 s instead of recomputing every verdict", async () => {
    const h = at(V12_NOW);
    // SATOSHI has no recording: its verdict fails, is not kept, and is retried on every rebuild.
    const recorded = (calls: string[]) => calls.filter((u) => !u.includes(SATOSHI));
    const first = await getJson(h, "/v1/discover?list=new");
    expect(recorded(tokenCalls(h))).toHaveLength(10);

    // List cache (120 s) and verdict cache (60 s) expired: the top items are not graded again (pool checks and
    // badges, Kumar's "left out" included, are reused); the spare subrequests grade items past them (lazily).
    const top = new Set<string>(first.body.items.map((i: any) => i.mint).concat(KUMAR));
    h.clock.now += 121_000;
    h.cg.calls.length = 0;
    const second = await getJson(h, "/v1/discover?list=new");
    expect(h.cg.calls.filter((u) => u.includes("/pools/megafilter"))).toHaveLength(1);
    expect(multiCalls(h)).toEqual([]);
    expect(h.cg.calls.filter((u) => !u.includes("/pools/megafilter") && [...top].some((m) => u.includes(m)))).toEqual([]);
    // SATOSHI in Kumar's place (the rebuild has room for it now), then LAZY_LEVELS_MAX past the top.
    expect(tokenCalls(h).filter((u) => u.includes(SATOSHI))).toHaveLength(1);
    expect(tokenCalls(h).length).toBe(1 + LAZY_LEVELS_MAX);
    // The cold build's 9 items (its top 10 less Kumar) come back as they were.
    expect(first.body.items).toHaveLength(9);
    expect(second.body.items.slice(0, 9).map((i: any) => [i.mint, i.level, i.headline, i.liquidityUsd])).toEqual(
      first.body.items.map((i: any) => [i.mint, i.level, i.headline, i.liquidityUsd]),
    );

    // Badges older than 300 s are recomputed.
    h.clock.now += 200_000;
    h.cg.calls.length = 0;
    await getJson(h, "/v1/discover?list=new");
    expect(recorded(tokenCalls(h))).toHaveLength(10);
  });

  it("failed verdicts are not kept as badges", async () => {
    const h = at(V12_NOW);
    h.cg.fail.token = 500;
    await getJson(h, "/v1/discover?list=trending");
    delete h.cg.fail.token;
    h.clock.now += 121_000;
    h.cg.calls.length = 0;
    const { body } = await getJson(h, "/v1/discover?list=trending");
    expect(tokenCalls(h)).toHaveLength(10);
    expect(body.items.slice(0, 10).every((i: any) => i.level !== null)).toBe(true);
  });
});

// ---------------------------------------------------------------- search

describe("GET /v1/search (v1.2)", () => {
  it("q=wif: every matching token graded (≤ 10), copycats of $WIF marked as look-alikes", async () => {
    const h = at(V12_NOW);
    const { status, body } = await getJson(h, "/v1/search?q=wif");
    expect(status).toBe(200);
    expect(shapeErrors("search", body)).toEqual([]);
    const byMint = new Map<string, any>(body.items.map((i: any) => [i.mint, i]));

    expect(body.items[0]).toMatchObject({ mint: WIF, symbol: "$WIF", lookalikeOf: null });
    expect(body.items[0].level).not.toBeNull();
    for (const m of [WIF_WALLSTREET, DOG_WIF_HAT]) {
      expect(byMint.get(m), m).toMatchObject({ lookalikeOf: { symbol: "$WIF", mint: WIF } });
      expect(byMint.get(m).level, m).not.toBeNull();
    }
    expect(byMint.get(WIF_WALLSTREET)).toMatchObject({ symbol: "WIF", name: "wifofwallstreet" });
    expect(byMint.get(DOG_WIF_HAT)).toMatchObject({ name: "Dog wif hat" });

    const graded = body.items.filter((i: any) => i.level !== null);
    expect(graded.length).toBe(10);
    expect(tokenCalls(h)).toHaveLength(10);
    expect(graded.every((i: any) => /wif/i.test(i.symbol) || /wif/i.test(i.name))).toBe(true);
    // Look-alikes: tokens sharing $WIF's ticker or name, and those whose verdict says they borrow it ("cat wif sword").
    const marked = body.items.filter((i: any) => i.lookalikeOf);
    expect(marked.map((i: any) => i.mint).sort()).toEqual([DOG_WIF_HAT, WIF_WALLSTREET, ...WIF_BORROWERS].sort());
    expect(marked.every((i: any) => i.lookalikeOf.mint === WIF)).toBe(true);
  });

  it("an address query grades the token itself", () => {
    const items = [
      { mint: "A", symbol: "AAA", name: "Alpha", poolAddress: "p1", lookalikeOf: null },
      { mint: WIF, symbol: "$WIF", name: "dogwifhat", poolAddress: "p2", lookalikeOf: null },
    ] as unknown as SearchItem[];
    expect(gradeTargets(items, WIF, 1)).toEqual([1]);
  });

  it("grading order: exact and look-alike first, then whole word, then substring; top results fill up to 5", () => {
    const it = (symbol: string, name: string, lookalike = false) =>
      ({ mint: symbol + name, symbol, name, poolAddress: null, lookalikeOf: lookalike ? { symbol: "X", mint: "x" } : null }) as unknown as SearchItem;
    const items = [it("BONKER", "bonker"), it("OTHER", "other"), it("CAT", "cat bonk hat"), it("BONK", "Bonk"), it("ZZZ", "zzz", true)];
    expect(gradeTargets(items, "bonk", 2)).toEqual([3, 4]);
    expect(gradeTargets(items, "bonk", 10)).toEqual([3, 4, 2, 0, 1]);
    expect(gradeTargets([it("A", "a"), it("B", "b")], "zz")).toEqual([0, 1]);
  });

  it("look-alike rules: CoinGecko-listed or ≥ 10× liquidity with a 24 h track record", () => {
    const now = V12_NOW;
    const g = (mint: string, symbol: string, name: string, totalUsd: number, listed: boolean, ageH: number): SearchGroup => ({
      mint,
      item: { mint, symbol, name } as TokenListItem,
      totalUsd,
      listed,
      oldestPoolAt: now - ageH * 3.6e6,
    });
    const marks = markLookalikes(
      [
        g("real", "$WIF", "dogwifhat", 3_000_000, true, 20_000),
        g("copy", "WIF", "wifofwallstreet", 2_000, false, 100),
        g("listedcopy", "Wif", "Dog wif hat", 20_000, true, 20_000),
        g("young", "wifmas", "wifmas", 750_000, false, 1),
        g("young2", "wifmas", "wifmas", 1_400, false, 1),
        g("other", "KWIF", "Kitten Wif Hat", 45_000, true, 20_000),
      ],
      now,
    );
    expect(marks).toEqual([null, { symbol: "$WIF", mint: "real" }, { symbol: "$WIF", mint: "real" }, null, null, null]);
    expect(normName("$WIF")).toBe("wif");
    expect(normName("Dog wif hat")).toBe("dogwifhat");
  });
});

// ---------------------------------------------------------------- watch

const watchMulti = JSON.parse(readFileSync(join(FIXTURES, "lists", "tokens_multi_watch.json"), "utf8")) as { data: any[]; included: any[] };
/** 51 mints with tokens/multi, token and info recordings. */
const WATCH_MINTS: string[] = watchMulti.data.map((t) => t.attributes.address);

/** Serves tokens/multi from the watch recording; `tweak` edits a token's attributes per call. */
function watchHarness(tweak: (attrs: any) => void = () => {}) {
  const h = at(WATCH_NOW, { env: { SOLANA_RPC_URL: TEST_RPC } });
  const inner = h.cg.fetch;
  h.cg.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input instanceof Request ? input.url : input);
    if (!url.includes("/tokens/multi/") || h.cg.fail.tokens_multi) return inner(input, init);
    h.cg.calls.push(url);
    const want = new Set(new URL(url).pathname.split("/").pop()!.split(","));
    const data = watchMulti.data
      .filter((t) => want.has(t.attributes.address))
      .map((t) => {
        const c = structuredClone(t);
        tweak(c.attributes);
        return c;
      });
    return new Response(JSON.stringify({ data, included: watchMulti.included }), { status: 200 });
  }) as typeof fetch;
  return h;
}

const check = (h: H, mints: string[]) => postJson(h, "/v1/watch/check", { mints });

describe("POST /v1/watch/check", () => {
  it("first check: tokens/multi per 30 mints, at most 10 fresh verdicts, the rest without a level", async () => {
    const h = watchHarness();
    const mints = WATCH_MINTS.slice(0, 35);
    const { status, body } = await check(h, mints);
    expect(status).toBe(200);
    expect(shapeErrors("watch", body)).toEqual([]);
    expect(body.items.map((i: any) => i.mint)).toEqual(mints);
    expect(body.items.every((i: any) => i.depth === "fast")).toBe(true);
    const graded = body.items.filter((i: any) => i.level !== null);
    expect(graded).toHaveLength(WATCH_RECOMPUTE_MAX);
    expect(multiCalls(h)).toHaveLength(2);
    expect(tokenCalls(h)).toHaveLength(10);
    expect(infoCalls(h)).toHaveLength(10);
    // Plus at most a few day-cached /coins/{id} lookups for listed tokens (verdict v1.2).
    expect(h.cg.calls.filter((u) => !u.includes("/coins/"))).toHaveLength(Math.ceil(35 / 30) + 2 * 10);
    // signalIds are the danger and warn signals of the fast verdict.
    const one = graded[0];
    const v = await getJson(h, `/v1/token/${one.mint}/verdict?depth=fast`);
    expect(one.signalIds).toEqual(v.body.signals.filter((s: any) => s.severity === "danger" || s.severity === "warn").map((s: any) => s.id));
    expect(one.level).toBe(v.body.verdict.level);
    expect(one.headline).toBe(v.body.verdict.headline);
  });

  it("unchanged market: later checks cost one tokens/multi call per 30 mints and return cached verdicts", async () => {
    const h = watchHarness();
    const mints = WATCH_MINTS.slice(0, 25);
    for (let i = 0; i < 3; i++) {
      await check(h, mints);
      h.clock.now += 61_000;
    }
    h.cg.calls.length = 0;
    const { body } = await check(h, mints);
    expect(body.items.every((i: any) => i.level !== null)).toBe(true);
    expect(h.cg.calls).toHaveLength(1);
    expect(multiCalls(h)).toHaveLength(1);
  });

  it("recomputes only the tokens whose reserve moved ≥ 20% or price ≥ 30%", async () => {
    const [a, b, c, d] = WATCH_MINTS;
    const mints = WATCH_MINTS.slice(0, 8);
    let tweak: (x: any) => void = () => {};
    const h = watchHarness((x) => tweak(x));
    await check(h, mints);
    h.clock.now += 30 * 60_000;

    tweak = (x) => {
      const scale = (k: string, f: number) => (x[k] = String(Number(x[k]) * f));
      if (x.address === a) scale("price_usd", 1.35); // +35% price
      if (x.address === b) scale("total_reserve_in_usd", 0.75); // -25% reserve
      if (x.address === c) scale("price_usd", 0.8); // -20% price: not enough
      if (x.address === d) scale("total_reserve_in_usd", 1.1); // +10% reserve: not enough
    };
    h.cg.calls.length = 0;
    await check(h, mints);
    const recomputed = tokenCalls(h).map((u) => u.match(/\/tokens\/([^/?]+)\?/)![1]);
    expect(recomputed.sort()).toEqual([a, b].sort());
    expect(h.cg.calls).toHaveLength(1 + 2 * 2); // ceil(8/30) + 2 calls per changed token

    // The new snapshot is the baseline: the same market again changes nothing.
    h.cg.calls.length = 0;
    await check(h, mints);
    expect(h.cg.calls).toHaveLength(1);
  });

  it("verdicts older than 1 h are recomputed, oldest first, 10 per request", async () => {
    expect(WATCH_STALE_SEC).toBe(3600);
    const h = watchHarness();
    const mints = WATCH_MINTS.slice(0, 12);
    await check(h, mints); // 10 graded
    h.clock.now += 20 * 60_000;
    await check(h, mints); // the last 2
    h.clock.now += 41 * 60_000; // first 10 are now 61 min old, last 2 are 41 min old
    h.cg.calls.length = 0;
    await check(h, mints);
    const recomputed = tokenCalls(h).map((u) => u.match(/\/tokens\/([^/?]+)\?/)![1]);
    expect(recomputed.sort()).toEqual(mints.slice(0, 10).sort());
  });

  it("past the per-request cap, a mint returns its last known level (null only when never computed)", async () => {
    const h = watchHarness();
    const mints = WATCH_MINTS.slice(0, 14);
    const first = await check(h, mints); // 10 graded, 4 never computed
    expect(first.body.items.filter((i: any) => i.level === null)).toHaveLength(4);
    h.clock.now += 61 * 60_000; // the 10 are stale now, the 4 still missing: the 4 go first, 6 stale ones after
    h.cg.calls.length = 0;
    const second = await check(h, mints);
    expect(tokenCalls(h)).toHaveLength(10);
    // Every mint has a level: the 4 stale ones beyond the cap keep the one they had.
    expect(second.body.items.every((i: any) => i.level !== null)).toBe(true);
    const byMint = new Map<string, any>(first.body.items.map((i: any) => [i.mint, i]));
    const kept = second.body.items.filter((i: any) => byMint.get(i.mint).level !== null && i.asOf === byMint.get(i.mint).asOf);
    expect(kept).toHaveLength(4);
  });

  it("runs at most 5 verdicts at once", async () => {
    const h = watchHarness();
    const inner = h.cg.fetch;
    let inFlight = 0;
    let peak = 0;
    h.cg.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
      const isToken = /\/tokens\/[^/]+\?/.test(String(input));
      if (isToken) peak = Math.max(peak, ++inFlight);
      await new Promise((r) => setTimeout(r, 5));
      try {
        return await inner(input, init);
      } finally {
        if (isToken) inFlight--;
      }
    }) as typeof fetch;
    await check(h, WATCH_MINTS.slice(0, 20));
    expect(peak).toBeGreaterThan(1);
    expect(peak).toBeLessThanOrEqual(5);
  });

  it("tokens/multi down: fresh verdicts are returned as they are, missing ones still computed", async () => {
    const h = watchHarness();
    const mints = WATCH_MINTS.slice(0, 12);
    await check(h, mints.slice(0, 6));
    h.clock.now += 600_000;
    h.cg.fail.tokens_multi = 500;
    h.cg.calls.length = 0;
    const { status, body } = await check(h, mints);
    expect(status).toBe(200);
    expect(body.items.every((i: any) => i.level !== null)).toBe(true);
    const recomputed = tokenCalls(h).map((u) => u.match(/\/tokens\/([^/?]+)\?/)![1]);
    expect(recomputed.sort()).toEqual(mints.slice(6).sort());
  });

  it("a mint CoinGecko does not know: level null, not looked up again within 1 h", async () => {
    const h = watchHarness();
    const r = await check(h, [MINTS.missing]);
    expect(r.status).toBe(200);
    expect(r.body.items[0]).toMatchObject({ mint: MINTS.missing, level: null, headline: null, signalIds: [] });
    h.clock.now += 30 * 60_000;
    h.cg.calls.length = 0;
    await check(h, [MINTS.missing]);
    expect(h.cg.calls).toHaveLength(1);
  });

  it("upstream failure of a verdict leaves the last known level", async () => {
    const h = watchHarness();
    const mints = WATCH_MINTS.slice(0, 3);
    const first = await check(h, mints);
    h.clock.now += 7 * 3600_000;
    h.cg.fail.token = 500;
    const second = await check(h, mints);
    expect(second.status).toBe(200);
    expect(second.body.items.map((i: any) => i.level)).toEqual(first.body.items.map((i: any) => i.level));
  });

  it("duplicates are merged; bad bodies -> 400", async () => {
    const h = watchHarness();
    const r = await check(h, [WATCH_MINTS[0]!, WATCH_MINTS[0]!]);
    expect(r.status).toBe(200);
    expect(r.body.items).toHaveLength(1);

    const bad = async (body: unknown) => (await postJson(h, "/v1/watch/check", body)).body.error?.code;
    expect(await bad({ mints: [] })).toBe("BAD_REQUEST");
    expect(await bad({ mints: ["nope"] })).toBe("BAD_REQUEST");
    expect(await bad({ mints: [1] })).toBe("BAD_REQUEST");
    expect(await bad({})).toBe("BAD_REQUEST");
    expect(await bad({ mints: WATCH_MINTS.slice(0, 51) })).toBe("BAD_REQUEST");
    const raw = await h.app.request("/v1/watch/check", { method: "POST", headers: { "content-type": "application/json", "cf-connecting-ip": "1.2.3.4" }, body: "{" }, h.env);
    expect(raw.status).toBe(400);
    expect((await check(h, WATCH_MINTS.slice(0, 50))).status).toBe(200);
  });

  it("moveScore", () => {
    expect(moveScore(100, 125, 0.2)).toBeCloseTo(1.25);
    expect(moveScore(100, 110, 0.2)).toBe(0);
    expect(moveScore(null, null, 0.2)).toBe(0);
    expect(moveScore(null, 5, 0.2)).toBe(Infinity);
    expect(moveScore(0, 0, 0.2)).toBe(0);
  });
});

// ---------------------------------------------------------------- wallet budget

/** RPC fake answering getTokenAccountsByOwner with `n` fungible balances (the watch mints, then unknown ones). */
function bigWallet(h: H, n: number) {
  const inner = h.rpc.fetch;
  const unknown = (i: number) => `${"1".repeat(32 - String(i).length)}${i}`.replace(/0/g, "2");
  h.rpc.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const p = JSON.parse(String(init?.body));
    if (p.method !== "getTokenAccountsByOwner") return inner(input, init);
    h.rpc.calls.push({ url: String(input), method: p.method, params: p.params });
    const legacy = p.params[1].programId.startsWith("Tokenkeg");
    const value = legacy
      ? Array.from({ length: n }, (_, i) => ({
          account: { data: { parsed: { info: { mint: WATCH_MINTS[i] ?? unknown(i), tokenAmount: { amount: String(1_000_000_000 * (i + 1)), decimals: 6 } } } } },
        }))
      : [];
    return new Response(JSON.stringify({ jsonrpc: "2.0", id: p.id, result: { value } }), { status: 200 });
  }) as typeof fetch;
}

describe("wallet tokens: subrequest budget", () => {
  it("grades the 15 most valuable tokens and stays under 45 subrequests", async () => {
    const h = watchHarness();
    bigWallet(h, 120);
    const { status, body } = await getJson(h, `/v1/wallet/${WALLET}/tokens`);
    expect(status).toBe(200);
    expect(shapeErrors("wallet", body)).toEqual([]);
    expect(body.truncated).toBe(true);
    const graded = body.items.filter((i: any) => i.level !== null);
    expect(graded).toHaveLength(WALLET_LEVELS);
    const priced = body.items.filter((i: any) => i.priceUsd !== null);
    expect(graded.map((i: any) => i.mint)).toEqual(priced.slice(0, WALLET_LEVELS).map((i: any) => i.mint));
    expect(multiCalls(h)).toHaveLength(3);
    expect(h.cg.calls.length + h.rpc.calls.length).toBeLessThanOrEqual(SUBREQUEST_BUDGET);
  });

  it("never exceeds the budget, even when every call is retried", async () => {
    const h = watchHarness();
    bigWallet(h, 120);
    h.cg.fail.info = 503; // each info call is retried once: 2 + 3 + 15 × 3 = 50 calls without the guard
    const { status } = await getJson(h, `/v1/wallet/${WALLET}/tokens`);
    expect(status).toBe(200);
    expect(h.cg.calls.length + h.rpc.calls.length).toBe(SUBREQUEST_BUDGET);
  });

  it("withBudget refuses fetches past the limit", async () => {
    let n = 0;
    const s = makeServices({}, { fetch: (async () => (n++, new Response("{}"))) as typeof fetch, sgt: null });
    const b = withBudget(s, 3);
    for (let i = 0; i < 3; i++) await b.s.fetch("https://x.test/");
    await expect(b.s.fetch("https://x.test/")).rejects.toThrow(/budget/);
    const r = await b.s.cg.trendingPools();
    expect(r.ok).toBe(false);
    expect(n).toBe(3);
    expect(b.used()).toBe(3);
  });
});

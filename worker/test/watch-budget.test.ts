// Workers Free plan budget (50 subrequests per invocation; fetches and Cache API calls both count) for the list routes
// that grade tokens: POST /v1/watch/check and GET /v1/search. Every request runs in a fresh isolate (nothing in
// memory) against one shared Cache API store, so every cache read is a subrequest, as on a cold Worker.
// Fixtures: test/fixtures/cg/lists/{tokens_multi_watch,search_pools_wif,search_pools_bonk}.json and lists/tokens/*.
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { DEFAULT_SUBREQUEST_LIMIT, MemoryEdgeStore, TTL, WRITE_RESERVE } from "../src/lib/cache";
import { WATCH_RECOMPUTE_MAX, WATCH_SHARDS, watchSetKeys } from "../src/lists/watch";
import { FIXTURES, harness, LISTS_NOW, MINTS, TEST_RPC } from "./helpers";

const WATCH_NOW = Date.parse(readFileSync(join(FIXTURES, "lists", "RECORDED_AT_WATCH"), "utf8").trim());
const V12_NOW = Date.parse(readFileSync(join(FIXTURES, "lists", "RECORDED_AT_V12"), "utf8").trim());
const watchMulti = JSON.parse(readFileSync(join(FIXTURES, "lists", "tokens_multi_watch.json"), "utf8")) as { data: any[]; included: any[] };
/** 51 mints with tokens/multi, token and info recordings: CoinGecko knows every one of them. */
const WATCH_MINTS: string[] = watchMulti.data.map((t) => t.attributes.address);

/**
 * Upper bound per request: the Free plan's 50 less the 2 Cache API calls the app may add after the route for the
 * CoinGecko daily-budget sync (left out of the count, see `recordEdge`), with room to spare.
 */
const MAX_PER_REQUEST = DEFAULT_SUBREQUEST_LIMIT - WRITE_RESERVE;

type Op = { op: "match" | "put"; key: string };

/** Records the Cache API calls made through `edge`, the CoinGecko daily-budget sync aside. */
function recordEdge(edge: MemoryEdgeStore): Op[] {
  const ops: Op[] = [];
  const match = edge.match.bind(edge);
  const put = edge.put.bind(edge);
  edge.match = (key) => {
    if (!key.startsWith("cgbudget:")) ops.push({ op: "match", key });
    return match(key);
  };
  edge.put = (key, body, ttl) => {
    if (!key.startsWith("cgbudget:")) ops.push({ op: "put", key });
    return put(key, body, ttl);
  };
  return ops;
}

/** A fresh isolate on the shared Cache API store, serving tokens/multi from the watch recording. */
function isolate(edge: MemoryEdgeStore, now: number) {
  const h = harness({ env: { SOLANA_RPC_URL: TEST_RPC }, overrides: { edge } });
  h.clock.now = now;
  const inner = h.cg.fetch;
  h.cg.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input instanceof Request ? input.url : input);
    if (!url.includes("/tokens/multi/")) return inner(input, init);
    h.cg.calls.push(url);
    const want = new Set(new URL(url).pathname.split("/").pop()!.split(","));
    return new Response(JSON.stringify({ data: watchMulti.data.filter((t) => want.has(t.attributes.address)), included: watchMulti.included }), { status: 200 });
  }) as typeof fetch;
  return h;
}

describe("POST /v1/watch/check on the Free plan", () => {
  it.each([20, 50])("%i mints: each check stays within 50 subrequests and every level is filled in after ceil(n/5)+1 checks", async (n) => {
    const mints = WATCH_MINTS.slice(0, n);
    const clock = { now: WATCH_NOW };
    const edge = new MemoryEdgeStore(() => clock.now);
    const ops = recordEdge(edge);
    const calls = Math.ceil(n / 5) + 1;
    let nulls: number[] = [];
    for (let i = 0; i < calls; i++) {
      const h = isolate(edge, clock.now);
      ops.length = 0;
      const r = await h.post("/v1/watch/check", { mints });
      expect(r.status).toBe(200);
      const body = (await r.json()) as any;
      expect(body.items.map((x: any) => x.mint)).toEqual(mints);
      const at = `check ${i + 1}`;
      expect(h.cg.calls.length + h.rpc.calls.length + ops.length, at).toBeLessThanOrEqual(MAX_PER_REQUEST);
      // The list's entries: one read per shard, and a write for each shard something was recomputed in. No per-mint keys.
      const keys = [...watchSetKeys(mints).keys()].sort();
      expect(keys).toHaveLength(WATCH_SHARDS);
      const watchOps = ops.filter((o) => o.key.startsWith("watch"));
      expect(watchOps.filter((o) => o.op === "match").map((o) => o.key).sort(), at).toEqual(keys);
      const puts = watchOps.filter((o) => o.op === "put").map((o) => o.key);
      expect(puts.every((k) => keys.includes(k)) && new Set(puts).size === puts.length, at).toBe(true);
      if (nulls.at(-1) === 0) expect(puts, at).toEqual([]);
      else expect(puts.length, at).toBeGreaterThan(0);
      nulls.push(body.items.filter((x: any) => x.level === null).length);
      clock.now += 5 * 60_000;
    }
    // Levels fill in a few per check (about 5 cold verdicts fit), never stall, and are all there at the end.
    expect(nulls.at(-1)).toBe(0);
    for (let i = 1; i < nulls.length; i++) if (nulls[i - 1]! > 0) expect(nulls[i]).toBeLessThan(nulls[i - 1]!);
    nulls = [];

    // An hour on, the verdicts are stale: they are recomputed a few at a time, oldest first, and the others keep
    // their level meanwhile.
    clock.now += 61 * 60_000;
    for (let i = 0; i < 3; i++) {
      const h = isolate(edge, clock.now);
      ops.length = 0;
      const body = (await (await h.post("/v1/watch/check", { mints })).json()) as any;
      expect(h.cg.calls.length + h.rpc.calls.length + ops.length).toBeLessThanOrEqual(MAX_PER_REQUEST);
      expect(body.items.every((x: any) => x.level !== null)).toBe(true);
      expect(h.cg.calls.filter((u) => /\/tokens\/[^/]+\?/.test(u)).length).toBeGreaterThan(0);
      clock.now += 5 * 60_000;
    }
  });

  it("the order of the mints does not matter: the same list reads the same entries", async () => {
    const mints = WATCH_MINTS.slice(0, 6);
    const keys = (ms: string[]) => [...watchSetKeys(ms).keys()].sort();
    expect(keys(mints)).toEqual(keys([...mints].reverse()));
    // Dropping a mint changes the key of its own shard only (or drops it, when it was the shard's only mint).
    expect(keys(mints).filter((k) => keys(mints.slice(1)).includes(k))).toHaveLength(keys(mints).length - 1);
    const clock = { now: WATCH_NOW };
    const edge = new MemoryEdgeStore(() => clock.now);
    for (let i = 0; i < 2; i++) {
      await isolate(edge, clock.now).post("/v1/watch/check", { mints });
      clock.now += 60_000;
    }
    const h = isolate(edge, clock.now);
    const body = (await (await h.post("/v1/watch/check", { mints: [...mints].reverse() })).json()) as any;
    expect(body.items.every((x: any) => x.level !== null)).toBe(true);
    // Only the tokens/multi prescreen: no verdict was recomputed.
    expect(h.cg.calls).toHaveLength(1);
  });

  it("adding a token to a filled list resets only its shard: every other token keeps its level", async () => {
    const mints = WATCH_MINTS.slice(0, 49);
    const clock = { now: WATCH_NOW };
    const edge = new MemoryEdgeStore(() => clock.now);
    for (let i = 0; i < Math.ceil(mints.length / 5) + 1; i++) {
      await isolate(edge, clock.now).post("/v1/watch/check", { mints });
      clock.now += 5 * 60_000;
    }
    const added = WATCH_MINTS[49]!;
    const longer = [...mints, added];
    const shardOf = new Map([...watchSetKeys(longer)].flatMap(([key, ms]) => ms.map((m) => [m, key] as const)));
    const reset = longer.filter((m) => shardOf.get(m) === shardOf.get(added));
    expect(reset.length).toBeLessThan(longer.length / 2);

    const h = isolate(edge, clock.now);
    const body = (await (await h.post("/v1/watch/check", { mints: longer })).json()) as any;
    // Tokens outside the new token's shard answer from their entries; only that shard's are recomputed (a few per check).
    expect(body.items.filter((x: any) => x.level === null && shardOf.get(x.mint) !== shardOf.get(added))).toEqual([]);
    const recomputed = h.cg.calls.filter((u) => /\/tokens\/[^/]+\?/.test(u)).map((u) => u.match(/\/tokens\/([^/?]+)\?/)![1]);
    expect(recomputed.length).toBeGreaterThan(0);
    expect(recomputed.every((m) => reset.includes(m!))).toBe(true);
  });

  it("with room to spare (cached verdicts), up to the per-request cap is recomputed", async () => {
    const mints = WATCH_MINTS.slice(0, 12);
    const clock = { now: WATCH_NOW };
    const edge = new MemoryEdgeStore(() => clock.now);
    // One warm isolate: these tokens' verdicts were just opened, so they are still in its memory (60 s).
    const h = isolate(edge, clock.now);
    for (const m of mints) expect((await h.get(`/v1/token/${m}/verdict?depth=fast`)).status).toBe(200);
    // A watchlist of them has no entries yet: every mint is due, but its verdict costs no subrequest.
    const before = h.cg.calls.length;
    const body = (await (await h.post("/v1/watch/check", { mints })).json()) as any;
    expect(h.cg.calls.length - before).toBe(1);
    expect(body.items.filter((x: any) => x.level !== null)).toHaveLength(WATCH_RECOMPUTE_MAX);
  });
});

describe("GET /v1/search on the Free plan", () => {
  /** `symbol|name -> level` and `symbol|name -> look-alike of` of a search answer. */
  const levels = (body: any) => Object.fromEntries(body.items.map((x: any) => [`${x.symbol}|${x.name}`, x.level]));
  const marks = (body: any) => Object.fromEntries(body.items.filter((x: any) => x.lookalikeOf).map((x: any) => [`${x.symbol}|${x.name}`, x.lookalikeOf.symbol]));
  /** q=wif with room for every verdict (Workers Paid), for comparison. */
  async function paid() {
    const h = harness({ env: { SUBREQUEST_LIMIT: "1000" } });
    h.clock.now = V12_NOW;
    return (await (await h.get("/v1/search?q=wif")).json()) as any;
  }

  it("a cold search stays within 50 subrequests, grades the exact matches and look-alikes first and saves its answer", async () => {
    const clock = { now: V12_NOW };
    const edge = new MemoryEdgeStore(() => clock.now);
    const ops = recordEdge(edge);
    const at = (now: number) => {
      const h = harness({ overrides: { edge } });
      h.clock.now = now;
      return h;
    };
    const h = at(clock.now);
    const r = await h.get("/v1/search?q=wif");
    expect(r.status).toBe(200);
    const body = (await r.json()) as any;
    expect(h.cg.calls.length + ops.length).toBeLessThanOrEqual(MAX_PER_REQUEST);
    expect(ops.filter((o) => o.op === "put").map((o) => o.key)).toContain("search:wif");
    // The real token is graded first-hand even on a cold, budget-bound search.
    expect(body.items[0]).toMatchObject({ symbol: "$WIF", lookalikeOf: null });
    expect(body.items[0].level).not.toBeNull();
    // The pool search's own cache entry (one read, one write) and the composition pre-screen (one fetch) come out of
    // the same 50: before any verdict, the search has made these five subrequests.
    expect(ops.slice(0, 3)).toEqual([
      { op: "match", key: "search:wif" },
      { op: "match", key: "searchpools:wif" },
      { op: "put", key: "searchpools:wif" },
    ]);
    expect(h.cg.calls.slice(0, 2).map((u) => (u.includes("/search/pools?") ? "search" : u.includes("/tokens/multi/") ? "multi" : u))).toEqual(["search", "multi"]);
    // Exact matches and the look-alikes by ticker or name are graded first, so what the budget leaves out are loose
    // matches: every look-alike marked is one marked with room for every verdict too, each with a level ("WIF"
    // wifofwallstreet: DANGER). A mark that only a verdict gives ("cat wif helmet" borrows the name) waits for that
    // verdict: the token shows no badge and no mark until the next request grades it.
    const full = await paid();
    for (const [k, target] of Object.entries(marks(body))) expect(marks(full)[k], k).toBe(target);
    expect(Object.keys(marks(body)).length).toBeGreaterThanOrEqual(5);
    expect(body.items.filter((x: any) => x.lookalikeOf && x.level === null)).toEqual([]);
    expect(Object.keys(marks(full)).filter((k) => !(k in marks(body)) && levels(body)[k] !== null)).toEqual([]);
    for (const k of ["WIF|wifofwallstreet", "Wif|Dog wif hat", "PWC|pepe wif cig"]) {
      expect(marks(body)[k], k).toBe("$WIF");
      expect(levels(body)[k], k).toBe(levels(full)[k]);
    }
    // Of the ten matches graded with room for all, a cold search on the Free plan grades eight: the five verdicts of
    // the first round in full, then as many token lookups as fit.
    expect(full.items.filter((x: any) => x.level !== null)).toHaveLength(10);
    expect(body.items.filter((x: any) => x.level !== null).length).toBeGreaterThanOrEqual(7);
    const ungraded = Object.keys(levels(full)).filter((k) => levels(full)[k] !== null && levels(body)[k] === null);
    expect(ungraded.length).toBeGreaterThan(0); // what the Free plan's budget left for later: loose matches only

    // The next request, in another isolate, is one Cache API read.
    clock.now += 20_000;
    let h2 = at(clock.now);
    ops.length = 0;
    const again = (await (await h2.get("/v1/search?q=WIF")).json()) as any;
    expect(h2.cg.calls).toHaveLength(0);
    expect(ops).toEqual([{ op: "match", key: "search:wif" }]);
    expect(again.items.map((x: any) => x.mint)).toEqual(body.items.map((x: any) => x.mint));

    // An answer the budget cut short is kept only TTL.partial (30 s): the rebuild after it starts from the kept pool
    // search (no second `search/pools` call), finds the verdicts graded so far still cached (60 s), grades the rest,
    // and that complete answer is kept the full TTL.search.
    clock.now += 15_000;
    h2 = at(clock.now);
    ops.length = 0;
    const rebuilt = (await (await h2.get("/v1/search?q=wif")).json()) as any;
    expect(h2.cg.calls.length + ops.length).toBeLessThanOrEqual(MAX_PER_REQUEST);
    expect(ops.slice(0, 2)).toEqual([
      { op: "match", key: "search:wif" },
      { op: "match", key: "searchpools:wif" },
    ]);
    expect(ops.filter((o) => o.key === "searchpools:wif" && o.op === "put")).toEqual([]);
    expect(h2.cg.calls.filter((u) => u.includes("/search/pools?"))).toEqual([]);
    expect(levels(rebuilt)).toEqual(levels(full));
    expect(marks(rebuilt)).toEqual(marks(full));
    clock.now += 200_000;
    h2 = at(clock.now);
    ops.length = 0;
    await h2.get("/v1/search?q=wif");
    expect(h2.cg.calls).toHaveLength(0);
    expect(ops).toEqual([{ op: "match", key: "search:wif" }]);
  });

  it("bonk: a cold search grades seven of its eight matches, keeps that answer 30 s, and the next request grades the last", async () => {
    const clock = { now: LISTS_NOW };
    const edge = new MemoryEdgeStore(() => clock.now);
    const ops = recordEdge(edge);
    const at = () => {
      const h = harness({ overrides: { edge } });
      h.clock.now = clock.now;
      return h;
    };
    /** Seconds the stored answer is fresh for. */
    const ttl = () => ((JSON.parse(edge.store.get("search:bonk")!.body) as { exp: number }).exp - clock.now) / 1000;
    let h = at();
    const body = (await (await h.get("/v1/search?q=bonk")).json()) as any;
    expect(h.cg.calls.length + ops.length).toBeLessThanOrEqual(MAX_PER_REQUEST);
    expect(body.items).toHaveLength(8);
    expect(body.items[0]).toMatchObject({ mint: MINTS.bonk, symbol: "Bonk", level: "NO_RED_FLAGS", lookalikeOf: null });
    // The pool search's cache entry and the pre-screen cost three subrequests before any verdict (see the q=wif case):
    // the last of the eight verdicts (BonkEarn, a loose match) runs out of them at its token-info call, so its tile
    // has no badge yet. With room for every verdict all eight are graded (lists.test.ts).
    const ungraded = body.items.filter((x: any) => x.level === null);
    expect(ungraded).toHaveLength(1);
    expect(ungraded[0]).toMatchObject({ symbol: "BERN", headline: null, lookalikeOf: null });
    // The copies of Bonk are all marked, each with its level.
    const copies = body.items.filter((x: any) => x.lookalikeOf);
    expect(copies).toHaveLength(6);
    expect(copies.every((x: any) => x.lookalikeOf.mint === MINTS.bonk && x.level !== null)).toBe(true);
    expect(ops.filter((o) => o.op === "put").map((o) => o.key)).toEqual(expect.arrayContaining(["searchpools:bonk", "search:bonk"]));
    expect(ttl()).toBe(TTL.partial);

    // After those 30 s: no second pool search, the verdicts of the first request still cached (60 s), the last one
    // graded, and the complete answer kept the full TTL.search.
    clock.now += (TTL.partial + 5) * 1000;
    h = at();
    ops.length = 0;
    const rebuilt = (await (await h.get("/v1/search?q=bonk")).json()) as any;
    expect(h.cg.calls.length + ops.length).toBeLessThanOrEqual(MAX_PER_REQUEST);
    expect(h.cg.calls.filter((u) => u.includes("/search/pools?"))).toEqual([]);
    expect(rebuilt.items.filter((x: any) => x.level === null)).toEqual([]);
    expect(rebuilt.items.map((x: any) => x.mint).sort()).toEqual(body.items.map((x: any) => x.mint).sort());
    expect(ttl()).toBe(TTL.search);
  });
});

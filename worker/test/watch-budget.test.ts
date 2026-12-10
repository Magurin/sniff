// Workers Free plan budget (50 subrequests per invocation; fetches and Cache API calls both count) for the list routes
// that grade tokens: POST /v1/watch/check and GET /v1/search. Every request runs in a fresh isolate (nothing in
// memory) against one shared Cache API store, so every cache read is a subrequest, as on a cold Worker.
// Fixtures: test/fixtures/cg/lists/{tokens_multi_watch,search_pools_wif}.json and lists/tokens/*.
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { DEFAULT_SUBREQUEST_LIMIT, MemoryEdgeStore, WRITE_RESERVE } from "../src/lib/cache";
import { WATCH_RECOMPUTE_MAX, watchSetKey } from "../src/lists/watch";
import { FIXTURES, harness, TEST_RPC } from "./helpers";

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
      // The list's entries: one read, and one write whenever something was recomputed. No per-mint keys.
      expect(ops.filter((o) => o.key.startsWith("watch")).map((o) => `${o.op} ${o.key}`), at).toEqual(
        nulls.at(-1) === 0 ? [`match ${watchSetKey(mints)}`] : [`match ${watchSetKey(mints)}`, `put ${watchSetKey(mints)}`],
      );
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
    expect(watchSetKey(mints)).toBe(watchSetKey([...mints].reverse()));
    expect(watchSetKey(mints)).not.toBe(watchSetKey(mints.slice(1)));
    const clock = { now: WATCH_NOW };
    const edge = new MemoryEdgeStore(() => clock.now);
    await isolate(edge, clock.now).post("/v1/watch/check", { mints });
    clock.now += 60_000;
    const h = isolate(edge, clock.now);
    const body = (await (await h.post("/v1/watch/check", { mints: [...mints].reverse() })).json()) as any;
    expect(body.items.every((x: any) => x.level !== null)).toBe(true);
    // Only the tokens/multi prescreen: no verdict was recomputed.
    expect(h.cg.calls).toHaveLength(1);
  });

  it("with room to spare (cached verdicts), up to the per-request cap is recomputed", async () => {
    const mints = WATCH_MINTS.slice(0, 12);
    const clock = { now: WATCH_NOW };
    const edge = new MemoryEdgeStore(() => clock.now);
    // One warm isolate: the verdicts the first checks computed are still in its memory (60 s).
    const h = isolate(edge, clock.now);
    for (let i = 0; i < 3; i++) await h.post("/v1/watch/check", { mints });
    // Another list of the same tokens has no entries yet: every mint is due, but its verdict costs no subrequest.
    const other = mints.slice(1);
    const before = h.cg.calls.length;
    const body = (await (await h.post("/v1/watch/check", { mints: other })).json()) as any;
    expect(h.cg.calls.length - before).toBe(1);
    expect(body.items.filter((x: any) => x.level !== null)).toHaveLength(WATCH_RECOMPUTE_MAX);
  });
});

describe("GET /v1/search on the Free plan", () => {
  it("a cold search stays within 50 subrequests and saves its answer", async () => {
    const edge = new MemoryEdgeStore(() => V12_NOW);
    const ops = recordEdge(edge);
    const h = harness({ overrides: { edge } });
    h.clock.now = V12_NOW;
    const r = await h.get("/v1/search?q=wif");
    expect(r.status).toBe(200);
    const body = (await r.json()) as any;
    expect(h.cg.calls.length + ops.length).toBeLessThanOrEqual(MAX_PER_REQUEST);
    expect(ops.filter((o) => o.op === "put").map((o) => o.key)).toContain("search:wif");
    // The real token is graded first-hand even on a cold, budget-bound search.
    expect(body.items[0]).toMatchObject({ symbol: "$WIF", lookalikeOf: null });
    expect(body.items[0].level).not.toBeNull();

    // The next request, in another isolate, is one Cache API read.
    const h2 = harness({ overrides: { edge } });
    h2.clock.now = V12_NOW + 60_000;
    ops.length = 0;
    const again = (await (await h2.get("/v1/search?q=WIF")).json()) as any;
    expect(h2.cg.calls).toHaveLength(0);
    expect(ops).toEqual([{ op: "match", key: "search:wif" }]);
    expect(again.items.map((x: any) => x.mint)).toEqual(body.items.map((x: any) => x.mint));
  });
});

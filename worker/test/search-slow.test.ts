// GET /v1/search when CoinGecko's pool search is slow (6 to 7 s cold for "pump" or "sol"): the call gets 8 s instead of
// the client's 4, its raw answer is kept on `searchpools:{q}` before anything is graded, and after a slow call only the
// first matches are graded, so the answer leaves before the app stops waiting (10 s) and the next request finishes it.
// Runs on fake timers: the fake CoinGecko's `delay` and the request timeouts (`timeoutSignal`) are both `setTimeout`s.
// Fixtures: test/fixtures/cg/lists/{search_pools_wif,trending_pools}.json and lists/tokens/*.
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { SEARCH_POOLS_TIMEOUT_MS } from "../src/coingecko/client";
import { MemoryEdgeStore, TTL } from "../src/lib/cache";
import { SEARCH_LEVELS, SEARCH_MIN_LEVELS } from "../src/lists/search";
import { SEARCH_SLOW_MS } from "../src/routes/lists";
import { shapeErrors } from "./contract";
import { FIXTURES, harness, LISTS_NOW, MINTS, timeoutSignal } from "./helpers";

const V12_NOW = Date.parse(readFileSync(join(FIXTURES, "lists", "RECORDED_AT_V12"), "utf8").trim());
/** Room for every verdict (Workers Paid): what is graded here is decided by the slow-search rule, not the budget. */
const PAID = { SUBREQUEST_LIMIT: "1000" };
/** Fake time runs in steps of this many ms; a request is seen to finish at most one step late. */
const STEP_MS = 100;

type H = ReturnType<typeof harness>;

const searchCalls = (h: H) => h.cg.calls.filter((u) => u.includes("/search/pools?"));
const multiCalls = (h: H) => h.cg.calls.filter((u) => u.includes("/tokens/multi/"));
const tokenCalls = (h: H) => h.cg.calls.filter((u) => /\/tokens\/[^/]+\?/.test(u));
const graded = (body: any) => body.items.filter((i: any) => i.level !== null);

/** Lets everything that does not wait on a (fake) timer run: `setImmediate` stays real. */
async function drain(): Promise<void> {
  for (let i = 0; i < 200; i++) await new Promise<void>((r) => setImmediate(r));
}

/**
 * Runs fake time forward until `p` settles; `ms` is the fake time that went by (0 when it never waited on a timer).
 */
async function elapse<T>(p: Promise<T>, maxMs = 30_000): Promise<{ value: T; ms: number }> {
  let settled = false;
  const done = () => void (settled = true);
  p.then(done, done);
  const started = Date.now();
  for (await drain(); !settled && Date.now() - started < maxMs; await drain()) await vi.advanceTimersByTimeAsync(STEP_MS);
  return { value: await p, ms: Date.now() - started };
}

beforeEach(() => {
  vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout", "Date"] });
  vi.spyOn(AbortSignal, "timeout").mockImplementation(timeoutSignal);
});

afterEach(() => {
  vi.restoreAllMocks();
  vi.useRealTimers();
});

describe("GET /v1/search with a slow CoinGecko pool search", () => {
  /** A fresh isolate at `clock.now` on the shared Cache API store. */
  function isolates() {
    const clock = { now: V12_NOW };
    const edge = new MemoryEdgeStore(() => clock.now);
    const at = () => {
      const h = harness({ env: PAID, overrides: { edge } });
      h.clock.now = clock.now;
      return h;
    };
    return { clock, edge, at };
  }

  it("answered after 5 s: 200 with every item, only the first 5 matches graded", async () => {
    expect(SEARCH_SLOW_MS).toBeLessThan(5000);
    const { at } = isolates();
    const h = at();
    h.cg.delay.search_pools_wif = 5000;
    const { value: r, ms } = await elapse(h.get("/v1/search?q=wif"));
    expect(r.status).toBe(200);
    // Past the 4 s every other CoinGecko call gets, and nothing after the pool search waits on a timer.
    expect(ms).toBeGreaterThanOrEqual(5000);
    expect(ms).toBeLessThanOrEqual(5000 + STEP_MS);
    const body = (await r.json()) as any;
    expect(shapeErrors("search", body)).toEqual([]);
    expect(body.items.length).toBeGreaterThan(SEARCH_LEVELS);
    expect(graded(body)).toHaveLength(SEARCH_MIN_LEVELS);
    expect(tokenCalls(h)).toHaveLength(SEARCH_MIN_LEVELS);
    // Exact matches and look-alikes are graded first: the real token leads, with its level.
    expect(body.items[0]).toMatchObject({ symbol: "$WIF", lookalikeOf: null });
    expect(body.items[0].level).not.toBeNull();
    // One pool search (no retry) and the composition pre-screen, both before any verdict.
    expect(searchCalls(h)).toHaveLength(1);
    expect(multiCalls(h)).toHaveLength(1);
    expect(h.cg.calls.slice(0, 2)).toEqual([searchCalls(h)[0], multiCalls(h)[0]]);
  });

  it("the next request for the same q makes no second pool search and finishes the grading", async () => {
    const { clock, edge, at } = isolates();
    const first = at();
    first.cg.delay.search_pools_wif = 5000;
    const slow = (await (await elapse(first.get("/v1/search?q=wif"))).value.json()) as any;
    expect(graded(slow)).toHaveLength(SEARCH_MIN_LEVELS);
    // Both entries are in the Cache API: the raw pool search and the partly graded answer.
    expect([...edge.store.keys()].filter((k) => k.startsWith("search"))).toEqual(["searchpools:wif", "search:wif"]);

    // Within TTL.partial the stored answer is served as it is: no CoinGecko call at all.
    clock.now += (TTL.partial - 5) * 1000;
    let h = at();
    const same = (await (await h.get("/v1/search?q=WIF")).json()) as any;
    expect(h.cg.calls).toEqual([]);
    expect(same).toEqual(slow);

    // After it, the answer is rebuilt from the kept pool search: no `search/pools` call (so no 5 s wait: the request
    // finishes without any fake time going by), the five verdicts of the first request still cached, the rest graded.
    clock.now += 10_000;
    h = at();
    h.cg.delay.search_pools_wif = 5000;
    const rebuilt = await elapse(h.get("/v1/search?q=wif"));
    expect(rebuilt.ms).toBe(0);
    const full = (await rebuilt.value.json()) as any;
    expect(searchCalls(h)).toEqual([]);
    expect(multiCalls(h)).toHaveLength(1);
    expect(graded(full)).toHaveLength(SEARCH_LEVELS);
    expect(tokenCalls(h)).toHaveLength(SEARCH_LEVELS - SEARCH_MIN_LEVELS);
    expect(full.items.map((i: any) => i.mint).sort()).toEqual(slow.items.map((i: any) => i.mint).sort());

    // That complete answer is kept the full TTL.search.
    clock.now += (TTL.search - 5) * 1000;
    h = at();
    expect((await (await h.get("/v1/search?q=wif")).json()) as any).toEqual(full);
    expect(h.cg.calls).toEqual([]);
  });

  it("a pool search answered within 4 s is graded in full and kept the full TTL", async () => {
    const { clock, at } = isolates();
    let h = at();
    h.cg.delay.search_pools_wif = SEARCH_SLOW_MS - 500;
    const { value: r, ms } = await elapse(h.get("/v1/search?q=wif"));
    expect(ms).toBeLessThanOrEqual(SEARCH_SLOW_MS);
    const body = (await r.json()) as any;
    expect(graded(body)).toHaveLength(SEARCH_LEVELS);
    clock.now += (TTL.search - 5) * 1000;
    h = at();
    expect((await (await h.get("/v1/search?q=wif")).json()) as any).toEqual(body);
    expect(h.cg.calls).toEqual([]);
  });

  it("not answered within 8 s: 502 UPSTREAM after one attempt, nothing kept", async () => {
    const { edge, at } = isolates();
    const h = at();
    h.cg.delay.search_pools_wif = SEARCH_POOLS_TIMEOUT_MS + 1000;
    const { value: r, ms } = await elapse(h.get("/v1/search?q=wif"));
    expect(r.status).toBe(502);
    expect(((await r.json()) as any).error.code).toBe("UPSTREAM");
    expect(ms).toBeGreaterThanOrEqual(SEARCH_POOLS_TIMEOUT_MS);
    expect(ms).toBeLessThanOrEqual(SEARCH_POOLS_TIMEOUT_MS + STEP_MS);
    // A timeout is not retried, and nothing else was called.
    expect(h.cg.calls).toHaveLength(1);
    expect([...edge.store.keys()].filter((k) => k.startsWith("search"))).toEqual([]);
  });
});

describe("every other CoinGecko call still times out at 4 s", () => {
  it("discover: trending pools not answered within 4 s -> 502", async () => {
    const h = harness();
    h.clock.now = LISTS_NOW;
    h.cg.delay.trending_pools = 5000;
    const { value: r, ms } = await elapse(h.get("/v1/discover?list=trending"));
    expect(r.status).toBe(502);
    expect(ms).toBeGreaterThanOrEqual(4000);
    expect(ms).toBeLessThanOrEqual(4000 + STEP_MS);
    expect(h.cg.calls).toHaveLength(1);
  });

  it("verdict: the token lookup gets 4 s, and so does the search pre-screen (tokens/multi)", async () => {
    const h = harness();
    h.cg.delay.token = 5000;
    const verdict = await elapse(h.get(`/v1/token/${MINTS.bonk}/verdict?depth=fast`));
    expect(verdict.value.status).toBe(502);
    expect(verdict.ms).toBeGreaterThanOrEqual(4000);
    expect(verdict.ms).toBeLessThanOrEqual(4000 + STEP_MS);

    // A pre-screen that does not answer costs the search 4 s, not its answer: the items keep the pool list's figures.
    const s = harness({ env: PAID });
    s.clock.now = V12_NOW;
    s.cg.delay.tokens_multi = 5000;
    const search = await elapse(s.get("/v1/search?q=wif"));
    expect(search.value.status).toBe(200);
    expect(search.ms).toBeGreaterThanOrEqual(4000);
    expect(search.ms).toBeLessThanOrEqual(4000 + STEP_MS);
    expect(graded((await search.value.json()) as any)).toHaveLength(SEARCH_LEVELS);
  });
});

// GET /v1/search when CoinGecko's pool search is slow (6 to 7 s cold for "pump" or "sol"): the call gets 8 s instead of
// the client's 4 (a retry after a 5xx included), its answer is kept on `searchpools:{q}` before anything is graded, and
// after a slow call only the first matches are graded. Whatever else is slow, the answer leaves 9 s after the request
// came in (the app stops waiting at 10 s), graded as far as it got, and the next request finishes it.
// Runs on fake timers: the fake CoinGecko's `delay` and the request timeouts (`timeoutSignal`) are both `setTimeout`s.
// Fixtures: test/fixtures/cg/lists/{search_pools_*,trending_pools}.json and lists/tokens/*.
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { RETRY_MIN_MS, SEARCH_POOLS_TIMEOUT_MS } from "../src/coingecko/client";
import type { PoolListResponse } from "../src/coingecko/types";
import { MemoryEdgeStore, TTL } from "../src/lib/cache";
import { searchGroups, slimPoolList } from "../src/lists/items";
import { GRADE_MIN_MS, SCREEN_TIMEOUT_MS, SEARCH_LEVELS, SEARCH_MIN_LEVELS } from "../src/lists/search";
import { LIST_MAX, SEARCH_ANSWER_MS, SEARCH_SLOW_MS } from "../src/routes/lists";
import { shapeErrors } from "./contract";
import { fixture, FIXTURES, harness, LISTS_NOW, MINTS, timeoutSignal } from "./helpers";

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

  it("a 5xx is retried only within the same 8 s: 500 after 6 s leaves the retry 2 s", async () => {
    // Before: each attempt had 8 s of its own, so two slow 500s answered 502 after 12 s (16 s at worst).
    let h = isolates().at();
    h.cg.delay.search_pools_wif = [6000, 6000];
    h.cg.failTimes.search_pools_wif = 1;
    const twice = await elapse(h.get("/v1/search?q=wif"));
    expect(twice.value.status).toBe(502);
    expect(twice.ms).toBeGreaterThanOrEqual(SEARCH_POOLS_TIMEOUT_MS);
    expect(twice.ms).toBeLessThanOrEqual(SEARCH_POOLS_TIMEOUT_MS + STEP_MS);
    expect(h.cg.calls).toHaveLength(2);

    // With less than RETRY_MIN_MS of it left there is no retry at all.
    h = isolates().at();
    h.cg.delay.search_pools_wif = SEARCH_POOLS_TIMEOUT_MS - RETRY_MIN_MS + 500;
    h.cg.fail.search_pools_wif = 500;
    const once = await elapse(h.get("/v1/search?q=wif"));
    expect(once.value.status).toBe(502);
    expect(once.ms).toBeGreaterThanOrEqual(SEARCH_POOLS_TIMEOUT_MS - RETRY_MIN_MS + 500);
    expect(once.ms).toBeLessThan(SEARCH_POOLS_TIMEOUT_MS);
    expect(h.cg.calls).toHaveLength(1);

    // A retry that answers in the time left gives the search its answer: slow overall, so five verdicts.
    h = isolates().at();
    h.cg.delay.search_pools_wif = [6000, 500];
    h.cg.failTimes.search_pools_wif = 1;
    const retried = await elapse(h.get("/v1/search?q=wif"));
    expect(retried.value.status).toBe(200);
    expect(retried.ms).toBeGreaterThanOrEqual(6500);
    expect(retried.ms).toBeLessThanOrEqual(6500 + STEP_MS);
    expect(searchCalls(h)).toHaveLength(2);
    expect(graded((await retried.value.json()) as any)).toHaveLength(SEARCH_MIN_LEVELS);

    // A 5xx that comes at once is retried as before, and the search is graded in full.
    h = isolates().at();
    h.cg.failTimes.search_pools_wif = 1;
    const quick = await elapse(h.get("/v1/search?q=wif"));
    expect(quick.value.status).toBe(200);
    expect(quick.ms).toBe(0);
    expect(searchCalls(h)).toHaveLength(2);
    expect(graded((await quick.value.json()) as any)).toHaveLength(SEARCH_LEVELS);
  });
});

describe("GET /v1/search answers within 9 s of the request, whatever is slow after the pool search", () => {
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
  /** The stored answer for q=wif and how long it is fresh for, in seconds. */
  const stored = (edge: MemoryEdgeStore, now: number) => {
    const env = JSON.parse(edge.store.get("search:wif")!.body) as { v: unknown; exp: number };
    return { body: env.v, ttl: (env.exp - now) / 1000 };
  };
  const onTime = (ms: number) => {
    expect(ms).toBeGreaterThanOrEqual(SEARCH_ANSWER_MS);
    expect(ms).toBeLessThanOrEqual(SEARCH_ANSWER_MS + STEP_MS);
  };

  it("pool search 7 s, then a pre-screen that does not answer: 200 at 9 s (before: 11 s), completed by the next request", async () => {
    expect(SEARCH_ANSWER_MS).toBeLessThan(10_000); // the app's read timeout
    const { clock, edge, at } = isolates();
    let h = at();
    h.cg.delay.search_pools_wif = 7000;
    h.cg.delay.tokens_multi = 60_000;
    const { value: r, ms } = await elapse(h.get("/v1/search?q=wif"));
    expect(r.status).toBe(200);
    onTime(ms);
    const body = (await r.json()) as any;
    expect(shapeErrors("search", body)).toEqual([]);
    // The pre-screen had the 2 s that were left, not its usual 4, and no verdict was started with nothing left.
    expect(body.items.length).toBeGreaterThan(SEARCH_LEVELS);
    expect(multiCalls(h)).toHaveLength(1);
    expect(tokenCalls(h)).toEqual([]);
    expect(graded(body)).toEqual([]);
    // Kept only briefly, and the pool search is kept too: the next request makes no `search/pools` call.
    expect(stored(edge, clock.now)).toEqual({ body, ttl: TTL.partial });
    clock.now += (TTL.partial + 5) * 1000;
    h = at();
    const next = await elapse(h.get("/v1/search?q=wif"));
    expect(next.ms).toBe(0);
    expect(searchCalls(h)).toEqual([]);
    expect(graded((await next.value.json()) as any)).toHaveLength(SEARCH_LEVELS);
    expect(stored(edge, clock.now).ttl).toBe(TTL.search);
  });

  it("pool search 7 s, then token lookups of 3.5 s: 200 at 9 s without levels (before: 10.5 s); a late verdict changes nothing", async () => {
    const { clock, edge, at } = isolates();
    const h = at();
    h.cg.delay.search_pools_wif = 7000;
    h.cg.delay.token = 3500;
    const { value: r, ms } = await elapse(h.get("/v1/search?q=wif"));
    expect(r.status).toBe(200);
    onTime(ms);
    const body = (await r.json()) as any;
    // Pre-screened and five verdicts under way, none back in time.
    expect(multiCalls(h)).toHaveLength(1);
    expect(tokenCalls(h)).toHaveLength(SEARCH_MIN_LEVELS);
    expect(graded(body)).toEqual([]);
    expect(stored(edge, clock.now)).toEqual({ body, ttl: TTL.partial });
    // The lookups answer after the response has left: the answer kept in this isolate's memory and in the Cache API
    // stays the one that was sent (its items are not touched by a verdict that comes back late).
    await vi.advanceTimersByTimeAsync(5000);
    await drain();
    expect((await (await h.get("/v1/search?q=wif")).json()) as any).toEqual(body);
    expect(stored(edge, clock.now).body).toEqual(body);
  });

  it("every token lookup refused (429): the badge-less answer is kept 30 s, not the full TTL", async () => {
    const { clock, edge, at } = isolates();
    const h = at();
    h.cg.fail.token = 429;
    const r = await h.get("/v1/search?q=wif");
    expect(r.status).toBe(200);
    const body = (await r.json()) as any;
    expect(graded(body)).toEqual([]);
    expect(stored(edge, clock.now).ttl).toBe(TTL.partial);
  });

  it("verdicts that are back by then are in the answer: lookups of 1.5 s after a 7 s pool search", async () => {
    const { clock, edge, at } = isolates();
    const h = at();
    h.cg.delay.search_pools_wif = 7000;
    h.cg.delay.token = 1500;
    const { value: r, ms } = await elapse(h.get("/v1/search?q=wif"));
    expect(ms).toBeGreaterThanOrEqual(8500);
    expect(ms).toBeLessThanOrEqual(8500 + STEP_MS);
    const body = (await r.json()) as any;
    expect(graded(body)).toHaveLength(SEARCH_MIN_LEVELS);
    expect(body.items[0]).toMatchObject({ symbol: "$WIF", lookalikeOf: null });
    expect(body.items[0].level).not.toBeNull();
    expect(stored(edge, clock.now).ttl).toBe(TTL.partial);
  });

  it("a pool search within 4 s but slow verdicts: the first round is in the answer at 9 s, the answer is kept 30 s", async () => {
    const { clock, edge, at } = isolates();
    let h = at();
    h.cg.delay.search_pools_wif = 3000;
    h.cg.delay.token = 3500;
    const { value: r, ms } = await elapse(h.get("/v1/search?q=wif"));
    expect(r.status).toBe(200);
    onTime(ms);
    const body = (await r.json()) as any;
    // Ten verdicts asked for: the listed $WIF alone first (back after 6.5 s), the others five at a time from 0.7 s
    // later (the first five back after 7.2 s, the last four would be after 10.7 s).
    expect(tokenCalls(h)).toHaveLength(SEARCH_LEVELS);
    expect(graded(body)).toHaveLength(6);
    expect(body.items[0].level).not.toBeNull();
    expect(stored(edge, clock.now)).toEqual({ body, ttl: TTL.partial });
    await vi.advanceTimersByTimeAsync(5000);
    await drain();
    expect(stored(edge, clock.now).body).toEqual(body);
    // The next request grades the rest.
    clock.now += (TTL.partial + 5) * 1000;
    h = at();
    const next = (await (await elapse(h.get("/v1/search?q=wif"))).value.json()) as any;
    expect(searchCalls(h)).toEqual([]);
    expect(graded(next)).toHaveLength(SEARCH_LEVELS);
  });

  it("no verdict is started with less than a second left", async () => {
    const { at } = isolates();
    const h = at();
    h.cg.delay.search_pools_wif = 7000;
    h.cg.delay.tokens_multi = SEARCH_ANSWER_MS - 7000 - GRADE_MIN_MS + 100;
    const { value: r, ms } = await elapse(h.get("/v1/search?q=wif"));
    expect(r.status).toBe(200);
    // Nothing left to wait for, so the answer leaves as soon as the pre-screen is in.
    expect(ms).toBeLessThan(SEARCH_ANSWER_MS);
    expect(tokenCalls(h)).toEqual([]);
    const body = (await r.json()) as any;
    expect(graded(body)).toEqual([]);
    // Pre-screened all the same: the real token leads.
    expect(body.items[0]).toMatchObject({ symbol: "$WIF", lookalikeOf: null });
  });
});

describe("the pool search kept on searchpools:{q}", () => {
  it.each(["wif", "bonk", "popcat", "render"])("%s: reduced to what the search reads, it gives the same groups", (q) => {
    const raw = fixture<PoolListResponse>("lists", `search_pools_${q}`);
    const slim = slimPoolList(raw);
    expect(searchGroups(slim, LIST_MAX)).toEqual(searchGroups(raw, LIST_MAX));
    // As it comes back from the cache (JSON), too.
    const kept = JSON.stringify(slim);
    expect(searchGroups(JSON.parse(kept), LIST_MAX)).toEqual(searchGroups(raw, LIST_MAX));
    expect(searchGroups(raw, LIST_MAX).length).toBeGreaterThan(3);
    // About 35 KB as CoinGecko sends it (20 pools), about 14 KB as kept.
    expect(kept.length).toBeLessThan(JSON.stringify(raw).length / 2);
  });

  it("is what the route stores", async () => {
    const h = harness({ env: PAID });
    h.clock.now = V12_NOW;
    await elapse(h.get("/v1/search?q=wif"));
    const env = JSON.parse(h.edge.store.get("searchpools:wif")!.body) as { v: PoolListResponse };
    expect(env.v).toEqual(JSON.parse(JSON.stringify(slimPoolList(fixture<PoolListResponse>("lists", "search_pools_wif")))));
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
    // An answer without its pre-screen is kept 30 s, not 5 min: the next request after that screens it.
    s.cg.delay.tokens_multi = 0;
    s.clock.now += (TTL.partial - 5) * 1000;
    await elapse(s.get("/v1/search?q=wif"));
    expect(multiCalls(s)).toHaveLength(1);
    s.clock.now += 10_000;
    await elapse(s.get("/v1/search?q=wif"));
    expect(multiCalls(s)).toHaveLength(2);
    expect(searchCalls(s)).toHaveLength(1);
  });

  it("the search pre-screen gets its 4 s once, a retry after a 5xx included", async () => {
    expect(SCREEN_TIMEOUT_MS).toBe(4000);
    const s = harness({ env: PAID });
    s.clock.now = V12_NOW;
    s.cg.delay.tokens_multi = 3000;
    s.cg.fail.tokens_multi = 500;
    const search = await elapse(s.get("/v1/search?q=wif"));
    expect(search.value.status).toBe(200);
    // 500 after 3 s, then a retry with the 1 s that is left (before: another 4 s).
    expect(multiCalls(s)).toHaveLength(2);
    expect(search.ms).toBeGreaterThanOrEqual(SCREEN_TIMEOUT_MS);
    expect(search.ms).toBeLessThanOrEqual(SCREEN_TIMEOUT_MS + STEP_MS);
    expect(graded((await search.value.json()) as any)).toHaveLength(SEARCH_LEVELS);
  });
});

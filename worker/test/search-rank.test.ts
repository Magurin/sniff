// Search after grading (QA of v0.5.0): the real token first and never a "look-alike" of a fake-reserve copy, name
// borrowers marked from the verdict's name check, and tiles showing the verdict's price, change and pool.
// Fixtures: test/fixtures/cg/lists/search_pools_{popcat,render}.json and their tokens (RECORDED_AT_SEARCH),
// search_pools_bonk.json (RECORDED_AT).
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { applyVerdict, type SearchGroup, type TokenListItem } from "../src/lists/items";
import { markLookalikes, nameLookalike, settleSearch, type Graded, type SearchItem } from "../src/lists/search";
import type { VerdictResponse } from "../src/verdict/types";
import { shapeErrors } from "./contract";
import { FIXTURES, harness, LISTS_NOW, MINTS } from "./helpers";

const SEARCH_NOW = Date.parse(readFileSync(join(FIXTURES, "lists", "RECORDED_AT_SEARCH"), "utf8").trim());

const POPCAT = "7GCihgDB8fe6KNjn2MYtkzZcRjQy3t9GHdC8uHYmW2hr";
/** Unlisted "POPCAT" whose pool claims $209M of reserve. */
const POPCAT_FAKE = "6RLhPtPZGED9sdiwCKzhug6rej2tsL69rcPh4JHKK7cY";
const POPCAT_CURVE = "7gbuPaHWAQ5mcr6DYwVJ8D4RmTaMxQ42zoKgTFUQBAGS";
const QOPCAT = "qopcAt9N7fvCq2T8cP2cVphV7B3hfyK3Z7wkC5UKTVp";
const RENDER = "rndrizKT3MK1iimdxRdWabcF7Zg7AR5T4nud4EkHBof";
/** Unlisted "RENDER"s whose pools claim $1.7B and $158M. */
const RENDER_FAKES = ["7wcT8pY4Anv31b6QyPWFcXTmLVUcBkr2S7hNDqk4Qf9r", "AEByTaDwTqn1eVNS3AuET1owY7xLYdNLW7Q8BugwnyaC"];
const NOSANA = "nosXBVoaCTtYdLvKY6Csb4AC8JCdQKKAaWYtx2ZMoo7";
const SAVIOUR = "5Htub56zFC6gyp4UKKjEb21JTSrWheHbNwbxmXedbonk";
const BONK2 = "6yiDKPDbqWLGAEBkDvVg6UNrKsLsPVkLbA1TJo4KCdzP";
const BONKCOIN_DEAD = "DNm9EGAXRHiWL4J1e4xm11s4cTXm2NZwXZHMNcBwtZGv";

type H = ReturnType<typeof harness>;

async function search(q: string, now: number): Promise<{ h: H; body: any }> {
  const h = harness();
  h.clock.now = now;
  const r = await h.get(`/v1/search?q=${q}`);
  expect(r.status).toBe(200);
  const body = (await r.json()) as any;
  expect(shapeErrors("search", body)).toEqual([]);
  return { h, body };
}

async function verdict(h: H, mint: string): Promise<VerdictResponse> {
  return (await (await h.get(`/v1/token/${mint}/verdict?depth=fast`)).json()) as VerdictResponse;
}

describe("search ranking after grading (recorded)", () => {
  it("popcat: the real POPCAT first and unmarked; the $209M fake-reserve copy last, marked as its look-alike", async () => {
    const { body } = await search("popcat", SEARCH_NOW);
    const mints = body.items.map((i: any) => i.mint);
    expect(body.items[0]).toMatchObject({ mint: POPCAT, symbol: "POPCAT", lookalikeOf: null, level: "NO_RED_FLAGS" });
    // Before: the fake ranked first (raw reserve $209M) and the real POPCAT was marked a look-alike of it.
    expect(mints.indexOf(POPCAT_FAKE)).toBeGreaterThan(mints.indexOf(QOPCAT));
    for (const m of [POPCAT_FAKE, POPCAT_CURVE, QOPCAT]) expect(body.items.find((i: any) => i.mint === m).lookalikeOf, m).toEqual({ symbol: "POPCAT", mint: POPCAT });
    expect(body.items.filter((i: any) => i.lookalikeOf?.mint === POPCAT_FAKE)).toEqual([]);
  });

  it("render: the listed Render Token first, ahead of a deeper token matching only part of the query", async () => {
    const { body } = await search("render", SEARCH_NOW);
    const mints = body.items.map((i: any) => i.mint);
    expect(mints[0]).toBe(RENDER);
    expect(body.items[0].lookalikeOf).toBeNull();
    expect(mints[1]).toBe(NOSANA);
    expect(mints.slice(2).sort()).toEqual([...RENDER_FAKES].sort());
    for (const i of body.items.slice(2)) expect(i.lookalikeOf).toEqual({ symbol: "RENDER", mint: RENDER });
  });

  it("bonk: Bonk first; Bonk Level Saviour and BONK2.0 marked from the name check, Bonk itself never", async () => {
    const { h, body } = await search("bonk", LISTS_NOW);
    expect(body.items[0]).toMatchObject({ mint: MINTS.bonk, lookalikeOf: null });
    const byMint = new Map<string, any>(body.items.map((i: any) => [i.mint, i]));
    for (const m of [SAVIOUR, BONK2]) {
      expect(byMint.get(m).lookalikeOf, m).toEqual({ symbol: "Bonk", mint: MINTS.bonk });
      expect((await verdict(h, m)).signals.some((s) => s.id === "borrowed_name"), m).toBe(true);
    }
    // The dead "bonkcoin" copy (pool emptied) is pushed to the end.
    expect(body.items.at(-1).mint).toBe(BONKCOIN_DEAD);
  });

  it("a graded tile shows the verdict's price, 24 h change and main pool, not the matched pool's", async () => {
    const { h, body } = await search("bonk", LISTS_NOW);
    const dead = body.items.find((i: any) => i.mint === BONKCOIN_DEAD);
    const v = await verdict(h, BONKCOIN_DEAD);
    // Before: the matched pool's +364% next to a verdict saying "Price down 100% in 24 hours".
    expect(Number(dead.priceChangeH24)).toBeLessThan(-99);
    for (const i of body.items.filter((x: any) => x.level !== null)) {
      const w = await verdict(h, i.mint);
      expect(i, i.mint).toMatchObject({
        priceUsd: w.market.priceUsd ?? i.priceUsd,
        priceChangeH24: w.market.priceChange.h24,
        poolAddress: w.market.mainPool?.address ?? i.poolAddress,
        dex: w.market.mainPool?.dex ?? i.dex,
        poolCreatedAt: w.market.mainPool ? w.market.mainPool.createdAt : i.poolCreatedAt,
      });
    }
    expect(v.market.mainPool?.address).toBe(dead.poolAddress);
  });
});

// ---------------------------------------------------------------- units

const NOW = SEARCH_NOW;
const DAY = 24 * 3.6e6;

function group(mint: string, symbol: string, name: string, totalUsd: number, listed: boolean, ageDays: number): SearchGroup {
  const item = { mint, symbol, name, liquidityUsd: String(totalUsd), level: null, headline: null } as TokenListItem;
  return { mint, item, totalUsd, listed, oldestPoolAt: NOW - ageDays * DAY };
}

function v(liquidityUsd: number | null, signals: Array<{ id: string; severity: string; value: string | null }> = []): VerdictResponse {
  return {
    market: { priceUsd: "1", liquidityUsd: liquidityUsd === null ? null : String(liquidityUsd), priceChange: { m5: null, h1: null, h24: null }, mainPool: null },
    verdict: { level: "CAUTION", headline: "x" },
    signals,
  } as unknown as VerdictResponse;
}

/** Runs `settleSearch` the way `searchItems` does: items from groups, each graded verdict applied to its item. */
function settle(groups: SearchGroup[], verdicts: Record<string, VerdictResponse>, q: string) {
  const items: SearchItem[] = groups.map((g) => ({ ...g.item, lookalikeOf: null }));
  const graded = new Map<SearchItem, Graded>();
  for (const it of items) {
    const x = verdicts[it.mint];
    if (x) graded.set(it, { v: x, unreal: applyVerdict(it, x) });
  }
  return settleSearch(groups, items, graded, q, NOW);
}

describe("markLookalikes: a listed token is never the look-alike of an unlisted one", () => {
  it.each([
    // Shapes of v0.5.0 search results: an unlisted copy with a seasoned pool claiming billions vs the listed token.
    ["RAY", "Raydium", 2_000_000_000, 5_338_234],
    ["HNT", "Helium", 655_000_000, 187_871],
    ["RENDER", "Render", 1_700_000_000, 226_896],
    ["POPCAT", "POPCAT", 210_000_000, 4_116_853],
  ])("%s", (symbol, name, fakeUsd, realUsd) => {
    const marks = markLookalikes([group("fake", symbol, name, fakeUsd, false, 400), group("real", symbol, name, realUsd, true, 700)], NOW);
    expect(marks).toEqual([{ symbol, mint: "real" }, null]);
  });

  it("a group whose verdict found its reserve unreal never establishes another", () => {
    const fake = { ...group("fake", "AAA", "Aaa", 9_000_000, false, 400), unreal: true };
    expect(markLookalikes([fake, group("other", "AAA", "Aaa", 10_000, false, 100)], NOW)).toEqual([null, null]);
  });
});

describe("settleSearch", () => {
  it("jup: the listed exact match leads even when an issuer product is deeper", () => {
    const groups = [
      group("jupusd", "JupUSD", "Jupiter USD", 6_023_743, true, 200),
      group("jup", "JUP", "Jupiter", 3_026_758, true, 600),
      group("jupsol", "JupSOL", "Jupiter Staked SOL", 1_064_677, true, 600),
    ];
    const out = settle(groups, { jupusd: v(6_023_743), jup: v(3_026_758), jupsol: v(1_064_677) }, "jup");
    expect(out.map((i) => i.mint)).toEqual(["jup", "jupusd", "jupsol"]);
  });

  it("ray: a fake-reserve copy goes last; graded by the verdict's liquidity; ungraded between", () => {
    const groups = [
      group("fake", "RAY", "Raydium", 2_000_000_000, false, 400),
      group("real", "RAY", "Raydium", 5_400_000, true, 900),
      group("cat", "RAYCAT", "Raydium Cat", 70_000, false, 30),
      group("other", "RAYX", "Rayx", 900_000, false, 30),
    ];
    const fakeSignal = { id: "fake_liquidity", severity: "danger", value: "$2B" };
    const out = settle(groups, { fake: v(24, [fakeSignal]), real: v(5_338_234), cat: v(66_906) }, "ray");
    expect(out.map((i) => i.mint)).toEqual(["real", "cat", "other", "fake"]);
    expect(out.find((i) => i.mint === "real")!.lookalikeOf).toBeNull();
    expect(out.find((i) => i.mint === "fake")!.lookalikeOf).toEqual({ symbol: "RAY", mint: "real" });
  });

  it("a real token whose matched pool was emptied (liquidity < 10% of it) counts as unreal", () => {
    const groups = [group("a", "AAA", "Aaa", 500_000, false, 100), group("b", "AAAB", "Aaa B", 20_000, false, 100)];
    const out = settle(groups, { a: v(1_000), b: v(19_000) }, "aaa");
    expect(out.map((i) => i.mint)).toEqual(["b", "a"]);
  });

  it("name borrowers are marked from the verdict (warn and info), the famous token itself never", () => {
    const groups = [
      group(MINTS.bonk, "Bonk", "Bonk", 1_160_673, true, 900),
      group(SAVIOUR, "SAVIOUR", "Bonk Level Saviour", 170_107, true, 300),
      group(BONK2, "BONK2.0", "Bonk 2.0", 5_794, true, 300),
      group("plain", "BERN", "BonkEarn", 254_266, true, 600),
    ];
    const borrowed = (severity: string) => ({ id: "borrowed_name", severity, value: "BONK" });
    const out = settle(
      groups,
      {
        // Even a (wrong) name signal on the real Bonk never marks it.
        [MINTS.bonk]: v(1_160_673, [borrowed("warn")]),
        [SAVIOUR]: v(170_107, [borrowed("info")]),
        [BONK2]: v(5_794, [borrowed("warn")]),
        plain: v(254_266, [{ id: "borrowed_name", severity: "ok", value: "BONK" }]),
      },
      "bonk",
    );
    const mark = (m: string) => out.find((i) => i.mint === m)!.lookalikeOf;
    expect(mark(MINTS.bonk)).toBeNull();
    expect(mark(SAVIOUR)).toEqual({ symbol: "Bonk", mint: MINTS.bonk });
    expect(mark(BONK2)).toEqual({ symbol: "Bonk", mint: MINTS.bonk });
    expect(mark("plain")).toBeNull();
    expect(out[0]!.mint).toBe(MINTS.bonk);
  });
});

describe("nameLookalike", () => {
  const items = (gs: SearchGroup[]) => gs.map((g) => ({ ...g.item, lookalikeOf: null }) as SearchItem);

  it("a famous ticker resolves to the famous mint even when the real token is not in the results", () => {
    const gs = [group("copy", "WIFHAT", "Dog Wif Hat", 1_000, false, 1)];
    expect(nameLookalike(0, v(1_000, [{ id: "borrowed_name", severity: "warn", value: "WIF" }]), items(gs), gs)).toEqual({
      symbol: "WIF",
      mint: "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm",
    });
  });

  it("impersonation of another coin: the listed token with that ticker in the same results, else nothing", () => {
    const gs = [group("copy", "HNT", "Helium", 29, false, 1), group("hnt", "HNT", "Helium Network Token", 187_871, true, 900)];
    const imp = v(29, [{ id: "impersonation", severity: "warn", value: "HNT" }]);
    expect(nameLookalike(0, imp, items(gs), gs)).toEqual({ symbol: "HNT", mint: "hnt" });
    expect(nameLookalike(0, imp, items([gs[0]!]), [gs[0]!])).toBeNull();
  });
});

describe("applyVerdict", () => {
  it("takes price, 24 h change (null when the verdict has none), pool and liquidity from the verdict", () => {
    const item = {
      mint: "m",
      priceUsd: "0.5",
      priceChangeH24: "364.41",
      poolAddress: "listPool",
      dex: "pumpswap",
      poolCreatedAt: "2026-01-01T00:00:00Z",
      liquidityUsd: "100",
      level: null,
      headline: null,
    } as TokenListItem;
    const w = {
      market: {
        priceUsd: "0.0001",
        liquidityUsd: "90",
        priceChange: { m5: null, h1: null, h24: null },
        mainPool: { address: "mainPool", dex: "raydium", name: "M / SOL", createdAt: "2026-02-02T00:00:00Z" },
      },
      verdict: { level: "DANGER", headline: "Price down 100% in 24 hours" },
      signals: [],
    } as unknown as VerdictResponse;
    expect(applyVerdict(item, w)).toBe(false);
    expect(item).toMatchObject({
      priceUsd: "0.0001",
      priceChangeH24: null,
      poolAddress: "mainPool",
      dex: "raydium",
      poolCreatedAt: "2026-02-02T00:00:00Z",
      liquidityUsd: "90",
      level: "DANGER",
    });
  });

  it("keeps the list's price and pool when the verdict has none", () => {
    const item = { mint: "m", priceUsd: "0.5", priceChangeH24: "3", poolAddress: "p", dex: "d", poolCreatedAt: null, liquidityUsd: "100" } as TokenListItem;
    applyVerdict(item, { market: { priceUsd: null, liquidityUsd: null, priceChange: { h24: "-2.5" }, mainPool: null }, verdict: { level: "UNKNOWN", headline: "h" }, signals: [] } as unknown as VerdictResponse);
    expect(item).toMatchObject({ priceUsd: "0.5", priceChangeH24: "-2.5", poolAddress: "p", dex: "d", liquidityUsd: "100" });
  });
});

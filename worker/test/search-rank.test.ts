// Search after grading (QA of v0.5.0): the real token first and never a "look-alike" of a fake-reserve copy, name
// borrowers marked from the verdict's name check, and tiles showing the verdict's price, change and pool.
// Fixtures: test/fixtures/cg/lists/search_pools_{popcat,render}.json and their tokens (RECORDED_AT_SEARCH),
// search_pools_bonk.json (RECORDED_AT).
// The composition pre-screen (QA of v0.5.2: fake-reserve copies that get no verdict) runs on made-up pool lists shaped
// after the live q=usdc and q=pepe answers, graded with recorded tokens.
import { existsSync, readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import type { PoolResource } from "../src/coingecko/types";
import { applyVerdict, poolCheckOf, type SearchGroup, type TokenListItem } from "../src/lists/items";
import { markLookalikes, nameLookalike, screenSearch, searchScreenOf, settleSearch, type Graded, type SearchItem } from "../src/lists/search";
import type { Services } from "../src/services";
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

/** A search group whose deepest matched pool is `pool` (default: `${mint}-pool`) with `totalUsd` of reserve. */
function group(mint: string, symbol: string, name: string, totalUsd: number, listed: boolean, ageDays: number, pool = `${mint}-pool`): SearchGroup {
  const item = { mint, symbol, name, poolAddress: pool, liquidityUsd: String(totalUsd), level: null, headline: null } as TokenListItem;
  return { mint, item, totalUsd, listed, oldestPoolAt: NOW - ageDays * DAY };
}

/** A fast verdict with this liquidity and signals; its main pool is `mainPool` when given. */
function v(liquidityUsd: number | null, signals: Array<{ id: string; severity: string; value: string | null }> = [], mainPool: string | null = null): VerdictResponse {
  return {
    market: {
      priceUsd: "1",
      liquidityUsd: liquidityUsd === null ? null : String(liquidityUsd),
      priceChange: { m5: null, h1: null, h24: null },
      mainPool: mainPool ? { address: mainPool, dex: "raydium", name: "X / SOL", createdAt: null } : null,
    },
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
    if (!x) continue;
    applyVerdict(it, x);
    graded.set(it, { v: x });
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

  it("usdc: among the fakes, those with a verdict (a DANGER badge) come before those without, each by the liquidity shown", () => {
    // Shape of the q=usdc answer: copies the pre-screen found fake and that got no verdict ($30 to $45 payable), and
    // two copies whose verdict found the fake reserve ($33 and $31 payable; $5 for a third).
    const screened = (mint: string, payable: number): SearchGroup => ({
      ...group(mint, `USDC-${mint}`, `USDC ${mint}`, 210_000_000, false, 300),
      unreal: true,
      screen: { liquidityUsd: payable, fake: true },
    });
    const groups = [
      screened("sol", 30),
      screened("bsc", 45),
      group("real", "USDC", "USD Coin", 20_000_000, true, 900),
      group("g31", "USDC", "USD Coin", 1_700_000_000, false, 300),
      group("g33", "USDC", "USD Coin", 158_000_000, false, 300),
      group("g5", "USDC", "USD Coin", 90_000_000, false, 300),
      screened("erc", 30),
    ];
    const fakeSignal = { id: "fake_liquidity", severity: "danger", value: "$1.7B" };
    const out = settle(groups, { real: v(19_000_000), g31: v(31, [fakeSignal]), g33: v(33, [fakeSignal]), g5: v(5, [fakeSignal]) }, "usdc");
    // Before: the ungraded fakes (no badge) came first, ordered by what the pre-screen counted, and the graded ones
    // after them in list order (each counted as 0).
    expect(out.map((i) => i.mint)).toEqual(["real", "g33", "g31", "g5", "bsc", "sol", "erc"]);
    // What the order goes by is what the tiles show; a fake is still nobody's better-established token.
    expect(out.slice(1, 4).map((i) => i.liquidityUsd)).toEqual(["33", "31", "5"]);
    for (const i of out.slice(1)) expect(i.lookalikeOf?.mint ?? "real", i.mint).toBe("real");
  });

  it("a token whose matched pool is its main pool and was emptied (liquidity < 10% of it) counts as unreal", () => {
    const groups = [group("a", "AAA", "Aaa", 500_000, false, 100), group("b", "AAAB", "Aaa B", 20_000, false, 100)];
    const out = settle(groups, { a: v(40_000, [], "a-pool"), b: v(19_000, [], "b-pool") }, "aaa");
    expect(out.map((i) => i.mint)).toEqual(["b", "a"]);
    // Matched on another pool than its main one: the ratio says nothing about its reserve; ranked by the verdict's.
    const other = settle(groups, { a: v(40_000, [], "a-main"), b: v(19_000, [], "b-pool") }, "aaa");
    expect(other.map((i) => i.mint)).toEqual(["a", "b"]);
  });

  it("a real token whose deepest matched pool is a spam pair is not demoted and still marks its copies", () => {
    // RENDER's deepest matched pool, "RENDER / XYZ", prices its quote high and claims $50M; RENDER's verdict counts
    // $2.4M in its main pool (under 10% of the spam pair's claim). Before: RENDER went last and marked no copy.
    const groups = [
      group("copy", "RENDER", "Render", 300_000, false, 100),
      group("real", "RENDER", "Render", 50_000_000, true, 900, "spam-pair"),
      group("nos", "NOS", "Nosana render network", 900_000, true, 600),
    ];
    const out = settle(groups, { copy: v(250_000, [], "copy-pool"), real: v(2_400_000, [], "render-sol"), nos: v(900_000, [], "nos-pool") }, "render");
    expect(out.map((i) => i.mint)).toEqual(["real", "nos", "copy"]);
    expect(out.find((i) => i.mint === "real")!.lookalikeOf).toBeNull();
    expect(out.find((i) => i.mint === "copy")!.lookalikeOf).toEqual({ symbol: "RENDER", mint: "real" });
    // A fake_liquidity danger still makes any token unreal, whatever pool it was matched on.
    const fakeSignal = { id: "fake_liquidity", severity: "danger", value: "$50M" };
    const fake = settle(groups, { copy: v(250_000, [], "copy-pool"), real: v(2_400_000, [fakeSignal], "render-sol") }, "render");
    expect(fake.at(-1)!.mint).toBe("real");
  });

  it("pepe: a young listed copy is not the token copied, never ranks first, and marks nothing", () => {
    // One CoinGecko-listed Solana "PEPE" under 30 days old, which the verdict flags as impersonating PEPE (not on
    // Solana, not on the famous list); an unlisted "PEPE" flagged too; an unrelated token matching the query.
    const imp = [{ id: "impersonation", severity: "warn", value: "PEPE" }];
    const groups = [
      group("listedCopy", "PEPE", "Pepe", 50_000, true, 10),
      group("unlistedCopy", "PEPE", "Pepe", 20_000, false, 2),
      group("king", "PEPEKING", "Pepe King", 100_000, false, 60),
    ];
    const out = settle(groups, { listedCopy: v(50_000, imp), unlistedCopy: v(20_000, imp), king: v(100_000) }, "pepe");
    // Before: the listed copy ranked first (listed exact match) and the unlisted one was marked "Look-alike of $PEPE" (it).
    expect(out.map((i) => i.mint)).toEqual(["king", "listedCopy", "unlistedCopy"]);
    for (const i of out) expect(i.lookalikeOf, i.mint).toBeNull();
  });

  it("two listed copies flagged for the same name never point at each other", () => {
    const imp = [{ id: "impersonation", severity: "warn", value: "PEPE" }];
    const groups = [group("a", "PEPE", "Pepe", 60_000, true, 10), group("b", "PEPE", "Pepe", 40_000, true, 5)];
    const out = settle(groups, { a: v(60_000, imp), b: v(40_000, imp) }, "pepe");
    expect(out.map((i) => i.lookalikeOf)).toEqual([null, null]);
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
    expect(nameLookalike(0, v(1_000, [{ id: "borrowed_name", severity: "warn", value: "WIF" }]), items(gs), gs, NOW)).toEqual({
      symbol: "WIF",
      mint: "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm",
    });
  });

  it("impersonation of another coin: the listed token with that ticker in the same results, else nothing", () => {
    const gs = [group("copy", "HNT", "Helium", 29, false, 1), group("hnt", "HNT", "Helium Network Token", 187_871, true, 900)];
    const imp = v(29, [{ id: "impersonation", severity: "warn", value: "HNT" }]);
    expect(nameLookalike(0, imp, items(gs), gs, NOW)).toEqual({ symbol: "HNT", mint: "hnt" });
    expect(nameLookalike(0, imp, items([gs[0]!]), [gs[0]!], NOW)).toBeNull();
  });

  it("the token named must be better established than the item, and not flagged for a borrowed name itself", () => {
    const imp = v(100_000, [{ id: "impersonation", severity: "warn", value: "AAA" }]);
    // Both listed: only a seasoned target with 10x the item's liquidity establishes it.
    const shallow = [group("item", "AAA", "Aaa", 100_000, true, 20), group("target", "AAA", "Aaa", 50_000, true, 400)];
    expect(nameLookalike(0, imp, items(shallow), shallow, NOW)).toBeNull();
    const deep = [group("item", "AAA", "Aaa", 100_000, true, 20), group("target", "AAA", "Aaa", 2_000_000, true, 400)];
    expect(nameLookalike(0, imp, items(deep), deep, NOW)).toEqual({ symbol: "AAA", mint: "target" });
    // A target whose own verdict flags it for borrowing a name is a copy too.
    const copy = [group("item", "AAA", "Aaa", 1_000, false, 1), { ...group("target", "AAA", "Aaa", 50_000, true, 10), borrower: true }];
    expect(nameLookalike(0, imp, items(copy), copy, NOW)).toBeNull();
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

  it("a main pool whose DEX CoinGecko did not name shows no DEX, never \"unknown\"", () => {
    const item = { mint: "m", priceUsd: "0.5", priceChangeH24: "3", poolAddress: "p", dex: "pumpswap", poolCreatedAt: null, liquidityUsd: "100" } as TokenListItem;
    const w = {
      market: { priceUsd: "0.4", liquidityUsd: "90", priceChange: { h24: "1" }, mainPool: { address: "main", dex: "unknown", name: "M / SOL", createdAt: null } },
      verdict: { level: "CAUTION", headline: "h" },
      signals: [],
    } as unknown as VerdictResponse;
    applyVerdict(item, w);
    expect(item).toMatchObject({ poolAddress: "main", dex: null });
  });

  it("keeps the list's price and pool when the verdict has none", () => {
    const item = { mint: "m", priceUsd: "0.5", priceChangeH24: "3", poolAddress: "p", dex: "d", poolCreatedAt: null, liquidityUsd: "100" } as TokenListItem;
    applyVerdict(item, { market: { priceUsd: null, liquidityUsd: null, priceChange: { h24: "-2.5" }, mainPool: null }, verdict: { level: "UNKNOWN", headline: "h" }, signals: [] } as unknown as VerdictResponse);
    expect(item).toMatchObject({ priceUsd: "0.5", priceChangeH24: "-2.5", poolAddress: "p", dex: "d", liquidityUsd: "100" });
  });
});

// ---------------------------------------------------------------- composition pre-screen (synthetic pool lists)

const SOL = "So11111111111111111111111111111111111111112";
/** A made-up base58 address: `tag` padded with 1s. */
const addr = (tag: string) => tag.padEnd(44, "1");

interface PoolSpec {
  name: string;
  reserveUsd: number;
  ageDays?: number;
  /** Quote token (default SOL). */
  quote?: string;
  /** USD on the base and on the quote side, where CoinGecko includes composition (tokens/multi). */
  sides?: [number, number];
}

/** A pool resource whose base token is `base`. */
function poolRes(address: string, base: string, p: PoolSpec, now: number) {
  return {
    id: `solana_${address}`,
    type: "pool",
    attributes: {
      address,
      name: p.name,
      pool_created_at: new Date(now - (p.ageDays ?? 0.1) * DAY).toISOString().replace(/\.\d{3}Z$/, "Z"),
      base_token_price_usd: "1",
      price_change_percentage: { h24: "0" },
      volume_usd: { h24: "1000" },
      reserve_in_usd: String(p.reserveUsd),
      ...(p.sides ? { base_token_liquidity_usd: String(p.sides[0]), quote_token_liquidity_usd: String(p.sides[1]) } : {}),
    },
    relationships: {
      base_token: { data: { id: `solana_${base}`, type: "token" } },
      quote_token: { data: { id: `solana_${p.quote ?? SOL}`, type: "token" } },
      dex: { data: { id: "raydium", type: "dex" } },
    },
  };
}

/** A search result token with the one pool the search matched; `sides` puts it in the tokens/multi answer too. */
interface Tok extends PoolSpec {
  mint: string;
  symbol: string;
  tokenName: string;
  coinId?: string;
}

/** CoinGecko's answers for `toks`: `search/pools` (no composition) and `tokens/multi` (tokens with `sides` only). */
function answers(toks: Tok[], now: number) {
  const pairOf = (t: Tok) => addr(`Pair${t.mint.slice(0, 20)}`);
  const token = (t: Tok, extra: object = {}) => ({
    id: `solana_${t.mint}`,
    type: "token",
    attributes: { address: t.mint, name: t.tokenName, symbol: t.symbol, coingecko_coin_id: t.coinId ?? null },
    ...extra,
  });
  const screened = toks.filter((t) => t.sides);
  return {
    search: { data: toks.map((t) => poolRes(pairOf(t), t.mint, { ...t, sides: undefined }, now)), included: toks.map((t) => token(t)) },
    multi: {
      data: screened.map((t) => token(t, { relationships: { top_pools: { data: [{ id: `solana_${pairOf(t)}`, type: "pool" }] } } })),
      included: screened.map((t) => poolRes(pairOf(t), t.mint, t, now)),
    },
  };
}

/**
 * A harness whose CoinGecko answers `search/pools` and `tokens/multi` with `a` (`multi` as a number: that HTTP status),
 * and everything else from the recordings. Room for every verdict: the budget is not what these cases are about.
 */
function synthetic(now: number, a: { search: unknown; multi: { data: any[]; included: any[] } | number }, env: Record<string, string> = { SUBREQUEST_LIMIT: "1000" }): H {
  const h = harness({ env });
  h.clock.now = now;
  const inner = h.cg.fetch;
  h.cg.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input instanceof Request ? input.url : input);
    const isSearch = url.includes("/search/pools?");
    const multi = a.multi;
    if (!isSearch && !url.includes("/tokens/multi/")) return inner(input, init);
    h.cg.calls.push(url);
    if (isSearch) return new Response(JSON.stringify(a.search), { status: 200 });
    if (typeof multi === "number") return new Response(JSON.stringify({ status: { error_message: "injected" } }), { status: multi });
    const want = new Set(new URL(url).pathname.split("/").pop()!.split(","));
    return new Response(JSON.stringify({ data: multi.data.filter((t) => want.has(t.attributes.address)), included: multi.included }), { status: 200 });
  }) as typeof fetch;
  return h;
}

const verdictCalls = (h: H) => h.cg.calls.filter((u) => /\/tokens\/[^/]+\?/.test(u)).map((u) => u.match(/\/tokens\/([^/?]+)\?/)![1]!);
const multiCalls = (h: H) => h.cg.calls.filter((u) => u.includes("/tokens/multi/"));

describe("search pre-screen: fake-reserve copies that get no verdict (synthetic pool lists)", () => {
  // Recorded tokens whose fast verdict has no name signal, shown by the made-up pool lists as copies of the query.
  /** Zazu, SATOSHI, Beanie, LDR, CAT, TWO, Cupsey, QAPU, mayhem. */
  const USDC_COPIES = [
    "2X1fRztf5NU7V7uTj1kbyuz3NutnfB3fXs771xXWpump",
    "3YCUTF62Nwt9xsBxkDyAPtfyaXWxpjYnS46NnYs3pump",
    "5eTJ76GxhewSEQfDMSgkQJ7C7wYReMavPhimQPg65ANS",
    "63SErNtBMa4oM2P2QFFu62YTzuNQCtxwBufH5rLHpump",
    "7h4hwGaDBRu8WedUQFLCvzP6nNxDsDGmDAMSL5mb41xo",
    "7jHGjfwer6d7eMjvPuHJdxpRxsQk7TDZ7BxVyHEFpump",
    "8nLYWB1q3aAHuMJznxQJpGgazyWo6uxEKxQchmuypump",
    "98FWEnot79WTHa8oK9DfapT3NA7YHcmYKLVi2HvJpump",
    "9NQUPFC6HtQUtwxMoJKHwxSvrn7NDxTgXqN88oB3pump",
  ];
  /** GETPAID, Jew, RUMORS, SANTA, att. */
  const PEPE_COPIES = [
    "9QyyAwzGBZrvFQd7ad4XLGP5qysbyBdHWnUH1bF8pump",
    "9xSsM6ZR19fbCmKuTsHNjtVMYuUJAuCNEcDPvnDpU5HX",
    "CV8u678L71xAv21rGRjnaxvXkHsXvsb99w8z1NCNpump",
    "F3BjDQaZxuVkzBK8dZQgGoZGtHq5tgPmqQxp19pRpump",
    "FwTdHtiXfPDcg5BeNFEUByXqfQq2otsm62Y8nodUpump",
  ];

  it("usdc-shaped on the Free plan's 50 subrequests: the real USDC, graded first, keeps its badge on a cold search", async () => {
    // Seen live before the head start: on some cold searches the real USDC's coin record did not come back while
    // nine exact-ticker copies were being graded alongside it, its verdict was partial (the issuer check could not
    // run) and the tile showed no badge above the graded fakes. The recordings answer at once, so this case cannot
    // reproduce that; it pins what the head start guarantees: the real token's verdict is asked for first, and on the
    // Free plan's budget it keeps its badge.
    const toks: Tok[] = [
      { mint: MINTS.usdc, symbol: "USDC", tokenName: "USD Coin", coinId: "usd-coin", name: "USDC / SOL", reserveUsd: 20_000_000, ageDays: 900 },
      ...USDC_COPIES.map((mint, i): Tok => ({ mint, symbol: "USDC", tokenName: "USD Coin", name: "USDC / SOL", reserveUsd: 9_000 - 500 * i })),
    ];
    const h = synthetic(LISTS_NOW, answers(toks, LISTS_NOW), {});
    const r = await h.get("/v1/search?q=usdc");
    expect(r.status).toBe(200);
    const body = (await r.json()) as any;
    expect(body.items[0]).toMatchObject({ mint: MINTS.usdc, level: "NO_RED_FLAGS", lookalikeOf: null });
    // Its verdict's calls come before any copy's.
    const first = verdictCalls(h)[0];
    expect(first).toBe(MINTS.usdc);
  });

  it("usdc-shaped: copies claiming $209-211M past the ten graded go last with the $30 their verdict counts", async () => {
    // As /v1/search?q=usdc answered live: under the real USDC, "USDC-SOL", "USDC-BSC" and "USDC-ERC20" copies showing
    // the $209-211M their pools claim, without a badge, above the graded copies. Their own verdict: DANGER, $30.
    const FAKES = ["FakeUsdcSo", "FakeUsdcBsc", "FakeUsdcErc"].map(addr);
    const USDCAT = addr("UsdCat");
    const USDCOW = addr("UsdCow");
    const fake = (i: number, symbol: string, reserveUsd: number): Tok => ({
      mint: FAKES[i]!,
      symbol,
      tokenName: symbol,
      name: `${symbol} / SOL`,
      reserveUsd,
      ageDays: 300,
      sides: [reserveUsd, 15],
    });
    const toks: Tok[] = [
      fake(0, "USDC-SOL", 211_000_000),
      fake(1, "USDC-BSC", 210_000_000),
      fake(2, "USDC-ERC20", 209_000_000),
      { mint: MINTS.usdc, symbol: "USDC", tokenName: "USD Coin", coinId: "usd-coin", name: "USDC / SOL", reserveUsd: 20_000_000, ageDays: 900 },
      // A loose match that is no copy: its pool lists $900k, of which $40k is SOL.
      { mint: USDCAT, symbol: "USDCAT", tokenName: "USD Cat", name: "USDCAT / SOL", reserveUsd: 900_000, ageDays: 30, sides: [860_000, 40_000] },
      // Another one, nearly empty but honest about it: $12 in the pool.
      { mint: USDCOW, symbol: "USDCOW", tokenName: "USD Cow", name: "USDCOW / SOL", reserveUsd: 12, ageDays: 30, sides: [6, 6] },
      ...USDC_COPIES.map((mint, i): Tok => ({ mint, symbol: "USDC", tokenName: "USD Coin", name: "USDC / SOL", reserveUsd: 9_000 - 500 * i })),
    ];
    const h = synthetic(LISTS_NOW, answers(toks, LISTS_NOW));
    const r = await h.get("/v1/search?q=usdc");
    expect(r.status).toBe(200);
    const body = (await r.json()) as any;
    expect(shapeErrors("search", body)).toEqual([]);
    const mints: string[] = body.items.map((i: any) => i.mint);
    const byMint = new Map<string, any>(body.items.map((i: any) => [i.mint, i]));

    // One tokens/multi call for every result, made before any verdict.
    expect(multiCalls(h)).toHaveLength(1);
    expect(h.cg.calls[1]).toBe(multiCalls(h)[0]);
    expect(new URL(multiCalls(h)[0]!).pathname.split("/").pop()!.split(",").sort()).toEqual([...mints].sort());
    expect(new URL(multiCalls(h)[0]!).searchParams.get("include_composition")).toBe("true");
    // The ten verdicts go to the real USDC and the exact-ticker copies; the fakes and the loose matches get none.
    expect(verdictCalls(h).sort()).toEqual([MINTS.usdc, ...USDC_COPIES].sort());

    expect(body.items[0]).toMatchObject({ mint: MINTS.usdc, level: "NO_RED_FLAGS", lookalikeOf: null });
    expect(mints.slice(1, 10).sort()).toEqual([...USDC_COPIES].sort());
    for (const m of USDC_COPIES) expect(byMint.get(m).lookalikeOf, m).toEqual({ symbol: "USDC", mint: MINTS.usdc });
    // Ungraded but real: the liquidity its verdict would count (twice the SOL side), ahead of the fakes.
    expect(mints.slice(10, 12)).toEqual([USDCAT, USDCOW]);
    expect(byMint.get(USDCAT)).toMatchObject({ level: null, liquidityUsd: "80000", lookalikeOf: null });
    expect(byMint.get(USDCOW)).toMatchObject({ level: null, liquidityUsd: "12", lookalikeOf: null });
    // The fakes: last (a fake pool ranks a token below every other one, whatever is left in it), no badge, and the
    // $30 their pools can pay out (before: "211000000" and so on, right under USDC).
    expect(mints.slice(12)).toEqual(FAKES);
    for (const m of FAKES) expect(byMint.get(m), m).toMatchObject({ level: null, headline: null, liquidityUsd: "30", lookalikeOf: null });
    expect(body.items.filter((i: any) => FAKES.includes(i.lookalikeOf?.mint))).toEqual([]);
  });

  /** q=pepe: no listed PEPE on Solana; two fakes (one named PEPE, one only paired with it) and five small copies. */
  function pepe() {
    const FAKE_PEPE = addr("FakePepe");
    const TOAD = addr("Toad");
    const toks: Tok[] = [
      // Matched through its quote token: "TOAD / PEPE", claiming $18.7M. Neither its ticker nor its name matches, so
      // it is not among the tokens graded.
      { mint: TOAD, symbol: "TOAD", tokenName: "Toad", name: "TOAD / PEPE", quote: FAKE_PEPE, reserveUsd: 18_700_000, ageDays: 400, sides: [18_700_000, 12] },
      // An exact match with a seasoned pool claiming $9.4M; CoinGecko has no token record for it, so no verdict either.
      { mint: FAKE_PEPE, symbol: "PEPE", tokenName: "Pepe", name: "PEPE / SOL", reserveUsd: 9_400_000, ageDays: 400, sides: [9_400_000, 15] },
      ...PEPE_COPIES.map((mint, i): Tok => ({ mint, symbol: "PEPE", tokenName: "Pepe", name: "PEPE / SOL", reserveUsd: 14_000 - 2_000 * i })),
    ];
    return { FAKE_PEPE, TOAD, a: answers(toks, LISTS_NOW) };
  }

  it("pepe-shaped: an ungraded fake is last, shows what its pool can pay out, and no token is its look-alike", async () => {
    const { FAKE_PEPE, TOAD, a } = pepe();
    const h = synthetic(LISTS_NOW, a);
    const r = await h.get("/v1/search?q=pepe");
    expect(r.status).toBe(200);
    const body = (await r.json()) as any;
    expect(shapeErrors("search", body)).toEqual([]);
    const mints: string[] = body.items.map((i: any) => i.mint);
    const byMint = new Map<string, any>(body.items.map((i: any) => [i.mint, i]));
    // The exact matches were asked for a verdict (the fake's lookup finds nothing); TOAD was not.
    expect(verdictCalls(h).sort()).toEqual([FAKE_PEPE, ...PEPE_COPIES].sort());
    expect(mints.slice(0, 5).sort()).toEqual([...PEPE_COPIES].sort());
    for (const m of PEPE_COPIES) expect(byMint.get(m).level, m).not.toBeNull();
    // Before: the five graded copies were each "Look-alike of $PEPE", the ungraded fake with the $9.4M claim.
    expect(body.items.filter((i: any) => i.lookalikeOf)).toEqual([]);
    expect(mints.slice(5)).toEqual([FAKE_PEPE, TOAD]);
    expect(byMint.get(FAKE_PEPE)).toMatchObject({ level: null, liquidityUsd: "30" });
    expect(byMint.get(TOAD)).toMatchObject({ level: null, liquidityUsd: "24" });
  });

  it("tokens/multi failing: the search still answers, and an ungraded unlisted token is still nobody's look-alike target", async () => {
    const { FAKE_PEPE, TOAD, a } = pepe();
    const h = synthetic(LISTS_NOW, { ...a, multi: 503 });
    const r = await h.get("/v1/search?q=pepe");
    expect(r.status).toBe(200);
    const body = (await r.json()) as any;
    expect(shapeErrors("search", body)).toEqual([]);
    expect(multiCalls(h)).toHaveLength(2); // a 5xx is retried once
    const byMint = new Map<string, any>(body.items.map((i: any) => [i.mint, i]));
    for (const m of PEPE_COPIES) expect(byMint.get(m).level, m).not.toBeNull();
    // Without composition the fakes keep the pool list's figures (as before), but the guard holds: no graded copy is
    // labelled a look-alike of a token nothing has checked.
    expect(body.items.filter((i: any) => i.lookalikeOf)).toEqual([]);
    expect(byMint.get(FAKE_PEPE)).toMatchObject({ level: null, liquidityUsd: "9400000" });
    expect(byMint.get(TOAD)).toMatchObject({ level: null, liquidityUsd: "18700000" });
    // Graded tokens still come before the ungraded ones.
    expect(body.items.slice(0, 5).map((i: any) => i.mint).sort()).toEqual([...PEPE_COPIES].sort());
  });
});

describe("searchScreenOf / screenSearch", () => {
  const REAL = addr("RealRender");
  const MAIN = addr("PairRenderSo");
  const SPAM = addr("PairRenderXyz");
  /** RENDER's main pool ($2.4M, balanced) and a spam pair pricing its quote token high: $50M claimed, $30k of RENDER. */
  const pools = () =>
    [
      poolRes(MAIN, REAL, { name: "RENDER / SOL", reserveUsd: 2_400_000, ageDays: 900, sides: [1_200_000, 1_200_000] }, NOW),
      poolRes(SPAM, REAL, { name: "RENDER / XYZ", reserveUsd: 50_000_000, ageDays: 20, quote: addr("Xyz"), sides: [30_000, 49_970_000] }, NOW),
    ] as unknown as PoolResource[];
  /** A tokens/multi answer for one token with these top pools. */
  const multi = (mint: string, top: PoolResource[], attrs: object = {}) => ({
    data: [{ id: `solana_${mint}`, type: "token", attributes: { address: mint, ...attrs }, relationships: { top_pools: { data: top.map((p) => ({ id: p.id, type: "pool" })) } } }],
    included: top,
  });
  const services = (tokensMulti: () => Promise<unknown>) => ({ cg: { tokensMulti }, now: () => NOW }) as unknown as Services;
  /** An unlisted token CoinGecko gives no total for. */
  const plain = (mint: string) => ({ mint, listed: false, totalReserveUsd: null });

  it("a real token whose deepest matched pool is a spam pair is not unreal: only a fake pool makes it so", async () => {
    // The search shows RENDER with the spam pair (its deepest matched pool). Discover's check calls such an item
    // "emptied" (its pool can pay out under 10% of what it showed), which is why search does not reuse it.
    const shown = group(REAL, "RENDER", "Render", 52_400_000, true, 900, SPAM);
    expect(poolCheckOf({ ...shown.item, liquidityUsd: "50000000" }, { address: REAL }, pools(), NOW).unreal).toBe(true);
    expect(searchScreenOf(plain(REAL), pools(), NOW)).toEqual({ liquidityUsd: 2_400_000, fake: false });

    const groups = [shown, group("copy", "RENDER", "Render", 300_000, false, 100)];
    const screened = await screenSearch(services(async () => ({ ok: true, data: multi(REAL, pools()) })), groups);
    expect(screened[0]).toMatchObject({ mint: REAL, screen: { liquidityUsd: 2_400_000, fake: false } });
    expect(screened[0]!.unreal).toBeUndefined();
    expect(screened[1]).toBe(groups[1]); // CoinGecko did not answer for it: left as it was
    // RENDER's own verdict did not fit the request: it still leads and still marks its copy.
    const out = settle(screened, { copy: v(250_000, [], "copy-pool") }, "render");
    expect(out.map((i) => i.mint)).toEqual([REAL, "copy"]);
    expect(out[1]!.lookalikeOf).toEqual({ symbol: "RENDER", mint: REAL });
  });

  it("a token with a fake pool: unreal, and its liquidity is what its pools can really pay out", async () => {
    const fake = poolRes(addr("PairFake"), REAL, { name: "USDC-SOL / SOL", reserveUsd: 211_000_000, ageDays: 300, sides: [211_000_000, 15] }, NOW) as unknown as PoolResource;
    // CoinGecko's own total for such a token leaves the fake pool out; it is not what the verdict counts either.
    expect(searchScreenOf({ mint: REAL, listed: false, totalReserveUsd: 67 }, [fake], NOW)).toEqual({ liquidityUsd: 30, fake: true });
    const groups = [group(REAL, "USDC-SOL", "USDC-SOL", 211_000_000, false, 300)];
    const [screened] = await screenSearch(services(async () => ({ ok: true, data: multi(REAL, [fake], { total_reserve_in_usd: "67" }) })), groups);
    expect(screened).toMatchObject({ unreal: true, totalUsd: 211_000_000, screen: { liquidityUsd: 30, fake: true } });
    // With a small genuine pool beside it: that pool's liquidity, still unreal.
    const small = poolRes(addr("PairSmall"), REAL, { name: "USDC-SOL / SOL", reserveUsd: 500, sides: [250, 250] }, NOW) as unknown as PoolResource;
    expect(searchScreenOf(plain(REAL), [fake, small], NOW)).toEqual({ liquidityUsd: 500, fake: true });
    // A CoinGecko listing does not excuse it while its main pool is young.
    expect(searchScreenOf({ mint: REAL, listed: true, totalReserveUsd: 567 }, [fake, small], NOW)).toEqual({ liquidityUsd: 500, fake: true });
    // No pool listed: nothing to say.
    expect(searchScreenOf(plain(REAL), [], NOW)).toEqual({ liquidityUsd: null, fake: false });
  });

  it("an established token is read as its verdict reads it: no fake flag for a one-sided pool, liquidity across its pools", () => {
    // A listed stablecoin: a $5M main pool two years old, and a stable pair that sits entirely in the token ($2M
    // against $10k). That side is real money; the verdict raises no fake_liquidity for an established token.
    const main = poolRes(addr("PairUsdxSo"), REAL, { name: "USDX / SOL", reserveUsd: 5_000_000, ageDays: 800, sides: [2_500_000, 2_500_000] }, NOW);
    const oneSided = poolRes(addr("PairUsdxUsdc"), REAL, { name: "USDX / USDC", reserveUsd: 2_010_000, ageDays: 400, sides: [2_000_000, 10_000] }, NOW);
    const top = [main, oneSided] as unknown as PoolResource[];
    // Its liquidity is spread over many more pools than the top ones: the sane total, as on its token screen.
    expect(searchScreenOf({ mint: REAL, listed: true, totalReserveUsd: 150_000_000 }, top, NOW)).toEqual({ liquidityUsd: 150_000_000 - 1_990_000, fake: false });
    // The same pools on an unlisted token: the main pool only, and the one-sided pool counts against it.
    expect(searchScreenOf({ mint: REAL, listed: false, totalReserveUsd: 150_000_000 }, [poolRes(addr("PairUsdxSo"), REAL, { name: "USDX / SOL", reserveUsd: 5_000_000, ageDays: 100, sides: [2_500_000, 2_500_000] }, NOW), oneSided] as unknown as PoolResource[], NOW)).toEqual({
      liquidityUsd: 5_000_000,
      fake: true,
    });
    // Unlisted, but its main pool is six months old and holds $1M: established by its own standing.
    expect(searchScreenOf({ mint: REAL, listed: false, totalReserveUsd: null }, top, NOW)).toEqual({ liquidityUsd: 5_000_000, fake: false });
  });

  it("every recorded token: the pre-screen counts the liquidity its fast verdict shows, and flags a fake pool when it does", async () => {
    // tokens/multi lists the same top pools with the same composition as tokens/{mint}, so each token recording stands
    // in for its tokens/multi entry. USDC is the settlement-asset case: CoinGecko's top pools for it are other tokens'
    // fake pairs, its verdict shows the total.
    const dirs = [join(FIXTURES, "lists", "tokens"), join(FIXTURES, "v12"), FIXTURES];
    const recorded = new Map<string, any[]>();
    for (const d of dirs) {
      for (const label of readdirSync(d)) {
        const f = join(d, label, "token.json");
        if (!existsSync(f)) continue;
        const t = JSON.parse(readFileSync(f, "utf8"));
        recorded.set(t.data.attributes.address, [...(recorded.get(t.data.attributes.address) ?? []), t]);
      }
    }
    const h = harness({ env: { SUBREQUEST_LIMIT: "1000" } });
    h.clock.now = LISTS_NOW;
    const checked = new Set<string>();
    let fakes = 0;
    for (const [mint, recs] of recorded) {
      if (recs.length > 1) continue; // recorded twice (STRN): the verdict reads one of the two
      const r = await h.get(`/v1/token/${mint}/verdict?depth=fast`);
      if (r.status !== 200) continue;
      const w = (await r.json()) as VerdictResponse;
      const a = recs[0].data.attributes;
      const screen = searchScreenOf({ mint, listed: !!a.coingecko_coin_id, totalReserveUsd: a.total_reserve_in_usd == null ? null : Number(a.total_reserve_in_usd) }, (recs[0].included ?? []).filter((x: any) => x.type === "pool"), LISTS_NOW);
      const fake = w.signals.some((s) => s.id === "fake_liquidity" && s.severity === "danger");
      expect({ liquidityUsd: screen.liquidityUsd === null ? null : screen.liquidityUsd.toFixed(0), fake: screen.fake }, `${a.symbol} ${mint}`).toEqual({ liquidityUsd: w.market.liquidityUsd, fake });
      checked.add(mint);
      if (fake) fakes++;
    }
    expect(checked.size).toBeGreaterThanOrEqual(60);
    expect(fakes).toBeGreaterThanOrEqual(5);
    // Among them the established tokens, whose main pool alone would understate them tenfold (Bonk) or a thousandfold
    // (USDC), and the fake-reserve copies of POPCAT and RENDER.
    for (const m of [MINTS.bonk, MINTS.usdc, MINTS.jup, POPCAT, POPCAT_FAKE, RENDER, ...RENDER_FAKES]) expect(checked.has(m), m).toBe(true);
  });

  it("a failed or refused tokens/multi call leaves the groups as they are", async () => {
    const groups = [group(REAL, "RENDER", "Render", 52_400_000, true, 900, SPAM)];
    expect(await screenSearch(services(async () => ({ ok: false, status: 599, message: "refused" })), groups)).toBe(groups);
    expect(await screenSearch(services(() => Promise.reject(new Error("daily budget used up"))), groups)).toBe(groups);
    expect(await screenSearch(services(() => Promise.reject(new Error("not called"))), [])).toEqual([]);
  });
});

describe("settleSearch: groups without a verdict", () => {
  const big = () => group("big", "AAA", "Aaa", 9_000_000, false, 400);
  const small = () => group("small", "AAA", "Aaa", 10_000, false, 100);

  it("an unlisted token without a verdict is never the better-established one, whatever its pool claims", () => {
    // Before: "small" was a look-alike of "big" on the strength of a reserve nothing had checked.
    const out = settle([big(), small()], { small: v(9_000, [], "small-pool") }, "aaa");
    expect(out.map((i) => [i.mint, i.lookalikeOf])).toEqual([["small", null], ["big", null]]);
    // Once its verdict confirms the liquidity, it is.
    const graded = settle([big(), small()], { big: v(8_500_000, [], "big-pool"), small: v(9_000, [], "small-pool") }, "aaa");
    expect(graded.find((i) => i.mint === "small")!.lookalikeOf).toEqual({ symbol: "AAA", mint: "big" });
  });

  it("a CoinGecko-listed token without a verdict still is, unless the pre-screen found a fake pool", () => {
    const listed = { ...big(), listed: true };
    const out = settle([listed, small()], { small: v(9_000, [], "small-pool") }, "aaa");
    expect(out.map((i) => [i.mint, i.lookalikeOf])).toEqual([["big", null], ["small", { symbol: "AAA", mint: "big" }]]);
    const fake = { ...listed, unreal: true, screen: { liquidityUsd: 30, fake: true } };
    const last = settle([fake, small()], { small: v(9_000, [], "small-pool") }, "aaa");
    expect(last.map((i) => [i.mint, i.lookalikeOf])).toEqual([["small", null], ["big", null]]);
  });

  it("ungraded tokens are ordered by the liquidity the pre-screen counted, not by what their pools claim", () => {
    const lopsided = { ...group("lop", "AAAX", "Aaa X", 900_000, false, 100), screen: { liquidityUsd: 80_000, fake: false } };
    const plain = { ...group("plain", "AAAY", "Aaa Y", 200_000, false, 100), screen: { liquidityUsd: 200_000, fake: false } };
    expect(settle([lopsided, plain], {}, "aaa").map((i) => i.mint)).toEqual(["plain", "lop"]);
  });
});

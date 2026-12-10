import { describe, expect, it } from "vitest";
import { itemsFromSearch, mapLimit } from "../src/lists/items";
import { PUBLIC_RPC_URL, PUBLICNODE_RPC_URL, TOKEN_2022_PROGRAM, TOKEN_PROGRAM } from "../src/solana/rpc";
import { shapeErrors } from "./contract";
import { fixture, harness, LISTS_NOW, MINTS, TEST_RPC, WALLET } from "./helpers";

/** Harness on the clock of the list recordings (fixtures in test/fixtures/cg/lists and test/fixtures/rpc). */
function listHarness(opts: Parameters<typeof harness>[0] = {}) {
  const h = harness(opts);
  h.clock.now = LISTS_NOW;
  return h;
}

async function getJson(h: ReturnType<typeof harness>, path: string) {
  const r = await h.get(path);
  return { status: r.status, body: (await r.json()) as any };
}

const tokenCalls = (h: ReturnType<typeof harness>) => h.cg.calls.filter((u) => /\/tokens\/[^/]+\?/.test(u));

/** In the recorded "new" list: Kumar (its PumpSwap pool emptied, listed at $24.5k) and SATOSHI (no token recording). */
const KUMAR = "Dpo18Qq3CE1cqJ4hHc39cRQgEGaWzmVCUCV53xRaa5go";
const SATOSHI = "51zsXE3NGxnEyyTQFpARZ8EEPxpjQdKYKpibTLvk9Yhm";

describe("GET /v1/discover", () => {
  it.each(["trending", "new"] as const)("%s: de-duplicated items, top 10 with fast verdict levels", async (list) => {
    // Room for every verdict of the top 10 (see the next test for the Free plan's 50 subrequests).
    const h = listHarness({ env: { SUBREQUEST_LIMIT: "1000" } });
    const { status, body } = await getJson(h, `/v1/discover?list=${list}`);
    expect(status).toBe(200);
    expect(shapeErrors("discover", body)).toEqual([]);
    expect(body.list).toBe(list);
    expect(body.items.length).toBeGreaterThanOrEqual(10);
    const mints = body.items.map((i: any) => i.mint);
    expect(new Set(mints).size).toBe(mints.length);
    // "new": Kumar's recorded PumpSwap pool was emptied, so its verdict takes it off the list (SATOSHI, not recorded,
    // takes its place without a level). Past the top 10 only items with a level are shown (no blank badges).
    expect(mints).not.toContain(KUMAR);
    for (const i of body.items) if (i.mint !== SATOSHI) expect(i.level, i.symbol).not.toBeNull();
    // Judged with the fast depth (token + info only).
    for (const i of body.items.slice(0, 10)) expect(tokenCalls(h).filter((u) => u.includes(i.mint)), i.symbol).toHaveLength(1);
    expect(h.cg.calls.some((u) => /top_holders|holders_chart|trades/.test(u))).toBe(false);
  });

  it.each(["trending", "new"] as const)("%s on the Free plan: a cold build shows the top 10 and grades what its 50 subrequests allow", async (list) => {
    const h = listHarness();
    const { status, body } = await getJson(h, `/v1/discover?list=${list}`);
    expect(status).toBe(200);
    // A cold verdict costs ~6 subrequests with its cache reads and writes, and the list's own two writes are kept
    // free: most of the top 10 get a badge now, the rest on the next rebuild; nothing past them is shown yet.
    expect(body.items).toHaveLength(10);
    expect(body.items.filter((i: any) => i.level !== null).length).toBeGreaterThanOrEqual(5);
    expect(tokenCalls(h).length).toBeLessThanOrEqual(10);
  });

  it("trending: items come from the pools, in CoinGecko's order", async () => {
    const raw = fixture("lists", "trending_pools");
    const { body } = await getJson(listHarness(), "/v1/discover?list=trending");
    const first = raw.data[0];
    expect(body.items[0]).toMatchObject({
      mint: first.relationships.base_token.data.id.replace("solana_", ""),
      poolAddress: first.attributes.address,
      dex: first.relationships.dex.data.id,
      poolCreatedAt: first.attributes.pool_created_at,
    });
    expect(body.items[0].headline).toEqual(expect.any(String));
  });

  it("is cached for 120 s", async () => {
    const h = listHarness();
    await getJson(h, "/v1/discover?list=trending");
    const n = h.cg.calls.length;
    await getJson(h, "/v1/discover?list=trending");
    expect(h.cg.calls.length).toBe(n);
    h.clock.now += 121_000;
    await getJson(h, "/v1/discover?list=trending");
    expect(h.cg.calls.length).toBeGreaterThan(n);
  });

  it("failing verdicts leave level null and never fail the list", async () => {
    const h = listHarness();
    h.cg.fail.info = 500;
    h.cg.fail.token = 500;
    const { status, body } = await getJson(h, "/v1/discover?list=new");
    expect(status).toBe(200);
    // The top 10 stay without badges; nothing past them is shown ungraded.
    expect(body.items.length).toBe(10);
    expect(body.items.every((i: any) => i.level === null && i.headline === null)).toBe(true);
  });

  it("runs at most 5 verdicts at once", async () => {
    const h = listHarness();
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
    await getJson(h, "/v1/discover?list=trending");
    expect(peak).toBeGreaterThan(1);
    expect(peak).toBeLessThanOrEqual(5);
  });

  it("reuses the verdict cache shared with /verdict", async () => {
    const h = listHarness();
    const { body } = await getJson(h, "/v1/discover?list=trending");
    const n = h.cg.calls.length;
    const v = await getJson(h, `/v1/token/${body.items[0].mint}/verdict?depth=fast`);
    expect(v.status).toBe(200);
    expect(h.cg.calls.length).toBe(n);
    expect(v.body.verdict.level).toBe(body.items[0].level);
  });

  it("bad list -> 400, CoinGecko down -> 502", async () => {
    expect((await getJson(listHarness(), "/v1/discover?list=hot")).status).toBe(400);
    const h = listHarness();
    h.cg.fail.trending_pools = 500;
    const r = await getJson(h, "/v1/discover");
    expect(r.status).toBe(502);
    expect(r.body.error.code).toBe("UPSTREAM");
  });
});

describe("GET /v1/search", () => {
  it("bonk: one item per token, the real BONK first by liquidity, matching tokens graded, copies marked", async () => {
    // Room for all eight cold verdicts (Workers Paid): on the Free plan's 50 subrequests a cold search grades seven of
    // them and the next request the last one (the budget is covered in watch-budget.test.ts).
    const h = listHarness({ env: { SUBREQUEST_LIMIT: "1000" } });
    const { status, body } = await getJson(h, "/v1/search?q=bonk");
    expect(status).toBe(200);
    expect(shapeErrors("search", body)).toEqual([]);
    expect(body.q).toBe("bonk");
    const mints = body.items.map((i: any) => i.mint);
    expect(new Set(mints).size).toBe(mints.length);
    expect(body.items[0]).toMatchObject({ mint: MINTS.bonk, symbol: "Bonk", level: "NO_RED_FLAGS", lookalikeOf: null });
    // v1.2: every token whose ticker or name matches is graded (≤ 10), not just the top 5.
    expect(body.items.length).toBe(8);
    expect(body.items.every((i: any) => i.level !== null)).toBe(true);
    expect(tokenCalls(h)).toHaveLength(8);
    // Unlisted "bonk"/"bonkcoin" copies are look-alikes of the CoinGecko-listed Bonk.
    const copies = body.items.filter((i: any) => i.name === "bonkcoin");
    expect(copies).toHaveLength(3);
    expect(copies.every((i: any) => i.lookalikeOf?.mint === MINTS.bonk && i.lookalikeOf.symbol === "Bonk")).toBe(true);
    // Also the tokens whose verdict says they borrow Bonk's name (Bonk Level Saviour, Let's BONK, BONK2.0).
    expect(body.items.filter((i: any) => i.lookalikeOf).length).toBe(6);
    expect(body.items.filter((i: any) => i.lookalikeOf).every((i: any) => i.lookalikeOf.mint === MINTS.bonk)).toBe(true);
    expect(h.cg.calls[0]).toContain("/onchain/search/pools?query=bonk&network=solana");
  });

  it("shows each token with its deepest matching pool", () => {
    const raw = fixture("lists", "search_pools_bonk");
    const items = itemsFromSearch(raw, 20);
    const bonkPools = raw.data.filter((p: any) => p.relationships.base_token.data.id === `solana_${MINTS.bonk}`);
    const deepest = bonkPools.reduce((a: any, b: any) => (Number(b.attributes.reserve_in_usd) > Number(a.attributes.reserve_in_usd) ? b : a));
    expect(bonkPools.length).toBeGreaterThan(1);
    expect(items.find((i) => i.mint === MINTS.bonk)!.poolAddress).toBe(deepest.attributes.address);
  });

  it.each(["", "b", "x".repeat(65)])("q=%j -> 400", async (q) => {
    const r = await getJson(listHarness(), `/v1/search?q=${q}`);
    expect(r.status).toBe(400);
    expect(r.body.error.code).toBe("BAD_REQUEST");
  });

  it("is cached for 300 s, case-insensitively", async () => {
    const h = listHarness();
    await getJson(h, "/v1/search?q=bonk");
    const n = h.cg.calls.length;
    await getJson(h, "/v1/search?q=BONK");
    expect(h.cg.calls.length).toBe(n);
    h.clock.now += 301_000;
    await getJson(h, "/v1/search?q=bonk");
    expect(h.cg.calls.length).toBeGreaterThan(n);
  });
});

describe("GET /v1/wallet/{address}/tokens", () => {
  const withRpc = () => listHarness({ env: { SOLANA_RPC_URL: TEST_RPC } });

  it("balances from both token programs, priced, dust and NFTs dropped, sorted by value", async () => {
    const h = withRpc();
    const { status, body } = await getJson(h, `/v1/wallet/${WALLET}/tokens`);
    expect(status).toBe(200);
    expect(shapeErrors("wallet", body)).toEqual([]);
    expect(body.wallet).toBe(WALLET);
    expect(body.truncated).toBe(false);

    const programs = h.rpc.calls.filter((c) => c.method === "getTokenAccountsByOwner").map((c) => (c.params as any)[1].programId);
    expect(programs.sort()).toEqual([TOKEN_PROGRAM, TOKEN_2022_PROGRAM].sort());
    expect(h.rpc.calls.every((c) => c.url === TEST_RPC)).toBe(true);
    expect(h.cg.calls.filter((u) => u.includes("/tokens/multi/"))).toHaveLength(1);

    const usdc = body.items[0];
    expect(usdc).toMatchObject({ mint: MINTS.usdc, symbol: "USDC", decimals: 6, amountRaw: "1764645874", amountUi: "1764.645874", level: "NO_RED_FLAGS" });
    expect(Number(usdc.valueUsd)).toBeCloseTo(1764.645874 * Number(usdc.priceUsd), 1);
    // Priced first by value, then unpriced.
    const values = body.items.map((i: any) => (i.valueUsd === null ? -1 : Number(i.valueUsd)));
    expect(values).toEqual([...values].sort((a, b) => b - a));
    // NFTs (0 decimals, not priced), zero balances and dust under $0.01 are dropped.
    expect(body.items.every((i: any) => i.decimals > 0)).toBe(true);
    expect(body.items.every((i: any) => i.amountRaw !== "0")).toBe(true);
    expect(body.items.every((i: any) => i.valueUsd === null || Number(i.valueUsd) >= 0.01)).toBe(true);
    // Unpriced balances stay, without a verdict.
    const unpriced = body.items.filter((i: any) => i.valueUsd === null);
    expect(unpriced.length).toBeGreaterThan(0);
    expect(unpriced.every((i: any) => i.level === null)).toBe(true);
    expect(body.items.filter((i: any) => i.priceUsd !== null).every((i: any) => i.level !== null)).toBe(true);
  });

  it("is cached for 60 s", async () => {
    const h = withRpc();
    await getJson(h, `/v1/wallet/${WALLET}/tokens`);
    const n = h.rpc.calls.length;
    await getJson(h, `/v1/wallet/${WALLET}/tokens`);
    expect(h.rpc.calls.length).toBe(n);
    h.clock.now += 61_000;
    await getJson(h, `/v1/wallet/${WALLET}/tokens`);
    expect(h.rpc.calls.length).toBeGreaterThan(n);
  });

  it("CoinGecko pricing down: balances still listed, unpriced", async () => {
    const h = withRpc();
    h.cg.fail.tokens_multi = 500;
    const { status, body } = await getJson(h, `/v1/wallet/${WALLET}/tokens`);
    expect(status).toBe(200);
    expect(body.items.length).toBeGreaterThan(0);
    expect(body.items.every((i: any) => i.valueUsd === null && i.level === null)).toBe(true);
  });

  it("RPC failure -> 502 UPSTREAM without leaking the RPC URL", async () => {
    const h = withRpc();
    h.rpc.fail.getTokenAccountsByOwner = 500;
    const { status, body } = await getJson(h, `/v1/wallet/${WALLET}/tokens`);
    expect(status).toBe(502);
    expect(body.error.code).toBe("UPSTREAM");
    expect(JSON.stringify(body)).not.toContain("secret-test-key");
  });

  it("without SOLANA_RPC_URL: public endpoints in order, the next one tried when one refuses", async () => {
    const h = listHarness();
    h.rpc.refuse = [PUBLIC_RPC_URL];
    const { status } = await getJson(h, `/v1/wallet/${WALLET}/tokens`);
    expect(status).toBe(200);
    expect(h.rpc.calls.map((c) => c.url)).toEqual(expect.arrayContaining([PUBLIC_RPC_URL, PUBLICNODE_RPC_URL]));

    const h2 = listHarness();
    h2.rpc.refuse = [PUBLIC_RPC_URL, PUBLICNODE_RPC_URL];
    const r = await getJson(h2, `/v1/wallet/${WALLET}/tokens`);
    expect(r.status).toBe(502);
    expect(r.body.error.message).toMatch(/SOLANA_RPC_URL/);
  });

  it("bad address -> 400", async () => {
    expect((await getJson(withRpc(), "/v1/wallet/not-an-address/tokens")).status).toBe(400);
  });
});

describe("GET /v1/name/{address}", () => {
  it("primary .skr name of a wallet", async () => {
    const h = listHarness();
    const { status, body } = await getJson(h, `/v1/name/${WALLET}`);
    expect(status).toBe(200);
    expect(shapeErrors("name", body)).toEqual([]);
    expect(body).toEqual({ address: WALLET, skr: "beeman.skr" });
    expect(h.rpc.calls.map((c) => c.method)).toEqual(["getAccountInfo", "getAccountInfo"]);
  });

  it("wallet without a name -> skr null", async () => {
    const { status, body } = await getJson(listHarness(), `/v1/name/${MINTS.missing}`);
    expect(status).toBe(200);
    expect(body).toEqual({ address: MINTS.missing, skr: null });
  });

  it("is cached for a day", async () => {
    const h = listHarness();
    await getJson(h, `/v1/name/${WALLET}`);
    const n = h.rpc.calls.length;
    h.clock.now += 23 * 3_600_000;
    await getJson(h, `/v1/name/${WALLET}`);
    expect(h.rpc.calls.length).toBe(n);
    h.clock.now += 2 * 3_600_000;
    await getJson(h, `/v1/name/${WALLET}`);
    expect(h.rpc.calls.length).toBeGreaterThan(n);
  });

  it("public endpoint refusing Workers: falls back to the next one", async () => {
    const h = listHarness();
    h.rpc.refuse = [PUBLIC_RPC_URL];
    const { status, body } = await getJson(h, `/v1/name/${WALLET}`);
    expect(status).toBe(200);
    expect(body.skr).toBe("beeman.skr");
  });

  it("RPC down -> 502 UPSTREAM, not cached, URL not leaked", async () => {
    const h = listHarness({ env: { SOLANA_RPC_URL: TEST_RPC } });
    h.rpc.fail.getAccountInfo = 500;
    const r = await getJson(h, `/v1/name/${WALLET}`);
    expect(r.status).toBe(502);
    expect(JSON.stringify(r.body)).not.toContain("secret-test-key");
    delete h.rpc.fail.getAccountInfo;
    expect((await getJson(h, `/v1/name/${WALLET}`)).body.skr).toBe("beeman.skr");
  });

  it("bad address -> 400", async () => {
    expect((await getJson(listHarness(), "/v1/name/abc")).status).toBe(400);
  });
});

describe("mapLimit", () => {
  it("keeps order and the concurrency bound", async () => {
    let inFlight = 0;
    let peak = 0;
    const out = await mapLimit([1, 2, 3, 4, 5, 6, 7, 8], 3, async (x) => {
      peak = Math.max(peak, ++inFlight);
      await new Promise((r) => setTimeout(r, 2));
      inFlight--;
      return x * 2;
    });
    expect(out).toEqual([2, 4, 6, 8, 10, 12, 14, 16]);
    expect(peak).toBe(3);
  });
});

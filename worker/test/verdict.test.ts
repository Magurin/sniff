import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { verdictErrors } from "./contract";
import { BONK_POOL, harness, MINTS } from "./helpers";

const CONTRACT_FIXTURES = join(import.meta.dirname, "..", "..", "contracts", "fixtures");

async function verdict(h: ReturnType<typeof harness>, address: string, depth: "fast" | "full" = "fast") {
  const r = await h.get(`/v1/token/${address}/verdict?depth=${depth}`);
  return { status: r.status, body: (await r.json()) as any, headers: r.headers };
}

const sev = (v: any, id: string) => v.signals.find((s: any) => s.id === id)?.severity;

describe("contract shape", () => {
  // Note: the contract fixtures list "ok" signals in a hand-picked order, not "severity, then id" as
  // contracts/api.md states, so only their shape is checked here; our responses are checked for both.
  it("validator accepts the shape of every contracts/fixtures/verdict-*.json", () => {
    const files = readdirSync(CONTRACT_FIXTURES).filter((f) => f.startsWith("verdict-"));
    expect(files.length).toBe(4);
    for (const f of files) {
      expect(verdictErrors(JSON.parse(readFileSync(join(CONTRACT_FIXTURES, f), "utf8")), { checkOrder: false, requireWhy: false }), f).toEqual([]);
    }
  });

  for (const [label, mint] of Object.entries(MINTS).filter(([l]) => l !== "missing")) {
    for (const depth of ["fast", "full"] as const) {
      it(`${label} ${depth} matches the contract`, async () => {
        const h = harness();
        const { status, body } = await verdict(h, mint, depth);
        expect(status).toBe(200);
        expect(verdictErrors(body)).toEqual([]);
        expect(body.verdict.depth).toBe(depth);
      });
    }
  }

  it("pool address resolves and matches the contract", async () => {
    const { body } = await verdict(harness(), BONK_POOL);
    expect(verdictErrors(body)).toEqual([]);
  });
});

describe("verdict levels on recorded CoinGecko data", () => {
  it.each([
    ["bonk", "NO_RED_FLAGS"],
    ["jup", "NO_RED_FLAGS"],
    ["usdc", "NO_RED_FLAGS"],
    ["pump_fresh", "DANGER"],
    ["rug_pumpswap", "DANGER"],
    ["pumpswap_new", "DANGER"],
  ] as const)("%s -> %s (fast and full)", async (label, level) => {
    for (const depth of ["fast", "full"] as const) {
      const { body } = await verdict(harness(), MINTS[label], depth);
      expect(body.verdict.level, depth).toBe(level);
    }
  });

  it.each(["bonk", "jup", "usdc"] as const)("%s: NO_RED_FLAGS headline is a positive summary, concentration is info", async (label) => {
    for (const depth of ["fast", "full"] as const) {
      const { body } = await verdict(harness(), MINTS[label], depth);
      expect(body.verdict.headline, depth).toMatch(/^No (major )?red flags in \d+ checks$/);
      expect(Number(body.verdict.headline.match(/\d+/)[0])).toBe(body.signals.length);
      const top10 = body.signals.find((s: any) => s.id === "top10_share");
      if (top10 && top10.severity !== "ok") expect(top10).toMatchObject({ severity: "info", why: expect.stringMatching(/exchanges/) });
    }
  });

  it("BONK: blue chip without false alarms", async () => {
    const { body } = await verdict(harness(), MINTS.bonk, "full");
    expect(body.token).toMatchObject({ symbol: "Bonk", decimals: 5, coingeckoCoinId: "bonk", gtVerified: true });
    expect(body.market.mainPool).toMatchObject({ address: BONK_POOL, dex: "meteora" });
    expect(sev(body, "mint_authority")).toBe("ok");
    expect(sev(body, "liquidity")).toBe("ok");
    expect(sev(body, "fdv_liquidity")).toBe("info"); // capped for listed tokens
    expect(sev(body, "holders_trend")).toBe("ok");
    expect(body.signals.filter((s: any) => s.severity === "danger")).toEqual([]);
    // Main pool: $129k of BONK, $59k of USDC; alone it would read 1000 / (59316 + 1000) = 1.66%. BONK's liquidity is
    // spread ($1.3M across pools), so a sell is priced across its three listed SOL/USDC pools as parallel
    // liquidity: 59274 + 59316 + 18301 = $136.9k on the payout side, 1000 / (136891 + 1000) = 0.73%.
    expect(body.exit).toEqual({ impactPct100: "0.07", impactPct1000: "0.73" });
    expect(body.signals.find((s: any) => s.id === "exit_cost")).toMatchObject({
      severity: "ok",
      value: "0.73%",
      detail: expect.stringMatching(/^Split across its pools \(about \$137k on the side sellers are paid from\).*largest pool alone, about 1\.7%\.$/),
    });
  });

  it("USDC: active authorities are downgraded to info, fake-reserve pools ignored", async () => {
    const { body } = await verdict(harness(), MINTS.usdc);
    expect(sev(body, "mint_authority")).toBe("info");
    expect(sev(body, "freeze_authority")).toBe("info");
    expect(body.signals.find((s: any) => s.id === "mint_authority").why).toMatch(/stablecoins/);
    // All three top pools are lopsided (billions on one side, ~$0 on the other) -> no main pool.
    expect(body.market.mainPool).toBeNull();
    expect(sev(body, "pool_age")).toBeUndefined();
    expect(sev(body, "liquidity")).toBe("ok");
    expect(body.exit).toEqual({ impactPct100: null, impactPct1000: null });
  });

  it("fresh pump.fun token: new pool, thin liquidity, bonding-curve info and headline", async () => {
    const { body } = await verdict(harness(), MINTS.pump_fresh);
    expect(sev(body, "pool_age")).toBe("danger");
    expect(sev(body, "liquidity")).toBe("danger");
    expect(sev(body, "bonding_curve")).toBe("info");
    expect(sev(body, "launchpad")).toBeUndefined();
    expect(body.market.mainPool.dex).toBe("pump-fun");
    // The creator dumped right after launch (-88% in every window): the crash speaks first.
    expect(sev(body, "price_crash")).toBe("danger");
    expect(body.verdict.headline).toBe("Price down 88% in 6 hours");
  });

  it("drained PumpSwap pool: liquidity removal leads the headline", async () => {
    const { body } = await verdict(harness(), MINTS.rug_pumpswap, "full");
    expect(sev(body, "liquidity_removed")).toBe("danger");
    expect(sev(body, "dev_share")).toBe("danger");
    expect(body.verdict.headline).toMatch(/liquidity withdrawn/);
    expect(body.verdict.score).toBeLessThanOrEqual(30);
  });

  it("PumpSwap pool's share comes out of top-10 concentration at both depths, from live pool composition", async () => {
    const fast = (await verdict(harness(), MINTS.pumpswap_new, "fast")).body;
    const full = (await verdict(harness(), MINTS.pumpswap_new, "full")).body;
    // top 10 = 88.7%, the PumpSwap pool holds 541.4M of 1B tokens (54.1%) -> 34.5%
    for (const v of [fast, full]) {
      expect(sev(v, "top10_share")).toBe("warn");
      expect(v.signals.find((s: any) => s.id === "top10_share")).toMatchObject({ value: "35%", detail: expect.stringMatching(/leaving out the 54% in its liquidity pools/) });
    }
    expect(sev(full, "liquidity_removed")).toBe("warn");
  });

  it("fast never calls Analyst or pool endpoints; full does", async () => {
    const h = harness();
    await verdict(h, MINTS.jup, "fast");
    expect(h.cg.calls.map((u) => new URL(u).pathname.split("/").slice(-1)[0])).toEqual(expect.arrayContaining(["info"]));
    expect(h.cg.calls).toHaveLength(2);
    const h2 = harness();
    await verdict(h2, MINTS.jup, "full");
    const paths = h2.cg.calls.map((u) => new URL(u).pathname);
    for (const p of ["top_holders", "holders_chart", "trades"]) expect(paths.some((x) => x.endsWith(p))).toBe(true);
    // Established token: no top traders (not shown), no OHLCV (no drawdown), no look-alike search.
    for (const p of ["top_traders", "/ohlcv/hour", "/search"]) expect(paths.some((x) => x.endsWith(p)), p).toBe(false);
    // Old Meteora pool: no LP-lock check, so no pool detail; Meteora DLMM has no liquidity_events.
    expect(paths.some((x) => /\/pools\/[^/]+$/.test(x))).toBe(false);
    expect(paths.some((x) => x.endsWith("liquidity_events"))).toBe(false);
  });

  it("full on a young unlisted PumpSwap token: pool detail (LP lock), token OHLCV and coin search", async () => {
    const h = harness();
    await verdict(h, MINTS.pumpswap_new, "full");
    const paths = h.cg.calls.map((u) => new URL(u).pathname);
    expect(paths.some((x) => /\/pools\/[^/]+$/.test(x))).toBe(true);
    expect(paths.some((x) => x.endsWith(`/tokens/${MINTS.pumpswap_new}/ohlcv/hour`))).toBe(true);
    expect(paths.some((x) => x === "/api/v3/search")).toBe(true);
    expect(paths.some((x) => x.endsWith("top_traders"))).toBe(true);
  });

  it("CG_ANALYST off: full depth runs on base signals only", async () => {
    const h = harness({ env: { CG_ANALYST: "0" } });
    const { status, body } = await verdict(h, MINTS.bonk, "full");
    expect(status).toBe(200);
    expect(h.cg.calls.some((u) => /top_holders|holders_chart|top_traders|\/trades/.test(u))).toBe(false);
    expect(sev(body, "holders_trend")).toBeUndefined();
    expect(verdictErrors(body)).toEqual([]);
  });
});

describe("address resolution", () => {
  it("pool address -> pool's base token", async () => {
    const { status, body } = await verdict(harness(), BONK_POOL);
    expect(status).toBe(200);
    expect(body.resolvedFrom).toBe("pool");
    expect(body.mint).toBe(MINTS.bonk);
  });

  it("unknown address -> 404 NOT_FOUND, cached for 30 s", async () => {
    const h = harness();
    const r1 = await verdict(h, MINTS.missing);
    expect(r1.status).toBe(404);
    expect(r1.body).toEqual({ error: { code: "NOT_FOUND", message: expect.any(String) } });
    const calls = h.cg.calls.length;
    expect((await verdict(h, MINTS.missing)).status).toBe(404);
    expect(h.cg.calls.length).toBe(calls);
    h.clock.now += 31_000;
    expect((await verdict(h, MINTS.missing)).status).toBe(404);
    expect(h.cg.calls.length).toBeGreaterThan(calls);
  });

  it.each(["abc", "0OIl0OIl0OIl0OIl0OIl0OIl0OIl0OIl0OIl", "11111111111111111111111111111111111111111111111"])("malformed %s -> 400", async (a) => {
    const r = await verdict(harness(), a);
    expect(r.status).toBe(400);
    expect(r.body.error.code).toBe("BAD_REQUEST");
  });

  it("bad depth -> 400", async () => {
    const r = await harness().get(`/v1/token/${MINTS.bonk}/verdict?depth=deep`);
    expect(r.status).toBe(400);
  });
});

describe("partial failures", () => {
  it("info endpoint down: verdict still served from token data", async () => {
    const h = harness();
    h.cg.fail.info = 500;
    const { status, body } = await verdict(h, MINTS.pump_fresh);
    expect(status).toBe(200);
    expect(sev(body, "mint_authority")).toBeUndefined();
    expect(sev(body, "liquidity")).toBe("danger");
    expect(body.token.gtVerified).toBe(false);
    expect(verdictErrors(body)).toEqual([]);
    // v1.2: the verdict says some checks were skipped and is cached briefly.
    expect(body.verdict.partial).toBe(true);
    expect(body.cacheTtlSec).toBe(10);
  });

  it.each(["top_holders", "holders_chart", "top_traders", "trades", "pool", "liquidity_events"])("full with %s failing still returns 200", async (name) => {
    const h = harness();
    h.cg.fail[name] = 500;
    const { status, body } = await verdict(h, MINTS.rug_pumpswap, "full");
    expect(status).toBe(200);
    expect(verdictErrors(body)).toEqual([]);
    expect(body.verdict.level).toBe("DANGER");
  });

  it("Analyst endpoints timing out do not fail the verdict", async () => {
    const h = harness();
    h.cg.fail.top_holders = "timeout";
    const { status } = await verdict(h, MINTS.bonk, "full");
    expect(status).toBe(200);
  }, 10_000);

  it("token endpoint down -> 502 UPSTREAM", async () => {
    const h = harness();
    h.cg.fail.token = 500;
    const r = await verdict(h, MINTS.bonk);
    expect(r.status).toBe(502);
    expect(r.body.error.code).toBe("UPSTREAM");
  });

  it("one 5xx is retried once", async () => {
    const h = harness();
    h.cg.failTimes.token = 1;
    const r = await verdict(h, MINTS.bonk);
    expect(r.status).toBe(200);
    expect(h.cg.calls.filter((u) => /tokens\/[^/]+\?/.test(u))).toHaveLength(2);
  });

  it("CoinGecko 429 on the token call -> 502 UPSTREAM (no retry)", async () => {
    const h = harness();
    h.cg.fail.token = 429;
    const r = await verdict(h, MINTS.bonk);
    expect(r.status).toBe(502);
    expect(h.cg.calls.filter((u) => /tokens\/[^/]+\?/.test(u))).toHaveLength(1);
  });
});

describe("caching", () => {
  it("verdict is cached 60 s per depth in the Cache API, never in KV", async () => {
    const h = harness();
    await verdict(h, MINTS.bonk);
    const n = h.cg.calls.length;
    await verdict(h, MINTS.bonk);
    expect(h.cg.calls.length).toBe(n);
    expect(h.edge.store.has(`verdict:fast:${MINTS.bonk}`)).toBe(true);
    expect(h.kv.puts).toBe(0);
    h.clock.now += 61_000;
    await verdict(h, MINTS.bonk);
    expect(h.cg.calls.length).toBeGreaterThan(n);
  });

  it("works without KV and D1 bindings", async () => {
    const h = harness({ env: { CACHE: undefined, DB: undefined } });
    const { status, body } = await verdict(h, MINTS.bonk);
    expect(status).toBe(200);
    expect(body.community).toEqual({ scam: 0, legit: 0, verifiedScam: 0, verifiedLegit: 0 });
  });
});

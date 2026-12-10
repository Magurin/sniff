import { describe, expect, it } from "vitest";
import type { PoolAttributes, TokenAttributes } from "../src/coingecko/types";
import { buildVerdict, computeSignals, HEADLINE_PRIORITY, headlineOf, levelOf, scoreOf, sortSignals, youngPoolFloor } from "../src/verdict/engine";
import { FAMOUS, famousBorrowed, issuerPrefixed, words } from "../src/verdict/famous";
import { mainPoolOf, poolView, sellImpactPct } from "../src/verdict/pools";
import * as S from "../src/verdict/signals";
import type { Facts, InfoAttrs } from "../src/verdict/signals";
import type { RichSignal, Severity } from "../src/verdict/types";
import { fixture, MINTS, NOW } from "./helpers";

const MINT = "Sniff1111111111111111111111111111111111111";
const H = 3_600_000;

function pool(over: Partial<PoolAttributes> = {}, dex = "raydium"): ReturnType<typeof poolView> {
  return poolView(
    {
      attributes: {
        address: "PooL111111111111111111111111111111111111111",
        name: "TKN / SOL",
        pool_created_at: new Date(NOW - 30 * 24 * H).toISOString(),
        reserve_in_usd: "200000",
        base_token_liquidity_usd: "100000",
        quote_token_liquidity_usd: "100000",
        price_change_percentage: { m5: "0", h1: "0", h24: "0" },
        transactions: { h1: { buys: 50, sells: 50, buyers: 40, sellers: 40 }, h24: { buys: 500, sells: 500, buyers: 300, sellers: 300 } },
        ...over,
      },
      relationships: { base_token: { data: { id: `solana_${MINT}` } }, quote_token: { data: { id: "solana_So11111111111111111111111111111111111111112" } }, dex: { data: { id: dex } } },
    },
    MINT,
  );
}

function facts(o: { token?: Partial<TokenAttributes>; info?: Partial<InfoAttrs> | null; pool?: Partial<PoolAttributes>; dex?: string; noPools?: boolean } & Partial<Omit<Facts, "token" | "info">> = {}): Facts {
  const p = o.noPools ? null : pool(o.pool, o.dex);
  return {
    mint: MINT,
    now: NOW,
    token: { address: MINT, name: "Token", symbol: "TKN", decimals: 6, price_usd: "1", fdv_usd: "1000000", total_reserve_in_usd: "100000", volume_usd: { h24: "5000" }, ...o.token },
    info: o.info === null ? null : ({ address: MINT, gt_score: 60, gt_verified: false, coingecko_coin_id: null, mint_authority: "no", freeze_authority: "no", is_honeypot: "no", developer_holding_percentage: "1", holders: { count: 1000, distribution_percentage: { top_10: "20", "11_20": "10", "21_40": "10", rest: "60" } }, ...o.info } as InfoAttrs),
    pools: p ? [p] : [],
    mainPool: p,
    poolDetail: o.poolDetail ?? null,
    topHolders: o.topHolders ?? null,
    holdersChart: o.holdersChart ?? null,
    topTraders: o.topTraders ?? null,
    trades: o.trades ?? null,
    liquidityEvents: o.liquidityEvents ?? null,
    coin: o.coin ?? null,
    lookalike: o.lookalike,
    closes: o.closes ?? null,
  };
}

const sevOf = (s: RichSignal | null) => s?.severity ?? null;

describe("fast signals", () => {
  it.each([
    ["no", "ok"],
    ["yes", "danger"],
    ["7xKXtg2CW87d97TXJSDpbD5jBkheTqA83TZRuJosgAsU", "danger"],
    [null, null],
    ["unknown", null],
  ] as const)("mint_authority %s -> %s", (v, want) => {
    expect(sevOf(S.mintAuthority(facts({ info: { mint_authority: v } })))).toBe(want);
  });

  it.each([["no", "ok"], ["yes", "warn"], [null, null]] as const)("freeze_authority %s -> %s", (v, want) => {
    expect(sevOf(S.freezeAuthority(facts({ info: { freeze_authority: v } })))).toBe(want);
  });

  it.each([["yes", "danger"], ["no", "ok"], ["unknown", null], [true, "danger"]] as const)("honeypot %s -> %s", (v, want) => {
    expect(sevOf(S.honeypot(facts({ info: { is_honeypot: v } })))).toBe(want);
  });

  it.each([["9999", "danger"], ["10000", "warn"], ["49999", "warn"], ["50000", "ok"]] as const)("liquidity $%s -> %s", (r, want) => {
    expect(sevOf(S.liquidity(facts({ pool: { reserve_in_usd: r } })))).toBe(want);
  });

  it("liquidity falls back to total reserve when every pool is anomalous", () => {
    const f = facts({ token: { total_reserve_in_usd: "5000" } });
    f.mainPool = null;
    const s = S.liquidity(f)!;
    expect(s.severity).toBe("danger");
    expect(s.headline).toMatch(/its pools/);
  });

  it.each([[0.5, "danger"], [1.5, "warn"], [23, "warn"], [25, "ok"]] as const)("pool age %sh -> %s", (h, want) => {
    expect(sevOf(S.poolAge(facts({ pool: { pool_created_at: new Date(NOW - h * H).toISOString() } })))).toBe(want);
  });

  it.each([["30", "ok"], ["30.1", "warn"], ["50", "warn"], ["50.1", "danger"], [null, null]] as const)("top10 %s%% -> %s", (v, want) => {
    expect(sevOf(S.top10Share(facts({ info: { holders: { count: null, distribution_percentage: v === null ? null : { top_10: v } } } })))).toBe(want);
  });

  it.each([["10", "ok"], ["10.5", "warn"], ["20.5", "danger"], [null, null]] as const)("dev share %s%% -> %s", (v, want) => {
    expect(sevOf(S.devShare(facts({ info: { developer_holding_percentage: v } })))).toBe(want);
  });

  it("sell pressure is graded on trade counts at both depths; volume only adds context", () => {
    const tx = (buys: number, sells: number) => ({ transactions: { h1: { buys, sells } } });
    expect(sevOf(S.sellPressure(facts({ pool: tx(10, 20) })))).toBe("ok");
    expect(sevOf(S.sellPressure(facts({ pool: tx(10, 21) })))).toBe("warn");
    expect(sevOf(S.sellPressure(facts({ pool: { ...tx(5, 25), price_change_percentage: { h1: "-10" } } })))).toBe("warn");
    expect(sevOf(S.sellPressure(facts({ pool: { ...tx(5, 25), price_change_percentage: { h1: "-35" } } })))).toBe("danger");
    expect(S.sellPressure(facts({ pool: tx(2, 10) }))).toBeNull(); // too little activity
    // Same counts (50/50) with a lopsided volume breakdown from the pool detail: same grade, volume in the text.
    const full = S.sellPressure(facts({ poolDetail: { address: "x", buy_volume_usd: { h1: "1000" }, sell_volume_usd: { h1: "3000" } } }))!;
    expect(full.severity).toBe("ok");
    expect(full.detail).toMatch(/By volume, \$3k was sold and \$1k bought/);
    expect(full.source).toBe("tokens/{mint}?include=top_pools");
  });

  it.each([["2000000", "ok"], ["2000001", "info"], ["10000000", "info"], ["10000001", "warn"], ["50000001", "danger"]] as const)("FDV %s / $100k liquidity -> %s", (fdv, want) => {
    const pool = { reserve_in_usd: "100000", base_token_liquidity_usd: "50000", quote_token_liquidity_usd: "50000" };
    expect(sevOf(S.fdvToLiquidity(facts({ token: { fdv_usd: fdv }, pool })))).toBe(want);
  });

  it("fdv_liquidity: 80x is a note 'well above liquidity', never 'in line'", () => {
    const pool = { reserve_in_usd: "100000", base_token_liquidity_usd: "50000", quote_token_liquidity_usd: "50000" };
    expect(S.fdvToLiquidity(facts({ token: { fdv_usd: "8000000" }, pool }))).toMatchObject({ severity: "info", title: "Valuation well above liquidity", value: "80x", detail: "Fully diluted value is 80 times the liquidity in its pools." });
    expect(S.fdvToLiquidity(facts({ token: { fdv_usd: "1500000" }, pool }))).toMatchObject({ severity: "ok", title: "Valuation in line with liquidity", value: "15x" });
  });

  it("fdv_liquidity divides by liquidity that can be real: a drained or lopsided reserve in the total is left out", () => {
    // CoinGecko's total ($1M) counts a pool whose $1M reserve is all token: $0.25 of SOL backs it.
    const pool = { reserve_in_usd: "1000000", base_token_liquidity_usd: "1000000", quote_token_liquidity_usd: "0.25" };
    const f = facts({ token: { fdv_usd: "5000000", total_reserve_in_usd: "1000000" }, pool });
    expect(f.pools[0]!.liquidityUsd).toBe(0.5);
    expect(S.fdvToLiquidity(f)).toMatchObject({ severity: "danger", value: ">10000x" });
    // Before: 5x the $1M total, "ok".
  });

  it.each([[14, "danger"], [19.74, "warn"], [39, "warn"], [40, null], [null, null]] as const)("gt_score %s -> %s", (v, want) => {
    expect(sevOf(S.gtScore(facts({ info: { gt_score: v } })))).toBe(want);
  });

  it("gt_score: a fair score is shown (and counted) only for established tokens; for them a low one is info", () => {
    const listed = { coingecko_coin_id: "x", gt_verified: true };
    expect(sevOf(S.gtScore(facts({ info: { gt_score: 60, ...listed } })))).toBe("ok");
    expect(computeSignals(facts({ info: { gt_score: 35, ...listed } }), "fast").find((x) => x.id === "gt_score")).toMatchObject({ severity: "info", why: expect.stringMatching(/long-listed/) });
    expect(computeSignals(facts({ info: { gt_score: 60 } }), "fast").find((x) => x.id === "gt_score")).toBeUndefined();
  });

  it("gt_score titles follow bands: >= 75 high, 50-74 fair, under 50 low (a note)", () => {
    const listed = { coingecko_coin_id: "x", gt_verified: true };
    const at = (gt_score: number) => S.gtScore(facts({ info: { gt_score, ...listed } }));
    expect(at(90)).toMatchObject({ severity: "ok", title: "High trust score", value: "90" }); // JUP said "Fair"
    expect(at(74.6)).toMatchObject({ severity: "ok", title: "High trust score", value: "75" });
    expect(at(74)).toMatchObject({ severity: "ok", title: "Fair trust score" });
    expect(at(50)).toMatchObject({ severity: "ok", title: "Fair trust score" });
    expect(at(45)).toMatchObject({ severity: "info", title: "Low trust score" });
    expect(at(30)).toMatchObject({ severity: "warn", title: "Low trust score" }); // capped to info by the engine
  });

  it("bonding_curve: info only while on the bonding curve (replaces launchpad)", () => {
    const unfinished = { launchpad_details: { completed: false, graduation_percentage: 42 } };
    expect(S.bondingCurve(facts({ dex: "pump-fun", info: unfinished }))).toMatchObject({ severity: "info", value: "42%" });
    // The launchpad's flag alone still counts on a launchpad venue or a DEX the list of regular ones leaves out.
    expect(sevOf(S.bondingCurve(facts({ dex: "meteora-damm-v2", info: unfinished })))).toBe("info");
    expect(sevOf(S.bondingCurve(facts({ dex: "some-new-dex", info: unfinished })))).toBe("info");
    expect(sevOf(S.bondingCurve(facts({ noPools: true, info: unfinished })))).toBe("info");
    expect(S.bondingCurve(facts({ info: { launchpad_details: { completed: true } } }))).toBeNull();
    expect(S.bondingCurve(facts())).toBeNull();
    // Thin liquidity is what a curve is: the headline names the cause.
    const curve = facts({ dex: "pump-fun", pool: { reserve_in_usd: "5000", base_token_liquidity_usd: "4900", quote_token_liquidity_usd: "100" } });
    expect(S.liquidity(curve)).toMatchObject({ severity: "danger", headline: "Still on a bonding curve" });
    expect(headlineOf(computeSignals(curve, "fast"), "DANGER")).toBe("Still on a bonding curve");
  });

  it("bonding_curve: a main pool on a regular DEX has graduated, whatever the launchpad flag still says", () => {
    // AU79 and BITPE (PumpSwap), wifout (Raydium): info.launchpad_details.completed stayed false after the migration.
    const unfinished = { launchpad_details: { completed: false, graduation_percentage: 100 } };
    const pool = { reserve_in_usd: "2200000", base_token_liquidity_usd: "1100000", quote_token_liquidity_usd: "1100000", transactions: { h1: { buys: 50, sells: 50 }, h24: { buys: 5000, sells: 600, buyers: 2000, sellers: 300 } } };
    for (const dex of ["pumpswap", "raydium", "raydium-clmm", "raydium-cp-swap", "orca", "meteora"]) {
      const f = facts({ dex, info: unfinished, pool });
      expect(S.onBondingCurve(f), dex).toBe(false);
      const out = computeSignals(f, "fast");
      expect(out.find((x) => x.id === "bonding_curve"), dex).toBeUndefined();
      // few_sellers and unique_buyers are evaluated again (both were skipped or mislabelled on a "curve").
      expect(out.find((x) => x.id === "few_sellers"), dex).toMatchObject({ severity: "danger", value: "300/2,000" });
      expect(out.find((x) => x.id === "liquidity")!.detail, dex).toBe("The main pool holds $2.2M.");
    }
    // The flag on the token record (not info) is read the same way.
    expect(S.onBondingCurve(facts({ dex: "pumpswap", token: { launchpad_details: { completed: false } } }))).toBe(false);
    expect(S.onBondingCurve(facts({ dex: "pump-fun", token: { launchpad_details: { completed: false } } }))).toBe(true);
    // Thin liquidity on a graduated token is thin liquidity, not "Still on a bonding curve".
    const thin = facts({ dex: "pumpswap", info: unfinished, pool: { reserve_in_usd: "5000", base_token_liquidity_usd: "2500", quote_token_liquidity_usd: "2500" } });
    expect(S.liquidity(thin)).toMatchObject({ severity: "danger", headline: "Thin liquidity: only $5k in the main pool" });
    // A main pool that is itself a curve stays one, on any venue.
    expect(S.onBondingCurve(facts({ dex: "pump-fun", info: { launchpad_details: { completed: true } } }))).toBe(true);
    expect(S.onBondingCurve(facts({ dex: "pumpswap", info: unfinished, pool: { launchpad_details: { completed: false } } }))).toBe(true);
  });

  it("exit cost from pool composition (constant product over the quote side)", () => {
    expect(sellImpactPct(100_000, 1000)).toBeCloseTo(0.990, 3);
    expect(sellImpactPct(0, 1000)).toBeNull();
    // $1000 into a $19k quote side ~ 5% (boundary); $4k side ~ 20%
    expect(sevOf(S.exitCost(facts({ pool: { quote_token_liquidity_usd: "100000" } })))).toBe("ok");
    expect(sevOf(S.exitCost(facts({ pool: { quote_token_liquidity_usd: "15000" } })))).toBe("warn");
    expect(sevOf(S.exitCost(facts({ pool: { quote_token_liquidity_usd: "3000" } })))).toBe("danger");
  });

  it("exit cost is priced against the SOL/USDC side, not the token's side", () => {
    // Concentrated-liquidity pools are lopsided. Lots of token and little SOL: selling is expensive.
    const tokenHeavy = facts({ pool: { reserve_in_usd: "759000", base_token_liquidity_usd: "753000", quote_token_liquidity_usd: "6000" } });
    expect(tokenHeavy.mainPool!.exitLiqUsd).toBe(6000);
    expect(S.exitCost(tokenHeavy)).toMatchObject({ severity: "warn", value: "14%" });
    // Little token and lots of SOL: selling is cheap (the token-side formula said 5.9%).
    const solHeavy = facts({ pool: { reserve_in_usd: "259000", base_token_liquidity_usd: "15838", quote_token_liquidity_usd: "243336" } });
    expect(S.exitCost(solHeavy)).toMatchObject({ severity: "ok", value: "0.41%" });
    // Without composition: half the reserve, as before.
    const bare = facts({ pool: { reserve_in_usd: "40000", base_token_liquidity_usd: null, quote_token_liquidity_usd: null } });
    expect(bare.mainPool!.exitLiqUsd).toBe(20000);
    // A bonding curve prices over virtual reserves: its token side as reported, unchanged.
    const curve = facts({ dex: "pump-fun", pool: { reserve_in_usd: "5000", base_token_liquidity_usd: "4900", quote_token_liquidity_usd: "100" } });
    expect(curve.mainPool!.exitLiqUsd).toBe(4900);
  });

  it("exit cost uses the other side when the token is the quote token", () => {
    const p = poolView(
      {
        attributes: { address: "p", reserve_in_usd: "30000", base_token_liquidity_usd: "25000", quote_token_liquidity_usd: "5000" },
        relationships: { base_token: { data: { id: "solana_Other" } }, quote_token: { data: { id: `solana_${MINT}` } }, dex: { data: { id: "orca" } } },
      },
      MINT,
    );
    expect(p.tokenSide).toBe("quote");
    expect(p.tokenLiqUsd).toBe(5000);
    expect(p.exitLiqUsd).toBe(25000);
  });

  it("a drained pool: the stale reserve gives way to what its vaults hold", () => {
    // Kumar (Dpo18…) on 2026-12-10: PumpSwap pool listed at $24.1k, composition (and the vaults on chain) ~$0.
    const drained = { reserve_in_usd: "24118.4782", base_token_liquidity_usd: "0.0000002921706734619428", quote_token_liquidity_usd: "0.0000003043111546275853" };
    const f = facts({ dex: "pumpswap", pool: drained });
    expect(f.mainPool).toMatchObject({ drained: true });
    expect(f.mainPool!.reserveUsd).toBeLessThan(0.001);
    expect(S.liquidity(f)).toMatchObject({ severity: "danger", detail: expect.stringMatching(/^The main pool holds \$0 \(its listed reserve of \$24\.1k is out of date: the pool was emptied\)/) });
    expect(S.exitCost(f)).toMatchObject({ severity: "danger", value: "100%" });
    // A sane pool, and a lopsided but real one, keep the listed reserve.
    expect(pool().drained).toBe(false);
    expect(pool({ reserve_in_usd: "759000", base_token_liquidity_usd: "753000", quote_token_liquidity_usd: "6000" })).toMatchObject({ drained: false, reserveUsd: 759000 });
    // Bonding curves report virtual reserves: never treated as drained.
    expect(pool({ reserve_in_usd: "5000", base_token_liquidity_usd: "1", quote_token_liquidity_usd: "1" }, "pump-fun").drained).toBe(false);
  });

  it("SOL side ~0 with a small token side: neither drained nor anomalous, but liquidity is what sellers can draw on", () => {
    // Kumar's PumpSwap pool on 2026-12-09 (QA): listed $24.2k, $3k of token left, the SOL pulled. Before: $24.2k "ok".
    const stale = { reserve_in_usd: "24246", base_token_liquidity_usd: "3000", quote_token_liquidity_usd: "0.37" };
    const f = facts({ dex: "pumpswap", pool: stale });
    expect(f.mainPool).toMatchObject({ drained: false, anomalous: false, reserveUsd: 24246, liquidityUsd: 0.74 });
    expect(S.realLiquidityUsd(f)).toBe(0.74);
    expect(S.liquidity(f)).toMatchObject({ severity: "danger", value: "$0.74", detail: expect.stringMatching(/^The main pool holds \$0\.74 that sellers can draw on \(its listed reserve of \$24\.2k is mostly this token/) });
    const v = buildVerdict({ facts: f, depth: "fast", resolvedFrom: "token", asOf: "x" });
    expect(v.market.liquidityUsd).toBe("1");
    expect(v.exit.impactPct1000).toBe("99.96");
    // Balanced pools are unchanged; a concentrated pool short of SOL counts twice its SOL side.
    expect(pool().liquidityUsd).toBe(200000);
    expect(pool({ reserve_in_usd: "75000", base_token_liquidity_usd: "60000", quote_token_liquidity_usd: "15000" }).liquidityUsd).toBe(30000);
    expect(pool({ reserve_in_usd: "259000", base_token_liquidity_usd: "15838", quote_token_liquidity_usd: "243336" }).liquidityUsd).toBe(259000);
    // Bonding curves (virtual reserves) and pools without composition keep the reserve.
    expect(pool({ reserve_in_usd: "5000", base_token_liquidity_usd: "4900", quote_token_liquidity_usd: "100" }, "pump-fun").liquidityUsd).toBe(5000);
    expect(pool({ reserve_in_usd: "40000", base_token_liquidity_usd: null, quote_token_liquidity_usd: null }).liquidityUsd).toBe(40000);
  });

  it("main pool: deepest by what it can pay out, so a token-heavy pool does not win on its listed reserve", () => {
    const at = (address: string, reserve: string, base: string, quote: string) =>
      poolView(
        {
          attributes: { address, reserve_in_usd: reserve, base_token_liquidity_usd: base, quote_token_liquidity_usd: quote },
          relationships: { base_token: { data: { id: `solana_${MINT}` } }, quote_token: { data: { id: "solana_So11111111111111111111111111111111111111112" } }, dex: { data: { id: "orca" } } },
        },
        MINT,
      );
    const heavy = at("heavy", "300000", "270000", "30000"); // pays out ~$60k
    const balanced = at("balanced", "150000", "75000", "75000");
    expect(mainPoolOf([heavy, balanced])!.address).toBe("balanced");
    // Hysteresis settles near-ties only: a previous main pool 1.5x shallower than the best is replaced.
    const small = at("small", "90000", "45000", "45000");
    expect(mainPoolOf([balanced, small], "small")!.address).toBe("balanced");
    const close = at("close", "120000", "60000", "60000");
    expect(mainPoolOf([balanced, close], "close")!.address).toBe("close");
  });

  it("unique buyers: warn below 0.2 buyers per buy", () => {
    const tx = (buys: number, buyers: number) => ({ transactions: { h24: { buys, buyers } } });
    expect(sevOf(S.uniqueBuyers(facts({ pool: tx(1000, 150) })))).toBe("warn");
    expect(S.uniqueBuyers(facts({ pool: tx(1000, 250) }))).toBeNull();
    expect(S.uniqueBuyers(facts({ pool: tx(20, 1) }))).toBeNull();
  });
});

describe("full-depth signals", () => {
  const holders = (list: Array<[string | null, string, string | null]>) =>
    ({ data: { id: "x", type: "top_holder", attributes: { holders: list.map(([label, percentage, pnl], i) => ({ rank: i + 1, address: `A${i}`, label, percentage, unrealized_pnl_percentage: pnl })) } } }) as Facts["topHolders"];

  it("holders trend: 24 h decline grades, 7 d change describes", () => {
    const chart = (pts: Array<[number, number]>) => ({ data: { id: "x", type: "t", attributes: { token_holders_list: pts.map(([h, c]) => [new Date(NOW - h * H).toISOString(), c] as [string, number]) } } });
    expect(sevOf(S.holdersTrend(facts({ holdersChart: chart([[168, 1000], [24, 1100], [0, 1105]]) })))).toBe("ok");
    expect(sevOf(S.holdersTrend(facts({ holdersChart: chart([[168, 1000], [24, 1100], [0, 1070]]) })))).toBe("warn");
    // v1.4: a fall of 10%+ is a danger only while the price falls too (main pool -20% over 24 h or 6 h, or unknown).
    const falling = { price_change_percentage: { m5: "0", h1: "-5", h6: "-10", h24: "-45" } };
    expect(sevOf(S.holdersTrend(facts({ pool: falling, holdersChart: chart([[168, 1000], [24, 1100], [0, 900]]) })))).toBe("danger");
    expect(sevOf(S.holdersTrend(facts({ pool: { price_change_percentage: { h6: "-25", h24: "-5" } }, holdersChart: chart([[168, 1000], [24, 1100], [0, 900]]) })))).toBe("danger");
    expect(sevOf(S.holdersTrend(facts({ pool: { price_change_percentage: {} }, holdersChart: chart([[168, 1000], [24, 1100], [0, 900]]) })))).toBe("danger");
    // Like Quanticular (-17% holders at +17% price) and BABOON (-14% at -2%): dust and bot wallets churning.
    const held = S.holdersTrend(facts({ pool: { price_change_percentage: { h6: "3", h24: "17" } }, holdersChart: chart([[168, 1000], [24, 1100], [0, 913]]) }));
    expect(held).toMatchObject({ severity: "warn", detail: "Holder count fell 17% in 24 hours while the price held." });
    expect(sevOf(S.holdersTrend(facts({ holdersChart: chart([[168, 1000], [24, 1100], [0, 900]]) })))).toBe("warn"); // default pool: flat price
    expect(sevOf(S.holdersTrend(facts({ holdersChart: chart([[168, 1000], [24, 1000], [0, 995]]) })))).toBe("ok"); // jitter
    // A quiet pool reports a flat 0% (GORF, AMEP after their crash): that is not a price that held.
    const quiet = { transactions: { h24: { buys: 2, sells: 3 } }, volume_usd: { h24: "11" } } as Partial<PoolAttributes>;
    const dead = S.holdersTrend(facts({ pool: quiet, holdersChart: chart([[168, 1000], [24, 1100], [0, 600]]) }));
    expect(dead).toMatchObject({ severity: "danger", detail: "Holder count fell 45% in 24 hours." });
    expect(sevOf(S.holdersTrend(facts({ pool: { ...quiet, volume_usd: { h24: "1500" } }, holdersChart: chart([[168, 1000], [24, 1100], [0, 900]]) })))).toBe("warn");
    expect(sevOf(S.holdersTrend(facts({ pool: { ...quiet, transactions: { h24: { buys: 12, sells: 8 } } }, holdersChart: chart([[168, 1000], [24, 1100], [0, 900]]) })))).toBe("warn");
  });

  it("holder labels: pools, exchanges and treasuries, other programs, wallets", () => {
    expect(["LP", "Pool Authority", "Raydium Authority V4", "Meteora DLMM Pool", "PumpSwap", "Orca Whirlpool"].map(S.holderKind)).toEqual(["pool", "pool", "pool", "pool", "pool", "pool"]);
    expect(["Binance Hot Wallet", "Treasury", "Squads Vault", "Team Multisig"].map(S.holderKind)).toEqual(["custody", "custody", "custody", "custody"]);
    expect(["Burn Address", "Token Lock", "Wormhole Custody", "Streamflow Token Lock", "Team Locker"].map(S.holderKind)).toEqual(["program", "program", "program", "program", "program"]);
    expect([null, "Wallet 3", "Reserve 3"].map(S.holderKind)).toEqual(["wallet", "wallet", "wallet"]);
    // Whole words: "lock" is not in "Blockchain.com", "pool" not in "Liverpool".
    expect(["Blockchain.com", "BlockTower Capital", "Block One", "Liverpool Fan", "Burnside"].map(S.holderKind)).toEqual(["wallet", "wallet", "wallet", "wallet", "wallet"]);
    // "pump" only as a word: PumpSwap and Pump.fun pools, not a whale called "Pumpkin".
    expect(["Pumpkin Whale", "PumpSwap", "Pump.fun", "pump.fun AMM"].map(S.holderKind)).toEqual(["wallet", "pool", "pool", "pool"]);
    expect(["Pumpkin Whale", "Pump.fun", "PumpSwap", "pump.fun AMM"].map(S.isLaunchpadLabel)).toEqual([false, true, false, false]);
    expect(S.isInfraLabel("Wallet 3")).toBe(false);
    expect(S.isInfraLabel("LP")).toBe(true);
    expect(S.isInfraLabel("Blockchain.com")).toBe(false);
    // Launchpad pools and pool authorities are not DEX pools: live pool composition does not check them.
    expect(["Pool Authority", "Pump.fun", "Pump.fun Bonding Curve"].map(S.isLaunchpadLabel)).toEqual([true, true, true]);
    expect(["LP", "Raydium Authority V4", "PumpSwap", "Pump.fun AMM", "Meteora DLMM Pool", null].map(S.isLaunchpadLabel)).toEqual([false, false, false, false, false, false]);
  });

  describe("v1.4 holder concentration: top10_share, top40_share and top_holders_labeled tell one story", () => {
    const SUPPLY = 1_000_000_000;
    type Row = [string | null, string, string | null];
    /**
     * Facts whose one pool holds `poolPct`% of the supply live (null: composition unknown), with a top-holder list and
     * the info distribution's top 10 (null: no distribution, so the list grades top10_share).
     */
    const withPool = (poolPct: number | null, list: Row[], top10: string | null = "100") =>
      facts({
        token: { normalized_total_supply: String(SUPPLY) } as Partial<TokenAttributes>,
        pool: poolPct === null ? {} : { base_token_balance: String((SUPPLY * poolPct) / 100) },
        info: { holders: top10 === null ? undefined : { count: 100, distribution_percentage: { top_10: top10, "11_20": "0", "21_40": "0", rest: "0" } } },
        topHolders: holders(list),
      });
    const ids = (f: Facts) => computeSignals(f, "full").filter((x) => x.id === "top10_share" || x.id === "top40_share" || x.id === "top_holders_labeled");
    const wallets = (xs: string[]): Row[] => xs.map((x) => [null, x, null]);

    it("Kumar: a 'Pool Authority' label at 88% does not lower the fast grade; the detail says what the list shows", () => {
      const f = withPool(0, [["Pool Authority", "88.1181", null], [null, "11.5485", "4400"], [null, "0.166", null], [null, "0.166", null], [null, "0.0007", null]]);
      const fast = S.top10Share({ ...f, topHolders: null })!;
      expect(fast).toMatchObject({ severity: "danger", value: "100%" });
      const t10 = S.top10Share(f)!;
      // Same grade, value and headline as the fast signal: a full verdict holds the fast signals at their severity.
      expect(t10).toMatchObject({ severity: "danger", value: "100%", source: "tokens/{mint}/info", headline: fast.headline });
      expect(t10.detail).toBe(
        'The 10 largest wallets hold 100% of the supply. By CoinGecko\'s labelled holder list, 88% of the supply sits in its liquidity pools (largest: "Pool Authority", 88%); the 10 largest wallets outside them hold 12%.',
      );
      expect(S.listShare(f, 10)).toMatchObject({ pct: expect.closeTo(11.88, 1) });
      // The list only lowers the figure: said in top10_share's detail, not by another signal.
      expect(S.topHoldersLabeled(f)).toBeNull();
      // Without a distribution the list is all there is, and it grades.
      const listOnly = withPool(0, [["Pool Authority", "88.1181", null], [null, "11.5485", "4400"], [null, "0.166", null], [null, "0.166", null], [null, "0.0007", null]], null);
      const l10 = S.top10Share(listOnly)!;
      expect(l10).toMatchObject({ severity: "ok", value: "12%", source: "tokens/{mint}/top_holders" });
      expect(l10.detail).toBe("The 10 largest holders hold 100% of the supply; leaving out the 88% in its liquidity pools, the 10 largest wallets hold 12%.");
      expect(S.top40Share(listOnly)).toMatchObject({ severity: "ok", value: "12%", detail: "The 40 largest wallets outside pools and programs hold 12% of the supply." });
    });

    it("a lock holding most of the supply: the full verdict stays DANGER with a danger signal and a matching headline", () => {
      // 70% in the 10 largest wallets by the distribution; the list puts 60% of the supply in a Streamflow lock.
      const list: Row[] = [["Streamflow Token Lock", "60", null], ...wallets(["2", "1", "1", "1", "1", "1", "0.5", "0.5", "0.5", "0.5"])];
      const f = withPool(0, list, "70");
      const fast = buildVerdict({ facts: { ...f, topHolders: null }, depth: "fast", resolvedFrom: "token", asOf: "x" });
      expect(fast.verdict).toMatchObject({ level: "DANGER", headline: "Top 10 wallets hold 70% of supply" });
      const raw = buildVerdict({ facts: f, depth: "full", resolvedFrom: "token", asOf: "x" });
      const full = buildVerdict({ facts: f, depth: "full", resolvedFrom: "token", asOf: "x", fast: { level: fast.verdict.level, headline: fast.verdict.headline } });
      for (const v of [raw, full]) {
        expect(v.verdict).toMatchObject({ level: "DANGER", headline: "Top 10 wallets hold 70% of supply" });
        const t10 = v.signals.find((x) => x.id === "top10_share")!;
        expect(t10).toMatchObject({ severity: "danger", value: "70%" });
        expect(t10.detail).toBe(
          'The 10 largest wallets hold 70% of the supply. By CoinGecko\'s labelled holder list, 60% of the supply sits in burn, lock, vault or bridge addresses (largest: "Streamflow Token Lock", 60%); the 10 largest wallets outside them hold 9%.',
        );
        expect(v.signals.filter((x) => x.severity === "danger").map((x) => x.id)).toEqual(["top10_share"]);
      }
      expect(full.verdict.fastLevel).toBe("DANGER");
    });

    it("the list showing more concentration speaks through top_holders_labeled (FUNNY: 29% by the distribution, 32% by the list)", () => {
      const f = withPool(50, [["LP", "50", null], ...wallets(["5", "4", "4", "3", "3", "3", "3", "3", "2", "2", "1"])], "79");
      expect(S.top10Share(f)).toMatchObject({ severity: "ok", value: "29%" });
      expect(S.top10Share(f)!.detail).toBe("The 10 largest wallets hold 79% of the supply; leaving out the 50% in its liquidity pools, 29%. By CoinGecko's labelled holder list, 50% of the supply sits in its liquidity pools (largest: \"LP\", 50%); the 10 largest wallets outside them hold 32%.");
      const thl = S.topHoldersLabeled(f)!;
      expect(thl).toMatchObject({ severity: "warn", value: "32%", headline: "Top 10 private wallets hold 32% of supply" });
      expect(thl.detail).toBe("By CoinGecko's labelled holder list, the 10 largest wallets outside pools and programs hold 32% of the supply. The holder distribution, less live pools, gives 29%; the list names who holds what.");
      // Without the list (fast depth) there is no top_holders_labeled.
      expect(computeSignals({ ...f, topHolders: null }, "full").some((x) => x.id === "top_holders_labeled")).toBe(false);
    });

    it("STRN: a stale 'LP' label (49%) is left out only up to the pool's live share (23%), as at fast depth", () => {
      const list: Row[] = [["LP", "49.32", null], ...wallets(["5.80", "4.17", "3.00", "3.00", "2.54", "2.02", "2.01", "1.95", "1.95", "1.72"])];
      const f = withPool(23.39, list, "75.76");
      expect(S.top10Share(f)).toMatchObject({ severity: "danger", value: "52%" });
      expect(S.top10Share({ ...f, topHolders: null })).toMatchObject({ severity: "danger", value: "52%" });
      expect(S.top10Share(withPool(23.39, list, null))).toMatchObject({ severity: "danger", value: "52%" });
    });

    it("a pool drained to under 1% caps a stale 'LP' label as a pool at 1.1% does: no jump from danger to ok", () => {
      const list: Row[] = [["LP", "49", null], ...wallets(["5.8", "4.17", "3", "3", "2.54", "2.02", "2.01", "1.95", "1.95", "1.72"])];
      const at = (poolPct: number | null) => S.top10Share(withPool(poolPct, list, null))!;
      expect(at(1.1)).toMatchObject({ severity: "danger", value: "74%" });
      // 0.9% live: known composition, the label is stale; it was "ok 20%" when labels were trusted below 1%.
      expect(at(0.9)).toMatchObject({ severity: "danger", value: "75%" });
      expect(at(0)).toMatchObject({ severity: "danger", value: "75%" });
      // Composition unknown: the label is all there is.
      expect(at(null)).toMatchObject({ severity: "ok", value: "28%" });
      // A launchpad label is not a DEX pool: taken as labelled even with the DEX pools drained (Kumar).
      expect(S.top10Share(withPool(0.9, [["Pool Authority", "49", null], ...list.slice(1)], null))).toMatchObject({ severity: "ok", value: "28%" });
      // A pool holding more than CoinGecko's supply figure (CBUCKS, JOB) says nothing about the label: composition unknown.
      expect(S.poolShares(withPool(120, [], null))).toBeNull();
      const over = withPool(120, [["LP", "100.0", null]], "100");
      expect(S.top10Share(over)).toMatchObject({ severity: "danger", value: "100%" }); // the fast grade
      expect(S.top10Share(over)!.detail).toBe('The 10 largest wallets hold 100% of the supply. By CoinGecko\'s labelled holder list, 100% of the supply sits in its liquidity pools (largest: "LP", 100%); the 10 largest wallets outside them hold 0%.');
    });

    it("SAVIOUR: an unlabelled holder matching the live pool share (83.5% vs 84%) is the pool; nothing else to say", () => {
      const rest = wallets(["1.74", "1.59", "1.33", "1.25", "1.20", "1.01", "0.89", "0.62", "0.62", "0.38"]);
      const f = withPool(84, [[null, "83.55", null], ...rest], "93.8");
      expect(S.listShare(f, 10)).toMatchObject({ pct: expect.closeTo(10.63, 1) });
      const t10 = S.top10Share(f)!;
      expect(t10).toMatchObject({ severity: "ok", value: "9.8%" });
      // The list grades the same: nothing added.
      expect(t10.detail).toBe("The 10 largest wallets hold 94% of the supply; leaving out the 84% in its liquidity pools, 9.8%.");
      expect(ids(f).map((x) => x.id).sort()).toEqual(["top10_share", "top40_share"]);
      // List only: the matched holder is left out as the pool.
      expect(S.top10Share(withPool(84, [[null, "83.55", null], ...rest], null))!.detail).toMatch(/leaving out the 84% in its liquidity pools, the 10 largest wallets hold 11%/);
    });

    it("bonkcoin: shares adding up to 102% are 'holder data inconsistent' (info, said once), never '102% of the supply'", () => {
      const list = wallets(["89.31", "10.05", "0.41", "0.41", "0.41", "0.39", "0.32", "0.31", "0.31", "0.23"]);
      const full = withPool(0, list, "102.16");
      expect(ids(full)).toEqual([expect.objectContaining({ id: "top10_share", severity: "info", title: "Holder data inconsistent", value: null })]);
      expect(ids(full)[0]!.detail).toBe("CoinGecko's shares for the largest holders add up to 102% of the supply, more than all of it, so concentration is not judged from them.");
      // The list alone, inconsistent too.
      expect(ids(withPool(0, list, null))).toEqual([expect.objectContaining({ id: "top10_share", title: "Holder data inconsistent", source: "tokens/{mint}/top_holders" })]);
      // A consistent distribution with an inconsistent list: graded on the distribution, the list says nothing.
      const t10 = S.top10Share(withPool(0, list, "45"))!;
      expect(t10).toMatchObject({ severity: "warn", value: "45%", detail: "The 10 largest wallets hold 45% of the supply." });
      expect(S.topHoldersLabeled(withPool(0, list, "45"))).toBeNull();
      // Fast depth, from the info distribution alone.
      expect(S.top10Share(facts({ info: { holders: { count: 1, distribution_percentage: { top_10: "102.16", "11_20": "1.21", "21_40": "1.62", rest: "-4.99" } } } }))).toMatchObject({ severity: "info", title: "Holder data inconsistent" });
      // Rounding is not inconsistency; shares are never above 100%.
      expect(S.top10Share(facts({ info: { holders: { count: 1, distribution_percentage: { top_10: "100.3", "11_20": "0", "21_40": "0" } } } }))).toMatchObject({ severity: "danger", value: "100%" });
    });

    it("exchanges and treasuries count in top10_share; top_holders_labeled leaves them out", () => {
      const list: Row[] = [["Binance Hot Wallet", "20", null], ["Burn Address", "15", null], ...wallets(["8", "5", "4"])];
      // List only: graded on it.
      expect(S.top10Share(withPool(null, list, null))).toMatchObject({ severity: "warn", value: "37%", detail: expect.stringMatching(/leaving out the 15% held by programs \(burn, lock, vault or bridge addresses\), the 10 largest wallets hold 37%/) });
      // With the distribution (52%): graded on it, the list's lower figure in the detail.
      const f = withPool(null, list, "52");
      expect(S.top10Share(f)).toMatchObject({ severity: "danger", value: "52%" });
      expect(S.top10Share(f)!.detail).toBe('The 10 largest wallets hold 52% of the supply. By CoinGecko\'s labelled holder list, 15% of the supply sits in burn, lock, vault or bridge addresses (largest: "Burn Address", 15%); the 10 largest wallets outside them hold 37%.');
      expect(S.topHoldersLabeled(f)).toMatchObject({ severity: "ok", value: "17%", detail: "1 of the 10 largest wallets outside pools and programs is an exchange or treasury; leaving it out too, the 10 largest other wallets hold 17%." });
    });

    it("'Blockchain.com' and 'Squads Vault' are holders, not burn or lock programs; a team multisig is custody", () => {
      const f = withPool(null, [["Blockchain.com", "40", null], ["Squads Vault", "20", null], ...wallets(["3", "2", "1"])], null);
      const t10 = S.top10Share(f)!;
      // Was "ok 10%, leaving out the 60% held by programs".
      expect(t10).toMatchObject({ severity: "danger", value: "66%", detail: "The 10 largest wallets hold 66% of the supply." });
      expect(S.topHoldersLabeled(f)).toMatchObject({ value: "46%", detail: "1 of the 10 largest wallets outside pools and programs is an exchange or treasury; leaving it out too, the 10 largest other wallets hold 46%." });
    });

    it("a program outside the 10 largest holders changes nothing in their detail", () => {
      const list: Row[] = [...wallets(Array(14).fill("4")), ["Burn Address", "3", null]];
      const t10 = S.top10Share(withPool(null, list, null))!;
      // Was "leaving out the 3% held by programs (...), the 10 largest wallets hold 40%".
      expect(t10).toMatchObject({ value: "40%", detail: "The 10 largest wallets hold 40% of the supply." });
      expect(S.listShare(withPool(null, list, null), 10)).toMatchObject({ left: 0, leftKinds: { pools: false, programs: false }, largestLeft: null });
    });

    it("a pool-labelled holder of a token with a fake pool stays counted: its creator controls that pool", () => {
      const fake = { reserve_in_usd: "212000000", base_token_liquidity_usd: "212000000", quote_token_liquidity_usd: "0.5", base_token_balance: String(SUPPLY * 0.999) };
      const f = withPool(null, [["LP", "99.9", null], [null, "0.07", null]], null);
      const withFake = facts({ token: { normalized_total_supply: String(SUPPLY) } as Partial<TokenAttributes>, pool: fake, info: f.info, topHolders: f.topHolders });
      expect(withFake.pools[0]!.fake).toBe(true);
      expect(S.top10Share(withFake)).toMatchObject({ severity: "danger", value: "100%" });
      // Same list, real pools with unknown composition: the label is all there is.
      expect(S.top10Share(f)).toMatchObject({ severity: "ok", value: "0.07%" });
    });

    it("without a list (fast depth, or Analyst off) the info distribution less live pools is used, as before", () => {
      const f = withPool(54.14, [], "88.67");
      expect(S.top10Share({ ...f, topHolders: null })).toMatchObject({ value: "35%", detail: "The 10 largest wallets hold 89% of the supply; leaving out the 54% in its liquidity pools, 35%." });
    });
  });

  it("insider PnL: warn when a top-5 wallet is up 20x", () => {
    expect(sevOf(S.insiderPnl(facts({ topHolders: holders([[null, "5", "2500"], [null, "4", "10"]]) })))).toBe("warn");
    expect(sevOf(S.insiderPnl(facts({ topHolders: holders([[null, "5", "500"]]) })))).toBe("ok");
    expect(S.insiderPnl(facts({ topHolders: holders([[null, "5", null]]) }))).toBeNull();
  });

  it("early traders exited: info when 3+ of top 5 sold out", () => {
    const tr = (bals: Array<string | null>) => ({ data: { id: "x", type: "t", attributes: { traders: bals.map((b, i) => ({ address: `T${i}`, token_balance: b, total_buy_token_amount: "100", total_sell_token_amount: b === null ? "100" : "10" })) } } });
    expect(sevOf(S.earlyTradersExited(facts({ topTraders: tr(["0", "0", "0", "5", "5"]) })))).toBe("info");
    expect(sevOf(S.earlyTradersExited(facts({ topTraders: tr(["0", "5", "5", "5", "5"]) })))).toBe("ok");
    expect(sevOf(S.earlyTradersExited(facts({ topTraders: tr([null, null, null]) })))).toBe("info");
    // v1.4: each row's value counts what its title says: who cashed out, or who still holds.
    expect(S.earlyTradersExited(facts({ topTraders: tr(["0", "0", "0", "5", "5"]) }))).toMatchObject({ title: "Early traders cashed out", value: "3/5" });
    expect(S.earlyTradersExited(facts({ topTraders: tr(["0", "5", "5", "5", "5"]) }))).toMatchObject({
      title: "Top traders still holding",
      value: "4/5",
      detail: "4 of the 5 most profitable traders still hold the token.",
    });
  });

  it("large sells: warn when one sell exceeds 5% of liquidity in 24 h", () => {
    const trades = (rows: Array<[string, number, number]>) => ({ data: rows.map(([kind, usd, hAgo], i) => ({ id: `${i}`, type: "trade" as const, attributes: { kind: kind as "buy" | "sell", volume_in_usd: String(usd), tx_hash: `h${i}`, block_timestamp: new Date(NOW - hAgo * H).toISOString() } })) });
    // liquidity = max(main pool $200k, total $100k) = $200k -> threshold $10k
    expect(sevOf(S.largeSells(facts({ trades: trades([["sell", 12_000, 2]]) })))).toBe("warn");
    expect(sevOf(S.largeSells(facts({ trades: trades([["sell", 9_000, 2], ["buy", 50_000, 1]]) })))).toBe("ok");
    expect(sevOf(S.largeSells(facts({ trades: trades([["sell", 50_000, 30]]) })))).toBe("ok");
  });

  it("copy: one large sell is not 'each', a lock at 0% is 'none'", () => {
    const trades = (usds: number[]) => ({ data: usds.map((usd, i) => ({ id: `${i}`, type: "trade" as const, attributes: { kind: "sell" as const, volume_in_usd: String(usd), tx_hash: `h${i}`, block_timestamp: new Date(NOW - H).toISOString() } })) });
    expect(S.largeSells(facts({ trades: trades([12_000]) }))).toMatchObject({
      value: "1",
      detail: "1 sell in the last 24 hours exceeded 5% of the token's liquidity: $12k (6%).",
      headline: "1 large sell in 24h, up to 6% of liquidity",
    });
    expect(S.largeSells(facts({ trades: trades([12_000, 30_000]) }))!.detail).toBe(
      "2 sells in the last 24 hours each exceeded 5% of the token's liquidity; the largest was $30k (15%).",
    );
    const lp = (locked: string) =>
      S.lpUnlocked(facts({ pool: { pool_created_at: new Date(NOW - 2 * 24 * H).toISOString() }, poolDetail: { address: "x", locked_liquidity_percentage: locked } as PoolAttributes }))!;
    expect(lp("0")).toMatchObject({
      severity: "warn",
      title: "Liquidity not locked",
      value: "0%",
      detail: "None of the main pool's liquidity is locked or burned; all of it can be withdrawn at any time.",
      headline: "Pool liquidity is not locked",
    });
    expect(lp("0.001")).toMatchObject({ value: "0%", headline: "Pool liquidity is not locked" });
    expect(lp("12")).toMatchObject({ detail: "Only 12% of the main pool's liquidity is locked or burned; the rest can be withdrawn at any time.", headline: "Only 12% of pool liquidity is locked" });
  });

  it("v1.4 wording: pass titles never overclaim (liquidity, exit cost, top 40, pool age, drawdown)", () => {
    const liq = (usd: string) => S.liquidity(facts({ pool: { reserve_in_usd: usd, base_token_liquidity_usd: String(Number(usd) / 2), quote_token_liquidity_usd: String(Number(usd) / 2) } }))!;
    expect(liq("60000")).toMatchObject({ severity: "ok", title: "Fair liquidity", value: "$60k" });
    expect(liq("249000")).toMatchObject({ severity: "ok", title: "Fair liquidity" });
    expect(liq("250000")).toMatchObject({ severity: "ok", title: "Deep liquidity" });
    // Banded on the amount as shown: $249.6k reads "$250k", so it is deep; $249.4k reads "$249k".
    expect(liq("249600")).toMatchObject({ severity: "ok", title: "Deep liquidity", value: "$250k" });
    expect(liq("249400")).toMatchObject({ severity: "ok", title: "Fair liquidity", value: "$249k" });
    expect(liq("18400000")).toMatchObject({ severity: "ok", title: "Deep liquidity", value: "$18.4M" });
    // $1,000 into a $200k payout side is ~0.5%; into $40k ~2.4%.
    const exit = (quote: string) => S.exitCost(facts({ pool: { reserve_in_usd: String(2 * Number(quote)), base_token_liquidity_usd: quote, quote_token_liquidity_usd: quote } }))!;
    expect(exit("200000")).toMatchObject({ severity: "ok", title: "Cheap to exit" });
    expect(exit("40000")).toMatchObject({ severity: "ok", title: "Moderate exit cost" });
    expect(exit("15000")).toMatchObject({ severity: "warn", title: "Noticeable exit cost" });
    const top40 = (t10: string, rest: string) => S.top40Share(facts({ info: { holders: { count: 1000, distribution_percentage: { top_10: t10, "11_20": rest, "21_40": rest, rest: "0" } } } }))!;
    expect(top40("30", "10")).toMatchObject({ severity: "ok", title: "Supply spread beyond the top 40", value: "50%" });
    expect(top40("40", "10")).toMatchObject({ severity: "ok", title: "Top 40 hold most of the supply", value: "60%" });
    expect(top40("60", "15")).toMatchObject({ severity: "warn", title: "Supply held by a few dozen wallets" });
    const age = (h: number) => S.poolAge(facts({ pool: { pool_created_at: new Date(NOW - h * H).toISOString() } }))!;
    expect(age(25)).toMatchObject({ severity: "ok", title: "Pool under a week old" });
    expect(age(8 * 24)).toMatchObject({ severity: "ok", title: "Pool a few weeks old" });
    expect(age(31 * 24)).toMatchObject({ severity: "ok", title: "Established pool" });
    // Banded on the days as shown, so the title agrees with the value and the detail.
    expect(age(6.4 * 24)).toMatchObject({ title: "Pool under a week old", value: "6d", detail: "The main pool was created 6 days ago." });
    expect(age(6.6 * 24)).toMatchObject({ title: "Pool a few weeks old", value: "7d", detail: "The main pool was created 7 days ago." });
    expect(age(29.4 * 24)).toMatchObject({ title: "Pool a few weeks old", value: "29d" });
    expect(age(29.6 * 24)).toMatchObject({ title: "Established pool", value: "30d", detail: "The main pool was created 30 days ago." });
    expect(age(47)).toMatchObject({ title: "Pool under a week old", value: "47h" });
    const closes = (xs: number[]) => xs.map((c, i) => [1_800_000_000 + i * 3600, c] as [number, number]);
    const dd = (last: number) => S.drawdown(facts({ closes: closes([1, 100, 99, 98, 97, 96, last]) }))!;
    expect(dd(90)).toMatchObject({ severity: "ok", title: "Near its 7-day peak", value: "-10%" });
    expect(dd(70)).toMatchObject({ severity: "ok", title: "Below its 7-day peak", value: "-30%" });
    expect(dd(46)).toMatchObject({ severity: "ok", title: "Well below its 7-day peak", value: "-54%" });
    expect(dd(20)).toMatchObject({ severity: "warn", title: "Far below its peak" });
  });

  it("drawdown keeps its row next to price_crash (a -54% fall is not 'holding up')", () => {
    const closes = [1, 100, 99, 98, 97, 96, 46].map((c, i) => [1_800_000_000 + i * 3600, c] as [number, number]);
    const f = facts({ closes, pool: { pool_created_at: new Date(NOW - 3 * 24 * H).toISOString(), price_change_percentage: { m5: "0", h1: "-5", h6: "-20", h24: "-54" } } });
    const out = computeSignals(f, "full");
    expect(out.find((x) => x.id === "price_crash")).toMatchObject({ severity: "warn", value: "-54%" });
    expect(out.find((x) => x.id === "drawdown")).toMatchObject({ severity: "ok", title: "Well below its 7-day peak", value: "-54%" });
  });

  it("liquidity removed: >10% warn, >30% danger, drained pool still counted", () => {
    const ev = (rows: Array<[string, number]>) => ({ data: rows.map(([kind, usd], i) => ({ id: `${i}`, type: "liquidity_event" as const, attributes: { kind: kind as "add" | "remove", volume_in_usd: String(usd), tx_hash: `h${i}`, block_timestamp: new Date(NOW - H).toISOString() } })) });
    expect(sevOf(S.liquidityRemoved(facts({ liquidityEvents: ev([["remove", 10_000]]) })))).toBe("ok");
    expect(sevOf(S.liquidityRemoved(facts({ liquidityEvents: ev([["remove", 30_000]]) })))).toBe("warn");
    expect(sevOf(S.liquidityRemoved(facts({ liquidityEvents: ev([["remove", 100_000]]) })))).toBe("danger");
    expect(sevOf(S.liquidityRemoved(facts({ liquidityEvents: ev([["add", 100_000]]) })))).toBe("ok");
    expect(sevOf(S.liquidityRemoved(facts({ pool: { reserve_in_usd: "0" }, liquidityEvents: ev([["remove", 5_000]]) })))).toBe("danger");
  });

  it("liquidity removed: under $1k withdrawn is a note, never the headline (Kumar: '77% withdrawn' was $2.41)", () => {
    const ev = (usd: number) => ({ data: [{ id: "0", type: "liquidity_event" as const, attributes: { kind: "remove" as const, volume_in_usd: String(usd), tx_hash: "h", block_timestamp: new Date(NOW - H).toISOString() } }] });
    const nearlyEmpty = { reserve_in_usd: "0.73", base_token_liquidity_usd: "0.7", quote_token_liquidity_usd: "0.03" };
    const small = S.liquidityRemoved(facts({ pool: nearlyEmpty, liquidityEvents: ev(2.41) }))!;
    expect(small).toMatchObject({ severity: "info", title: "Small liquidity withdrawal", value: "77%", detail: "$2.41 of liquidity was withdrawn from the main pool in the last 24 hours, about 77% of it." });
    expect(sevOf(S.liquidityRemoved(facts({ pool: { reserve_in_usd: "100000" }, liquidityEvents: ev(999) })))).toBe("ok");
    expect(sevOf(S.liquidityRemoved(facts({ pool: { reserve_in_usd: "0" }, liquidityEvents: ev(1_000) })))).toBe("danger");
  });

  it("almost no liquidity (under $1k) heads the verdict before few_sellers; a few thousand still lets few_sellers speak", () => {
    const h24 = { h1: { buys: 5, sells: 5 }, h24: { buys: 7000, sells: 4000, buyers: 2144, sellers: 143 } };
    const kumar = facts({ pool: { reserve_in_usd: "0.12", base_token_liquidity_usd: "0.06", quote_token_liquidity_usd: "0.03", transactions: h24 } });
    const liq = S.liquidity(kumar)!;
    expect(liq).toMatchObject({ severity: "danger", title: "Almost no liquidity", value: "$0.06", headline: "Almost no liquidity: $0.06 left to sell into", headlineBefore: "few_sellers" });
    const signals = computeSignals(kumar, "fast");
    expect(signals.find((x) => x.id === "few_sellers")?.severity).toBe("danger");
    expect(headlineOf(signals, "DANGER")).toBe("Almost no liquidity: $0.06 left to sell into");
    // Not serialized.
    const v = buildVerdict({ facts: kumar, depth: "fast", resolvedFrom: "token", asOf: "x" });
    expect(v.verdict.headline).toBe("Almost no liquidity: $0.06 left to sell into");
    expect(v.signals.find((x) => x.id === "liquidity")).not.toHaveProperty("headlineBefore");
    // $5k: thin, but few_sellers keeps the headline as before.
    const thin = facts({ pool: { reserve_in_usd: "10000", base_token_liquidity_usd: "5000", quote_token_liquidity_usd: "5000", transactions: h24 } });
    expect(headlineOf(computeSignals(thin, "fast"), "DANGER")).toBe("2,144 buyers but only 143 sellers in 24h");
    // A bonding curve keeps its own headline.
    expect(S.liquidity(facts({ dex: "pump-fun", pool: { reserve_in_usd: "500", base_token_liquidity_usd: "490", quote_token_liquidity_usd: "10" } }))).toMatchObject({ title: "Thin liquidity", headline: "Still on a bonding curve" });
  });

  it("almost no liquidity at the edges: $0 is 'no liquidity left', and an amount just under $1k never reads as $1000", () => {
    const left = (usd: string) => S.liquidity(facts({ pool: { reserve_in_usd: usd, base_token_liquidity_usd: usd, quote_token_liquidity_usd: usd } }))!;
    // An emptied pool (JOSE, QRL): nothing left, not "$0 left".
    expect(left("0")).toMatchObject({ severity: "danger", title: "No liquidity left to sell into", value: "$0", headline: "No liquidity left to sell into", headlineBefore: "few_sellers" });
    expect(left("0.004")).toMatchObject({ value: "$0", headline: "No liquidity left to sell into" });
    // $999.60 rounds to "$1000" with usdShort: rounded down instead, value and headline alike.
    // ...and the detail says the same amount (it said "$1000" next to a "$999" value).
    expect(left("999.6")).toMatchObject({ value: "$999", headline: "Almost no liquidity: $999 left to sell into" });
    expect(left("999.6").detail).toMatch(/^The main pool holds \$999; /);
    expect(left("0.068").detail).toMatch(/^The main pool holds \$0\.06; /);
    expect(left("9.996")).toMatchObject({ value: "$9.99", headline: "Almost no liquidity: $9.99 left to sell into" });
    expect(left("0.068")).toMatchObject({ value: "$0.06", headline: "Almost no liquidity: $0.06 left to sell into" });
    expect(left("0.29")).toMatchObject({ value: "$0.29" }); // 0.29 * 100 is 28.999… in floating point
    // Spread over pools: the largest pool is never shown larger than the total ($999 vs "$1000").
    const pool = (address: string, usd: string) =>
      poolView(
        {
          attributes: { address, reserve_in_usd: usd, base_token_liquidity_usd: String(Number(usd) / 2), quote_token_liquidity_usd: String(Number(usd) / 2), pool_created_at: new Date(NOW - 400 * 24 * H).toISOString() },
          relationships: { base_token: { data: { id: `solana_${MINT}` } }, quote_token: { data: { id: "solana_So11111111111111111111111111111111111111112" } }, dex: { data: { id: "orca" } } },
        },
        MINT,
      );
    const tiny = facts({ token: { total_reserve_in_usd: "999.8" }, info: { coingecko_coin_id: "x", gt_verified: true } });
    const spreadTiny = { ...tiny, pools: [pool("b", "449.8"), pool("a", "400"), pool("c", "150")], mainPool: pool("b", "449.8") };
    expect(S.spreadLiquidityUsd(spreadTiny)).not.toBeNull();
    expect(S.liquidity(spreadTiny)!.detail).toBe("Its pools hold $999 in total; the largest one holds $449.");
    // $1,000 and up is graded as thin liquidity, as before.
    expect(left("1000")).toMatchObject({ title: "Thin liquidity", value: "$1k" });
  });

  it("drawdown at the 7-day peak says so instead of '0% below its peak, reached 0 minutes earlier'", () => {
    const closes = (xs: number[]) => xs.map((c, i) => [1_800_000_000 + i * 3600, c] as [number, number]);
    const at = S.drawdown(facts({ closes: closes([1, 5, 6, 7, 8, 9, 10]) }))!;
    expect(at).toMatchObject({ severity: "ok", title: "At its 7-day peak", value: "0%", detail: "The price is at its highest close of the last 7 days." });
    // Equal to an earlier peak: still at it.
    expect(S.drawdown(facts({ closes: closes([1, 10, 6, 7, 8, 9, 10]) }))!.detail).toBe("The price is at its highest close of the last 7 days.");
    expect(S.drawdown(facts({ closes: closes([1, 10, 9, 8, 7, 6, 5]) }))!.detail).toBe("The price is 50% below its peak of the last 7 days, reached 5 hours earlier.");
  });

  it("drawdown reads only the closes of the last 7 days: a thinly traded token's older candles are not its 7-day peak", () => {
    // Hourly candles exist only for hours with trades, so 168 of them can reach back weeks (timestamps are unix seconds).
    const at = (hoursAgo: number, c: number) => [Math.floor((NOW - hoursAgo * H) / 1000), c] as [number, number];
    // A peak of 100 three weeks ago, then eight closes around 10 within the week: at its 7-day peak, not "-90%".
    const old = [at(600, 50), at(520, 100), at(500, 90), at(480, 80)];
    const week = [at(150, 9), at(120, 9.5), at(90, 9), at(60, 9.2), at(30, 9.4), at(12, 9.6), at(5, 9.8), at(1, 10)];
    expect(S.drawdown(facts({ closes: [...old, ...week] }))).toMatchObject({ severity: "ok", title: "At its 7-day peak", value: "0%" });
    // Fewer than 6 closes left in the week: no row at all.
    expect(S.drawdown(facts({ closes: [...old, ...week.slice(-5)] }))).toBeNull();
    // Exactly 7 days back still counts.
    expect(S.drawdown(facts({ closes: [at(168, 1), at(100, 10), at(80, 9), at(60, 8), at(40, 7), at(20, 1)] }))).toMatchObject({ severity: "danger", value: "-90%" });
  });

  it("holders_trend pass: the title follows the change over the span as shown", () => {
    const chart = (pts: Array<[number, number]>) => ({ data: { id: "x", type: "t", attributes: { token_holders_list: pts.map(([h, c]) => [new Date(NOW - h * H).toISOString(), c] as [string, number]) } } });
    const trend = (pts: Array<[number, number]>) => S.holdersTrend(facts({ holdersChart: chart(pts) }))!;
    // -10% over the week (never 2% in a day): not "stable".
    expect(trend([[168, 1000], [24, 905], [0, 900]])).toMatchObject({ severity: "ok", title: "Holders slowly declining", value: "-10%", detail: "Holder count fell 10% over 7 days." });
    expect(trend([[168, 1000], [24, 985], [0, 980]])).toMatchObject({ severity: "ok", title: "Holders slowly declining", value: "-2%" });
    // A large fall earlier in the span that has flattened still passes on its last 24 hours, but it was not slow.
    expect(trend([[168, 1000], [24, 811], [0, 810]])).toMatchObject({ severity: "ok", title: "Holders slowly declining", value: "-19%" });
    expect(trend([[168, 1000], [24, 801], [0, 800]])).toMatchObject({ severity: "ok", title: "Holders declining", value: "-20%", detail: "Holder count fell 20% over 7 days." });
    expect(trend([[168, 1000], [24, 601], [0, 600]])).toMatchObject({ severity: "ok", title: "Holders declining", value: "-40%", detail: "Holder count fell 40% over 7 days." });
    expect(trend([[168, 1000], [24, 985], [0, 981]])).toMatchObject({ severity: "ok", title: "Holders stable", value: "-1.9%" });
    expect(trend([[168, 1000], [24, 996], [0, 995]])).toMatchObject({ severity: "ok", title: "Holders stable", value: "-0.5%", detail: "Holder count fell 0.5% over 7 days." });
    // +0.02% is not "growing".
    expect(trend([[168, 10000], [24, 10001], [0, 10002]])).toMatchObject({ severity: "ok", title: "Holders stable", value: "+0.02%", detail: "Holder count rose 0.02% over 7 days." });
    expect(trend([[168, 1000], [24, 1009], [0, 1010]])).toMatchObject({ severity: "ok", title: "Holders growing", value: "+1%" });
    expect(trend([[168, 1000], [24, 1100], [0, 1120]])).toMatchObject({ severity: "ok", title: "Holders growing", value: "+12%", detail: "Holder count rose 12% over 7 days." });
    // A change that would print as 0%: "unchanged", with no sign on the value.
    expect(trend([[168, 100000], [24, 100001], [0, 100003]])).toMatchObject({ severity: "ok", title: "Holders stable", value: "0%", detail: "Holder count was unchanged over 7 days." });
    expect(trend([[168, 100000], [24, 100001], [0, 99997]])).toMatchObject({ title: "Holders stable", value: "0%", detail: "Holder count was unchanged over 7 days." });
    expect(trend([[48, 500], [24, 500], [0, 500]])).toMatchObject({ title: "Holders stable", value: "0%", detail: "Holder count was unchanged over 2 days." });
  });
});

describe("combination rules", () => {
  const s = (id: string, severity: Severity) => ({ id, severity, title: id, detail: id, value: null, source: "x", headline: `${id} headline` }) as RichSignal;

  it("any danger -> DANGER", () => expect(levelOf([s("liquidity", "danger"), s("gt_score", "ok")], true)).toBe("DANGER"));
  it("two warns -> CAUTION", () => expect(levelOf([s("liquidity", "warn"), s("pool_age", "warn")], true)).toBe("CAUTION"));
  it("one warn -> NO_RED_FLAGS", () => expect(levelOf([s("liquidity", "warn"), s("gt_score", "info")], true)).toBe("NO_RED_FLAGS"));
  it("no pools -> UNKNOWN even with danger", () => expect(levelOf([s("mint_authority", "danger")], false)).toBe("UNKNOWN"));

  it("score stays inside the level band", () => {
    expect(scoreOf([s("a", "danger")], "DANGER")).toBeLessThanOrEqual(30);
    expect(scoreOf([s("a", "warn"), s("b", "warn")], "CAUTION")).toBeGreaterThanOrEqual(31);
    expect(scoreOf([s("a", "warn"), s("b", "warn")], "CAUTION")).toBeLessThanOrEqual(69);
    expect(scoreOf([], "NO_RED_FLAGS")).toBe(100);
    expect(scoreOf([], "UNKNOWN")).toBe(0);
  });

  it("headline is the heaviest signal by priority", () => {
    const sigs = [s("pool_age", "danger"), s("mint_authority", "danger"), s("liquidity", "warn")];
    expect(headlineOf(sigs, "DANGER")).toBe("mint_authority headline");
    expect(headlineOf([s("fdv_liquidity", "warn"), s("top10_share", "warn")], "CAUTION")).toBe("top10_share headline");
    expect(headlineOf([s("liquidity", "ok"), s("top10_share", "info"), s("mint_authority", "ok")], "NO_RED_FLAGS")).toBe("No red flags in 3 checks");
    expect(headlineOf([s("gt_score", "ok")], "NO_RED_FLAGS")).toBe("No red flags in 1 check");
    expect(headlineOf([], "NO_RED_FLAGS")).toBe("No red flags in the available data");
    expect(headlineOf([], "UNKNOWN")).toBe("No trading pools found for this token");
  });

  it("signals sort by severity then id", () => {
    const out = sortSignals([s("b", "ok"), s("z", "danger"), s("a", "ok"), s("c", "info"), s("y", "warn")]).map((x) => x.id);
    expect(out).toEqual(["z", "y", "c", "a", "b"]);
  });

  const coin = (categories: string[], rank: number | null = 100) => ({ id: "c", symbol: "c", name: "C", rank, categories, twitter: null, solanaMint: null });

  it("authority signals drop to info only for issuer-backed tokens (listed, verified, issuer category)", () => {
    const both = { mint_authority: "yes", freeze_authority: "yes", gt_verified: true, coingecko_coin_id: "usd-coin" };
    for (const cat of ["Stablecoins", "Liquid Staking Tokens", "Wrapped-Tokens", "Bridged-Tokens"]) {
      const issuer = computeSignals(facts({ info: both, coin: coin(["Solana Ecosystem", cat]) }), "fast");
      expect(issuer.find((x) => x.id === "mint_authority"), cat).toMatchObject({ severity: "info", why: expect.stringMatching(/stablecoins/) });
      expect(issuer.find((x) => x.id === "freeze_authority")!.severity).toBe("info");
    }
    for (const info of [{ gt_verified: true }, { coingecko_coin_id: "some-coin" }, {}]) {
      const out = computeSignals(facts({ info: { mint_authority: "yes", freeze_authority: "yes", ...info }, coin: coin(["Stablecoins"]) }), "fast");
      expect(out.find((x) => x.id === "mint_authority")!.severity, JSON.stringify(info)).toBe("danger");
      expect(out.find((x) => x.id === "freeze_authority")!.severity, JSON.stringify(info)).toBe("warn");
    }
  });

  it("an established, verified project token keeps mint authority as a warning, not explained as a stablecoin (SKR)", () => {
    const out = computeSignals(facts({ info: { mint_authority: "yes", gt_verified: true, coingecko_coin_id: "seeker" }, coin: coin(["Infrastructure", "Solana Ecosystem"], 312) }), "fast");
    const m = out.find((x) => x.id === "mint_authority")!;
    expect(m.severity).toBe("warn");
    expect(m.why).toMatch(/team/);
    expect(m.why).not.toMatch(/stablecoin|issuer/i);
  });

  it("v1.2: a listing makes a token established only with a month-old main pool or a top-1000 rank", () => {
    const listed = { coingecko_coin_id: "funny-money-2", gt_verified: true };
    const young = { pool_created_at: new Date(NOW - 8 * 24 * H).toISOString() };
    expect(S.isEstablished(facts({ info: listed, pool: young }))).toBe(false);
    expect(S.isEstablished(facts({ info: listed, pool: young, coin: coin([], 3640) }))).toBe(false);
    expect(S.isEstablished(facts({ info: listed, pool: young, coin: coin([], 312) }))).toBe(true);
    expect(S.isEstablished(facts({ info: listed }))).toBe(true); // default pool: 30 days old
    expect(S.needsCoin(facts({ info: listed, pool: young }))).toBe(true);
    expect(S.needsCoin(facts({ info: listed }))).toBe(false);
    expect(S.needsCoin(facts({ info: { ...listed, mint_authority: "yes" } }))).toBe(true);
  });

  it("established tokens: concentration and FDV/liquidity become info with a why; scam patterns are never capped", () => {
    const established = [
      { info: { gt_verified: true } },
      { info: { coingecko_coin_id: "x" } },
      // contract v1.1: main pool older than 180 days with at least $1M
      { pool: { pool_created_at: new Date(NOW - 200 * 24 * H).toISOString(), reserve_in_usd: "1500000" } },
    ];
    for (const o of established) {
      const f = facts({
        ...o,
        token: { fdv_usd: "900000000" },
        info: { ...o.info, is_honeypot: "yes", developer_holding_percentage: "30", holders: { distribution_percentage: { top_10: "80" } } },
      });
      const out = computeSignals(f, "fast");
      const by = (id: string) => out.find((x) => x.id === id)!;
      expect(by("top10_share"), JSON.stringify(o)).toMatchObject({ severity: "info", why: expect.stringMatching(/exchanges, treasuries/) });
      expect(by("fdv_liquidity")).toMatchObject({ severity: "info", why: expect.stringMatching(/centralized exchanges/) });
      expect(by("honeypot").severity).toBe("danger");
      expect(by("dev_share").severity).toBe("danger");
    }
    // Old but shallow, or deep but young: not established.
    for (const pool of [
      { pool_created_at: new Date(NOW - 200 * 24 * H).toISOString(), reserve_in_usd: "900000" },
      { pool_created_at: new Date(NOW - 100 * 24 * H).toISOString(), reserve_in_usd: "5000000" },
    ]) {
      const out = computeSignals(facts({ pool, info: { holders: { distribution_percentage: { top_10: "80" } } } }), "fast");
      expect(out.find((x) => x.id === "top10_share")!.severity).toBe("danger");
    }
  });

  it("established token with liquidity spread over many pools: graded on the total, exit cost capped at warn", () => {
    // Main pool $7k (SOL side $3.3k), $117k across all pools: like DRIFT, whose real $1,000 sell cost ~6.7% on Jupiter.
    const thin = { reserve_in_usd: "7000", base_token_liquidity_usd: "3700", quote_token_liquidity_usd: "3300" };
    const listed = computeSignals(facts({ pool: thin, token: { total_reserve_in_usd: "117000" }, info: { coingecko_coin_id: "drift-protocol" } }), "fast");
    expect(listed.find((x) => x.id === "liquidity")).toMatchObject({ severity: "ok", detail: expect.stringMatching(/\$117k in total/) });
    expect(listed.find((x) => x.id === "exit_cost")).toMatchObject({ severity: "warn", why: expect.stringMatching(/upper bound/) });
    // Unlisted: the total may include fake-reserve pools, so the main pool decides.
    const unlisted = computeSignals(facts({ pool: thin, token: { total_reserve_in_usd: "117000" } }), "fast");
    expect(unlisted.find((x) => x.id === "liquidity")!.severity).toBe("danger");
    expect(unlisted.find((x) => x.id === "exit_cost")!.severity).toBe("danger");
    // Listed but the main pool is nearly all of it: no excuse, still danger.
    const single = computeSignals(facts({ pool: thin, token: { total_reserve_in_usd: "9000" }, info: { coingecko_coin_id: "x" } }), "fast");
    expect(single.find((x) => x.id === "liquidity")!.severity).toBe("danger");
    expect(single.find((x) => x.id === "exit_cost")!.severity).toBe("danger");
  });

  it("spread liquidity: market.liquidityUsd is the spread total, so the tile and the liquidity signal agree", () => {
    // Like BONK on 2026-12-10: largest pool $185k (SOL side $56k), $1.31M across all its pools.
    const main = { reserve_in_usd: "185154", base_token_liquidity_usd: "129358", quote_token_liquidity_usd: "55796", pool_created_at: new Date(NOW - 200 * 24 * H).toISOString() };
    const f = facts({ pool: main, token: { total_reserve_in_usd: "1312576" }, info: { coingecko_coin_id: "bonk" } });
    // The listed pool claims $73.6k beyond what it can pay out; that part of the total is left out.
    const spread = S.spreadLiquidityUsd(f)!;
    expect(Math.round(spread)).toBe(1312576 - (185154 - 2 * 55796));
    const v = buildVerdict({ facts: f, depth: "fast", resolvedFrom: "token", asOf: "x" });
    expect(v.market.liquidityUsd).toBe(String(Math.round(spread)));
    expect(v.signals.find((x) => x.id === "liquidity")).toMatchObject({ severity: "ok", value: "$1.2M", detail: "Its pools hold $1.2M in total; the largest one holds $112k." });
    // A fake pool's claim inside the total is left out too; one CoinGecko already left out is not subtracted twice.
    const fake = poolView(
      {
        attributes: { address: "fake", reserve_in_usd: "500000", base_token_liquidity_usd: "499990", quote_token_liquidity_usd: "10" },
        relationships: { base_token: { data: { id: `solana_${MINT}` } }, quote_token: { data: { id: "solana_So11111111111111111111111111111111111111112" } }, dex: { data: { id: "orca" } } },
      },
      MINT,
    );
    expect(S.spreadLiquidityUsd({ ...f, pools: [f.mainPool!, fake] })).toBeCloseTo(spread - (500000 - 20), 0);
    expect(S.spreadLiquidityUsd({ ...f, pools: [f.mainPool!, fake], token: { ...f.token, total_reserve_in_usd: "400000" } })).toBeCloseTo(400000 - (185154 - 2 * 55796), 0);
  });

  it("wording: few sellers, trade balance and counts with thousands separators", () => {
    const h24 = (buyers: number, sellers: number) => ({ transactions: { h1: { buys: 50, sells: 50 }, h24: { buys: 5000, sells: 4000, buyers, sellers } } });
    // v1.4: the value is the counts the detail names (sellers/buyers), not a bare ratio.
    expect(S.fewSellers(facts({ pool: h24(2144, 143) }))).toMatchObject({
      severity: "danger",
      title: "Few sellers",
      value: "143/2,144",
      detail: "2,144 wallets bought in its main pool in 24 hours, only 143 sold.",
      headline: "2,144 buyers but only 143 sellers in 24h",
      why: S.WHY.few_sellers,
    });
    expect(S.fewSellers(facts({ pool: h24(150, 1) }))!.headline).toBe("150 buyers but only 1 seller in 24h");
    // The warn band (0.2 to 0.35 sellers per buyer) states the counts without "only" or "few", with its own why.
    expect(S.fewSellers(facts({ pool: h24(1000, 260) }))).toMatchObject({
      severity: "warn",
      title: "Fewer sellers than buyers",
      value: "260/1,000",
      detail: "1,000 wallets bought in its main pool in 24 hours, 260 sold.",
      headline: "260 sellers for 1,000 buyers in 24h",
      why: "Far more wallets buying than selling can mean selling is restricted; it is also common in a token's first hours.",
    });
    expect(sevOf(S.fewSellers(facts({ pool: h24(1000, 199) })))).toBe("danger");
    expect(sevOf(S.fewSellers(facts({ pool: h24(1000, 200) })))).toBe("warn");
    expect(sevOf(S.fewSellers(facts({ pool: h24(1000, 349) })))).toBe("warn");
    expect(sevOf(S.fewSellers(facts({ pool: h24(1000, 350) })))).toBe("ok");
    expect(S.fewSellers(facts({ pool: h24(994, 849) }))).toMatchObject({ severity: "ok", value: "849/994", detail: "994 wallets bought and 849 sold in its main pool in 24 hours." });
    // Counted in another pool than the main one: say which.
    const f = facts({ pool: h24(120, 100) });
    const busy = poolView(
      {
        attributes: { address: "busy", reserve_in_usd: "1000", base_token_liquidity_usd: "500", quote_token_liquidity_usd: "500", transactions: { h24: { buyers: 997, sellers: 837 } } },
        relationships: { base_token: { data: { id: `solana_${MINT}` } }, quote_token: { data: { id: "solana_So11111111111111111111111111111111111111112" } }, dex: { data: { id: "orca" } } },
      },
      MINT,
    );
    expect(S.fewSellers({ ...f, pools: [f.mainPool!, busy] })!.detail).toBe("997 wallets bought and 837 sold in its most active pool (Orca) in 24 hours.");
    // Another pool on the main pool's own DEX: "its most active pool (Raydium)" would read as the main pool.
    const raydium = (buyers: number, sellers: number) =>
      poolView(
        {
          attributes: { address: "busy2", reserve_in_usd: "1000", base_token_liquidity_usd: "500", quote_token_liquidity_usd: "500", transactions: { h24: { buyers, sellers } } },
          relationships: { base_token: { data: { id: `solana_${MINT}` } }, quote_token: { data: { id: "solana_So11111111111111111111111111111111111111112" } }, dex: { data: { id: "raydium" } } },
        },
        MINT,
      );
    expect(S.fewSellers({ ...f, pools: [f.mainPool!, raydium(997, 837)] })).toMatchObject({
      value: "837/997",
      detail: "997 wallets bought and 837 sold in another Raydium pool, where most wallets buy, in 24 hours.",
    });
    expect(S.fewSellers({ ...f, pools: [f.mainPool!, raydium(1970, 25)] })).toMatchObject({
      severity: "danger",
      value: "25/1,970",
      detail: "1,970 wallets bought in another Raydium pool, where most wallets buy, in 24 hours, only 25 sold.",
    });
    expect(S.dexName("meteora-damm-v2")).toBe("Meteora DAMM v2");
    expect(S.dexName("some-new-dex")).toBe("Some New Dex");

    const h1 = (buys: number, sells: number) => facts({ pool: { transactions: { h1: { buys, sells }, h24: { buys: 10, sells: 10 } } } });
    // v1.4: the value is the ratio the text names ("34 to 1" -> "34x"), never the inverse ("0x").
    expect(S.sellPressure(h1(50, 10))).toMatchObject({ severity: "ok", title: "More buys than sells", value: "5x", detail: "Buys outnumbered sells 5 to 1 in the last hour (50 buys, 10 sells)." });
    expect(S.sellPressure(h1(340, 10))).toMatchObject({ severity: "ok", value: "34x", detail: "Buys outnumbered sells 34 to 1 in the last hour (340 buys, 10 sells)." });
    expect(S.sellPressure(h1(20, 21))).toMatchObject({ severity: "ok", title: "Balanced trading", value: "even", detail: "Buys and sells were about even in the last hour (20 buys, 21 sells)." });
    expect(S.sellPressure(h1(10, 30))).toMatchObject({ severity: "warn", value: "3x", detail: "Sells outnumbered buys 3 to 1 in the last hour (10 buys, 30 sells).", headline: "Sells outpace buys 3x in the last hour" });
    expect(S.sellPressure(h1(40, 100))).toMatchObject({ value: "2.5x", detail: "Sells outnumbered buys 2.5 to 1 in the last hour (40 buys, 100 sells)." });
    expect(S.sellPressure(h1(1200, 0))).toMatchObject({ value: "no sells", detail: "1,200 buys and no sells in the last hour." });
    expect(S.sellPressure(h1(0, 45))).toMatchObject({ severity: "warn", value: "no buys", headline: "45 sells and no buys in the last hour" });
    // v1.4: the counts come from the main pool, and the value is buys per wallet as a count, not a bare ratio.
    // From 1,000 buying wallets the text drops "only" and the "handful of wallets" why.
    expect(S.uniqueBuyers(facts({ pool: { transactions: { h24: { buys: 12500, buyers: 1100 } } } }))).toMatchObject({
      severity: "warn",
      title: "Many buys per wallet",
      value: "11/wallet",
      detail: "In its main pool, 12,500 buys in 24 hours came from 1,100 wallets, a sign of bot or wash trading.",
      headline: "12,500 buys came from 1,100 wallets",
      why: "Wallets that each buy many times are usually bots, and their trades can inflate the volume.",
    });
    expect(S.uniqueBuyers(facts({ pool: { transactions: { h24: { buys: 27164, buyers: 567 } } } }))).toMatchObject({
      severity: "warn",
      title: "Many buys per wallet",
      value: "48/wallet",
      detail: "In its main pool, 27,164 buys in 24 hours came from only 567 wallets, a sign of bot or wash trading.",
      headline: "27,164 buys came from only 567 wallets",
      why: S.WHY.unique_buyers,
    });
    expect(S.uniqueBuyers(facts({ pool: { transactions: { h24: { buys: 500, buyers: 1 } } } }))).toMatchObject({
      value: "500/wallet",
      detail: "In its main pool, 500 buys in 24 hours came from only 1 wallet, a sign of bot or wash trading.",
      headline: "500 buys came from only 1 wallet",
    });
    expect(S.uniqueBuyers(facts({ pool: { transactions: { h24: { buys: 120000, buyers: 100 } } } }))!.value).toBe("1,200/wallet");
    // No wallet reported: no number rather than "Infinity/wallet".
    expect(S.uniqueBuyers(facts({ pool: { transactions: { h24: { buys: 500, buyers: 0 } } } }))).toMatchObject({ severity: "warn", value: null });
  });

  it("unique_buyers: neutral words for established and issuer-backed tokens (SKR, WIF), still a note", () => {
    const pool = { transactions: { h24: { buys: 12500, buyers: 1100 } } } as Partial<PoolAttributes>;
    const listed = { coingecko_coin_id: "x", gt_verified: true };
    const s = computeSignals(facts({ pool, info: listed }), "fast").find((x) => x.id === "unique_buyers")!;
    expect(s).toMatchObject({ severity: "info", title: "Many buys per wallet", value: "11/wallet", detail: "In its main pool, the 12,500 buys in 24 hours came from 1,100 wallets; aggregators and bots route many trades." });
    expect(s.detail).not.toMatch(/wash/);
    // Issuer-backed but young (no established pool): neutral too, and only a note.
    const young = { pool_created_at: new Date(NOW - 5 * 24 * H).toISOString(), ...pool };
    const coin = { id: "x", symbol: "x", name: "X", rank: null, categories: ["Stablecoins"], twitter: null, solanaMint: null };
    expect(computeSignals(facts({ pool: young, info: listed, coin }), "fast").find((x) => x.id === "unique_buyers")).toMatchObject({ severity: "info", title: "Many buys per wallet" });
  });

  it("copy: price_spike has one sign, insider_pnl agrees in number, fake_liquidity names the DEX, exit_cost never says 0%", () => {
    const spike = S.priceSpike(facts({ pool: { pool_created_at: new Date(NOW - 5 * H).toISOString(), price_change_percentage: { h24: "2826.4" } } }))!;
    expect(spike).toMatchObject({ value: "+2,826%", detail: "The price rose 2,826% in 24 hours.", headline: "Price +2,826% in 24 hours" });
    // The headline quotes the value exactly: the app finds the headline's signal by it.
    expect(spike.headline).toContain(spike.value!);
    const pnl = (xs: Array<string | null>) =>
      S.insiderPnl(facts({ topHolders: { data: { id: "x", type: "t", attributes: { holders: xs.map((p, i) => ({ rank: i + 1, address: `A${i}`, label: null, percentage: "5", unrealized_pnl_percentage: p })) } } } }))!;
    // v1.4: 45x is the largest gain, so "about 45x", never "45x or more" or "45x+".
    expect(pnl(["4400", "10", "10", "10", "10"])).toMatchObject({ detail: "1 of the 5 largest wallets is up about 45x and could sell into buyers.", headline: "1 of the top 5 wallets is up 45x on paper" });
    expect(pnl(["4400", "2500", "10", "10", "10"])).toMatchObject({
      value: "2/5",
      detail: "2 of the 5 largest wallets are up 20x or more (the most, 45x) and could sell into buyers.",
      headline: "2 of the top 5 wallets are up 20x or more on paper",
    });
    // The most rounds to the line itself: "(the most, 20x)" would only repeat it.
    expect(pnl(["1940", "1900", "10", "10", "10"]).detail).toBe("2 of the 5 largest wallets are up 20x or more and could sell into buyers.");
    expect(pnl(["10", "10", "10"]).detail).toBe("None of the 3 largest wallets is up 20x or more.");
    const fake = facts({ dex: "orca", pool: { reserve_in_usd: "212000000", base_token_liquidity_usd: "212000000", quote_token_liquidity_usd: "0.5" } });
    expect(S.fakeLiquidity(fake)?.detail).toMatch(/^A pool on Orca claims \$212M of reserve/);
    const deep = S.exitCost(facts({ pool: { reserve_in_usd: "2000000000", base_token_liquidity_usd: "1000000000", quote_token_liquidity_usd: "1000000000" } }))!;
    expect(deep).toMatchObject({ severity: "ok", value: "<0.01%", detail: "Selling $100 would cost under 0.01% in price impact, $1,000 under 0.01%." });
    expect(S.exitCost(facts({ pool: { quote_token_liquidity_usd: "15000" } }))!.detail).toMatch(/^Selling \$100 would cost about 0\.\d+% in price impact, \$1,000 about 6\.\d%\.$/);
  });

  it("every signal carries a why without forbidden words", () => {
    const f = facts({ dex: "pump-fun", info: { mint_authority: "yes", launchpad_details: { completed: false, graduation_percentage: 10 } }, pool: { transactions: { h1: { buys: 5, sells: 30 }, h24: { buys: 1000, buyers: 10 } } } });
    const out = computeSignals(f, "full");
    expect(out.find((x) => x.id === "bonding_curve")).toBeDefined();
    expect(out.length).toBeGreaterThan(8);
    for (const x of out) {
      expect(x.why, x.id).toMatch(/\w/);
      expect(x.why, x.id).not.toMatch(/\b(safe|guarantee)/i);
    }
    for (const w of Object.values(S.WHY)) expect(w).not.toMatch(/\b(safe|guarantee)/i);
  });

  it("a throwing signal costs one signal, not the verdict", () => {
    const f = facts();
    (f.info as any).holders = { get distribution_percentage() { throw new Error("boom"); } };
    const out = computeSignals(f, "fast");
    expect(out.find((x) => x.id === "top10_share")).toBeUndefined();
    expect(out.find((x) => x.id === "liquidity")).toBeDefined();
  });

  it("token without pools -> UNKNOWN with the 'No pools' signal and 30 s TTL", () => {
    const v = buildVerdict({ facts: facts({ noPools: true }), depth: "fast", resolvedFrom: "token", asOf: "2026-12-08T20:45:00Z" });
    expect(v.verdict.level).toBe("UNKNOWN");
    expect(v.market.mainPool).toBeNull();
    expect(v.cacheTtlSec).toBe(30);
    expect(v.signals.find((x) => x.id === "liquidity")).toMatchObject({ severity: "info", title: "No pools" });
  });
});

describe("main pool selection on real data", () => {
  it("USDC's fake-reserve pools are all anomalous", () => {
    const t = fixture("usdc", "token");
    const pools = t.included.filter((p: any) => p.type === "pool").map((p: any) => poolView(p, MINTS.usdc));
    expect(pools.every((p: any) => p.anomalous)).toBe(true);
    expect(mainPoolOf(pools)).toBeNull();
  });

  it("bonding-curve pools are never anomalous even though lopsided", () => {
    const t = fixture("pump_fresh", "token");
    const p = poolView(t.included[0], MINTS.pump_fresh);
    expect(p.dex).toBe("pump-fun");
    expect(p.anomalous).toBe(false);
  });

  it("picks the deepest pool, not the first listed", () => {
    const t = fixture("bonk", "token");
    const pools = t.included.filter((p: any) => p.type === "pool").map((p: any) => poolView(p, MINTS.bonk));
    expect(mainPoolOf(pools)!.dex).toBe("meteora");
  });
});

describe("v1.1 young tokens", () => {
  const s = (id: string, severity: Severity) => ({ id, severity, title: id, detail: id, value: null, source: "x", headline: `${id} headline` }) as RichSignal;
  const young = facts({ pool: { pool_created_at: new Date(NOW - 10 * H).toISOString() } });

  it("a young pool of a not-established token is never NO_RED_FLAGS", () => {
    expect(youngPoolFloor("NO_RED_FLAGS", [s("pool_age", "warn"), s("gt_score", "ok")], young)).toBe("CAUTION");
  });
  it("an old pool keeps NO_RED_FLAGS", () => {
    expect(youngPoolFloor("NO_RED_FLAGS", [s("pool_age", "ok")], young)).toBe("NO_RED_FLAGS");
  });
  it("established tokens keep NO_RED_FLAGS; a listing alone no longer makes a 10-hour-old token established", () => {
    const young10h = { pool_created_at: new Date(NOW - 10 * H).toISOString() };
    const ranked = facts({ info: { coingecko_coin_id: "x", gt_verified: true }, pool: young10h, coin: { id: "x", symbol: "x", name: "X", rank: 42, categories: [], twitter: null, solanaMint: null } });
    expect(youngPoolFloor("NO_RED_FLAGS", [s("pool_age", "warn")], ranked)).toBe("NO_RED_FLAGS");
    const listedOnly = facts({ info: { coingecko_coin_id: "x", gt_verified: true }, pool: young10h });
    expect(youngPoolFloor("NO_RED_FLAGS", [s("pool_age", "warn")], listedOnly)).toBe("CAUTION");
  });
  it("never lowers DANGER", () => {
    expect(youngPoolFloor("DANGER", [s("pool_age", "warn")], young)).toBe("DANGER");
  });

  it("v1.4: a day-old pool with a price_spike is at least CAUTION, not NO_RED_FLAGS with 'Established pool'", () => {
    const day = facts({ pool: { pool_created_at: new Date(NOW - 25 * H).toISOString() } });
    expect(youngPoolFloor("NO_RED_FLAGS", [s("pool_age", "ok"), s("price_spike", "warn")], day)).toBe("CAUTION");
    expect(youngPoolFloor("NO_RED_FLAGS", [s("pool_age", "ok")], day)).toBe("NO_RED_FLAGS");
    // Established tokens: price_spike does not fire, and the floor does not apply either.
    const ranked = facts({ info: { coingecko_coin_id: "x", gt_verified: true }, pool: { pool_created_at: new Date(NOW - 25 * H).toISOString() }, coin: { id: "x", symbol: "x", name: "X", rank: 42, categories: [], twitter: null, solanaMint: null } });
    expect(youngPoolFloor("NO_RED_FLAGS", [s("pool_age", "ok"), s("price_spike", "warn")], ranked)).toBe("NO_RED_FLAGS");
    // End to end: a 25 h pool up 456% with nothing else wrong.
    const pump = facts({ pool: { pool_created_at: new Date(NOW - 25 * H).toISOString(), price_change_percentage: { m5: "0", h1: "0", h6: "0", h24: "456" } as any } });
    const signals = computeSignals(pump, "fast");
    expect(signals.find((x) => x.id === "pool_age")).toMatchObject({ severity: "ok", title: "Pool under a week old" });
    expect(signals.find((x) => x.id === "price_spike")).toMatchObject({ severity: "warn", value: "+456%" });
    expect(signals.filter((x) => x.severity === "warn" || x.severity === "danger").map((x) => x.id)).toEqual(["price_spike"]);
    const v = buildVerdict({ facts: pump, depth: "fast", resolvedFrom: "token", asOf: "x" });
    expect(v.verdict).toMatchObject({ level: "CAUTION", headline: "Price +456% in 24 hours" });
  });

  it("price spike: warns from +300% in 24h on not-established tokens", () => {
    const spike = (h24: string, info: Partial<InfoAttrs> | null = null) =>
      sevOf(S.priceSpike(facts({ info, pool: { price_change_percentage: { m5: "0", h1: "0", h6: "0", h24 } as any } })));
    expect(spike("2359.68")).toBe("warn");
    expect(spike("299")).toBeNull();
    expect(spike("-80")).toBeNull();
    expect(spike("2359.68", { coingecko_coin_id: "x", gt_verified: true })).toBeNull();
  });
  it("price spike carries a why", () => {
    const sig = S.priceSpike(facts({ pool: { price_change_percentage: { m5: "0", h1: "0", h6: "0", h24: "500" } as any } }));
    expect(sig?.title).toBe("Price spike");
    expect(S.WHY.price_spike).toMatch(/late buyers/);
  });
});

describe("v1.4 borrowed_name", () => {
  const BONK = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263";
  const days = (d: number) => new Date(NOW - d * 24 * H).toISOString();
  const coin = (rank: number | null, categories: string[] = []) => ({ id: "c", symbol: "c", name: "C", rank, categories, twitter: null, solanaMint: null });

  it("matches a famous name or ticker as whole words, or equal once spaces are dropped", () => {
    expect(famousBorrowed(MINT, "Bonk Level Saviour", "SAVIOUR")).toMatchObject({ famous: { symbol: "BONK" }, term: "bonk" });
    expect(famousBorrowed(MINT, "Bonk 2.0", "BONK2.0")?.famous.symbol).toBe("BONK");
    expect(famousBorrowed(MINT, "Kitten Wif Hat", "KWIF")?.famous.symbol).toBe("WIF");
    expect(famousBorrowed(MINT, "Dog Wif Hat", "DWH")).toMatchObject({ famous: { symbol: "WIF" }, term: "wif" });
    expect(famousBorrowed(MINT, "DogWifHat", "DWH")).toMatchObject({ famous: { symbol: "WIF" }, term: "dogwifhat" });
    expect(famousBorrowed(MINT, "Something", "$WIF")?.famous.symbol).toBe("WIF");
    expect(famousBorrowed(MINT, "Moo Deng 2", "MD2")?.famous.symbol).toBe("MOODENG");
    expect(famousBorrowed(MINT, "Pudgy Penguins Classic", "PPC")?.famous.symbol).toBe("PENGU");
    // Compound words are other names: BonkEarn, Bonkey, Jupyter.
    expect(famousBorrowed(MINT, "BonkEarn", "BERN")).toBeNull();
    expect(famousBorrowed(MINT, "Bonkey", "BONKEY")).toBeNull();
    expect(famousBorrowed(MINT, "Jupyter", "JPY")).toBeNull();
    // The famous tokens themselves, even when their name contains another famous term.
    expect(famousBorrowed(BONK, "Bonk", "Bonk")).toBeNull();
    expect(famousBorrowed("FUAfBo2jgks6gB4Z4LfZkqSZgzNucisEHqnNebaRxM1P", "Official Melania Meme", "MELANIA")).toBeNull();
    expect(words("BONK2.0 ($wif)")).toEqual(["bonk", "2", "0", "wif"]);
  });

  it("sees through look-alike letters, invisible characters, combining marks and digit swaps", () => {
    const sym = (name: string, symbol: string) => famousBorrowed(MINT, name, symbol)?.famous.symbol ?? null;
    expect(sym("BОNK", "BОNK")).toBe("BONK"); // Cyrillic О
    expect(sym("ΒΟNK", "ΒΟNK")).toBe("BONK"); // Greek Β and Ο
    expect(sym("BO​NK Inu", "BONKINU")).toBe("BONK"); // zero-width space
    expect(sym("B́ONK Inu", "BINU")).toBe("BONK"); // combining acute accent
    expect(sym("B0NK", "B0NK")).toBe("BONK");
    expect(sym("Wif Classic", "W1F")).toBe("WIF");
    expect(sym("Something", "W1F")).toBe("WIF");
    expect(sym("USD Сoin", "USDС")).toBe("USDC"); // Cyrillic С
    // Unchanged: digits inside terms and after a name, and compound names stay non-matches.
    expect(sym("ai16z fan", "AIF")).toBe("AI16Z");
    expect(sym("Bonk 2.0", "BONK2.0")).toBe("BONK");
    expect(sym("Bonk Zero", "BONK0")).toBe("BONK");
    expect(sym("Bonkey", "BONKEY")).toBeNull();
    expect(sym("BonkEarn", "BERN")).toBeNull();
    expect(sym("Bonko", "BONKO")).toBeNull();
    expect(sym("B0nko", "B0NKO")).toBeNull();
    expect(sym("вонк", "вонк")).toBeNull();
    expect(sym("Мир", "МИР")).toBeNull();
  });

  it("FAMOUS lists unique mints and lowercase terms", () => {
    expect(new Set(FAMOUS.map((t) => t.mint)).size).toBe(FAMOUS.length);
    for (const t of FAMOUS) for (const term of t.terms) expect(term).toBe(term.toLowerCase());
  });

  it("warns on a young or thin copycat, notes an older deep one, stays silent for well-established or issuer-backed tokens", () => {
    const named = { name: "Bonk Level Saviour", symbol: "SAVIOUR" };
    // Young pump.fun-style copycat: warn, with a headline that names the real token.
    const young = S.borrowedName(facts({ token: named, pool: { pool_created_at: days(2) } }));
    expect(young).toMatchObject({ id: "borrowed_name", severity: "warn", value: "BONK", source: "tokens/{mint}", headline: "Uses Bonk's name, but it is not BONK" });
    expect(young!.detail).toMatch(/uses "bonk" from Bonk \(BONK\), but it is a different token: BONK's contract is DezX…B263\. .*while it is new/);
    // Old but thin (like Kitten Wif Hat, $45k): warn, even when CoinGecko lists it.
    const thin = { reserve_in_usd: "45000", base_token_liquidity_usd: "22500", quote_token_liquidity_usd: "22500", pool_created_at: days(600) };
    expect(sevOf(S.borrowedName(facts({ token: { ...named, total_reserve_in_usd: "45000" }, pool: thin, info: { coingecko_coin_id: "x", gt_verified: true } })))).toBe("warn");
    // Like SAVIOUR: listed, 17 months old, $166k: a note, and the verdict stays NO_RED_FLAGS.
    const deep = { reserve_in_usd: "166000", base_token_liquidity_usd: "83000", quote_token_liquidity_usd: "83000", pool_created_at: days(520) };
    const saviour = facts({ token: named, pool: deep, info: { coingecko_coin_id: "bonk-level-saviour-2", gt_verified: true } });
    expect(S.borrowedName(saviour)).toMatchObject({ severity: "info", detail: expect.stringMatching(/own trading history/) });
    const v = buildVerdict({ facts: saviour, depth: "fast", resolvedFrom: "token", asOf: "x" });
    expect(v.verdict.level).toBe("NO_RED_FLAGS");
    expect(v.signals.find((x) => x.id === "borrowed_name")?.severity).toBe("info");
    // Established by standing: a top-1000 rank, or a pool older than 180 days holding $1M.
    expect(S.borrowedName({ ...saviour, coin: coin(800) })).toBeNull();
    expect(S.borrowedName(facts({ token: named, pool: { ...deep, reserve_in_usd: "1200000", base_token_liquidity_usd: "600000", quote_token_liquidity_usd: "600000" } }))).toBeNull();
    // Issuer-backed (Jupiter USD, Jupiter Staked SOL): its name names its issuer.
    const jupUsd = facts({ token: { name: "Jupiter USD", symbol: "JupUSD" }, pool: deep, info: { coingecko_coin_id: "jupusd", gt_verified: true }, coin: coin(null, ["Stablecoins"]) });
    expect(S.borrowedName(jupUsd)).toBeNull();
    // Not a copycat at all.
    expect(S.borrowedName(facts({ pool: { pool_created_at: days(2) } }))).toBeNull();
  });

  it("leaves a famous issuer's own verified, listed, established product alone (jlJUPUSD), not its imitators", () => {
    const pool = { reserve_in_usd: "30300", base_token_liquidity_usd: "15150", quote_token_liquidity_usd: "15150", pool_created_at: days(200) };
    const token = { name: "jupiter lend JUPUSD", symbol: "jlJUPUSD", total_reserve_in_usd: "30300" };
    const jl = facts({ token, pool, info: { coingecko_coin_id: "jl-jupusd", gt_verified: true } });
    expect(S.borrowedName(jl)).toBeNull();
    const v = buildVerdict({ facts: jl, depth: "fast", resolvedFrom: "token", asOf: "x" });
    expect(v.signals.find((x) => x.id === "borrowed_name")).toBeUndefined();
    expect(v.verdict.headline).not.toMatch(/Jupiter's name/);
    // The same name without the check mark and listing, or on a young pool, is still a copycat.
    expect(sevOf(S.borrowedName(facts({ token, pool })))).toBe("warn");
    expect(sevOf(S.borrowedName(facts({ token, pool: { ...pool, pool_created_at: days(5) }, info: { coingecko_coin_id: "jl-jupusd", gt_verified: true } })))).toBe("warn");
    // A prefix that is only borrowed in look-alike letters is not the issuer's.
    expect(sevOf(S.borrowedName(facts({ token: { ...token, name: "jupitеr lend JUPUSD" }, pool, info: { coingecko_coin_id: "x", gt_verified: true } })))).toBe("warn");
    expect(issuerPrefixed("Jito Staked SOL")?.symbol).toBe("JTO");
    expect(issuerPrefixed("Jupiter Perps LP")?.symbol).toBe("JUP");
    expect(issuerPrefixed("Lend Jupiter")).toBeNull();
  });

  it("leaves issuers' tokenized assets alone (DJT by Backpack Securities is named after the company, not TRUMP)", () => {
    const token = { name: "Trump Media & Technology Group Corp. Common Stock - Backpack Securities", symbol: "DJT" };
    const pool = { reserve_in_usd: "93100", base_token_liquidity_usd: "46550", quote_token_liquidity_usd: "46550", pool_created_at: days(91) };
    const info = { coingecko_coin_id: "trump-media-technology-group-corp-common-stock-backpack-securities", gt_verified: true, mint_authority: "yes", freeze_authority: "yes" };
    const categories = ["Tokenized Assets", "Solana Ecosystem", "Real World Assets (RWA)", "Backpack Securities Ecosystem"];
    expect(S.isTokenizedAsset(facts({ token, pool, info, coin: coin(null, categories) }))).toBe(true);
    expect(S.borrowedName(facts({ token, pool, info, coin: coin(null, categories) }))).toBeNull();
    expect(S.borrowedName(facts({ token, pool, info, coin: coin(null, ["Real World Assets (RWA)"]) }))).toBeNull();
    // The category alone is not enough: without GeckoTerminal's check mark it is still a borrowed name.
    expect(S.borrowedName(facts({ token, pool, info: { ...info, gt_verified: false }, coin: coin(null, categories) }))).not.toBeNull();
    expect(S.borrowedName(facts({ token, pool, info, coin: coin(null, ["Meme"]) }))).not.toBeNull();
  });

  it("the warning names a known fact: new, a thin pool, or what could not be checked (never 'new' with no pool age)", () => {
    const named = { name: "Bonk Level Saviour", symbol: "SAVIOUR" };
    const deep = { reserve_in_usd: "166000", base_token_liquidity_usd: "83000", quote_token_liquidity_usd: "83000" };
    const tail = (f: Facts) => S.borrowedName(f)!.detail.replace(/^.*\. (Copycats)/, "$1");
    expect(tail(facts({ token: named, pool: { ...deep, pool_created_at: days(3) } }))).toBe("Copycats like this, while it is new, count on buyers mixing them up.");
    const thin = { reserve_in_usd: "20000", base_token_liquidity_usd: "10000", quote_token_liquidity_usd: "10000", pool_created_at: days(300) };
    expect(tail(facts({ token: named, pool: thin }))).toBe("Copycats like this, while its pool is thin, count on buyers mixing them up.");
    // Pool age unknown, liquidity fine.
    const noAge = facts({ token: named, pool: { ...deep, pool_created_at: null } });
    expect(S.borrowedName(noAge)!.severity).toBe("warn");
    expect(tail(noAge)).toBe("Copycats like this count on buyers mixing them up, and its pool's age cannot be checked.");
    // No usable pool at all: neither age nor liquidity.
    const none = facts({ token: named, noPools: true });
    expect(tail(none)).toBe("Copycats like this count on buyers mixing them up, and its pool's age and its liquidity cannot be checked.");
    for (const f of [noAge, none]) expect(S.borrowedName(f)!.detail).not.toMatch(/new/);
  });

  it("is a fast signal and leads the headline only after impersonation", () => {
    expect(S.FAST_SIGNALS).toContain(S.borrowedName);
    expect(HEADLINE_PRIORITY.indexOf("borrowed_name")).toBe(HEADLINE_PRIORITY.indexOf("impersonation") + 1);
    expect(S.WHY.borrowed_name).toMatch(/famous token's name/);
  });

  it("impersonation steps aside when borrowed_name already warns about the same coin, unless the X account is copied too", () => {
    const token = { name: "bonkcoin", symbol: "BONK" };
    const pool = { pool_created_at: days(1) };
    const lookalike = { id: "bonk", name: "Bonk", symbol: "bonk", rank: 159, sameTwitter: false };
    const f = facts({ token, pool, lookalike });
    expect(S.borrowedName(f)?.severity).toBe("warn");
    expect(S.impersonation(f)).toBeNull();
    expect(S.impersonation({ ...f, lookalike: { ...lookalike, sameTwitter: true } })?.severity).toBe("danger");
    // A look-alike of another coin than the borrowed one is still reported.
    expect(S.impersonation({ ...f, lookalike: { ...lookalike, id: "x", name: "Other", symbol: "oth" } })?.severity).toBe("warn");
  });
});

describe("v1.4 exit cost across pools", () => {
  const SOL = "So11111111111111111111111111111111111111112";
  const USDC = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v";
  const old = new Date(NOW - 400 * 24 * H).toISOString();
  const mk = (address: string, other: string, base: number, quote: number, over: Partial<PoolAttributes> = {}, dex = "orca") =>
    poolView(
      {
        attributes: { address, name: "TKN / X", pool_created_at: old, reserve_in_usd: String(base + quote), base_token_liquidity_usd: String(base), quote_token_liquidity_usd: String(quote), ...over },
        relationships: { base_token: { data: { id: `solana_${MINT}` } }, quote_token: { data: { id: `solana_${other}` } }, dex: { data: { id: dex } } },
      },
      MINT,
    );
  // Like BONK on 2026-12-10: main pool $59k on the USDC side, two SOL pools ($59k, $18k), $1.3M across all pools.
  const main = mk("main", USDC, 129000, 59316, {}, "meteora");
  const sol1 = mk("sol1", SOL, 126000, 59274);
  const sol2 = mk("sol2", SOL, 29500, 18301);
  const listed = (pools: Array<ReturnType<typeof mk>>, total = "1313342", info: Partial<InfoAttrs> = { coingecko_coin_id: "bonk", gt_verified: true }): Facts => {
    const f = facts({ token: { total_reserve_in_usd: total }, info });
    return { ...f, pools, mainPool: pools[0]! };
  };

  it("prices a sell across the SOL/USD pools as parallel liquidity: X / (sum Q + X)", () => {
    const f = listed([main, sol1, sol2]);
    expect(S.spreadExitLiqUsd(f)).toBeCloseTo(59316 + 59274 + 18301, 6);
    expect(S.exitImpact(f, 1000)).toBeCloseTo((100 * 1000) / (136891 + 1000), 6);
    const v = buildVerdict({ facts: f, depth: "fast", resolvedFrom: "token", asOf: "x" });
    expect(v.exit).toEqual({ impactPct100: "0.07", impactPct1000: "0.73" });
    expect(v.signals.find((x) => x.id === "exit_cost")).toMatchObject({
      severity: "ok",
      value: "0.73%",
      detail: expect.stringMatching(/\$137k on the side sellers are paid from.*largest pool alone, about 1\.7%/),
    });
  });

  it("leaves out pools that pay out another token, fake, lopsided or drained pools, and bonding curves", () => {
    const other = mk("other", "JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN", 50000, 50000);
    const fake = mk("fake", SOL, 500000, 10);
    const drained = mk("drained", SOL, 30, 20, { reserve_in_usd: "40000" });
    const curve = mk("curve", SOL, 40000, 40000, {}, "pump-fun");
    expect(fake.fake && drained.drained && curve.bondingCurve).toBe(true);
    const f = listed([main, other, fake, drained, curve]);
    expect(S.spreadExitLiqUsd(f)).toBeNull(); // nothing beyond the main pool
    expect(S.exitImpact(f, 1000)).toBeCloseTo((100 * 1000) / (59316 + 1000), 6);
  });

  it("only for established tokens whose liquidity is spread, and never worse than the main pool alone", () => {
    // Unlisted: the total may include fake pools, so the main pool decides.
    const unlisted = listed([main, sol1, sol2], "1313342", { coingecko_coin_id: null, gt_verified: false });
    expect(S.spreadExitLiqUsd(unlisted)).toBeNull();
    expect(S.exitImpact(unlisted, 1000)).toBeCloseTo((100 * 1000) / (59316 + 1000), 6);
    // Listed, but its pools hold less than twice the main pool: not spread.
    expect(S.spreadExitLiqUsd(listed([main, sol2], "160000"))).toBeNull();
    // DRIFT-like: one thin pool listed, the rest unlisted: unlisted pools are not counted, the old upper bound stays.
    const drift = listed([mk("thin", SOL, 3700, 3300)], "117000");
    expect(S.spreadExitLiqUsd(drift)).toBeNull();
    expect(S.exitCost(drift)).toMatchObject({ severity: "warn", why: expect.stringMatching(/upper bound/) });
  });

  it("v1.4 wording: a spread estimate between 1% and 5% is 'Moderate exit cost', under 1% 'Cheap to exit'", () => {
    // $50k on the payout side across three pools: $1,000 is ~1.96%, shown "2%"; the largest pool alone ~4.8%.
    const f = listed([mk("a", USDC, 30000, 20000), mk("b", SOL, 30000, 20000), mk("c", SOL, 15000, 10000)]);
    expect(S.spreadExitLiqUsd(f)).toBeCloseTo(50000, 6);
    expect(S.exitCost(f)).toMatchObject({
      severity: "ok",
      title: "Moderate exit cost",
      value: "2%",
      detail: expect.stringMatching(/^Split across its pools \(about \$50k on the side sellers are paid from\).*largest pool alone, about 4\.8%\.$/),
      why: expect.stringMatching(/estimate over all of them/),
    });
    expect(S.exitCost(listed([main, sol1, sol2]))).toMatchObject({ severity: "ok", title: "Cheap to exit", why: expect.stringMatching(/estimate over all of them/) });
  });

  it("a costly spread estimate is at most a warning", () => {
    const f = listed([mk("a", USDC, 3000, 3000), mk("b", SOL, 3000, 3000), mk("c", SOL, 2000, 2000)], "60000");
    expect(S.exitImpact(f, 1000)).toBeCloseTo((100 * 1000) / (8000 + 1000), 6);
    expect(S.exitCost(f)).toMatchObject({ severity: "warn", headline: "Selling $1,000 could move the price ~11%" });
  });
});

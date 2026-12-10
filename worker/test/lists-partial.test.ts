// List tiles and partial verdicts (contract v1.2 `verdict.partial`): a fast verdict raised to CAUTION only because a
// core call failed ("Some checks could not run right now") shows no badge in Discover, Search and wallet lists, which
// keep their bodies for minutes; a partial verdict whose level comes from real signals keeps its badge.
// Fixtures: test/fixtures/cg/lists/search_pools_wif.json and lists/tokens/*.
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { applyVerdict, failedOnlyBadge, itemFromPool, type TokenListItem } from "../src/lists/items";
import { PARTIAL_HEADLINE } from "../src/verdict/engine";
import type { VerdictResponse } from "../src/verdict/types";
import { FIXTURES, harness } from "./helpers";

const V12_NOW = Date.parse(readFileSync(join(FIXTURES, "lists", "RECORDED_AT_V12"), "utf8").trim());
const WIF = "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm";

type H = ReturnType<typeof harness>;

/** Workers Paid limit, so that every matching search result is graded. */
function at(now: number): H {
  const h = harness({ env: { SUBREQUEST_LIMIT: "1000" } });
  h.clock.now = now;
  return h;
}

async function fastVerdict(h: H, mint: string): Promise<VerdictResponse> {
  const r = await h.get(`/v1/token/${mint}/verdict?depth=fast`);
  expect(r.status).toBe(200);
  return (await r.json()) as VerdictResponse;
}

function blankItem(mint: string): TokenListItem {
  return itemFromPool({ id: "solana_pool", type: "pool", attributes: { address: "pool", name: "X / SOL" } } as any, mint, undefined);
}

describe("partial verdicts in lists", () => {
  it("a level raised only by a failed call: no badge; a partial DANGER: keeps its badge", async () => {
    const h = at(V12_NOW);
    h.cg.fail.info = 500;
    const raised = await fastVerdict(h, WIF);
    expect(raised.verdict).toMatchObject({ partial: true, level: "CAUTION", headline: PARTIAL_HEADLINE });
    expect(failedOnlyBadge(raised)).toBe(true);
    const item = blankItem(WIF);
    applyVerdict(item, raised);
    expect(item.level).toBeNull();
    expect(item.headline).toBeNull();
    // The rest of the tile still comes from the verdict's market.
    expect(item.liquidityUsd).toBe(raised.market.liquidityUsd);

    // The same verdict at DANGER from its own signals (partial or not): the badge stays.
    const danger: VerdictResponse = { ...raised, verdict: { ...raised.verdict, level: "DANGER", headline: "Liquidity can be pulled" } };
    expect(failedOnlyBadge(danger)).toBe(false);
    const dangerItem = blankItem(WIF);
    applyVerdict(dangerItem, danger);
    expect(dangerItem).toMatchObject({ level: "DANGER", headline: "Liquidity can be pulled" });

    // A complete verdict is shown as it is.
    h.cg.fail = {};
    h.clock.now += 61_000;
    const full = await fastVerdict(h, WIF);
    expect(full.verdict.partial).toBe(false);
    const fullItem = blankItem(WIF);
    applyVerdict(fullItem, full);
    expect(fullItem.level).toBe(full.verdict.level);
  });

  it("search with token info failing: only the tiles raised by the failure lose their badge", async () => {
    const h = at(V12_NOW);
    h.cg.fail.info = 500;
    const r = await h.get("/v1/search?q=wif");
    expect(r.status).toBe(200);
    const body = (await r.json()) as { items: TokenListItem[] };
    let blanked = 0;
    let kept = 0;
    for (const item of body.items) {
      // Each graded item's verdict is cached (partial: 10 s), so this is the verdict the tile was graded with.
      const before = h.cg.calls.length;
      const res = await h.get(`/v1/token/${item.mint}/verdict?depth=fast`);
      if (res.status !== 200 || h.cg.calls.length !== before) continue; // not graded by the search
      const v = (await res.json()) as VerdictResponse;
      expect(v.verdict.partial, item.symbol).toBe(true);
      if (v.verdict.headline === PARTIAL_HEADLINE) {
        expect(item, item.symbol).toMatchObject({ level: null, headline: null });
        blanked++;
      } else {
        expect(item, item.symbol).toMatchObject({ level: v.verdict.level, headline: v.verdict.headline });
        expect(["DANGER", "CAUTION"]).toContain(item.level);
        kept++;
      }
    }
    // $WIF itself (no red flags of its own) is blanked; copies flagged by their own signals keep the badge.
    expect(body.items.find((i) => i.mint === WIF)).toMatchObject({ level: null, headline: null });
    expect(blanked).toBeGreaterThan(0);
    expect(kept).toBeGreaterThan(0);
  });
});

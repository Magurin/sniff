import { describe, expect, it } from "vitest";
import type { VerdictResponse } from "../src/verdict/types";
import { harness, MINTS, V12_NOW, type Harness } from "./helpers";

/**
 * Contract v1.2 `verdict.partial`, full depth: a full-depth input that failed for now (429, 5xx, timeout) makes the
 * full verdict partial (10 s cache, never NO_RED_FLAGS), as a failed core call does. 400/404 mean "not applicable".
 */

/** Starknet impersonator (v1.2 fixture): Starknet's ticker and X account on a different contract. */
const STARKNET_COPY = "3TGn9f96ebkZ4URBSt3gZX5X6wLn1ARZarE4qsZYRiDH";

/** Answers CoinGecko's coin search (`/api/v3/search`) with `status`; everything else as recorded. */
function failSearch(h: Harness, status: number): void {
  const inner = h.cg.fetch;
  h.cg.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input instanceof Request ? input.url : input);
    if (new URL(url).pathname === "/api/v3/search") {
      h.cg.calls.push(url);
      return new Response(JSON.stringify({ status: { error_code: status, error_message: "injected" } }), { status });
    }
    return inner(input, init);
  }) as typeof fetch;
}

async function verdict(h: Harness, mint: string, depth: "fast" | "full" = "full"): Promise<VerdictResponse> {
  const r = await h.get(`/v1/token/${mint}/verdict?depth=${depth}`);
  expect(r.status).toBe(200);
  return (await r.json()) as VerdictResponse;
}

/** The verdict the edge cache holds under `key`, or null. */
function cached(h: Pick<Harness, "edge">, key: string): VerdictResponse | null {
  const e = h.edge.store.get(key);
  return e ? (JSON.parse(e.body) as { v: VerdictResponse }).v : null;
}

const sev = (v: VerdictResponse | null, id: string) => v?.signals.find((s) => s.id === id)?.severity ?? null;

describe("full verdict with a full-depth input failing for now", () => {
  it("Starknet impersonator, coin search 429: partial for 10 s instead of a complete verdict without the impersonation", async () => {
    const ok = harness();
    ok.clock.now = V12_NOW;
    const good = await verdict(ok, STARKNET_COPY);
    expect(good.verdict).toMatchObject({ level: "DANGER", partial: false });
    expect(good.cacheTtlSec).toBe(60);
    expect(sev(good, "impersonation")).toBe("danger");

    const h = harness();
    h.clock.now = V12_NOW;
    failSearch(h, 429);
    const bad = await verdict(h, STARKNET_COPY);
    expect(h.cg.calls.some((u) => u.includes("/api/v3/search"))).toBe(true);
    expect(sev(bad, "impersonation")).toBeNull();
    expect(bad.verdict.partial).toBe(true);
    expect(bad.cacheTtlSec).toBe(10);
    expect(bad.verdict.level).not.toBe("NO_RED_FLAGS");
    // Served from cache only for those 10 s: with search back, the next check finds the impersonation again.
    h.cg.fetch = ok.cg.fetch;
    h.clock.now += 11_000;
    const again = await verdict(h, STARKNET_COPY);
    expect(again.verdict).toMatchObject({ level: "DANGER", partial: false });
    expect(sev(again, "impersonation")).toBe("danger");
  });

  it("a failed look-alike check does not replace the cached fast verdict with one that lost the look-alike", async () => {
    // A healthy full check fills the data center's cache (verdicts, coin search, coin record)...
    const first = harness();
    first.clock.now = V12_NOW;
    await verdict(first, STARKNET_COPY);
    const fastBefore = cached(first, `verdict:fast:${STARKNET_COPY}`);
    expect(sev(fastBefore, "impersonation")).toBe("danger");
    // ...then, in another isolate, the full verdict and the search record are gone and search answers 429.
    first.edge.store.delete(`verdict:full:${STARKNET_COPY}`);
    for (const k of [...first.edge.store.keys()]) if (k.startsWith("cgsearch:")) first.edge.store.delete(k);
    const h = harness({ overrides: { edge: first.edge } });
    h.clock.now = V12_NOW;
    failSearch(h, 429);
    const bad = await verdict(h, STARKNET_COPY);
    expect(bad.verdict.partial).toBe(true);
    expect(bad.cacheTtlSec).toBe(10);
    // (The second isolate shares the first one's data-center cache.)
    expect(cached(first, `verdict:full:${STARKNET_COPY}`)?.verdict.partial).toBe(true);
    const fastAfter = cached(first, `verdict:fast:${STARKNET_COPY}`);
    expect(fastAfter).toEqual(fastBefore);
    expect(sev(fastAfter, "impersonation")).toBe("danger");
    // A fast check served from that cache still flags the impersonation.
    const fast = await verdict(h, STARKNET_COPY, "fast");
    expect(sev(fast, "impersonation")).toBe("danger");
  });

  it("coin record of the look-alike 429: keeps the look-alike the search found (warn) and is partial", async () => {
    const h = harness();
    h.clock.now = V12_NOW;
    h.cg.fail.coin_starknet = 429;
    const bad = await verdict(h, STARKNET_COPY);
    expect(bad.verdict.partial).toBe(true);
    expect(bad.cacheTtlSec).toBe(10);
    // Its X account could not be compared, so a plain look-alike (warn), not the copied-account danger.
    expect(sev(bad, "impersonation")).toBe("warn");
    expect(bad.verdict.level).not.toBe("NO_RED_FLAGS");
    // The fast verdict refreshed by the same pass flags it too.
    const fast = await verdict(h, STARKNET_COPY, "fast");
    expect(sev(fast, "impersonation")).toBe("warn");
  });

  it("rug_pumpswap, liquidity events 429: partial for 10 s instead of a complete verdict without liquidity_removed", async () => {
    const good = await verdict(harness(), MINTS.rug_pumpswap);
    expect(good.verdict.partial).toBe(false);
    expect(sev(good, "liquidity_removed")).not.toBeNull();

    const h = harness();
    h.cg.fail.liquidity_events = 429;
    const bad = await verdict(h, MINTS.rug_pumpswap);
    expect(sev(bad, "liquidity_removed")).toBeNull();
    expect(bad.verdict).toMatchObject({ level: "DANGER", partial: true });
    expect(bad.cacheTtlSec).toBe(10);
    // The fast verdict refreshed from the same pass is not partial: its own inputs all answered.
    expect(cached(h, `verdict:fast:${MINTS.rug_pumpswap}`)?.verdict.partial).toBe(false);
  });

  // (A timeout comes back as 504, like a gateway timeout; the fake's "timeout" would wait the real 4 s.)
  it.each([["top_holders", 503], ["trades", 504], ["holders_chart", 500]] as const)("%s %s: partial", async (name, failure) => {
    const h = harness();
    h.cg.fail[name] = failure;
    const v = await verdict(h, MINTS.rug_pumpswap);
    expect(v.verdict.partial).toBe(true);
    expect(v.cacheTtlSec).toBe(10);
  });

  it("no regression: every analyst endpoint answering (404/400 = not applicable) gives a complete verdict", async () => {
    // BONK: top_traders is a recorded 404 and liquidity_events a 400; pump_fresh has no token OHLCV (404).
    for (const mint of [MINTS.bonk, MINTS.jup, MINTS.pump_fresh, MINTS.rug_pumpswap, MINTS.pumpswap_new]) {
      const v = await verdict(harness(), mint);
      expect(v.verdict.partial, mint).toBe(false);
      expect(v.cacheTtlSec, mint).toBe(60);
    }
    const bonk = await verdict(harness(), MINTS.bonk);
    expect(bonk.verdict.level).toBe("NO_RED_FLAGS");
  });

  it("without a CoinGecko key the look-alike check is not made (501), which is not a failure", async () => {
    const h = harness({ env: { COINGECKO_API_KEY: "", CG_ANALYST: "0" } });
    h.clock.now = V12_NOW;
    const v = await verdict(h, STARKNET_COPY);
    expect(h.cg.calls.some((u) => u.includes("/api/v3/"))).toBe(false);
    expect(v.verdict.partial).toBe(false);
  });
});

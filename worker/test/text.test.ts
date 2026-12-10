// HTML entities in CoinGecko names ("Trump Media &amp; Technology Group"): decoded once, where responses are parsed.
import { describe, expect, it } from "vitest";
import { CoinGeckoClient, decodeTextFields } from "../src/coingecko/client";
import type { Env } from "../src/env";
import { itemsFromSearch } from "../src/lists/items";
import { decodeEntities } from "../src/lib/text";
import { fixture, harness } from "./helpers";

/** Stand-in mint for the DJT token that search/pools?query=trump served with a literal "&amp;" in its name (2026-12-10). */
const DJT = "DJTu7vi8sAjxYYeR6ZMxZhqb2sGxpcwm2pYRrJxpWaM4";

describe("decodeEntities", () => {
  it("named entities", () => {
    expect(decodeEntities("Trump Media &amp; Technology Group Corp.")).toBe("Trump Media & Technology Group Corp.");
    expect(decodeEntities("&lt;3 &gt; &quot;hi&quot; it&apos;s")).toBe('<3 > "hi" it\'s');
    expect(decodeEntities("a&nbsp;b")).toBe("a b");
  });

  it("numeric entities, decimal and hex", () => {
    expect(decodeEntities("Tom &#38; Jerry")).toBe("Tom & Jerry");
    expect(decodeEntities("Tom &#x26; Jerry &#X27;")).toBe("Tom & Jerry '");
    expect(decodeEntities("&#128054; dog")).toBe("\u{1F436} dog");
  });

  it("a single pass: an escaped entity stays an entity", () => {
    expect(decodeEntities("&amp;amp;")).toBe("&amp;");
    expect(decodeEntities("&amp;lt;b&amp;gt;")).toBe("&lt;b&gt;");
  });

  it("leaves unknown names, bare ampersands and non-characters alone", () => {
    for (const s of ["AT&T", "&copy; 2026", "&amp", "& amp;", "&#0;", "&#xD800;", "&#x110000;", "&#99999999;", "plain"]) expect(decodeEntities(s)).toBe(s);
  });
});

describe("decodeTextFields (CoinGecko responses)", () => {
  it("decodes name, symbol and label at any depth, nothing else", () => {
    const r = decodeTextFields({
      data: [{ id: "solana_x", attributes: { name: "A &amp; B", symbol: "A&amp;B", address: "x&amp;y", price_usd: "1" } }],
      included: [{ attributes: { name: "A &amp; B / SOL", holders: [{ label: "Kraken &amp; Co" }] } }],
    });
    expect(r.data[0]!.attributes).toEqual({ name: "A & B", symbol: "A&B", address: "x&amp;y", price_usd: "1" });
    expect(r.included[0]!.attributes.name).toBe("A & B / SOL");
    expect(r.included[0]!.attributes.holders[0]!.label).toBe("Kraken & Co");
  });

  it("the client decodes what it parses, so list items and verdicts get clean names", async () => {
    const body = {
      data: [
        {
          id: `solana_${DJT}`,
          type: "pool",
          attributes: { address: "pool1", name: "DJT / USDC", reserve_in_usd: "470419", base_token_price_usd: "18.2" },
          relationships: { base_token: { data: { id: `solana_${DJT}`, type: "token" } }, dex: { data: { id: "orca", type: "dex" } } },
        },
      ],
      included: [
        {
          id: `solana_${DJT}`,
          type: "token",
          attributes: { address: DJT, name: "Trump Media &amp; Technology Group Corp. Common Stock - Backpack Securities", symbol: "DJT" },
        },
      ],
    };
    const cg = new CoinGeckoClient({ COINGECKO_API_KEY: "k", CG_PLAN: "pro" } as Env, {
      fetch: (async () => new Response(JSON.stringify(body), { status: 200 })) as typeof fetch,
    });
    const r = await cg.searchPools("trump");
    expect(r.ok).toBe(true);
    if (!r.ok) return;
    expect(itemsFromSearch(r.data, 20)[0]).toMatchObject({ mint: DJT, name: "Trump Media & Technology Group Corp. Common Stock - Backpack Securities" });
  });

  it("verdict token names come out decoded", async () => {
    const h = harness();
    const inner = h.cg.fetch;
    // The recorded BONK token, renamed with an entity as CoinGecko serves some names.
    h.cg.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
      const res = await inner(input, init);
      if (!/\/tokens\/[^/]+(\/info)?(\?|$)/.test(String(input)) || res.status !== 200) return res;
      const j = (await res.json()) as any;
      j.data.attributes.name = "Bonk &amp; Friends";
      return new Response(JSON.stringify(j), { status: 200 });
    }) as typeof fetch;
    const r = await h.get(`/v1/token/${fixture("bonk", "token").data.attributes.address}/verdict?depth=fast`);
    expect(r.status).toBe(200);
    expect(((await r.json()) as any).token.name).toBe("Bonk & Friends");
  });
});

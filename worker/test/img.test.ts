import { afterEach, describe, expect, it, vi } from "vitest";
import { allowedImageUrl } from "../src/routes/img";
import { harness } from "./helpers";

const LOGO = "https://coin-images.coingecko.com/coins/images/34188/large/jup.png?1704266489";

afterEach(() => vi.restoreAllMocks());

describe("allowedImageUrl", () => {
  it("accepts CoinGecko image hosts over https only", () => {
    expect(allowedImageUrl(LOGO)?.hostname).toBe("coin-images.coingecko.com");
    expect(allowedImageUrl("https://assets.geckoterminal.com/x.png")).not.toBeNull();
    expect(allowedImageUrl("http://coin-images.coingecko.com/a.png")).toBeNull();
    expect(allowedImageUrl("https://evil.example.com/a.png")).toBeNull();
    expect(allowedImageUrl("https://coin-images.coingecko.com.evil.com/a.png")).toBeNull();
    expect(allowedImageUrl("https://user@coin-images.coingecko.com/a.png")).toBeNull();
    expect(allowedImageUrl(undefined)).toBeNull();
    expect(allowedImageUrl("not a url")).toBeNull();
  });
});

describe("GET /img", () => {
  it("rejects other hosts without fetching", async () => {
    const spy = vi.spyOn(globalThis, "fetch");
    const h = harness();
    const r = await h.get(`/img?u=${encodeURIComponent("https://example.com/a.png")}`);
    expect(r.status).toBe(400);
    expect(spy).not.toHaveBeenCalled();
  });

  it("passes an image through with a day of caching", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(
      new Response(new Uint8Array([137, 80, 78, 71]), { headers: { "content-type": "image/png", "content-length": "4" } }),
    );
    const h = harness();
    const r = await h.get(`/img?u=${encodeURIComponent(LOGO)}`);
    expect(r.status).toBe(200);
    expect(r.headers.get("content-type")).toBe("image/png");
    expect(r.headers.get("cache-control")).toContain("max-age=86400");
    expect(new Uint8Array(await r.arrayBuffer())).toEqual(new Uint8Array([137, 80, 78, 71]));
  });

  it("sends a sandboxing CSP, does not follow redirects, normalises the cache key", async () => {
    const spy = vi.spyOn(globalThis, "fetch").mockResolvedValue(new Response(new Uint8Array([1]), { headers: { "content-type": "image/webp" } }));
    const r = await harness().get(`/img?u=${encodeURIComponent(LOGO + "#frag")}`);
    expect(r.status).toBe(200);
    expect(r.headers.get("content-security-policy")).toBe("default-src 'none'; sandbox");
    const [url, init] = spy.mock.calls[0]! as [string, RequestInit & { cf?: { cacheKey?: string } }];
    expect(url).toBe(LOGO);
    expect(init.redirect).toBe("manual");
    expect(init.cf?.cacheKey).toBe(LOGO);
    expect(allowedImageUrl("https://assets.coingecko.com/a.png?b=2&a=1")?.toString()).toBe("https://assets.coingecko.com/a.png?a=1&b=2");
  });

  it.each([
    ["image/svg+xml", 200],
    ["image/png", 302],
    ["image/x-icon", 200],
  ])("rejects %s with status %s", async (type, status) => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(
      new Response(status === 302 ? null : "<svg/>", { status, headers: { "content-type": type, ...(status === 302 ? { location: "https://evil.example/x.png" } : {}) } }),
    );
    expect((await harness().get(`/img?u=${encodeURIComponent(LOGO)}`)).status).toBe(404);
  });

  it("cuts a stream that grows past 2 MB without a content-length", async () => {
    const chunk = new Uint8Array(512 * 1024);
    const body = new ReadableStream<Uint8Array>({
      start(ctl) {
        for (let i = 0; i < 5; i++) ctl.enqueue(chunk);
        ctl.close();
      },
    });
    vi.spyOn(globalThis, "fetch").mockResolvedValue(new Response(body, { headers: { "content-type": "image/png" } }));
    const r = await harness().get(`/img?u=${encodeURIComponent(LOGO)}`);
    expect(r.status).toBe(200);
    await expect(r.arrayBuffer()).rejects.toThrow();
  });

  it("does not pass through non-images", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(new Response("<html>", { headers: { "content-type": "text/html" } }));
    const h = harness();
    const r = await h.get(`/img?u=${encodeURIComponent(LOGO)}`);
    expect(r.status).toBe(404);
  });
});

import { describe, expect, it } from "vitest";
import type { RateLimitBinding } from "../src/env";
import { bucketOf, ipKey } from "../src/lib/ratelimit";
import { harness, MINTS } from "./helpers";

const INSTALL_A = "0b6f5f1e-6f43-4f53-9a43-2a9c1c1d0a11";
const INSTALL_B = "7d1c2a35-1b9a-4c2e-8f0e-5b1f8f2e9c22";

describe("ipKey", () => {
  it("keeps IPv4, groups IPv6 by /64, unwraps IPv4-mapped addresses", () => {
    expect(ipKey("1.2.3.4")).toBe("1.2.3.4");
    expect(ipKey("2001:db8:1:2:aaaa:bbbb:cccc:dddd")).toBe("2001:db8:1:2::/64");
    expect(ipKey("2001:0db8:0001:0002:0000:0000:0000:0001")).toBe("2001:db8:1:2::/64");
    expect(ipKey("2001:db8:1:2::1")).toBe("2001:db8:1:2::/64");
    expect(ipKey("2001:db8::1")).toBe("2001:db8:0:0::/64");
    expect(ipKey("::ffff:10.0.0.7")).toBe("10.0.0.7");
    expect(ipKey("unknown")).toBe("unknown");
  });
});

describe("bucketOf", () => {
  const q = (depth?: string) => (k: string) => (k === "depth" ? depth : undefined);
  it.each([
    ["/v1/health", undefined, null],
    ["/v1/token/x/verdict", undefined, "default"],
    ["/v1/token/x/verdict", "full", "expensive"],
    ["/v1/token/x/chart", undefined, "default"],
    ["/v1/search", undefined, "expensive"],
    ["/v1/wallet/abc/tokens", undefined, "expensive"],
    ["/v1/watch/check", undefined, "expensive"],
    ["/v1/seeker/abc", undefined, "expensive"],
    ["/v1/seeker/abc/", undefined, "expensive"],
    ["/v1/discover", undefined, "default"],
    ["/v1/swap/order", undefined, "swapOrder"],
    ["/v1/swap/sell", undefined, "swapOrder"],
    ["/v1/swap/execute", undefined, "swapExecute"],
    ["/v1/auth/nonce", undefined, "nonce"],
    ["/img", undefined, "img"],
  ])("%s depth=%s -> %s", (path, depth, want) => expect(bucketOf(path, q(depth))).toBe(want));
});

describe("rate limit buckets", () => {
  it("IPv6 clients in the same /64 share a bucket", async () => {
    const h = harness({ env: { RATE_LIMIT_PER_MIN: "2" } });
    const ip = (s: string) => ({ "cf-connecting-ip": s });
    expect((await h.get("/v1/token/x/verdict", ip("2001:db8:1:2::1"))).status).toBe(400);
    expect((await h.get("/v1/token/x/verdict", ip("2001:db8:1:2::2"))).status).toBe(400);
    expect((await h.get("/v1/token/x/verdict", ip("2001:db8:1:2:ffff::9"))).status).toBe(429);
    expect((await h.get("/v1/token/x/verdict", ip("2001:db8:1:3::1"))).status).toBe(400);
  });

  it("X-Sniff-Install gives each install its own bucket behind one IP", async () => {
    const h = harness({ env: { RATE_LIMIT_PER_MIN: "2" } });
    const a = { "x-sniff-install": INSTALL_A };
    const b = { "x-sniff-install": INSTALL_B };
    expect((await h.get("/v1/token/x/verdict", a)).status).toBe(400);
    expect((await h.get("/v1/token/x/verdict", a)).status).toBe(400);
    expect((await h.get("/v1/token/x/verdict", a)).status).toBe(429);
    expect((await h.get("/v1/token/x/verdict", b)).status).toBe(400);
  });

  it("nonce bucket: 5 a minute, separate from the default bucket", async () => {
    const h = harness();
    for (let i = 0; i < 5; i++) expect((await h.post("/v1/auth/nonce", { wallet: MINTS.jup })).status).toBe(200);
    const r = await h.post("/v1/auth/nonce", { wallet: MINTS.jup });
    expect(r.status).toBe(429);
    expect(r.headers.get("Retry-After")).toMatch(/^\d+$/);
    expect((await h.get("/v1/token/x/verdict")).status).toBe(400);
  });

  it("depth=full counts against the expensive bucket (20 a minute)", async () => {
    const h = harness();
    for (let i = 0; i < 20; i++) expect((await h.get("/v1/token/x/verdict?depth=full")).status).toBe(400);
    expect((await h.get("/v1/token/x/verdict?depth=full")).status).toBe(429);
    expect((await h.get("/v1/token/x/verdict?depth=fast")).status).toBe(400);
  });

  it("/img has its own bucket", async () => {
    const h = harness({ env: { RATE_LIMIT_PER_MIN: "1" } });
    expect((await h.get("/v1/token/x/verdict")).status).toBe(400);
    expect((await h.get("/v1/token/x/verdict")).status).toBe(429);
    expect((await h.get(`/img?u=${encodeURIComponent("https://example.com/a.png")}`)).status).toBe(400);
  });

  it("bindings: per-bucket keys, IP ceilings for install ids, fail open on binding errors", async () => {
    const seen: string[] = [];
    const binding = (name: string, success = true): RateLimitBinding => ({
      limit: async ({ key }) => (seen.push(`${name} ${key}`), { success }),
    });
    const h = harness({
      env: {
        RATE_LIMITER: binding("default"),
        RL_EXPENSIVE: binding("expensive"),
        RL_IP: binding("ip"),
        RL_IP_COSTLY: binding("ipCostly"),
        RL_NONCE: { limit: async () => Promise.reject(new Error("binding down")) },
      },
    });
    await h.get("/v1/token/x/verdict", { "cf-connecting-ip": "2001:db8:1:2::5" });
    await h.get("/v1/search?q=bonk", { "x-sniff-install": INSTALL_A });
    expect(seen).toEqual([
      "default 2001:db8:1:2::/64",
      `expensive 1.2.3.4|${INSTALL_A}`,
      "ip 1.2.3.4",
      "ipCostly 1.2.3.4",
    ]);
    expect((await h.post("/v1/auth/nonce", { wallet: MINTS.jup })).status).toBe(200);
  });

  it("a failing IP ceiling rejects even a fresh install id", async () => {
    const h = harness({ env: { RL_IP: { limit: async () => ({ success: false }) } } });
    expect((await h.get("/v1/token/x/verdict", { "x-sniff-install": INSTALL_A })).status).toBe(429);
    expect((await h.get("/v1/token/x/verdict")).status).toBe(400);
  });
});

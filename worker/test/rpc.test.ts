import { describe, expect, it, vi } from "vitest";
import type { Env } from "../src/env";
import { makeServices, redactRpc } from "../src/services";

const FAKE_KEY = "00000000-1111-2222-3333-444444444444";

describe("SOLANA_RPC_URL handling", () => {
  it("turns the Genesis Token check off for a value that is not a URL, without logging it", () => {
    const warn = vi.spyOn(console, "warn").mockImplementation(() => {});
    const s = makeServices({ SOLANA_RPC_URL: FAKE_KEY } as Env);
    expect(s.sgt).toBeNull();
    expect(warn).toHaveBeenCalledTimes(1);
    expect(JSON.stringify(warn.mock.calls)).not.toContain(FAKE_KEY);
    warn.mockRestore();
  });

  it("enables the check for an https URL", () => {
    const s = makeServices({ SOLANA_RPC_URL: `https://rpc.example.com/?api-key=${FAKE_KEY}` } as Env);
    expect(s.sgt).toBeTypeOf("function");
  });

  it("redacts the URL and api-key values from error text", () => {
    const url = `https://rpc.example.com/?api-key=${FAKE_KEY}`;
    expect(redactRpc(`fetch failed: ${url}`, url)).toBe("fetch failed: [rpc]");
    expect(redactRpc(`GET https://x.io/?api-key=${FAKE_KEY}&a=1`, undefined)).toBe("GET https://x.io/?api-key=[redacted]&a=1");
    expect(redactRpc(`Invalid URL: ${FAKE_KEY}`, FAKE_KEY)).toBe("Invalid URL: [rpc]");
  });
});

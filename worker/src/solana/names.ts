import { TTL } from "../lib/cache";
import type { Services } from "../services";
import { kitTransport, rpcUrlsOf } from "./rpc";

/**
 * `.skr` name of a wallet via @solana-mobile/skr-domain: the wallet's primary name (a choice the wallet
 * made, checked forward so a transferred or expired name is not returned), else the first of its names.
 * Returns null when the wallet has none. RPC failures of the primary lookup propagate; the fallback
 * listing (getProgramAccounts, disabled on some providers) is best effort.
 */
export async function skrNameOf(fetchFn: typeof fetch, rpcUrls: string[], wallet: string): Promise<string | null> {
  const [{ createSolanaRpcFromTransport, address }, skr] = await Promise.all([import("@solana/kit"), import("@solana-mobile/skr-domain")]);
  const rpc = createSolanaRpcFromTransport(kitTransport(fetchFn, rpcUrls));
  const owner = address(wallet);
  const primary = await skr.getPrimarySkrDomain(rpc, owner);
  if (primary) return primary;
  try {
    return (await skr.getSkrDomains(rpc, owner))[0] ?? null;
  } catch (e) {
    console.warn("skr name listing failed", (e as Error)?.message ?? String(e));
    return null;
  }
}

/** Cached body of GET /v1/name/{address}. */
export interface NameBody {
  address: string;
  skr: string | null;
}

/** `skrNameOf` through the 1-day `name:` cache shared by /v1/name and /v1/seeker. Throws like `skrNameOf`. */
export async function cachedSkrName(s: Services, address: string): Promise<NameBody> {
  const key = `name:${address}`;
  const cached = await s.cache.get<NameBody>(key);
  if (cached) return cached;
  const body: NameBody = { address, skr: await skrNameOf(s.fetch, rpcUrlsOf(s.env), address) };
  await s.cache.put(key, body, TTL.name);
  return body;
}
